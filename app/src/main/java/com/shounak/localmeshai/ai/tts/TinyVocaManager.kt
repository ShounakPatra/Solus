package com.shounak.localmeshai.ai.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.shounak.localmeshai.utils.abortTransportOnCancellation
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class SpokenWordToken(
    val index: Int,
    val word: String,
    val charStart: Int,
    val charEnd: Int,
    val hasSentenceEnd: Boolean = false,
    val hasClauseEnd: Boolean = false,
    val hasLineBreak: Boolean = false
)

private data class QueuedSentenceRequest(
    val text: String,
    val utteranceId: String,
    val voice: String,
    val speed: Float
)

/** One read-aloud request for the Piper engine (used instead of TinyVoca when a Piper voice is selected). */
private class PiperSpeakRequest(
    val text: String,
    val utteranceId: String,
    val voiceDir: File,
    val speed: Float,
    val queued: Boolean
)

internal data class SynthesizedUtteranceResult(
    val pcm16: ShortArray,
    val sampleCount: Long,
    val durations: DoubleArray?
)

data class LexiconDiagnostics(
    val lexiconLoaded: Boolean = false,
    val lexiconEntries: Int = 0,
    val homographsLoaded: Boolean = false,
    val overrideEntries: Int = 0,
    val errorMessage: String? = null
)

/**
 * Lazy on-device TinyVoca neural TTS engine manager.
 *
 * Runs `n4ze3m/tiny-voca` (`onnx/model.onnx`, 24 kHz mono, 256-sample hop) directly via ONNX
 * Runtime + `AudioTrack` and drives word highlighting exclusively from the model's `durations`
 * output tensor locked to hardware `AudioTrack.getPlaybackHeadPosition()`. Zero wall-clock guessing.
 */
