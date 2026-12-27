package com.shounak.localmeshai.ai.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioRecord
import android.util.Log
import com.shounak.localmeshai.ai.RequestTerminalStatus
import com.shounak.localmeshai.ai.tts.SpeechHighlightState
import com.shounak.localmeshai.ai.tts.TinyVocaManager
import com.shounak.localmeshai.ai.tts.TtsEngineSettings
import com.shounak.localmeshai.models.state.VoiceAssetReadiness
import com.shounak.localmeshai.models.state.VoiceModePhase
import com.shounak.localmeshai.models.state.VoiceModeUiState
import com.shounak.localmeshai.utils.AudioUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.pow
import kotlin.math.sqrt

interface VoiceStreamingObserver {
    fun onStreamingAnswerSnapshot(requestId: String, fullAnswerText: String)
    fun onLlmTurnFinished(
        requestId: String,
        status: RequestTerminalStatus?,
        finalAnswerText: String,
        errorMessage: String?
    )
}

internal enum class VoiceStartupDecision {
    MISSING_ASSETS,
    WAIT_IDLE_FOR_LLM,
    START_PIPELINE
}

internal object VoiceStartupGate {
    fun evaluate(allVoiceAssetsReady: Boolean, isLlmInitialized: Boolean): VoiceStartupDecision = when {
        !allVoiceAssetsReady -> VoiceStartupDecision.MISSING_ASSETS
        !isLlmInitialized -> VoiceStartupDecision.WAIT_IDLE_FOR_LLM
        else -> VoiceStartupDecision.START_PIPELINE
    }
}

internal fun interface PcmReadSource {
    fun read(dst: ShortArray, offsetInShorts: Int, sizeInShorts: Int): Int
}

internal suspend fun pumpPcmFrames(
    frameSamples: Int = SileroVadDetector.FRAME_SAMPLES,
    source: PcmReadSource,
    shouldContinue: () -> Boolean,
    onZeroReadDelay: suspend () -> Unit = { delay(8L) },
    onFrameReady: suspend (frame: ShortArray) -> Unit
) {
    val pcmShorts = ShortArray(frameSamples)
    var frameOffset = 0
    while (shouldContinue()) {
        val read = source.read(pcmShorts, frameOffset, pcmShorts.size - frameOffset)
        if (read < 0) break
        if (read == 0) {
            onZeroReadDelay()
            continue
        }
        frameOffset += read
        if (frameOffset < pcmShorts.size) continue
        frameOffset = 0
        onFrameReady(pcmShorts)
    }
}

internal data class QueuedVoiceSpeechItem(
    val sentence: String,
    val utteranceId: String,
    val requestId: String,
    val displayText: String = sentence
)

/**
 * Serializes streamed sentence enqueues through one FIFO channel/worker so rapid LLM token
 * bursts can never overtake each other before reaching TinyVoca.
 */
internal class SerializedVoiceSpeechQueue(
    private val scope: CoroutineScope,
    private val dispatch: suspend (QueuedVoiceSpeechItem) -> Unit
) {
    private val lock = Any()
    private var channel: Channel<QueuedVoiceSpeechItem>? = null
    private var workerJob: Job? = null

    fun enqueue(item: QueuedVoiceSpeechItem) {
        synchronized(lock) {
            val activeChannel = channel
            if (activeChannel != null && workerJob?.isActive == true) {
                if (activeChannel.trySend(item).isSuccess) return
            }
            val nextChannel = Channel<QueuedVoiceSpeechItem>(Channel.UNLIMITED)
            nextChannel.trySend(item)
            channel = nextChannel
            workerJob = scope.launch {
                for (queued in nextChannel) {
                    dispatch(queued)
                }
            }
        }
    }

    fun reset() {
        val oldChannel: Channel<QueuedVoiceSpeechItem>?
        val oldWorker: Job?
        synchronized(lock) {
            oldChannel = channel
            channel = null
            oldWorker = workerJob
            workerJob = null
        }
        oldChannel?.cancel()
        oldWorker?.cancel()
    }
}

/**
 * Orchestrates Milestone 2's Hands-Free Two-Way Offline Voice loop:
 * AudioRecord (VOICE_COMMUNICATION) -> Silero VAD + 250 ms PreRoll / ~500 ms hangover ->
 * Selected Whisper STT model (Tiny EN by default) -> ChatViewModel / VisionViewModel streaming LLM ->
 * SentenceSpeechChunker -> Lazy TinyVoca sequential TTS, with sustained-speech barge-in interruption.
 */
