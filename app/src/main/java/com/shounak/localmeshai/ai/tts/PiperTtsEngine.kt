package com.shounak.localmeshai.ai.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.shounak.localmeshai.ai.voice.VoiceModelCatalog
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Float PCM in [-1, 1] with the rate it was generated at. */
class PiperAudio(val samples: FloatArray, val sampleRate: Int)

/**
 * Piper (VITS) ONNX text-to-speech for one installed voice directory.
 *
 * The ONNX session loads lazily on the first [synthesize] call and is released after
 * [idleTimeoutMs] without use, so an unused Piper voice costs no RAM. Inference takes the
 * phoneme ids produced by [SpanishPhonemizer] and the voice's `phoneme_id_map`.
 */
class PiperTtsEngine(
    override val voiceDir: File,
    private val idleTimeoutMs: Long = IDLE_UNLOAD_DELAY_MS
) : OfflineVoiceEngine {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var session: OrtSession? = null
    @Volatile private var config: PiperVoiceConfig? = null
    private var idleJob: Job? = null

    override val isLoaded: Boolean
        get() = session != null

    override val appliesSpeed: Boolean = true

    /**
     * Synthesizes [text] sentence by sentence. [speed] above 1 shortens the speech.
     * [speakerId] picks the speaker of a multi-speaker voice and is ignored by single-speaker voices.
     * Cancellation is honored between sentences; a running ONNX call finishes first.
     */
    override suspend fun synthesize(text: String, speed: Float, speakerId: Int): PiperAudio = mutex.withLock {
        idleJob?.cancel()
        idleJob = null
        try {
            val cfg = ensureLoadedLocked()
            val activeSession = session ?: error("Piper session is not loaded")
            val lengthScale = (cfg.lengthScale / speed.coerceIn(0.5f, 2.5f)).coerceIn(0.2f, 5f)
            val sid = speakerId.coerceIn(0, (cfg.numSpeakers - 1).coerceAtLeast(0)).toLong()
            val parts = ArrayList<FloatArray>()
            for (sentence in splitSentences(text)) {
                currentCoroutineContext().ensureActive()
                val phonemes = phonemizerFor(cfg).invoke(sentence)
                val ids = PiperPhonemeEncoder.encode(phonemes, cfg.phonemeIdMap)
                if (ids.size <= 2) continue
                parts.add(runInference(activeSession, cfg, ids, lengthScale, sid))
            }
            PiperAudio(joinWithPauses(parts, cfg.sampleRate), cfg.sampleRate)
        } finally {
            scheduleIdleLocked()
        }
    }

    /** Releases the session now. Waits for an in-flight synthesis to finish first. */
    override suspend fun unload() {
        mutex.withLock {
            idleJob?.cancel()
            idleJob = null
            closeSessionLocked()
        }
    }

    private fun ensureLoadedLocked(): PiperVoiceConfig {
        val loadedConfig = config
        if (session != null && loadedConfig != null) return loadedConfig

        val onnxFile = File(voiceDir, VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME)
        val configFile = File(voiceDir, VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME)
        require(onnxFile.isFile && configFile.isFile) { "Piper voice files are missing in ${voiceDir.name}" }
        val parsed = PiperVoiceConfig.parse(configFile.readText())

        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
            try {
                addXnnpack(mapOf("intra_op_num_threads" to "2"))
            } catch (_: Throwable) {
                // XNNPACK is optional; the default CPU provider is used when it is unavailable.
            }
        }
        try {
            session = env.createSession(onnxFile.absolutePath, options)
        } finally {
            try {
                options.close()
            } catch (_: Throwable) {
            }
        }
        config = parsed
        return parsed
    }

    private fun runInference(
        activeSession: OrtSession,
        cfg: PiperVoiceConfig,
        ids: LongArray,
        lengthScale: Float,
        sid: Long = 0L
    ): FloatArray {
        val env = OrtEnvironment.getEnvironment()
        val tensors = LinkedHashMap<String, OnnxTensor>(4)
        try {
            tensors["input"] = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(ids),
                longArrayOf(1L, ids.size.toLong())
            )
            tensors["input_lengths"] = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(ids.size.toLong())),
                longArrayOf(1L)
            )
            tensors["scales"] = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(floatArrayOf(cfg.noiseScale, lengthScale, cfg.noiseW)),
                longArrayOf(3L)
            )
            if ("sid" in activeSession.inputNames) {
                tensors["sid"] = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(sid)),
                    longArrayOf(1L)
                )
            }
            activeSession.run(tensors).use { results ->
                val outputName = activeSession.outputNames.first()
                val tensor = results.get(outputName).orElse(null) as? OnnxTensor
                    ?: error("Piper output '$outputName' is not a tensor")
                val buffer = tensor.floatBuffer
                val samples = FloatArray(buffer.remaining())
                buffer.get(samples)
                return samples
            }
        } finally {
            for (tensor in tensors.values) {
                try {
                    tensor.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun scheduleIdleLocked() {
        if (idleTimeoutMs <= 0L) return
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleTimeoutMs)
            mutex.withLock { closeSessionLocked() }
        }
    }

    private fun closeSessionLocked() {
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
        config = null
    }

    companion object {
        const val IDLE_UNLOAD_DELAY_MS = 60_000L

        /** Italian voices (espeak voice "it") use [ItalianPhonemizer]; everything else is Spanish. */
        internal fun phonemizerFor(cfg: PiperVoiceConfig): (String) -> String =
            if (cfg.espeakVoice.lowercase().startsWith("it")) ItalianPhonemizer::phonemize else SpanishPhonemizer::phonemize
        private const val MAX_SENTENCE_CHARS = 400
        private val SENTENCE_BREAK = Regex("(?<=[.!?;:])\\s+")

        /** Splits on sentence punctuation so each ONNX run stays short. */
        internal fun splitSentences(text: String): List<String> =
            text.split(SENTENCE_BREAK)
                .flatMap { piece ->
                    piece.trim().chunked(MAX_SENTENCE_CHARS)
                }
                .map { it.trim() }
                .filter { it.isNotEmpty() }

        /** Concatenates clips with a short pause between them. */
        internal fun joinWithPauses(parts: List<FloatArray>, sampleRate: Int): FloatArray {
            if (parts.isEmpty()) return FloatArray(0)
            if (parts.size == 1) return parts[0]
            val pause = sampleRate / 6
            val total = parts.sumOf { it.size } + pause * (parts.size - 1)
            val out = FloatArray(total)
            var position = 0
            parts.forEachIndexed { index, clip ->
                clip.copyInto(out, position)
                position += clip.size
                if (index < parts.lastIndex) position += pause
            }
            return out
        }
    }
}
