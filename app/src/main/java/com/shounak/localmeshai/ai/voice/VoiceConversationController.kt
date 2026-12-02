package com.shounak.localmeshai.ai.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioRecord
import android.util.Log
import com.shounak.localmeshai.ai.RequestTerminalStatus
import com.shounak.localmeshai.ai.tts.TinyVocaManager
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
    val requestId: String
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
 * Whisper Tiny EN INT8 STT -> ChatViewModel / VisionViewModel streaming LLM ->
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

    private val vadTurnState = VadTurnStateMachine()
    private val vadLock = Any()
    private val sentenceChunker = SentenceSpeechChunker()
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
    }

    fun refreshReadiness(): VoiceAssetReadiness {
        val tts = TinyVocaManager.getInstance(appContext).also { it.checkModelStatus() }
        val readiness = VoiceAssetReadiness(
            hasSileroVad = VoiceModelCatalog.isInstalled(appContext, VoiceModelCatalog.SILERO_VAD),
            hasWhisperStt = VoiceModelCatalog.isInstalled(appContext, VoiceModelCatalog.WHISPER_TINY_EN),
            hasTinyVoca = tts.isModelDownloaded.value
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
                    runCatching { abortActiveChatTurn() }
                }
            }

            val prevCleanup = cleanupJob
            cleanupJob = cleanupScope.launch {
                runCatching { prevCleanup?.join() }
                runCatching { activeAudio?.stop() }
                runCatching { activeTurn?.join() }
                runCatching { activeCapture?.join() }
                releaseCaptureResourcesLocked()
                runCatching { TinyVocaManager.releaseIfInitializedSafely("voice_waiting_for_llm") }
            }
        } else {
            val prevCleanup = cleanupJob
            cleanupJob = cleanupScope.launch {
                runCatching { prevCleanup?.join() }
                runCatching { TinyVocaManager.releaseIfInitializedSafely("voice_waiting_for_llm") }
            }
        }

        val currentState = _uiState.value
        if (currentState.phase != VoiceModePhase.MissingAssets && downloadJob?.isActive != true) {
            _uiState.update {
                it.copy(
                    isOpen = true,
                    phase = VoiceModePhase.Idle,
                    micLevel = 0f,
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
                val missingSpecs = buildList {
                    if (!readiness.hasSileroVad) add(VoiceModelCatalog.SILERO_VAD)
                    if (!readiness.hasWhisperStt) add(VoiceModelCatalog.WHISPER_TINY_EN)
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

                if (!tts.isModelDownloaded.value) {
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
        }
        _uiState.update { state ->
            state.copy(isMuted = muted, micLevel = if (muted) 0f else state.micLevel)
        }
    }

    internal fun setSpeechDispatcherForTest(dispatcher: (suspend (QueuedVoiceSpeechItem) -> Unit)?) {
        speechDispatcherOverride = dispatcher
    }

    internal fun feedVadFrameForTest(frame: FloatArray, speechProbability: Float, assistantBusy: Boolean): List<VadTurnEvent> {
        return synchronized(vadLock) {
            vadTurnState.processFrame(frame, speechProbability, assistantBusy)
        }
    }

    internal suspend fun submitCleanTranscriptForTurn(cleanTranscript: String): Boolean {
        val provisionalId = "voice_pending_${UUID.randomUUID()}"
        sentenceChunker.reset()
        speechQueue.reset()
        isLlmStreamingForVoice = true
        pendingDispatchProvisionalId = provisionalId
        activeVoiceRequestId = provisionalId
        _uiState.update {
            it.copy(
                phase = VoiceModePhase.Thinking,
                lastUserTranscript = cleanTranscript,
                streamingAssistantText = "",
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

                // Lazily initialize TinyVoca ONLY when Voice Mode actively starts after LLM is ready.
                val tts = TinyVocaManager.getInstance(appContext)
                tts.ensureInitializedOnDemand()
                if (!isActive || !sessionOpen.get() || !isLlmInitialized()) {
                    if (sessionOpen.get() && !isLlmInitialized()) {
                        TinyVocaManager.releaseIfInitializedSafely("voice_waiting_for_llm")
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

                localWhisper = WhisperOnnxRecognizer(appContext, VoiceModelCatalog.whisperDirectory(appContext))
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
                activeRecorder.startRecording()

                _uiState.update {
                    it.copy(
                        phase = VoiceModePhase.Listening,
                        micLevel = 0f
                    )
                }

                val pcmFloats = FloatArray(SileroVadDetector.FRAME_SAMPLES)
                var lastLevelEmitAt = 0L
                var wasMuted = _uiState.value.isMuted

                pumpPcmFrames(
                    frameSamples = SileroVadDetector.FRAME_SAMPLES,
                    source = PcmReadSource { dst, offsetInShorts, sizeInShorts ->
                        activeRecorder.read(dst, offsetInShorts, sizeInShorts)
                    },
                    shouldContinue = { isActive && sessionOpen.get() && isLlmInitialized() }
                ) { pcmShorts ->
                    val muted = _uiState.value.isMuted
                    if (muted && !wasMuted) {
                        synchronized(vadLock) {
                            vadTurnState.reset()
                        }
                    }
                    wasMuted = muted

                    var sumSq = 0.0
                    for (i in 0 until pcmShorts.size) {
                        val s = if (muted) 0f else (pcmShorts[i] / 32768.0f).coerceIn(-1f, 1f)
                        pcmFloats[i] = s
                        sumSq += (s * s).toDouble()
                    }

                    val now = System.currentTimeMillis()
                    if (now - lastLevelEmitAt >= 48L) {
                        lastLevelEmitAt = now
                        val rawRms = if (muted || pcmShorts.isEmpty()) 0.0 else sqrt(sumSq / pcmShorts.size)
                        val visualLevel = if (muted || rawRms < 0.004) {
                            0f
                        } else {
                            (rawRms.pow(0.68) * 3.8).toFloat().coerceIn(0f, 1f)
                        }
                        _uiState.update { it.copy(micLevel = visualLevel) }
                    }

                    if (muted) return@pumpPcmFrames

                    val speechProb = activeVad.predictProbability(pcmFloats)
                    val curPhase = _uiState.value.phase
                    val assistantBusy = curPhase == VoiceModePhase.Thinking ||
                        curPhase == VoiceModePhase.Speaking ||
                        curPhase == VoiceModePhase.Transcribing

                    val events = synchronized(vadLock) {
                        vadTurnState.processFrame(pcmFloats, speechProb, assistantBusy = assistantBusy)
                    }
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
                if (sessionOpen.get() && !isLlmInitialized() && _uiState.value.phase != VoiceModePhase.MissingAssets) {
                    runCatching { TinyVocaManager.releaseIfInitializedSafely("voice_waiting_for_llm") }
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
                    runCatching { localRecorder?.stop() }
                    runCatching { localRecorder?.release() }
                    runCatching { localVad?.close() }
                    runCatching { localWhisper?.closeSafely() }

                    val pendingTurn = turnJob
                    pendingTurn?.cancel()
                    runCatching { whisperRecognizer?.cancelActive() }
                    runCatching { pendingTurn?.join() }
                    releaseCaptureResourcesLocked()
                }
            }
        }
    }

    private fun triggerBargeIn() {
        Log.i(TAG, "Voice barge-in triggered by user speech")
        activeVoiceRequestId = null
        pendingDispatchProvisionalId = null
        isLlmStreamingForVoice = false
        turnJob?.cancel()
        turnJob = null
        whisperRecognizer?.cancelActive()
        speechQueue.reset()
        sentenceChunker.reset()
        TinyVocaManager.getInstance(appContext).flushSpeech()
        controllerScope.launch(sendDispatcher) {
            runCatching { abortActiveChatTurn() }
        }
        _uiState.update {
            it.copy(
                phase = VoiceModePhase.Listening,
                activeSpeechChunk = "",
                streamingAssistantText = ""
            )
        }
    }

    internal fun setSessionOpenForTest(open: Boolean) {
        sessionOpen.set(open)
    }

    private fun handleCommittedSpeech(samples: FloatArray) {
        if (!sessionOpen.get()) return
        val recognizer = whisperRecognizer ?: return
        turnJob?.cancel()
        turnJob = controllerScope.launch {
            _uiState.update {
                it.copy(
                    phase = VoiceModePhase.Transcribing,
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
        _uiState.update { it.copy(streamingAssistantText = fullAnswerText) }
        val completedSentences = synchronized(sentenceChunker) {
            sentenceChunker.updateSnapshot(fullAnswerText)
        }
        if (completedSentences.isNotEmpty()) {
            queueSentencesForSpeech(completedSentences, requestId)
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

        if (status == RequestTerminalStatus.Failed && finalAnswerText.isBlank()) {
            activeVoiceRequestId = null
            _uiState.update {
                it.copy(
                    phase = VoiceModePhase.Listening,
                    errorMessage = errorMessage ?: "Assistant reply failed."
                )
            }
            return
        }

        if (status == RequestTerminalStatus.Stopped) {
            activeVoiceRequestId = null
            return
        }

        val tailSentences = synchronized(sentenceChunker) {
            val extra = sentenceChunker.updateSnapshot(finalAnswerText)
            val tail = sentenceChunker.flushRemainder()
            if (tail != null) extra + tail else extra
        }
        if (finalAnswerText.isNotBlank()) {
            _uiState.update { it.copy(streamingAssistantText = finalAnswerText) }
        }

        if (tailSentences.isNotEmpty()) {
            queueSentencesForSpeech(tailSentences, requestId)
        } else if (speechDispatcherOverride == null) {
            controllerScope.launch {
                delay(120L)
                val tts = TinyVocaManager.getInstance(appContext)
                if (sessionOpen.get() && !isLlmStreamingForVoice && !tts.hasPendingQueuedAudio()) {
                    activeVoiceRequestId = null
                    _uiState.update { it.copy(phase = VoiceModePhase.Listening, activeSpeechChunk = "") }
                }
            }
        }
    }

    private fun queueSentencesForSpeech(sentences: List<String>, requestId: String) {
        if (!sessionOpen.get() || sentences.isEmpty()) return
        for (sentence in sentences) {
            if (activeVoiceRequestId != requestId) break
            speechQueue.enqueue(
                QueuedVoiceSpeechItem(
                    sentence = sentence,
                    utteranceId = "voice_${UUID.randomUUID()}",
                    requestId = requestId
                )
            )
        }
    }

    private suspend fun dispatchQueuedSpeechItem(item: QueuedVoiceSpeechItem) {
        if (!sessionOpen.get() || activeVoiceRequestId != item.requestId) return
        _uiState.update {
            it.copy(
                phase = VoiceModePhase.Speaking,
                activeSpeechChunk = item.sentence
            )
        }
        val override = speechDispatcherOverride
        if (override != null) {
            override.invoke(item)
            return
        }
        val tts = TinyVocaManager.getInstance(appContext)
        tts.enqueueSentence(
            sentence = item.sentence,
            utteranceId = item.utteranceId,
            voice = ttsVoiceProvider(),
            speed = ttsSpeedProvider(),
            onQueueEmpty = {
                if (sessionOpen.get() && !isLlmStreamingForVoice) {
                    activeVoiceRequestId = null
                    _uiState.update {
                        it.copy(
                            phase = VoiceModePhase.Listening,
                            activeSpeechChunk = ""
                        )
                    }
                }
            }
        )
    }

    private suspend fun releaseCaptureResourcesLocked() {
        resourceMutex.withLock {
            val rec = audioRecord
            audioRecord = null
            val vad = vadDetector
            vadDetector = null
            val whisp = whisperRecognizer
            whisperRecognizer = null

            runCatching { rec?.stop() }
            runCatching { rec?.release() }
            runCatching { vad?.close() }
            runCatching { whisp?.closeSafely() }
        }
    }

    override fun close() {
        val wasOpen = sessionOpen.getAndSet(false)
        val hadActiveLlmTurn = activeVoiceRequestId != null || isLlmStreamingForVoice
        activeVoiceRequestId = null
        pendingDispatchProvisionalId = null
        isLlmStreamingForVoice = false

        val dlJob = downloadJob
        downloadJob = null
        val activeTurn = turnJob
        turnJob = null
        val activeCapture = captureJob
        captureJob = null
        val activeAudio = audioRecord
        val activeWhisper = whisperRecognizer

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
                runCatching { abortActiveChatTurn() }
            }
        }

        val prevCleanup = cleanupJob
        cleanupJob = cleanupScope.launch {
            if (wasOpen) {
                runCatching { TinyVocaManager.getInstance(appContext).stop() }
            }
            runCatching { prevCleanup?.join() }
            runCatching { activeAudio?.stop() }
            runCatching { activeTurn?.join() }
            runCatching { activeCapture?.join() }
            releaseCaptureResourcesLocked()
        }
    }

    fun destroy() {
        close()
        val pendingCleanup = cleanupJob
        cleanupScope.launch {
            runCatching { pendingCleanup?.join() }
            controllerScope.cancel()
        }
    }

    companion object {
        private const val TAG = "VoiceConversationCtrl"
    }
}