class VoiceConversationController(
    private val appContext: Context,
    private val hasChatModelReadyOrSelected: () -> Boolean,
    private val sendTranscriptToChat: suspend (transcript: String) -> String?,
    private val abortActiveChatTurn: () -> Unit,
    private val ttsVoiceProvider: () -> String,
    private val ttsSpeedProvider: () -> Float,
    private val hfTokenProvider: () -> String?,
    private val isLlmInitialized: () -> Boolean = hasChatModelReadyOrSelected,
    private val sendDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main.immediate
) : VoiceStreamingObserver, AutoCloseable {

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val resourceMutex = Mutex()
    private val _uiState = MutableStateFlow(VoiceModeUiState())
    val uiState: StateFlow<VoiceModeUiState> = _uiState.asStateFlow()
    private val mutedFlow = MutableStateFlow(false)

    private val vadTurnState = VadTurnStateMachine()
    private val vadLock = Any()
    private val sentenceChunker = SentenceSpeechChunker(earlyFirstChunkFlush = true)
    private val captionTracker = AudioPacedVoiceCaptionTracker()
    private var speechDispatcherOverride: (suspend (QueuedVoiceSpeechItem) -> Unit)? = null
    private val speechQueue = SerializedVoiceSpeechQueue(controllerScope) { item ->
        dispatchQueuedSpeechItem(item)
    }

    private var captureJob: Job? = null
    private var turnJob: Job? = null
    private var downloadJob: Job? = null
    @Volatile private var cleanupJob: Job? = null
    @Volatile private var vadDetector: SileroVadDetector? = null
    @Volatile private var whisperRecognizer: WhisperOnnxRecognizer? = null
    @Volatile private var audioRecord: AudioRecord? = null

    @Volatile private var activeVoiceRequestId: String? = null
    @Volatile private var pendingDispatchProvisionalId: String? = null
    @Volatile private var isLlmStreamingForVoice = false
    @Volatile private var internalRawAnswerBuffer: String = ""
    private val sessionOpen = AtomicBoolean(false)

    init {
        controllerScope.launch {
            kotlinx.coroutines.flow.combine(
                VoiceModelCatalog.revision,
                TinyVocaManager.getInstance(appContext).isModelDownloaded
            ) { rev, ttsDownloaded -> rev to ttsDownloaded }
                .collect {
                    if (sessionOpen.get() && _uiState.value.phase == VoiceModePhase.MissingAssets && downloadJob?.isActive != true) {
                        val updated = refreshReadiness()
                        if (updated.allReady) {
                            startIfReadyAfterPermissionOrDownload()
                        }
                    }
                }
        }
        controllerScope.launch {
            TinyVocaManager.getInstance(appContext).speechHighlightState.collect { highlight ->
                if (highlight != null && sessionOpen.get()) {
                    onTtsWordHighlightForSync(highlight)
                }
            }
        }
        controllerScope.launch {
            TinyVocaManager.getInstance(appContext).completedUtteranceIds.collect { utteranceId ->
                if (utteranceId.isNotBlank() && sessionOpen.get()) {
                    onTtsUtteranceCompletedForSync(utteranceId)
                }
            }
        }
    }

    fun refreshReadiness(): VoiceAssetReadiness {
        val tts = TinyVocaManager.getInstance(appContext).also { it.checkModelStatus() }
        val readiness = VoiceAssetReadiness(
            hasSileroVad = VoiceModelCatalog.isInstalled(appContext, VoiceModelCatalog.SILERO_VAD),
            hasWhisperStt = VoiceModelCatalog.isInstalled(appContext, VoiceSttModels.selectedSpec(appContext)),
            hasTinyVoca = tts.isSpeechAvailableNow()
        )
        _uiState.update { it.copy(readiness = readiness) }
        return readiness
    }

    fun open() {
        if (!sessionOpen.compareAndSet(false, true)) {
            if (_uiState.value.phase == VoiceModePhase.MissingAssets || _uiState.value.phase == VoiceModePhase.Idle) {
                startIfReadyAfterPermissionOrDownload()
            }
            return
        }
        val readiness = refreshReadiness()
        when (VoiceStartupGate.evaluate(readiness.allReady, isLlmInitialized())) {
            VoiceStartupDecision.MISSING_ASSETS -> {
                _uiState.update {
                    it.copy(
                        isOpen = true,
                        phase = VoiceModePhase.MissingAssets,
                        readiness = readiness,
                        errorMessage = null
                    )
                }
                return
            }
            VoiceStartupDecision.WAIT_IDLE_FOR_LLM -> {
                // Keep hearing (Silero VAD + Whisper STT) and speaking (TinyVoca TTS) completely
                // idle until the selected LLM finishes initializing.
                _uiState.update {
                    it.copy(
                        isOpen = true,
                        phase = VoiceModePhase.Idle,
                        readiness = readiness,
                        micLevel = 0f,
                        activeSpeechChunk = "",
                        errorMessage = null
                    )
                }
                return
            }
            VoiceStartupDecision.START_PIPELINE -> {
                _uiState.update { it.copy(isOpen = true, readiness = readiness) }
                startIfReadyAfterPermissionOrDownload()
            }
        }
    }

    fun startIfReadyAfterPermissionOrDownload() {
        if (!sessionOpen.get()) return
        val readiness = refreshReadiness()
        when (VoiceStartupGate.evaluate(readiness.allReady, isLlmInitialized())) {
            VoiceStartupDecision.MISSING_ASSETS -> {
                _uiState.update { it.copy(phase = VoiceModePhase.MissingAssets, readiness = readiness) }
                return
            }
            VoiceStartupDecision.WAIT_IDLE_FOR_LLM -> {
                pauseVoiceEnginesUntilLlmReady()
                return
            }
            VoiceStartupDecision.START_PIPELINE -> {
                if (captureJob?.isActive == true) return
                startPipelineAsync()
            }
        }
    }

    /**
     * Synchronizes the hearing (Silero VAD + Whisper STT) and speaking (TinyVoca TTS) pipeline
     * with LLM initialization readiness so voice engines remain completely idle until the LLM
     * is initialized.
     */
    fun onLlmReadinessChanged(llmInitialized: Boolean) {
        if (!sessionOpen.get()) return
        if (llmInitialized && isLlmInitialized()) {
            val phase = _uiState.value.phase
            if (phase == VoiceModePhase.Idle || phase == VoiceModePhase.Error) {
                startIfReadyAfterPermissionOrDownload()
            }
        } else {
            pauseVoiceEnginesUntilLlmReady()
        }
    }

    private fun pauseVoiceEnginesUntilLlmReady() {
        if (!sessionOpen.get()) return
        val hasActiveOrAllocatedEngines = captureJob?.isActive == true ||
            turnJob?.isActive == true ||
            vadDetector != null ||
            whisperRecognizer != null ||
            audioRecord != null ||
            activeVoiceRequestId != null ||
            isLlmStreamingForVoice
        val hadActiveLlmTurn = activeVoiceRequestId != null || isLlmStreamingForVoice
        activeVoiceRequestId = null
        isLlmStreamingForVoice = false

        if (hasActiveOrAllocatedEngines) {
            val activeTurn = turnJob
            turnJob = null
            val activeCapture = captureJob
            captureJob = null
            val activeAudio = audioRecord
            val activeWhisper = whisperRecognizer

            activeWhisper?.cancelActive()
            activeTurn?.cancel()
            activeCapture?.cancel()
            speechQueue.reset()
            sentenceChunker.reset()
            synchronized(vadLock) {
                vadTurnState.reset()
            }

            if (hadActiveLlmTurn) {
                controllerScope.launch(sendDispatcher) {
                    abortActiveChatTurnQuietly()
                }
            }

            val prevCleanup = cleanupJob
            cleanupJob = cleanupScope.launch {
                joinQuietly(prevCleanup)
                stopRecorderQuietly(activeAudio)
                joinQuietly(activeTurn)
                joinQuietly(activeCapture)
                releaseCaptureResourcesLocked()
                stopTinyVocaQuietly()
            }
        } else {
            val prevCleanup = cleanupJob
            cleanupJob = cleanupScope.launch {
                joinQuietly(prevCleanup)
                stopTinyVocaQuietly()
            }
        }

        val currentState = _uiState.value
        if (currentState.phase != VoiceModePhase.MissingAssets && downloadJob?.isActive != true) {
            _uiState.update {
                it.copy(
                    isOpen = true,
                    phase = VoiceModePhase.Idle,
                    micLevel = 0f,
                    spokenDisplayText = "",
                    activeSentenceText = "",
                    activeWordRange = IntRange.EMPTY,
                    streamingAssistantText = "",
                    activeSpeechChunk = "",
                    errorMessage = null
                )
            }
        }
    }

    fun downloadMissingAssets() {
        if (downloadJob?.isActive == true) return
        val readiness = refreshReadiness()
        if (readiness.allReady) {
            startIfReadyAfterPermissionOrDownload()
            return
        }
        val tts = TinyVocaManager.getInstance(appContext)
        _uiState.update {
            it.copy(
                isDownloadingAssets = true,
                downloadLabel = "Preparing voice downloads…",
                downloadProgress = 0.01f,
                errorMessage = null
            )
        }
        downloadJob = controllerScope.launch {
            try {
                val sttSpec = VoiceSttModels.selectedSpec(appContext)
                val missingSpecs = buildList {
                    if (!readiness.hasSileroVad) add(VoiceModelCatalog.SILERO_VAD)
                    // Imported local models cannot be downloaded; they must be re-imported instead.
                    if (!readiness.hasWhisperStt && sttSpec.isRemote) add(sttSpec)
                    // A selected Piper read-aloud voice is downloaded here; TinyVoca is handled below.
                    TtsEngineSettings.selectedPiperSpec(appContext)?.let { piper ->
                        if (!readiness.hasTinyVoca && piper.isRemote && !VoiceModelCatalog.isInstalled(appContext, piper)) add(piper)
                    }
                }
                if (missingSpecs.isNotEmpty()) {
                    val collector = launch {
                        VoiceModelCatalog.downloadStatus.collect { status ->
                            if (status.isDownloading) {
                                _uiState.update {
                                    it.copy(
                                        isDownloadingAssets = true,
                                        downloadLabel = "Downloading ${status.currentModelName}…",
                                        downloadProgress = status.fraction.coerceIn(0.01f, 0.99f)
                                    )
                                }
                            }
                        }
                    }
                    try {
                        VoiceModelCatalog.downloadMissingAssets(
                            context = appContext,
                            specs = missingSpecs,
                            bearerToken = hfTokenProvider()
                        )
                    } finally {
                        collector.cancel()
                    }
                }

                if (!tts.isModelDownloaded.value && TtsEngineSettings.selectedPiperSpec(appContext) == null) {
                    _uiState.update {
                        it.copy(
                            isDownloadingAssets = true,
                            downloadLabel = "Downloading TinyVoca Neural TTS…",
                            downloadProgress = 0.01f
                        )
                    }
                    val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    tts.downloadTinyVoca(
                        onProgress = { p ->
                            _uiState.update {
                                it.copy(
                                    isDownloadingAssets = true,
                                    downloadLabel = "Downloading TinyVoca Neural TTS…",
                                    downloadProgress = p.coerceIn(0.01f, 0.99f)
                                )
                            }
                        },
                        onComplete = { deferred.complete(true) },
                        onError = { err -> deferred.completeExceptionally(IllegalStateException(err)) }
                    )
                    deferred.await()
                }

                _uiState.update {
                    it.copy(
                        isDownloadingAssets = false,
                        downloadLabel = "",
                        downloadProgress = 1f
                    )
                }
                val updated = refreshReadiness()
                if (updated.allReady && sessionOpen.get()) {
                    startIfReadyAfterPermissionOrDownload()
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        isDownloadingAssets = false,
                        downloadLabel = "",
                        errorMessage = t.message ?: "Voice asset download failed."
                    )
                }
            }
        }
    }

    fun toggleMute() {
        setMuted(!_uiState.value.isMuted)
    }

    fun setMuted(muted: Boolean) {
        if (muted) {
            // Reset VAD/pre-roll immediately so muting mid-utterance never leaves inSpeech stuck.
            synchronized(vadLock) {
                vadTurnState.reset()
            }
            val inSttOnly = activeVoiceRequestId == null &&
                !isLlmStreamingForVoice &&
                _uiState.value.phase == VoiceModePhase.Transcribing
            if (inSttOnly) {
                whisperRecognizer?.cancelActive()
                turnJob?.cancel()
                turnJob = null
            }
            mutedFlow.value = true
            _uiState.update { state ->
                state.copy(
                    isMuted = true,
                    micLevel = 0f,
                    phase = if (inSttOnly && state.phase == VoiceModePhase.Transcribing) {
                        VoiceModePhase.Listening
                    } else {
                        state.phase
                    }
                )
            }
            controllerScope.launch {
                stopRecordingIfActiveQuietly(audioRecord)
            }
        } else {
            synchronized(vadLock) {
                vadTurnState.reset()
            }
            _uiState.update { state ->
                state.copy(isMuted = false)
            }
            mutedFlow.value = false
        }
    }

    internal fun setSpeechDispatcherForTest(dispatcher: (suspend (QueuedVoiceSpeechItem) -> Unit)?) {
        speechDispatcherOverride = dispatcher
    }

    internal fun isCaptureLoopPausedForMute(): Boolean = _uiState.value.isMuted

    internal fun feedVadFrameForTest(frame: FloatArray, speechProbability: Float, assistantBusy: Boolean): List<VadTurnEvent> {
        if (_uiState.value.isMuted) return emptyList()
        return synchronized(vadLock) {
            vadTurnState.processFrame(frame, speechProbability, assistantBusy)
        }
    }

    internal fun processVadFrameAndDispatchForTest(frame: FloatArray, speechProbability: Float): List<VadTurnEvent> {
        if (_uiState.value.isMuted) return emptyList()
        val curPhase = _uiState.value.phase
        val assistantBusy = curPhase == VoiceModePhase.Thinking ||
            curPhase == VoiceModePhase.Speaking ||
            curPhase == VoiceModePhase.Transcribing
        val events = synchronized(vadLock) {
            vadTurnState.processFrame(frame, speechProbability, assistantBusy = assistantBusy)
        }
        handleVadEvents(events)
        return events
    }

    internal suspend fun submitCleanTranscriptForTurn(cleanTranscript: String): Boolean {
        val provisionalId = "voice_pending_${UUID.randomUUID()}"
        sentenceChunker.reset()
        speechQueue.reset()
        captionTracker.reset()
        internalRawAnswerBuffer = ""
        isLlmStreamingForVoice = true
        pendingDispatchProvisionalId = provisionalId
        activeVoiceRequestId = provisionalId
        _uiState.update {
            it.copy(
                phase = VoiceModePhase.Thinking,
                lastUserTranscript = cleanTranscript,
                spokenDisplayText = "",
                activeSentenceText = "",
                activeWordRange = IntRange.EMPTY,
                streamingAssistantText = "",
                activeSpeechChunk = "",
                turnCount = it.turnCount + 1
            )
        }

        val reqId = try {
            withContext(sendDispatcher) {
                sendTranscriptToChat(cleanTranscript)
            }
        } catch (t: Throwable) {
            pendingDispatchProvisionalId = null
            if (activeVoiceRequestId == provisionalId) {
                activeVoiceRequestId = null
            }
            isLlmStreamingForVoice = false
            throw t
        }
        pendingDispatchProvisionalId = null
        if (reqId.isNullOrBlank()) {
            if (activeVoiceRequestId == provisionalId) {
                activeVoiceRequestId = null
                isLlmStreamingForVoice = false
                _uiState.update {
                    it.copy(
                        phase = VoiceModePhase.Error,
                        errorMessage = "Could not start chat turn. Ensure a chat model is selected."
                    )
                }
            }
            return false
        }
        if (activeVoiceRequestId == provisionalId) {
            activeVoiceRequestId = reqId
        }
        return true
    }

    fun manualBargeInOrInterrupt() {
        val currentPhase = _uiState.value.phase
        if (currentPhase == VoiceModePhase.Transcribing || currentPhase == VoiceModePhase.Thinking || currentPhase == VoiceModePhase.Speaking) {
            triggerBargeIn()
        }
    }

    private fun startPipelineAsync() {
        val oldCapture = captureJob
        captureJob = controllerScope.launch {
            if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                _uiState.update {
                    it.copy(
                        isOpen = true,
                        phase = VoiceModePhase.Error,
                        errorMessage = "Microphone permission is required for Hands-Free Voice Mode."
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isOpen = true,
                    phase = VoiceModePhase.Initializing,
                    errorMessage = null,
                    micLevel = 0f
                )
            }

            var localVad: SileroVadDetector? = null
            var localWhisper: WhisperOnnxRecognizer? = null
            var localRecorder: AudioRecord? = null

            try {
                oldCapture?.cancelAndJoin()
                cleanupJob?.join()
                if (!isActive || !sessionOpen.get() || !isLlmInitialized()) {
                    if (sessionOpen.get() && !isLlmInitialized()) {
                        _uiState.update { it.copy(phase = VoiceModePhase.Idle, micLevel = 0f, errorMessage = null) }
                    }
                    return@launch
                }

                // Ensure TinyVoca is initialized when Voice Mode actively starts after LLM is ready.
                val tts = TinyVocaManager.getInstance(appContext)
                tts.ensureInitializedOnDemand()
                if (!isActive || !sessionOpen.get() || !isLlmInitialized()) {
                    if (sessionOpen.get() && !isLlmInitialized()) {
                        tts.stop()
                        _uiState.update { it.copy(phase = VoiceModePhase.Idle, micLevel = 0f, errorMessage = null) }
                    }
                    return@launch
                }

                localVad = SileroVadDetector(VoiceModelCatalog.sileroVadFile(appContext), appContext)
                if (!isActive || !sessionOpen.get() || !isLlmInitialized()) {
                    if (sessionOpen.get() && !isLlmInitialized()) {
                        _uiState.update { it.copy(phase = VoiceModePhase.Idle, micLevel = 0f, errorMessage = null) }
                    }
                    return@launch
                }

                val sttSpec = VoiceSttModels.selectedSpec(appContext)
                VoiceSttModels.preflightMemoryError(appContext, sttSpec)?.let { throw IllegalStateException(it) }
                localWhisper = WhisperOnnxRecognizer(
                    appContext,
                    VoiceModelCatalog.directory(appContext, sttSpec),
                    VoiceSttModels.forcedLanguageFor(appContext)
                )
                if (!isActive || !sessionOpen.get() || !isLlmInitialized()) {
                    if (sessionOpen.get() && !isLlmInitialized()) {
                        _uiState.update { it.copy(phase = VoiceModePhase.Idle, micLevel = 0f, errorMessage = null) }
                    }
                    return@launch
                }

                vadTurnState.reset()
                sentenceChunker.reset()

                val recorder = SileroVadDetector.createVoiceAudioRecord()
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    throw IllegalStateException("Microphone hardware failed to initialize (VOICE_COMMUNICATION).")
                }
                localRecorder = recorder

                resourceMutex.withLock {
                    if (!isActive || !sessionOpen.get() || !isLlmInitialized()) {
                        return@withLock
                    }
                    vadDetector = localVad
                    whisperRecognizer = localWhisper
                    audioRecord = localRecorder
                    localVad = null
                    localWhisper = null
                    localRecorder = null
                }

                if (!isLlmInitialized()) {
                    if (sessionOpen.get()) {
                        _uiState.update { it.copy(phase = VoiceModePhase.Idle, micLevel = 0f, errorMessage = null) }
                    }
                    return@launch
                }

                val activeRecorder = audioRecord ?: return@launch
                val activeVad = vadDetector ?: return@launch
                val pcmFloats = FloatArray(SileroVadDetector.FRAME_SAMPLES)
                var lastLevelEmitAt = 0L

                _uiState.update { cur ->
                    val keepBusyPhase = cur.phase == VoiceModePhase.Transcribing ||
                        cur.phase == VoiceModePhase.Thinking ||
                        cur.phase == VoiceModePhase.Speaking
                    cur.copy(
                        phase = if (keepBusyPhase) cur.phase else VoiceModePhase.Listening,
                        micLevel = 0f
                    )
                }

                while (isActive && sessionOpen.get() && isLlmInitialized()) {
                    if (_uiState.value.isMuted) {
                        stopRecordingIfActiveQuietly(activeRecorder)
                        synchronized(vadLock) {
                            vadTurnState.reset()
                        }
                        _uiState.update { it.copy(micLevel = 0f) }
                        mutedFlow.first { !it || !isActive || !sessionOpen.get() || !isLlmInitialized() }
                        continue
                    }

                    synchronized(vadLock) {
                        vadTurnState.reset()
                    }
                    activeRecorder.startRecording()

                    pumpPcmFrames(
                        frameSamples = SileroVadDetector.FRAME_SAMPLES,
                        source = PcmReadSource { dst, offsetInShorts, sizeInShorts ->
                            activeRecorder.read(dst, offsetInShorts, sizeInShorts)
                        },
                        shouldContinue = {
                            isActive && sessionOpen.get() && isLlmInitialized() && !_uiState.value.isMuted
                        }
                    ) { pcmShorts ->
                        if (_uiState.value.isMuted) return@pumpPcmFrames

                        var sumSq = 0.0
                        for (i in 0 until pcmShorts.size) {
                            val s = (pcmShorts[i] / 32768.0f).coerceIn(-1f, 1f)
                            pcmFloats[i] = s
                            sumSq += (s * s).toDouble()
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastLevelEmitAt >= 48L) {
                            lastLevelEmitAt = now
                            val rawRms = if (pcmShorts.isEmpty()) 0.0 else sqrt(sumSq / pcmShorts.size)
                            val visualLevel = if (rawRms < 0.004) {
                                0f
                            } else {
                                (rawRms.pow(0.68) * 3.8).toFloat().coerceIn(0f, 1f)
                            }
                            _uiState.update { it.copy(micLevel = visualLevel) }
                        }

                        val speechProb = activeVad.predictProbability(pcmFloats)
                        if (_uiState.value.isMuted) return@pumpPcmFrames

                        val curPhase = _uiState.value.phase
                        val assistantBusy = curPhase == VoiceModePhase.Thinking ||
                            curPhase == VoiceModePhase.Speaking ||
                            curPhase == VoiceModePhase.Transcribing

                        val events = synchronized(vadLock) {
                            vadTurnState.processFrame(pcmFloats, speechProb, assistantBusy = assistantBusy)
                        }
                        handleVadEvents(events)
                    }

                    if (_uiState.value.isMuted) {
                        continue
                    }
                    if (isActive && sessionOpen.get() && isLlmInitialized() && !_uiState.value.isMuted) {
                        _uiState.update {
                            it.copy(
                                phase = VoiceModePhase.Error,
                                micLevel = 0f,
                                errorMessage = "Microphone stream stopped unexpectedly."
                            )
                        }
                    }
                    break
                }
                if (sessionOpen.get() && !isLlmInitialized() && _uiState.value.phase != VoiceModePhase.MissingAssets) {
                    stopTinyVocaQuietly()
                    _uiState.update { it.copy(phase = VoiceModePhase.Idle, micLevel = 0f, errorMessage = null) }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.e(TAG, "Voice capture pipeline error: ${t.message}", t)
                if (sessionOpen.get()) {
                    _uiState.update {
                        it.copy(
                            phase = VoiceModePhase.Error,
                            errorMessage = t.message ?: "Voice mode encountered an audio pipeline error."
                        )
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    stopRecorderQuietly(localRecorder)
                    releaseRecorderQuietly(localRecorder)
                    closeQuietly(localVad)
                    closeWhisperQuietly(localWhisper)

                    val pendingTurn = turnJob
                    pendingTurn?.cancel()
                    try { whisperRecognizer?.cancelActive() } catch (_: Throwable) {}
                    joinQuietly(pendingTurn)
                    releaseCaptureResourcesLocked()
                }
            }
        }
    }

    private fun handleVadEvents(events: List<VadTurnEvent>) {
        for (ev in events) {
            when (ev) {
                VadTurnEvent.BargeInDetected -> triggerBargeIn()
                VadTurnEvent.SpeechStarted -> {
                    if (_uiState.value.phase != VoiceModePhase.Listening) {
                        _uiState.update { it.copy(phase = VoiceModePhase.Listening) }
                    }
                }
                is VadTurnEvent.SpeechCommitted -> handleCommittedSpeech(ev.samples)
            }
        }
    }

    private fun triggerBargeIn() {
        Log.i(TAG, "Voice barge-in triggered by user speech")
        val hadMorePendingOrStreaming = isLlmStreamingForVoice || captionTracker.hasUncompletedUtterances()
        activeVoiceRequestId = null
        pendingDispatchProvisionalId = null
        isLlmStreamingForVoice = false
        internalRawAnswerBuffer = ""
        turnJob?.cancel()
        turnJob = null
        whisperRecognizer?.cancelActive()
        speechQueue.reset()
        sentenceChunker.reset()
        TinyVocaManager.getInstance(appContext).flushSpeech()
        val frozen = captionTracker.interruptAndFreeze(hasMorePendingOrStreaming = hadMorePendingOrStreaming)
        controllerScope.launch(sendDispatcher) {
            abortActiveChatTurnQuietly()
        }
        _uiState.update {
            it.copy(
                phase = VoiceModePhase.Listening,
                spokenDisplayText = frozen.spokenDisplayText,
                activeSentenceText = "",
                activeWordRange = IntRange.EMPTY,
                activeSpeechChunk = "",
                streamingAssistantText = frozen.spokenDisplayText
            )
        }
    }

    internal fun setSessionOpenForTest(open: Boolean) {
        sessionOpen.set(open)
        _uiState.update { it.copy(isOpen = open) }
    }

    private fun handleCommittedSpeech(samples: FloatArray) {
        if (!sessionOpen.get()) return
        val recognizer = whisperRecognizer ?: return
        turnJob?.cancel()
        turnJob = controllerScope.launch {
            captionTracker.reset()
            internalRawAnswerBuffer = ""
            _uiState.update {
                it.copy(
                    phase = VoiceModePhase.Transcribing,
                    spokenDisplayText = "",
                    activeSentenceText = "",
                    activeWordRange = IntRange.EMPTY,
                    streamingAssistantText = "",
                    activeSpeechChunk = ""
                )
            }
            try {
                val rawTranscript = recognizer.transcribe(samples)
                val cleanTranscript = rawTranscript
                    .replace(Regex("""\[[^\]]*]"""), "")
                    .trim()
                if (cleanTranscript.isBlank()) {
                    if (sessionOpen.get() && _uiState.value.phase == VoiceModePhase.Transcribing) {
                        _uiState.update { it.copy(phase = VoiceModePhase.Listening) }
                    }
                    return@launch
                }

                submitCleanTranscriptForTurn(cleanTranscript)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                isLlmStreamingForVoice = false
                Log.e(TAG, "Voice turn STT/dispatch error: ${t.message}", t)
                if (sessionOpen.get()) {
                    _uiState.update {
                        it.copy(
                            phase = VoiceModePhase.Listening,
                            errorMessage = t.message
                        )
                    }
                }
            }
        }
    }

    private fun isMatchingOrAdoptingRequest(requestId: String): Boolean {
        val current = activeVoiceRequestId ?: return false
        if (current == requestId) return true
        val provisional = pendingDispatchProvisionalId
        if (provisional != null && current == provisional && requestId.isNotBlank()) {
            activeVoiceRequestId = requestId
            return true
        }
        return false
    }

    override fun onStreamingAnswerSnapshot(requestId: String, fullAnswerText: String) {
        if (!sessionOpen.get() || !isMatchingOrAdoptingRequest(requestId)) return
        // Keep the full raw LLM stream internal so unspoken future tokens never flash in the Voice overlay.
        internalRawAnswerBuffer = fullAnswerText
        val completedChunks = synchronized(sentenceChunker) {
            sentenceChunker.updateSnapshotChunks(fullAnswerText)
        }
        if (completedChunks.isNotEmpty()) {
            queueChunksForSpeech(completedChunks, requestId)
        }
    }

    override fun onLlmTurnFinished(
        requestId: String,
        status: RequestTerminalStatus?,
        finalAnswerText: String,
        errorMessage: String?
    ) {
        if (!sessionOpen.get() || !isMatchingOrAdoptingRequest(requestId)) return
        isLlmStreamingForVoice = false
        internalRawAnswerBuffer = finalAnswerText

        if (status == RequestTerminalStatus.Failed && finalAnswerText.isBlank()) {
            activeVoiceRequestId = null
            captionTracker.reset()
            _uiState.update {
                it.copy(
                    phase = VoiceModePhase.Listening,
                    activeSentenceText = "",
                    activeWordRange = IntRange.EMPTY,
                    activeSpeechChunk = "",
                    errorMessage = errorMessage ?: "Assistant reply failed."
                )
            }
            return
        }

        if (status == RequestTerminalStatus.Stopped) {
            activeVoiceRequestId = null
            return
        }

        val tailChunks = synchronized(sentenceChunker) {
            val extra = sentenceChunker.updateSnapshotChunks(finalAnswerText)
            val tail = sentenceChunker.flushRemainderChunk()
            if (tail != null) extra + tail else extra
        }

        if (tailChunks.isNotEmpty()) {
            queueChunksForSpeech(tailChunks, requestId)
        } else if (speechDispatcherOverride == null) {
            controllerScope.launch {
                delay(120L)
                val tts = TinyVocaManager.getInstance(appContext)
                if (sessionOpen.get() && !isLlmStreamingForVoice && !tts.hasPendingQueuedAudio()) {
                    activeVoiceRequestId = null
                    _uiState.update {
                        it.copy(
                            phase = VoiceModePhase.Listening,
                            activeSentenceText = "",
                            activeWordRange = IntRange.EMPTY,
                            activeSpeechChunk = ""
                        )
                    }
                }
            }
        }
    }

    internal fun onTtsWordHighlightForSync(highlight: SpeechHighlightState) {
        if (!sessionOpen.get()) return
        val snapshot = captionTracker.onWordHighlight(highlight) ?: return
        _uiState.update {
            if (!sessionOpen.get()) return@update it
            val nextPhase = if (it.phase == VoiceModePhase.Thinking || it.phase == VoiceModePhase.Listening) {
                VoiceModePhase.Speaking
            } else {
                it.phase
            }
            it.copy(
                phase = nextPhase,
                spokenDisplayText = snapshot.spokenDisplayText,
                activeSentenceText = snapshot.activeSentenceText,
                activeWordRange = snapshot.activeWordRange,
                activeSpeechChunk = snapshot.activeSpeechChunk,
                streamingAssistantText = snapshot.spokenDisplayText
            )
        }
    }

    internal fun onTtsUtteranceCompletedForSync(utteranceId: String) {
        if (!sessionOpen.get()) return
        val snapshot = captionTracker.onUtteranceCompleted(utteranceId) ?: return
        val finishedTurnInOverrideMode = speechDispatcherOverride != null &&
            !isLlmStreamingForVoice &&
            !captionTracker.hasUncompletedUtterances()
        if (finishedTurnInOverrideMode) {
            activeVoiceRequestId = null
        }
        _uiState.update {
            if (!sessionOpen.get()) return@update it
            it.copy(
                phase = if (finishedTurnInOverrideMode) VoiceModePhase.Listening else it.phase,
                spokenDisplayText = snapshot.spokenDisplayText,
                activeSentenceText = snapshot.activeSentenceText,
                activeWordRange = snapshot.activeWordRange,
                activeSpeechChunk = snapshot.activeSpeechChunk,
                streamingAssistantText = snapshot.spokenDisplayText
            )
        }
    }

    private fun queueChunksForSpeech(chunks: List<EmittedSpeechChunk>, requestId: String) {
        if (!sessionOpen.get() || chunks.isEmpty()) return
        for (chunk in chunks) {
            if (activeVoiceRequestId != requestId) break
            val utteranceId = "voice_${UUID.randomUUID()}"
            captionTracker.enqueueUtterance(utteranceId, chunk.displayText)
            speechQueue.enqueue(
                QueuedVoiceSpeechItem(
                    sentence = chunk.ttsText,
                    utteranceId = utteranceId,
                    requestId = requestId,
                    displayText = chunk.displayText
                )
            )
        }
    }

    private suspend fun dispatchQueuedSpeechItem(item: QueuedVoiceSpeechItem) {
        if (!sessionOpen.get() || activeVoiceRequestId != item.requestId) return
        val override = speechDispatcherOverride
        if (override != null) {
            override.invoke(item)
            return
        }
        val tts = TinyVocaManager.getInstance(appContext)
        val accepted = tts.enqueueSentence(
            sentence = item.sentence,
            utteranceId = item.utteranceId,
            voice = ttsVoiceProvider(),
            speed = ttsSpeedProvider(),
            onQueueEmpty = {
                onTtsUtteranceCompletedForSync(item.utteranceId)
                if (sessionOpen.get() && !isLlmStreamingForVoice) {
                    activeVoiceRequestId = null
                    _uiState.update {
                        it.copy(
                            phase = VoiceModePhase.Listening,
                            activeSentenceText = "",
                            activeWordRange = IntRange.EMPTY,
                            activeSpeechChunk = ""
                        )
                    }
                }
            }
        )
        if (!accepted) {
            onTtsUtteranceCompletedForSync(item.utteranceId)
            if (sessionOpen.get() && !isLlmStreamingForVoice && !tts.hasPendingQueuedAudio()) {
                activeVoiceRequestId = null
                _uiState.update {
                    it.copy(
                        phase = VoiceModePhase.Listening,
                        activeSentenceText = "",
                        activeWordRange = IntRange.EMPTY,
                        activeSpeechChunk = ""
                    )
                }
            }
        }
    }

    private suspend fun releaseCaptureResourcesLocked() {
        resourceMutex.withLock {
            val rec = audioRecord
            audioRecord = null
            val vad = vadDetector
            vadDetector = null
            val whisp = whisperRecognizer
            whisperRecognizer = null

            stopRecorderQuietly(rec)
            releaseRecorderQuietly(rec)
            closeQuietly(vad)
            closeWhisperQuietly(whisp)
        }
    }

    override fun close() {
        val wasOpen = sessionOpen.getAndSet(false)
        val hadActiveLlmTurn = activeVoiceRequestId != null || isLlmStreamingForVoice
        activeVoiceRequestId = null
        pendingDispatchProvisionalId = null
        isLlmStreamingForVoice = false
        internalRawAnswerBuffer = ""
        captionTracker.reset()

        val dlJob = downloadJob
        downloadJob = null
        val activeTurn = turnJob
        turnJob = null
        val activeCapture = captureJob
        captureJob = null
        val activeAudio = audioRecord
        val activeWhisper = whisperRecognizer

        mutedFlow.value = false
        _uiState.value = VoiceModeUiState(isOpen = false, phase = VoiceModePhase.Idle)

        dlJob?.cancel()
        activeWhisper?.cancelActive()
        activeTurn?.cancel()
        activeCapture?.cancel()
        speechQueue.reset()
        sentenceChunker.reset()
        synchronized(vadLock) {
            vadTurnState.reset()
        }

        if (wasOpen && hadActiveLlmTurn) {
            controllerScope.launch(sendDispatcher) {
                abortActiveChatTurnQuietly()
            }
        }

        val prevCleanup = cleanupJob
        cleanupJob = cleanupScope.launch {
            if (wasOpen) {
                stopTinyVocaQuietly()
            }
            joinQuietly(prevCleanup)
            stopRecorderQuietly(activeAudio)
            joinQuietly(activeTurn)
            joinQuietly(activeCapture)
            releaseCaptureResourcesLocked()
        }
    }

    fun destroy() {
        close()
        val pendingCleanup = cleanupJob
        cleanupScope.launch {
            joinQuietly(pendingCleanup)
            controllerScope.cancel()
        }
    }

    private suspend fun joinQuietly(job: Job?) {
        if (job == null) return
        try {
            job.join()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {}
    }

    private fun stopRecorderQuietly(recorder: AudioRecord?) {
        if (recorder == null) return
        try {
            recorder.stop()
        } catch (_: Throwable) {}
    }

    private fun stopRecordingIfActiveQuietly(recorder: AudioRecord?) {
        if (recorder == null) return
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Throwable) {}
    }

    private fun releaseRecorderQuietly(recorder: AudioRecord?) {
        if (recorder == null) return
        try {
            recorder.release()
        } catch (_: Throwable) {}
    }

    private fun closeQuietly(resource: AutoCloseable?) {
        if (resource == null) return
        try {
            resource.close()
        } catch (_: Throwable) {}
    }

    private suspend fun closeWhisperQuietly(recognizer: WhisperOnnxRecognizer?) {
        if (recognizer == null) return
        try {
            recognizer.closeSafely()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {}
    }

    private fun stopTinyVocaQuietly() {
        try {
            TinyVocaManager.getInstance(appContext).stop()
        } catch (_: Throwable) {}
    }

    private fun abortActiveChatTurnQuietly() {
        try {
            abortActiveChatTurn()
        } catch (_: Throwable) {}
    }

    companion object {
        private const val TAG = "VoiceConversationCtrl"
    }
}