class TinyVocaManager internal constructor(
    private val appContext: Context,
    private val modelFileOverride: File? = null,
    private val idleTimeoutMs: Long = IDLE_UNLOAD_DELAY_MS,
    private val customInitializer: (suspend () -> Boolean)? = null,
    private val customUnloader: (() -> Unit)? = null,
    private val customSpeaker: ((text: String, utteranceId: String, voice: String, speed: Float) -> Boolean)? = null
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private val initMutex = Mutex()
    private val inferenceMutex = Mutex()

    @Volatile private var ortSession: OrtSession? = null
    @Volatile private var phonemizer: TinyVocaPhonemizer? = null
    @Volatile private var loggedModelOutputs = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _currentSpeakingId = MutableStateFlow<String?>(null)
    val currentSpeakingId: StateFlow<String?> = _currentSpeakingId.asStateFlow()

    private val _speechHighlightState = MutableStateFlow<SpeechHighlightState?>(null)
    val speechHighlightState: StateFlow<SpeechHighlightState?> = _speechHighlightState.asStateFlow()

    private val _completedUtteranceIds = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val completedUtteranceIds: SharedFlow<String> = _completedUtteranceIds.asSharedFlow()

    private val _isInitializing = MutableStateFlow(false)
    val isInitializing: StateFlow<Boolean> = _isInitializing.asStateFlow()

    private val _initializingTargetId = MutableStateFlow<String?>(null)
    val initializingTargetId: StateFlow<String?> = _initializingTargetId.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Float?>(null)
    val downloadProgress: StateFlow<Float?> = _downloadProgress.asStateFlow()

    private val _isModelDownloaded = MutableStateFlow(false)
    val isModelDownloaded: StateFlow<Boolean> = _isModelDownloaded.asStateFlow()

    private val _isModelResidentInRam = MutableStateFlow(false)
    val isModelResidentInRam: StateFlow<Boolean> = _isModelResidentInRam.asStateFlow()

    private val _lexiconDiagnostics = MutableStateFlow(LexiconDiagnostics())
    val lexiconDiagnostics: StateFlow<LexiconDiagnostics> = _lexiconDiagnostics.asStateFlow()

    private var piperChannel: Channel<PiperSpeakRequest>? = null
    private var piperWorkerJob: Job? = null
    @Volatile private var piperEngine: OfflineVoiceEngine? = null

    private val pendingQueuedUtterances = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    @Volatile private var queuedQueueEmptyCallback: (() -> Unit)? = null
    private var sentenceQueueChannel: Channel<QueuedSentenceRequest>? = null
    private var queuePlaybackJob: Job? = null
    private var speakRequestJob: Job? = null
    private var playbackJob: Job? = null
    private var idleUnloadJob: Job? = null
    private var startupWarmupJob: Job? = null
    private val startupWarmupScheduled = AtomicBoolean(false)
    @Volatile private var activeAudioTrack: AudioTrack? = null

    val modelFile: File
        get() = modelFileOverride ?: File(appContext.filesDir, "models/tiny_voca.onnx")

    val lexiconFile: File
        get() = File(modelFile.parentFile ?: File(appContext.filesDir, "models"), "tiny_voca_lexicon.tsv")

    val homographsFile: File
        get() = File(modelFile.parentFile ?: File(appContext.filesDir, "models"), "tiny_voca_homographs.json")

    val overridesFile: File
        get() = File(modelFile.parentFile ?: File(appContext.filesDir, "models"), "tiny_voca_overrides.txt")

    val hasBundledAsset: Boolean
        get() = false

    init {
        checkModelStatus()
    }

    fun checkModelStatus() {
        val exists = modelFile.exists() && modelFile.length() > 1_000_000L
        _isModelDownloaded.value = exists
    }

    /** True when read-aloud can run: the selected Piper voice is installed, or TinyVoca is downloaded. */
    fun isSpeechAvailableNow(): Boolean =
        _isModelDownloaded.value || TtsEngineSettings.activePiperDirectory(appContext) != null

    /**
     * Initializes the TinyVoca ONNX session and phonemizer strictly on demand.
     */
    suspend fun ensureInitializedOnDemand(): Boolean = initMutex.withLock {
        cancelIdleUnload()
        checkModelStatus()
        if (!_isModelDownloaded.value) {
            return@withLock false
        }
        val alreadyReady = if (customInitializer != null) {
            _isModelResidentInRam.value
        } else {
            ortSession != null && phonemizer != null
        }
        if (alreadyReady) {
            return@withLock true
        }

        _isInitializing.value = true
        try {
            if (customInitializer != null) {
                val ok = customInitializer.invoke()
                _isModelResidentInRam.value = ok
                return@withLock ok
            }

            withContext(Dispatchers.IO) {
                if (ortSession == null && modelFile.exists()) {
                    val env = OrtEnvironment.getEnvironment()
                    val session = OrtSession.SessionOptions().use { opts ->
                        opts.setIntraOpNumThreads(4)
                        env.createSession(modelFile.absolutePath, opts)
                    }
                    ortSession = session
                    if (!loggedModelOutputs) {
                        loggedModelOutputs = true
                        safeLog {
                            Log.i(
                                TAG,
                                "TinyVoca ONNX loaded (${modelFile.length()} bytes), inputs=${session.inputNames}, outputs=${session.outputNames}"
                            )
                        }
                    }
                }
                if (phonemizer == null) {
                    val (loadedLexicon, lexReport) = TinyVocaPhonemizer.validateAndLoadLexiconFile(lexiconFile)
                    if (!lexReport.isValid && lexiconFile.exists()) {
                        safeLog {
                            Log.w(TAG, "Removing unusable TinyVoca lexicon (${lexReport.errorReason}): ${lexiconFile.absolutePath}")
                        }
                        lexiconFile.delete()
                    } else if (!lexReport.isValid) {
                        safeLog {
                            Log.w(TAG, "TinyVoca lexicon unavailable (${lexReport.errorReason}); using offline G2P + built-in core words.")
                        }
                    }
                    val loadedHomographs = if (homographsFile.isFile) {
                        DizioneHomographResolver.loadFromFile(homographsFile).also { resolver ->
                            if (!resolver.hasModel) {
                                safeLog { Log.w(TAG, "Removing invalid homographs file: ${homographsFile.absolutePath}") }
                                homographsFile.delete()
                            }
                        }
                    } else {
                        DizioneHomographResolver()
                    }
                    val loadedOverrides = TinyVocaPhonemizer.loadOverridesFile(overridesFile)
                    phonemizer = TinyVocaPhonemizer(
                        lexicon = loadedLexicon,
                        homographResolver = loadedHomographs,
                        initialOverrides = loadedOverrides
                    )
                    _lexiconDiagnostics.value = LexiconDiagnostics(
                        lexiconLoaded = lexReport.isValid,
                        lexiconEntries = lexReport.entryCount,
                        homographsLoaded = loadedHomographs.hasModel,
                        overrideEntries = loadedOverrides.size,
                        errorMessage = if (lexReport.isValid) null else lexReport.errorReason
                    )
                    safeLog {
                        Log.i(
                            TAG,
                            "TinyVoca phonemizer ready (lexiconEntries=${loadedLexicon.size}, homographs=${loadedHomographs.hasModel}, overrides=${loadedOverrides.size})"
                        )
                    }
                }
                val ready = ortSession != null && phonemizer != null
                _isModelResidentInRam.value = ready
                ready
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            safeLog { Log.w(TAG, "Could not load TinyVoca ONNX model: ${t.message}") }
            false
        } finally {
            _isInitializing.value = false
        }
    }

    /**
     * Schedules a single non-blocking background initialization [delayMs] after app startup
     * so cold-start latency is unaffected and any native/OOM failure never crashes the app.
     */
    fun scheduleWarmupAfterAppStart(delayMs: Long = STARTUP_PREWARM_DELAY_MS): Job? {
        if (!startupWarmupScheduled.compareAndSet(false, true)) return startupWarmupJob
        val job = scope.launch(Dispatchers.IO) {
            try {
                if (delayMs > 0L) delay(delayMs)
                checkModelStatus()
                if (_isModelDownloaded.value) {
                    ensureInitializedOnDemand()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                safeLog { Log.w(TAG, "TinyVoca background warmup failed safely: ${t.message}") }
            }
        }
        startupWarmupJob = job
        return job
    }

    private val idleLock = Any()

    private fun cancelIdleUnload() {
        synchronized(idleLock) {
            idleUnloadJob?.cancel()
            idleUnloadJob = null
        }
    }

    private fun scheduleIdleUnload() {
        if (idleTimeoutMs <= 0L) return
        synchronized(idleLock) {
            idleUnloadJob?.cancel()
            idleUnloadJob = scope.launch {
                delay(idleTimeoutMs)
                if (!_isSpeaking.value && !_isInitializing.value) {
                    unloadFromMemory("idle_timeout")
                }
            }
        }
    }

    fun unloadFromMemory(reason: String = "manual") {
        cancelIdleUnload()
        speakRequestJob?.cancel()
        speakRequestJob = null
        _initializingTargetId.value = null
        stopPlaybackOnly()
        piperEngine?.let { engine -> scope.launch(Dispatchers.IO) { engine.unload() } }
        val unloader = customUnloader
        if (unloader != null) {
            try {
                unloader.invoke()
            } catch (_: Throwable) {}
            _isModelResidentInRam.value = false
            return
        }
        _isModelResidentInRam.value = false
        scope.launch(Dispatchers.IO) {
            unloadSafely(reason)
        }
    }

    /**
     * Cancels and joins active synthesis/playback coroutines before closing ONNX Runtime
     * sessions inside [initMutex] + [inferenceMutex] so native inference threads never race close().
     */
    suspend fun unloadSafely(reason: String = "manual") {
        cancelIdleUnload()
        val reqJob = speakRequestJob
        speakRequestJob = null
        val qJob = queuePlaybackJob
        queuePlaybackJob = null
        val pJob = playbackJob
        playbackJob = null
        val piperJob = piperWorkerJob
        piperWorkerJob = null
        piperChannel?.close()
        piperChannel = null

        _initializingTargetId.value = null
        sentenceQueueChannel?.close()
        sentenceQueueChannel = null
        pendingQueuedUtterances.clear()
        queuedQueueEmptyCallback = null

        reqJob?.cancel()
        qJob?.cancel()
        pJob?.cancel()
        piperJob?.cancel()
        pauseAndFlushActiveTrack()
        withContext(NonCancellable) {
            joinQuietly(reqJob)
            joinQuietly(qJob)
            joinQuietly(pJob)
            joinQuietly(piperJob)
        }
        resetSpeakingState()

        piperEngine?.unload()

        withContext(Dispatchers.IO) {
            initMutex.withLock {
                inferenceMutex.withLock {
                    unloadInternal(reason)
                }
            }
        }
    }

    private fun unloadInternal(reason: String) {
        try {
            customUnloader?.invoke()
            ortSession?.close()
            ortSession = null
            phonemizer = null
            loggedModelOutputs = false
            _isModelResidentInRam.value = false
            safeLog { Log.i(TAG, "TinyVoca unloaded from memory (reason=$reason)") }
        } catch (e: Exception) {
            safeLog { Log.w(TAG, "Error unloading TinyVoca ($reason): ${e.message}") }
        }
    }

    /**
     * Download TinyVoca ONNX weights (~21.4 MB), pronunciation lexicon (~3.45 MB), and
     * context-aware homographs classifier from Hugging Face. Never called automatically.
     */
    fun downloadTinyVoca(
        onProgress: ((Float) -> Unit)? = null,
        onComplete: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        if (_downloadProgress.value != null) return

        scope.launch(Dispatchers.IO) {
            _downloadProgress.value = 0.01f
            val targetDir = modelFile.parentFile ?: File(appContext.filesDir, "models")
            if (!targetDir.exists()) targetDir.mkdirs()

            val tempModel = File(targetDir, "tiny_voca.tmp")
            val tempLexicon = File(targetDir, "tiny_voca_lexicon.tmp")
            val tempHomographs = File(targetDir, "tiny_voca_homographs.tmp")
            val modelUrl = "https://huggingface.co/n4ze3m/tiny-voca/resolve/main/onnx/model.onnx"
            val lexiconUrl = "https://huggingface.co/n4ze3m/tiny-voca/resolve/main/phonemizer/lexicon.tsv"
            val homographsUrl = "https://huggingface.co/n4ze3m/tiny-voca/resolve/main/phonemizer/homographs.json"

            try {
                downloadArtifact(
                    url = modelUrl,
                    tempFile = tempModel,
                    destFile = modelFile,
                    fallbackSize = 21_400_000L
                ) { fraction ->
                    val scaled = (fraction * 0.80f).coerceIn(0.01f, 0.80f)
                    _downloadProgress.value = scaled
                    withContext(Dispatchers.Main) { onProgress?.invoke(scaled) }
                }

                downloadPronunciationAssets(
                    lexiconUrl = lexiconUrl,
                    homographsUrl = homographsUrl,
                    tempLexicon = tempLexicon,
                    tempHomographs = tempHomographs
                ) { fraction ->
                    val scaled = (0.80f + fraction * 0.19f).coerceIn(0.80f, 0.99f)
                    _downloadProgress.value = scaled
                    withContext(Dispatchers.Main) { onProgress?.invoke(scaled) }
                }

                // Force phonemizer rebuild so newly downloaded lexicon/homographs take effect immediately.
                initMutex.withLock {
                    phonemizer = null
                }

                checkModelStatus()
                _downloadProgress.value = null
                try {
                    ensureInitializedOnDemand()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {}
                withContext(Dispatchers.Main) { onComplete?.invoke() }
                Log.i(TAG, "TinyVoca ONNX model downloaded and initialized.")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to download TinyVoca: ${e.message}", e)
                tempModel.delete()
                tempLexicon.delete()
                tempHomographs.delete()
                _downloadProgress.value = null
                withContext(Dispatchers.Main) {
                    onError?.invoke(e.message ?: "Download failed")
                }
            }
        }
    }

    /**
     * Re-downloads missing or corrupted pronunciation assets (`lexicon.tsv` and `homographs.json`)
     * without re-downloading the 21 MB ONNX model.
     */
    suspend fun repairPronunciationAssets(): LexiconDiagnostics = withContext(Dispatchers.IO) {
        val targetDir = modelFile.parentFile ?: File(appContext.filesDir, "models")
        if (!targetDir.exists()) targetDir.mkdirs()
        val tempLexicon = File(targetDir, "tiny_voca_lexicon.tmp")
        val tempHomographs = File(targetDir, "tiny_voca_homographs.tmp")
        downloadPronunciationAssets(
            lexiconUrl = "https://huggingface.co/n4ze3m/tiny-voca/resolve/main/phonemizer/lexicon.tsv",
            homographsUrl = "https://huggingface.co/n4ze3m/tiny-voca/resolve/main/phonemizer/homographs.json",
            tempLexicon = tempLexicon,
            tempHomographs = tempHomographs,
            onFraction = {}
        )
        initMutex.withLock {
            phonemizer = null
        }
        if (ortSession != null) {
            ensureInitializedOnDemand()
        } else {
            val (loadedLexicon, lexReport) = TinyVocaPhonemizer.validateAndLoadLexiconFile(lexiconFile)
            val loadedHomographs = if (homographsFile.isFile) DizioneHomographResolver.loadFromFile(homographsFile) else DizioneHomographResolver()
            val loadedOverrides = TinyVocaPhonemizer.loadOverridesFile(overridesFile)
            _lexiconDiagnostics.value = LexiconDiagnostics(
                lexiconLoaded = lexReport.isValid,
                lexiconEntries = loadedLexicon.size,
                homographsLoaded = loadedHomographs.hasModel,
                overrideEntries = loadedOverrides.size,
                errorMessage = if (lexReport.isValid) null else lexReport.errorReason
            )
        }
        _lexiconDiagnostics.value
    }

    private suspend fun downloadPronunciationAssets(
        lexiconUrl: String,
        homographsUrl: String,
        tempLexicon: File,
        tempHomographs: File,
        onFraction: suspend (Float) -> Unit
    ) {
        var lexError: String? = null
        var lexEntries = 0
        try {
            downloadArtifactToTemp(
                url = lexiconUrl,
                tempFile = tempLexicon,
                fallbackSize = 3_454_357L
            ) { f -> onFraction(f * 0.7f) }
            val (_, report) = TinyVocaPhonemizer.validateAndLoadLexiconFile(tempLexicon)
            if (report.isValid && report.entryCount >= MIN_HF_LEXICON_ENTRIES) {
                replaceFileAtomically(tempLexicon, lexiconFile)
                lexEntries = report.entryCount
            } else {
                tempLexicon.delete()
                lexError = report.errorReason
                    ?: "Downloaded lexicon too small (${report.entryCount} entries < $MIN_HF_LEXICON_ENTRIES)"
                safeLog { Log.w(TAG, "Rejected downloaded TinyVoca lexicon: $lexError") }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            tempLexicon.delete()
            lexError = err.message ?: "Lexicon download failed"
            safeLog { Log.w(TAG, "Pronunciation lexicon download failed: $lexError") }
        }

        var homoLoaded = homographsFile.isFile && DizioneHomographResolver.loadFromFile(homographsFile).hasModel
        try {
            downloadArtifactToTemp(
                url = homographsUrl,
                tempFile = tempHomographs,
                fallbackSize = 850_000L
            ) { f -> onFraction(0.7f + f * 0.3f) }
            val resolver = DizioneHomographResolver.loadFromFile(tempHomographs)
            if (resolver.hasModel) {
                replaceFileAtomically(tempHomographs, homographsFile)
                homoLoaded = true
            } else {
                tempHomographs.delete()
                safeLog { Log.w(TAG, "Rejected invalid homographs.json payload from download.") }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            tempHomographs.delete()
            safeLog { Log.w(TAG, "Homographs asset download failed: ${err.message}") }
        }

        val overridesCount = TinyVocaPhonemizer.loadOverridesFile(overridesFile).size
        _lexiconDiagnostics.value = LexiconDiagnostics(
            lexiconLoaded = lexError == null && lexiconFile.isFile,
            lexiconEntries = if (lexError == null) lexEntries else _lexiconDiagnostics.value.lexiconEntries,
            homographsLoaded = homoLoaded,
            overrideEntries = overridesCount,
            errorMessage = lexError
        )
    }

    /**
     * Adds or updates a persistent pronunciation override (IPA or ARPAbet) for a word or name.
     */
    fun setCustomPronunciation(word: String, pronunciation: String): Boolean {
        val key = word.trim().lowercase()
        val value = pronunciation.trim()
        if (key.isEmpty() || value.isEmpty()) return false
        val current = getCustomPronunciations().toMutableMap()
        current[key] = value
        writeOverridesFile(current)
        phonemizer?.setOverrides(current)
        _lexiconDiagnostics.value = _lexiconDiagnostics.value.copy(overrideEntries = current.size)
        return true
    }

    fun removeCustomPronunciation(word: String): Boolean {
        val key = word.trim().lowercase()
        if (key.isEmpty()) return false
        val current = getCustomPronunciations().toMutableMap()
        if (current.remove(key) == null) return false
        writeOverridesFile(current)
        phonemizer?.setOverrides(current)
        _lexiconDiagnostics.value = _lexiconDiagnostics.value.copy(overrideEntries = current.size)
        return true
    }

    fun getCustomPronunciations(): Map<String, String> = TinyVocaPhonemizer.loadOverridesFile(overridesFile)

    private fun writeOverridesFile(entries: Map<String, String>) {
        val parent = overridesFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val content = entries.entries.joinToString("\n") { (k, v) -> "$k\t$v" }
        overridesFile.writeText(content, Charsets.UTF_8)
    }

    private suspend fun downloadArtifactToTemp(
        url: String,
        tempFile: File,
        fallbackSize: Long,
        onFraction: suspend (Float) -> Unit
    ) {
        val request = Request.Builder().url(url).build()
        val call = httpClient.newCall(request)
        val transferContext = currentCoroutineContext()
        val cancelHandle = transferContext[kotlinx.coroutines.Job]?.abortTransportOnCancellation { call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}: ${response.message}")
                }
                val body = response.body
                val totalBytes = body.contentLength().takeIf { it > 0 } ?: fallbackSize
                var downloadedBytes = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            transferContext.ensureActive()
                            output.write(buffer, 0, bytesRead)
                            downloadedBytes += bytesRead
                            onFraction((downloadedBytes.toFloat() / totalBytes).coerceIn(0.01f, 0.99f))
                        }
                        output.flush()
                    }
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun replaceFileAtomically(tempFile: File, destFile: File) {
        if (!tempFile.renameTo(destFile)) {
            tempFile.copyTo(destFile, overwrite = true)
            tempFile.delete()
        }
    }

    private suspend fun downloadArtifact(
        url: String,
        tempFile: File,
        destFile: File,
        fallbackSize: Long,
        onFraction: suspend (Float) -> Unit
    ) {
        downloadArtifactToTemp(url, tempFile, fallbackSize, onFraction)
        replaceFileAtomically(tempFile, destFile)
    }

    fun restoreOrDownloadTinyVoca(
        onProgress: ((Float) -> Unit)? = null,
        onComplete: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        downloadTinyVoca(onProgress, onComplete, onError)
    }

    fun deleteTinyVocaModel(): Boolean {
        return try {
            startupWarmupJob?.cancel()
            startupWarmupJob = null
            startupWarmupScheduled.set(false)
            unloadFromMemory("deleted")
            _downloadProgress.value = null
            val dir = modelFile.parentFile ?: File(appContext.filesDir, "models")
            File(dir, "tiny_voca.tmp").delete()
            File(dir, "tiny_voca_lexicon.tmp").delete()
            val deletedModel = if (modelFile.exists()) modelFile.delete() else true
            if (lexiconFile.exists()) lexiconFile.delete()
            checkModelStatus()
            Log.i(TAG, "TinyVoca model manually deleted by user. Auto-download is strictly disabled.")
            deletedModel
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting TinyVoca model: ${e.message}", e)
            false
        }
    }

    /**
     * Reads [text] (raw displayed Markdown or plain text) aloud with sample-exact word highlighting.
     */
    fun speak(
        text: String,
        id: String? = null,
        voice: String = "F2",
        speed: Float = 1.0f
    ) {
        val piperDir = TtsEngineSettings.activePiperDirectory(appContext)
        if (piperDir != null) {
            speakWithPiper(text, id, piperDir, speed)
            return
        }
        checkModelStatus()
        if (!_isModelDownloaded.value) {
            safeLog { Log.w(TAG, "TinyVoca model is not downloaded. Speak disabled.") }
            return
        }
        val prepared = SpeechTextMapper.map(text)
        if (prepared.sentences.isEmpty()) return

        if (_isSpeaking.value && id != null && _currentSpeakingId.value == id) {
            stop()
            return
        }

        speakRequestJob?.cancel()
        stopPlaybackOnly()

        speakRequestJob = scope.launch {
            _initializingTargetId.value = id
            val initialized = ensureInitializedOnDemand()
            _initializingTargetId.value = null
            if (!initialized) {
                resetSpeakingState()
                scheduleIdleUnload()
                return@launch
            }
            speakPreparedInternal(prepared, id, voice, speed)
        }
    }

    suspend fun speakOnDemand(
        text: String,
        id: String? = null,
        voice: String = "F2",
        speed: Float = 1.0f
    ): Boolean {
        val piperDir = TtsEngineSettings.activePiperDirectory(appContext)
        if (piperDir != null) {
            val piperText = SpeechTextMapper.map(text)
            if (piperText.sentences.isEmpty()) return false
            return enqueuePiper(
                PiperSpeakRequest(piperText.cleanText, id ?: UUID.randomUUID().toString(), piperDir, speed, queued = false)
            )
        }
        checkModelStatus()
        if (!_isModelDownloaded.value) return false
        val prepared = SpeechTextMapper.map(text)
        if (prepared.sentences.isEmpty()) return false
        _initializingTargetId.value = id
        val initialized = try {
            ensureInitializedOnDemand()
        } finally {
            _initializingTargetId.value = null
        }
        if (!initialized) return false
        return speakPreparedInternal(prepared, id, voice, speed)
    }

    /**
     * Queues a single sentence sequentially onto the active playback stream without interrupting
     * prior sentences (used by Hands-Free Voice Mode).
     */
    suspend fun enqueueSentence(
        sentence: String,
        utteranceId: String = UUID.randomUUID().toString(),
        voice: String = "F2",
        speed: Float = 1.0f,
        onQueueEmpty: (() -> Unit)? = null
    ): Boolean {
        val piperDir = TtsEngineSettings.activePiperDirectory(appContext)
        if (piperDir != null) {
            val piperText = SpeechTextMapper.map(sentence)
            if (piperText.sentences.isEmpty()) return false
            queuedQueueEmptyCallback = onQueueEmpty
            pendingQueuedUtterances.add(utteranceId)
            val accepted = enqueuePiper(
                PiperSpeakRequest(piperText.cleanText, utteranceId, piperDir, speed.coerceIn(0.5f, 2.5f), queued = true)
            )
            if (!accepted) pendingQueuedUtterances.remove(utteranceId)
            return accepted
        }
        checkModelStatus()
        if (!_isModelDownloaded.value) return false
        val prepared = SpeechTextMapper.map(sentence)
        if (prepared.sentences.isEmpty()) return false
        _initializingTargetId.value = utteranceId
        val initialized = try {
            ensureInitializedOnDemand()
        } finally {
            _initializingTargetId.value = null
        }
        if (!initialized) return false

        queuedQueueEmptyCallback = onQueueEmpty
        pendingQueuedUtterances.add(utteranceId)

        if (customSpeaker != null) {
            _currentSpeakingId.value = utteranceId
            _isSpeaking.value = true
            val ok = customSpeaker.invoke(prepared.cleanText, utteranceId, voice, speed.coerceIn(0.5f, 2.5f))
            if (!ok) {
                pendingQueuedUtterances.remove(utteranceId)
                if (pendingQueuedUtterances.isEmpty()) {
                    resetSpeakingState()
                    scheduleIdleUnload()
                }
            }
            return ok
        }

        ensureQueueWorkerStarted()
        val sent = sentenceQueueChannel?.trySend(
            QueuedSentenceRequest(sentence, utteranceId, voice, speed.coerceIn(0.5f, 2.5f))
        )?.isSuccess == true
        if (!sent) {
            pendingQueuedUtterances.remove(utteranceId)
        }
        return sent
    }

    fun hasPendingQueuedAudio(): Boolean = pendingQueuedUtterances.isNotEmpty() || _isSpeaking.value

    fun flushSpeech() {
        speakRequestJob?.cancel()
        speakRequestJob = null
        _initializingTargetId.value = null
        pendingQueuedUtterances.clear()
        queuedQueueEmptyCallback = null
        stopPlaybackOnly()
    }

    fun stop() {
        speakRequestJob?.cancel()
        speakRequestJob = null
        _initializingTargetId.value = null
        stopPlaybackOnly()
        if (_isModelResidentInRam.value) {
            scheduleIdleUnload()
        }
    }

    private fun pauseAndFlushActiveTrack() {
        val track = activeAudioTrack ?: return
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING || track.playState == AudioTrack.PLAYSTATE_PAUSED) {
                track.pause()
                track.flush()
            }
        } catch (_: Throwable) {}
    }

    private fun stopPlaybackOnly() {
        queuePlaybackJob?.cancel()
        queuePlaybackJob = null
        sentenceQueueChannel?.close()
        sentenceQueueChannel = null
        piperWorkerJob?.cancel()
        piperWorkerJob = null
        piperChannel?.close()
        piperChannel = null

        playbackJob?.cancel()
        playbackJob = null

        pendingQueuedUtterances.clear()
        queuedQueueEmptyCallback = null

        // Do not call track.release() here while a background IO playback coroutine may still be
        // exiting AudioTrack.write(); the playback coroutine owns releaseAudioTrackSafely() in its finally.
        pauseAndFlushActiveTrack()
        activeAudioTrack = null
        resetSpeakingState()
    }

    private fun resetSpeakingState() {
        _isSpeaking.value = false
        _currentSpeakingId.value = null
        _speechHighlightState.value = null
    }

    private fun speakPreparedInternal(
        prepared: PreparedSpeechText,
        id: String?,
        voice: String,
        speed: Float
    ): Boolean {
        cancelIdleUnload()
        val messageId = id ?: UUID.randomUUID().toString()
        val speechSpeed = speed.coerceIn(0.5f, 2.5f)
        _currentSpeakingId.value = messageId
        _isSpeaking.value = true
        _speechHighlightState.value = null

        if (customSpeaker != null) {
            val ok = customSpeaker.invoke(prepared.cleanText, messageId, voice, speechSpeed)
            if (!ok) {
                resetSpeakingState()
                scheduleIdleUnload()
            }
            return ok
        }

        val session = ortSession
        val activePhonemizer = phonemizer
        if (session == null || activePhonemizer == null) {
            resetSpeakingState()
            scheduleIdleUnload()
            return false
        }

        playbackJob?.cancel()
        playbackJob = scope.launch(Dispatchers.IO) {
            runStreamingPlayback(
                messageId = messageId,
                prepared = prepared,
                session = session,
                activePhonemizer = activePhonemizer,
                voice = voice,
                speed = speechSpeed
            )
        }
        return true
    }

    private fun speakWithPiper(text: String, id: String?, voiceDir: File, speed: Float) {
        val prepared = SpeechTextMapper.map(text)
        if (prepared.sentences.isEmpty()) return
        if (_isSpeaking.value && id != null && _currentSpeakingId.value == id) {
            stop()
            return
        }
        stopPlaybackOnly()
        enqueuePiper(
            PiperSpeakRequest(prepared.cleanText, id ?: UUID.randomUUID().toString(), voiceDir, speed, queued = false)
        )
    }

    private fun enqueuePiper(request: PiperSpeakRequest): Boolean {
        cancelIdleUnload()
        val channel = piperChannel?.takeIf { piperWorkerJob?.isActive == true } ?: startPiperWorker()
        _isSpeaking.value = true
        if (!request.queued) {
            _currentSpeakingId.value = request.utteranceId
            _speechHighlightState.value = null
        }
        return channel.trySend(request).isSuccess
    }

    private fun startPiperWorker(): Channel<PiperSpeakRequest> {
        val channel = Channel<PiperSpeakRequest>(Channel.UNLIMITED)
        piperChannel = channel
        piperWorkerJob = scope.launch(Dispatchers.IO) {
            try {
                for (request in channel) {
                    playPiperRequest(request)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                safeLog { Log.e(TAG, "Piper playback worker stopped: ${t.message}", t) }
            }
        }
        return channel
    }

    /**
     * Synthesizes one request with [PiperTtsEngine] and plays it on its own AudioTrack at the
     * voice's native rate. Piper emits no word highlights, so the highlight state stays empty.
     */
    private suspend fun playPiperRequest(request: PiperSpeakRequest) {
        var track: AudioTrack? = null
        var cancelled = false
        var completed = false
        try {
            withContext(Dispatchers.Main.immediate) {
                _isSpeaking.value = true
                if (_currentSpeakingId.value == null) _currentSpeakingId.value = request.utteranceId
            }
            val engine = piperEngineFor(request.voiceDir)
            if (!engine.isLoaded) {
                TtsEngineSettings.preflightMemoryError(appContext, request.voiceDir)?.let { throw IllegalStateException(it) }
            }
            val audio = engine.synthesize(request.text, request.speed, TtsEngineSettings.selectedSpeaker(appContext))
            if (audio.samples.isNotEmpty()) {
                val pcm = floatToPeakLimitedPcm16(audio.samples)
                track = createVoiceAudioTrack(audio.sampleRate)
                val effectiveSpeed = if (!engine.appliesSpeed && kotlin.math.abs(request.speed - 1f) > 0.01f) {
                    request.speed.coerceIn(0.5f, 2f)
                } else {
                    1f
                }
                if (effectiveSpeed != 1f) {
                    // MMS voices have no speed input: stretch time on playback and keep the pitch.
                    try {
                        track.playbackParams = android.media.PlaybackParams()
                            .setSpeed(effectiveSpeed)
                            .setPitch(1f)
                    } catch (_: Throwable) {
                    }
                }
                activeAudioTrack = track
                track.play()
                writePcmBlocking(track, pcm)
                awaitAudioTrackDrain(track, pcm.size.toLong(), PlaybackClockTracker(audio.sampleRate), audio.sampleRate, effectiveSpeed)
            }
            completed = true
        } catch (ce: CancellationException) {
            cancelled = true
            throw ce
        } catch (t: Throwable) {
            safeLog { Log.w(TAG, "Piper speech failed: ${t.message}") }
        } finally {
            if (track != null && activeAudioTrack === track) activeAudioTrack = null
            track?.let { releaseAudioTrackSafely(it) }
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (completed) _completedUtteranceIds.tryEmit(request.utteranceId)
                if (request.queued) {
                    pendingQueuedUtterances.remove(request.utteranceId)
                    if (pendingQueuedUtterances.isEmpty()) {
                        resetSpeakingState()
                        if (!cancelled) queuedQueueEmptyCallback?.invoke()
                    }
                } else if (_currentSpeakingId.value == request.utteranceId) {
                    resetSpeakingState()
                }
            }
        }
    }

    private fun piperEngineFor(voiceDir: File): OfflineVoiceEngine {
        val current = piperEngine
        if (current != null && current.voiceDir == voiceDir) return current
        current?.let { old -> scope.launch(Dispatchers.IO) { old.unload() } }
        return OfflineVoiceEngine.forDirectory(voiceDir).also { piperEngine = it }
    }

    private fun ensureQueueWorkerStarted() {
        if (queuePlaybackJob?.isActive == true && sentenceQueueChannel != null) return
        val channel = Channel<QueuedSentenceRequest>(Channel.UNLIMITED)
        sentenceQueueChannel = channel
        queuePlaybackJob = scope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null
            var clockTracker = PlaybackClockTracker()
            val timelineRef = AtomicReference<List<WordSampleSpan>>(emptyList())
            val segmentsRef = AtomicReference<List<PlaybackUtteranceSegment>>(emptyList())
            val totalWrittenSamples = java.util.concurrent.atomic.AtomicLong(0L)
            val currentMsgIdRef = AtomicReference<String?>(null)
            var syncJob: Job? = null

            try {
                for (item in channel) {
                    cancelIdleUnload()
                    val session = ortSession ?: continue
                    val activePhonemizer = phonemizer ?: continue
                    val prepared = SpeechTextMapper.map(item.text)
                    val utterances = activePhonemizer.phonemizePrepared(prepared)
                    if (utterances.isEmpty()) {
                        pendingQueuedUtterances.remove(item.utteranceId)
                        continue
                    }

                    val hadBufferedSegments = segmentsRef.get().isNotEmpty()
                    if (!hadBufferedSegments) {
                        currentMsgIdRef.set(item.utteranceId)
                    }
                    withContext(Dispatchers.Main.immediate) {
                        _isSpeaking.value = true
                        if (!hadBufferedSegments && _currentSpeakingId.value.isNullOrBlank()) {
                            _currentSpeakingId.value = item.utteranceId
                        }
                    }

                    for (utt in utterances) {
                        if (!isActive) break
                        val synth = synthesizeUtterance(session, utt, item.voice, item.speed)
                        if (synth.pcm16.isEmpty()) continue

                        if (track == null) {
                            clockTracker = PlaybackClockTracker()
                            track = createVoiceAudioTrack()
                            activeAudioTrack = track
                            track.play()
                            syncJob = launchPlaybackSyncMonitor(
                                track = track,
                                clockTracker = clockTracker,
                                timelineRef = timelineRef,
                                segmentsRef = segmentsRef,
                                totalSamplesProvider = { totalWrittenSamples.get() },
                                messageIdProvider = { currentMsgIdRef.get().orEmpty() }
                            )
                        }

                        val offset = totalWrittenSamples.get()
                        val spans = if (synth.durations != null) {
                            SpeechTimelineBuilder.buildUtteranceSpans(
                                utterance = utt,
                                durations = synth.durations,
                                audioSampleCount = synth.sampleCount,
                                cumulativeSampleOffset = offset,
                                utteranceId = item.utteranceId
                            )
                        } else {
                            SpeechTimelineBuilder.buildUtteranceSpans(
                                utterance = utt,
                                durations = null,
                                audioSampleCount = synth.sampleCount,
                                cumulativeSampleOffset = offset,
                                utteranceId = item.utteranceId
                            )
                        }
                        if (spans.isNotEmpty()) {
                            timelineRef.set(timelineRef.get() + spans)
                        }
                        if (synth.sampleCount > 0L) {
                            segmentsRef.set(
                                segmentsRef.get() + PlaybackUtteranceSegment(
                                    startSample = offset,
                                    endSample = offset + synth.sampleCount,
                                    utteranceId = item.utteranceId
                                )
                            )
                        }
                        writePcmBlocking(track, synth.pcm16)
                        totalWrittenSamples.addAndGet(synth.sampleCount)
                    }

                    pendingQueuedUtterances.remove(item.utteranceId)
                    if (pendingQueuedUtterances.isEmpty()) {
                        track?.let { activeTrack ->
                            awaitAudioTrackDrain(activeTrack, totalWrittenSamples.get(), clockTracker)
                        }
                        if (currentCoroutineContext().isActive) {
                            for (seg in segmentsRef.get()) {
                                if (seg.utteranceId.isNotBlank()) {
                                    _completedUtteranceIds.tryEmit(seg.utteranceId)
                                }
                            }
                        }
                        syncJob?.cancel()
                        syncJob = null
                        track?.let { t -> releaseAudioTrackSafely(t) }
                        if (activeAudioTrack === track) activeAudioTrack = null
                        track = null
                        timelineRef.set(emptyList())
                        segmentsRef.set(emptyList())
                        totalWrittenSamples.set(0L)
                        withContext(Dispatchers.Main.immediate) {
                            if (pendingQueuedUtterances.isEmpty()) {
                                resetSpeakingState()
                                queuedQueueEmptyCallback?.invoke()
                                scheduleIdleUnload()
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                safeLog { Log.e(TAG, "TinyVoca queued playback error: ${e.message}", e) }
            } finally {
                syncJob?.cancel()
                track?.let { releaseAudioTrackSafely(it) }
                if (activeAudioTrack === track) activeAudioTrack = null
                if (!currentCoroutineContext().isActive || pendingQueuedUtterances.isEmpty()) {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                        resetSpeakingState()
                    }
                }
            }
        }
    }

    private suspend fun runStreamingPlayback(
        messageId: String,
        prepared: PreparedSpeechText,
        session: OrtSession,
        activePhonemizer: TinyVocaPhonemizer,
        voice: String,
        speed: Float
    ) {
        val utterances = activePhonemizer.phonemizePrepared(prepared)
        if (utterances.isEmpty()) {
            withContext(Dispatchers.Main.immediate) {
                resetSpeakingState()
                scheduleIdleUnload()
            }
            return
        }

        val timelineRef = AtomicReference<List<WordSampleSpan>>(emptyList())
        val totalWrittenSamples = java.util.concurrent.atomic.AtomicLong(0L)
        var track: AudioTrack? = null
        var clockTracker = PlaybackClockTracker()
        var syncJob: Job? = null

        try {
            for (utterance in utterances) {
                if (!currentCoroutineContext().isActive) break
                val synth = synthesizeUtterance(session, utterance, voice, speed)
                if (synth.pcm16.isEmpty()) continue

                if (track == null) {
                    clockTracker = PlaybackClockTracker()
                    track = createVoiceAudioTrack()
                    activeAudioTrack = track
                    track.play()
                    syncJob = scope.launch(Dispatchers.Default) {
                        monitorPlaybackHeadAndEmitHighlights(
                            track = track,
                            clockTracker = clockTracker,
                            messageIdProvider = { messageId },
                            timelineRef = timelineRef
                        )
                    }
                }

                val sampleOffset = totalWrittenSamples.get()
                val newSpans = if (synth.durations != null) {
                    SpeechTimelineBuilder.buildUtteranceSpans(
                        utterance = utterance,
                        durations = synth.durations,
                        audioSampleCount = synth.sampleCount,
                        cumulativeSampleOffset = sampleOffset
                    )
                } else {
                    SpeechTimelineBuilder.buildUtteranceSpans(
                        utterance = utterance,
                        durations = null,
                        audioSampleCount = synth.sampleCount,
                        cumulativeSampleOffset = sampleOffset
                    )
                }
                if (newSpans.isNotEmpty()) {
                    timelineRef.set(timelineRef.get() + newSpans)
                }

                writePcmBlocking(track, synth.pcm16)
                totalWrittenSamples.addAndGet(synth.sampleCount)
            }

            if (track != null && currentCoroutineContext().isActive) {
                awaitAudioTrackDrain(track, totalWrittenSamples.get(), clockTracker)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            safeLog { Log.e(TAG, "TinyVoca ONNX playback error: ${e.message}", e) }
        } finally {
            syncJob?.cancel()
            track?.let { releaseAudioTrackSafely(it) }
            if (activeAudioTrack === track) activeAudioTrack = null
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                if (_currentSpeakingId.value == messageId) {
                    resetSpeakingState()
                    scheduleIdleUnload()
                }
            }
        }
    }

    private suspend fun synthesizeUtterance(
        session: OrtSession,
        utterance: PhonemizedUtterance,
        voice: String,
        speed: Float
    ): SynthesizedUtteranceResult = inferenceMutex.withLock {
        val env = OrtEnvironment.getEnvironment()
        val tokenLen = utterance.tokenIds.size
        val voiceIndex = if (voice.equals("M2", ignoreCase = true)) 1L else 0L
        val availableInputs = session.inputNames

        val tensors = LinkedHashMap<String, OnnxTensor>(6)
        try {
            if ("tokens" in availableInputs) {
                tensors["tokens"] = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(utterance.tokenIds),
                    longArrayOf(1L, tokenLen.toLong())
                )
            }
            if ("stress" in availableInputs) {
                tensors["stress"] = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(utterance.stress),
                    longArrayOf(1L, tokenLen.toLong())
                )
            }
            if ("voice" in availableInputs) {
                tensors["voice"] = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(voiceIndex)),
                    longArrayOf(1L)
                )
            }
            if ("speed" in availableInputs) {
                tensors["speed"] = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(speed)),
                    longArrayOf(1L)
                )
            }
            if ("pitch_shift" in availableInputs) {
                tensors["pitch_shift"] = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(0f)),
                    longArrayOf(1L)
                )
            }
            if ("pitch_range" in availableInputs) {
                tensors["pitch_range"] = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(1f)),
                    longArrayOf(1L)
                )
            }

            session.run(tensors).use { results ->
                val (rawAudio, durations) = extractOutputsWithDoubleDurations(session.outputNames, results)
                val pcm16 = floatToPeakLimitedPcm16(rawAudio)
                SynthesizedUtteranceResult(
                    pcm16 = pcm16,
                    sampleCount = rawAudio.size.toLong(),
                    durations = durations
                )
            }
        } finally {
            for (tensor in tensors.values) {
                try { tensor.close() } catch (_: Throwable) {}
            }
        }
    }

    private fun launchPlaybackSyncMonitor(
        track: AudioTrack,
        clockTracker: PlaybackClockTracker,
        timelineRef: AtomicReference<List<WordSampleSpan>>,
        segmentsRef: AtomicReference<List<PlaybackUtteranceSegment>>,
        totalSamplesProvider: () -> Long,
        messageIdProvider: () -> String
    ): Job = scope.launch(Dispatchers.Default) {
        monitorPlaybackHeadAndEmitHighlights(
            track = track,
            clockTracker = clockTracker,
            messageIdProvider = messageIdProvider,
            timelineRef = timelineRef,
            segmentsRef = segmentsRef
        )
    }

    private suspend fun monitorPlaybackHeadAndEmitHighlights(
        track: AudioTrack,
        clockTracker: PlaybackClockTracker,
        messageIdProvider: () -> String,
        timelineRef: AtomicReference<List<WordSampleSpan>>,
        segmentsRef: AtomicReference<List<PlaybackUtteranceSegment>> = AtomicReference(emptyList())
    ) {
        val timestamp = AudioTimestamp()
        var lastEmitted: SpeechHighlightState? = null
        val emittedCompletedIds = HashSet<String>()

        while (currentCoroutineContext().isActive) {
            val headFrames = try {
                track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            } catch (_: IllegalStateException) {
                break
            }

            val currentSample = resolveLatencyCompensatedSample(
                track = track,
                timestamp = timestamp,
                headFrames = headFrames,
                previousSample = clockTracker.lastMonotonicSample,
                clockTracker = clockTracker
            )

            val currentSegments = segmentsRef.get()
            for (seg in currentSegments) {
                if (seg.utteranceId.isNotBlank() &&
                    currentSample >= seg.endSample &&
                    emittedCompletedIds.add(seg.utteranceId)
                ) {
                    val emitted = _completedUtteranceIds.tryEmit(seg.utteranceId)
                    if (!emitted && seg.utteranceId.isEmpty()) break
                }
            }

            val resolved = resolvePlaybackHighlightState(
                timeline = timelineRef.get(),
                segments = currentSegments,
                currentSample = currentSample,
                fallbackMessageId = messageIdProvider()
            )
            val activeUtteranceId = resolved.first
            if (activeUtteranceId.isNotBlank() && _currentSpeakingId.value != activeUtteranceId) {
                _currentSpeakingId.value = activeUtteranceId
            }

            val candidate = resolved.second
            if (candidate != lastEmitted) {
                lastEmitted = candidate
                _speechHighlightState.value = candidate
            }

            delay(SYNC_POLL_INTERVAL_MS)
        }
    }

    private suspend fun writePcmBlocking(track: AudioTrack, pcm: ShortArray) {
        var offset = 0
        val chunkSize = 2048
        while (offset < pcm.size && currentCoroutineContext().isActive) {
            val count = minOf(chunkSize, pcm.size - offset)
            val written = track.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
            if (written < 0) break
            offset += written
        }
    }

    private suspend fun awaitAudioTrackDrain(
        track: AudioTrack,
        totalSamples: Long,
        clockTracker: PlaybackClockTracker,
        sampleRate: Int = SAMPLE_RATE,
        playbackSpeed: Float = 1f
    ) {
        if (totalSamples <= 0L) return
        val speed = playbackSpeed.coerceIn(0.5f, 2f)
        val maxWaitMs = (((totalSamples * 1000.0) / sampleRate) / speed).toLong() + 2_000L
        val startedMs = android.os.SystemClock.elapsedRealtime()
        val timestamp = AudioTimestamp()
        var headReachedTotalAtMs = -1L

        while (currentCoroutineContext().isActive) {
            val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(totalSamples)
            val compensated = resolveLatencyCompensatedSample(
                track = track,
                timestamp = timestamp,
                headFrames = head,
                previousSample = clockTracker.lastMonotonicSample,
                clockTracker = clockTracker
            )
            if (compensated >= totalSamples) break
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (head >= totalSamples) {
                if (headReachedTotalAtMs < 0L) {
                    headReachedTotalAtMs = nowMs
                } else if (nowMs - headReachedTotalAtMs >= clockTracker.estimatedPipelineLatencyMs() + 40L) {
                    break
                }
            }
            if (nowMs - startedMs > maxWaitMs) break
            delay(SYNC_POLL_INTERVAL_MS)
        }
    }

    private fun createVoiceAudioTrack(sampleRate: Int = SAMPLE_RATE): AudioTrack {
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast((sampleRate / 5) * 2)

        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBufBytes * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun releaseAudioTrackSafely(track: AudioTrack) {
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING || track.playState == AudioTrack.PLAYSTATE_PAUSED) {
                track.pause()
                track.flush()
            }
            track.release()
        } catch (_: Throwable) {}
    }

    private fun safeLog(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {}
    }

    private suspend fun joinQuietly(job: Job?) {
        if (job == null) return
        try {
            job.join()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {}
    }

    companion object {
        private const val TAG = "TinyVocaManager"
        const val IDLE_UNLOAD_DELAY_MS = 0L
        const val STARTUP_PREWARM_DELAY_MS = 4_000L
        const val SAMPLE_RATE = SpeechTimelineBuilder.SAMPLE_RATE
        const val HOP_SAMPLES = SpeechTimelineBuilder.HOP_SAMPLES
        private const val SYNC_POLL_INTERVAL_MS = 16L // ~60 Hz hardware clock lock
        private const val MIN_HF_LEXICON_ENTRIES = 10_000

        val WORD_REGEX = SpeechTextMapper.WORD_REGEX

        @Volatile
        private var instance: TinyVocaManager? = null

        fun getInstance(context: Context): TinyVocaManager {
            return instance ?: synchronized(this) {
                instance ?: TinyVocaManager(context.applicationContext).also { instance = it }
            }
        }

        fun stopIfInitialized(reason: String = "external_stop") {
            val active = instance ?: return
            try {
                safeStop(active, reason)
            } catch (_: Throwable) {}
        }

        private fun safeStop(active: TinyVocaManager, reason: String) {
            active.safeLog { Log.i(TAG, "Stopping TinyVoca playback ($reason)") }
            active.stop()
        }

        fun releaseIfInitialized(reason: String = "trim_memory") {
            instance?.unloadFromMemory(reason)
        }

        suspend fun releaseIfInitializedSafely(reason: String = "trim_memory") {
            instance?.unloadSafely(reason)
        }

        fun cleanTextForSpeech(raw: String): String {
            var t = raw
            t = t.replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
            t = t.replace(Regex("""```[\s\S]*?```"""), " Code block omitted. ")
            t = t.replace(Regex("""`([^`]+)`"""), "$1")
            t = t.replace(Regex("""https?://\S+"""), "")
            t = t.replace(Regex("""\$\$[\s\S]*?\$\$"""), " ")
            t = t.replace(Regex("""\$([^$]+)\$"""), "$1")
            t = t.replace(Regex("""[#*_~>]+"""), " ")
            t = t.replace(Regex("""\s+"""), " ").trim()
            return t
        }

        internal fun resolvePlaybackHighlightState(
            timeline: List<WordSampleSpan>,
            segments: List<PlaybackUtteranceSegment>,
            currentSample: Long,
            fallbackMessageId: String
        ): Pair<String, SpeechHighlightState?> {
            val span = SpeechTimelineBuilder.findWordAtSample(timeline, currentSample)
            val segment = SpeechTimelineBuilder.findSegmentAtSample(segments, currentSample)
            val activeUtteranceId = span?.utteranceId?.takeIf { it.isNotBlank() }
                ?: segment?.utteranceId?.takeIf { it.isNotBlank() }
                ?: fallbackMessageId
            val highlight = if (span != null && span.word.hasDisplaySpan) {
                SpeechHighlightState(
                    messageId = activeUtteranceId,
                    activeWordStart = span.word.displayStart,
                    activeWordEnd = span.word.displayEnd,
                    activeSentenceRange = span.sentenceRange,
                    wordIndex = span.word.wordIndex,
                    word = span.word.word
                )
            } else {
                null
            }
            return activeUtteranceId to highlight
        }

        internal fun resolveLatencyCompensatedSample(
            track: AudioTrack,
            timestamp: AudioTimestamp,
            headFrames: Long,
            previousSample: Long,
            clockTracker: PlaybackClockTracker? = null
        ): Long {
            val hasTs = runCatching { track.getTimestamp(timestamp) }.getOrDefault(false)
            if (clockTracker != null) {
                return clockTracker.update(
                    hasTs = hasTs,
                    tsFramePosition = if (hasTs) timestamp.framePosition else -1L,
                    tsNanoTime = if (hasTs) timestamp.nanoTime else 0L,
                    headFrames = headFrames,
                    nowNanoTime = System.nanoTime()
                )
            }
            val single = PlaybackClockTracker(SAMPLE_RATE)
            val computed = single.update(
                hasTs = hasTs,
                tsFramePosition = if (hasTs) timestamp.framePosition else -1L,
                tsNanoTime = if (hasTs) timestamp.nanoTime else 0L,
                headFrames = headFrames,
                nowNanoTime = System.nanoTime()
            )
            return maxOf(previousSample, computed).coerceAtMost(headFrames.coerceAtLeast(0L))
        }

        internal fun floatToPeakLimitedPcm16(samples: FloatArray): ShortArray {
            if (samples.isEmpty()) return ShortArray(0)
            var peak = 0f
            for (s in samples) {
                val a = abs(s)
                if (a > peak) peak = a
            }
            val scale = if (peak > 0.99f) 0.99f / peak else 1f
            return ShortArray(samples.size) { i ->
                (samples[i] * scale * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }

        internal fun extractOutputs(
            outputNames: Set<String>,
            results: OrtSession.Result
        ): Pair<FloatArray, LongArray?> {
            val (audio, doubleDurations) = extractOutputsWithDoubleDurations(outputNames, results)
            val longDurations = doubleDurations?.let { arr -> LongArray(arr.size) { arr[it].roundToLong() } }
            return audio to longDurations
        }

        internal fun extractOutputsWithDoubleDurations(
            outputNames: Set<String>,
            results: OrtSession.Result
        ): Pair<FloatArray, DoubleArray?> {
            val audioName = outputNames.firstOrNull { it.equals("audio", ignoreCase = true) }
                ?: outputNames.firstOrNull()
                ?: error("TinyVoca ONNX model has no audio output tensor")
            val durationsName = outputNames.firstOrNull { it.equals("durations", ignoreCase = true) }

            val audioTensor = results.get(audioName).orElse(null) as? OnnxTensor
                ?: error("Missing audio OnnxTensor for '$audioName'")
            val audioBuf = audioTensor.floatBuffer
            val audioArr = FloatArray(audioBuf.remaining())
            audioBuf.get(audioArr)

            val durationsArr = durationsName?.let { name ->
                val durVal: OnnxValue? = results.get(name).orElse(null)
                val durTensor = durVal as? OnnxTensor ?: return@let null
                extractDurationsAsDoubleFromTensor(durTensor)
            }
            return audioArr to durationsArr
        }

        internal fun extractDurationsAsDoubleFromTensor(tensor: OnnxTensor): DoubleArray {
            tensor.longBuffer?.let { buf ->
                val arr = LongArray(buf.remaining())
                buf.get(arr)
                return DoubleArray(arr.size) { arr[it].toDouble() }
            }
            tensor.intBuffer?.let { buf ->
                val arr = IntArray(buf.remaining())
                buf.get(arr)
                return DoubleArray(arr.size) { arr[it].toDouble() }
            }
            tensor.floatBuffer?.let { buf ->
                val arr = FloatArray(buf.remaining())
                buf.get(arr)
                return DoubleArray(arr.size) { arr[it].toDouble() }
            }
            return DoubleArray(0)
        }

        internal fun extractDurationsFromTensor(tensor: OnnxTensor): LongArray {
            val d = extractDurationsAsDoubleFromTensor(tensor)
            return LongArray(d.size) { d[it].roundToLong() }
        }
    }
}

/**
 * Tracks latency-compensated AudioTrack hardware playback progress across HAL pre-roll
 * and transient mid-sentence `getTimestamp == false` glitches so spoken word highlights
 * never jump forward to the uncompensated HAL buffer write head.
 */
internal class PlaybackClockTracker(
    private val sampleRate: Int = SpeechTimelineBuilder.SAMPLE_RATE
) {
    var lastMonotonicSample: Long = 0L
        private set
    private var hasTimestamp = false
    private var lastTsFramePosition = 0L
    private var lastTsNanoTime = 0L
    private var smoothedLatencySamples = 0.0
    private var hasLatencyEstimate = false

    @Synchronized
    fun update(
        hasTs: Boolean,
        tsFramePosition: Long,
        tsNanoTime: Long,
        headFrames: Long,
        nowNanoTime: Long
    ): Long {
        val clampedHead = headFrames.coerceAtLeast(0L)
        if (hasTs && tsFramePosition >= 0L) {
            val observedLatency = (clampedHead - tsFramePosition).coerceAtLeast(0L)
            if (observedLatency <= sampleRate.toLong() * 3L) {
                smoothedLatencySamples = if (!hasLatencyEstimate) {
                    observedLatency.toDouble()
                } else {
                    smoothedLatencySamples * 0.8 + observedLatency.toDouble() * 0.2
                }
                hasLatencyEstimate = true
            }
            hasTimestamp = true
            lastTsFramePosition = tsFramePosition
            lastTsNanoTime = tsNanoTime

            val ageNs = (nowNanoTime - tsNanoTime).coerceIn(0L, MAX_TIMESTAMP_EXTRAPOLATION_NS)
            val extrapolated = tsFramePosition + ((ageNs * sampleRate.toLong()) / 1_000_000_000L)
            val candidate = extrapolated.coerceIn(0L, clampedHead)
            lastMonotonicSample = maxOf(lastMonotonicSample, candidate)
            return lastMonotonicSample
        }

        if (!hasTimestamp) {
            // Hold at 0 during initial AudioFlinger pre-roll until hardware presentation begins,
            // with an emulator safety-valve above FALLBACK_ASSUMED_LATENCY_SAMPLES.
            val candidate = if (clampedHead > FALLBACK_ASSUMED_LATENCY_SAMPLES) {
                clampedHead - FALLBACK_ASSUMED_LATENCY_SAMPLES
            } else {
                0L
            }
            lastMonotonicSample = maxOf(lastMonotonicSample, candidate)
            return lastMonotonicSample
        }

        val ageSinceAnchorNs = (nowNanoTime - lastTsNanoTime).coerceIn(0L, MAX_TIMESTAMP_EXTRAPOLATION_NS)
        val fromLastAnchor = lastTsFramePosition + ((ageSinceAnchorNs * sampleRate.toLong()) / 1_000_000_000L)
        val latencyFloorCap = if (hasLatencyEstimate) {
            (clampedHead - smoothedLatencySamples.roundToLong()).coerceAtLeast(0L)
        } else {
            (clampedHead - FALLBACK_ASSUMED_LATENCY_SAMPLES).coerceAtLeast(0L)
        }
        val candidate = minOf(fromLastAnchor, latencyFloorCap).coerceIn(0L, clampedHead)
        lastMonotonicSample = maxOf(lastMonotonicSample, candidate)
        return lastMonotonicSample
    }

    @Synchronized
    fun estimatedPipelineLatencyMs(): Long {
        val samples = if (hasLatencyEstimate) smoothedLatencySamples.roundToLong() else FALLBACK_ASSUMED_LATENCY_SAMPLES
        return ((samples * 1000L) / sampleRate.toLong()).coerceIn(40L, 1_000L)
    }

    companion object {
        const val MAX_TIMESTAMP_EXTRAPOLATION_NS = 150_000_000L // 150 ms cap
        const val FALLBACK_ASSUMED_LATENCY_SAMPLES = 4_800L // 200 ms @ 24 kHz
    }
}
