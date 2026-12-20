package com.shounak.localmeshai.ai.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.LongBuffer
import java.util.Locale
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
import org.json.JSONObject

/** Character tokenizer of a Meta MMS-TTS (VitsTokenizer) voice. */
class MmsTokenizer(
    private val vocab: Map<String, Long>,
    private val padId: Long,
    private val addBlank: Boolean,
    private val lowercase: Boolean
) {
    /** Ids for [text]: characters missing from the vocabulary are dropped, blanks interleaved if needed. */
    fun encode(text: String): LongArray {
        val normalized = if (lowercase) text.lowercase(Locale.ROOT) else text
        val ids = ArrayList<Long>(normalized.length)
        var i = 0
        while (i < normalized.length) {
            val cp = normalized.codePointAt(i)
            val ch = String(Character.toChars(cp))
            vocab[ch]?.let { ids.add(it) }
            i += Character.charCount(cp)
        }
        if (!addBlank) return ids.toLongArray()
        val out = LongArray(ids.size * 2 + 1) { padId }
        ids.forEachIndexed { index, id -> out[index * 2 + 1] = id }
        return out
    }

    companion object {
        fun parse(vocabJson: String, tokenizerConfigJson: String): MmsTokenizer {
            val vocabRoot = JSONObject(vocabJson)
            val vocab = HashMap<String, Long>(vocabRoot.length())
            val keys = vocabRoot.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                vocab[key] = vocabRoot.optLong(key)
            }
            require(vocab.isNotEmpty()) { "MMS vocab.json is empty." }
            val cfg = JSONObject(tokenizerConfigJson)
            val padToken = cfg.optString("pad_token", "")
            return MmsTokenizer(
                vocab = vocab,
                padId = vocab[padToken] ?: 0L,
                addBlank = cfg.optBoolean("add_blank", true),
                lowercase = cfg.optBoolean("normalize", true)
            )
        }
    }
}

/**
 * Meta MMS-TTS (VITS) ONNX voice. Like [PiperTtsEngine], the session loads on first use and is
 * released after [idleTimeoutMs] idle. Speed is applied by the player ([appliesSpeed] is false).
 */
class MmsTtsEngine(
    override val voiceDir: File,
    private val idleTimeoutMs: Long = PiperTtsEngine.IDLE_UNLOAD_DELAY_MS
) : OfflineVoiceEngine {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var session: OrtSession? = null
    @Volatile private var tokenizer: MmsTokenizer? = null
    private var sampleRate: Int = DEFAULT_SAMPLE_RATE
    private var idleJob: Job? = null

    override val isLoaded: Boolean
        get() = session != null

    override val appliesSpeed: Boolean = false

    override suspend fun synthesize(text: String, speed: Float, speakerId: Int): PiperAudio = mutex.withLock {
        idleJob?.cancel()
        idleJob = null
        try {
            val tok = ensureLoadedLocked()
            val activeSession = session ?: error("MMS session is not loaded")
            val parts = ArrayList<FloatArray>()
            for (sentence in PiperTtsEngine.splitSentences(text)) {
                currentCoroutineContext().ensureActive()
                val ids = tok.encode(sentence)
                if (ids.size < 3) continue
                parts.add(runInference(activeSession, ids))
            }
            PiperAudio(PiperTtsEngine.joinWithPauses(parts, sampleRate), sampleRate)
        } finally {
            scheduleIdleLocked()
        }
    }

    override suspend fun unload() {
        mutex.withLock {
            idleJob?.cancel()
            idleJob = null
            closeSessionLocked()
        }
    }

    private fun ensureLoadedLocked(): MmsTokenizer {
        val loaded = tokenizer
        if (session != null && loaded != null) return loaded

        val modelFile = File(voiceDir, MmsTtsVoices.MODEL_LOCAL_NAME)
        val vocabFile = File(voiceDir, MmsTtsVoices.VOCAB_LOCAL_NAME)
        val tokFile = File(voiceDir, MmsTtsVoices.TOKENIZER_CONFIG_LOCAL_NAME)
        require(modelFile.isFile && vocabFile.isFile && tokFile.isFile) { "MMS voice files are missing in ${voiceDir.name}" }
        val parsed = MmsTokenizer.parse(vocabFile.readText(), tokFile.readText())
        sampleRate = File(voiceDir, MmsTtsVoices.CONFIG_LOCAL_NAME).takeIf { it.isFile }?.let { file ->
            try {
                JSONObject(file.readText()).optInt("sampling_rate", DEFAULT_SAMPLE_RATE)
            } catch (_: Throwable) {
                DEFAULT_SAMPLE_RATE
            }
        }?.takeIf { it in 8_000..48_000 } ?: DEFAULT_SAMPLE_RATE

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
            session = env.createSession(modelFile.absolutePath, options)
        } finally {
            try {
                options.close()
            } catch (_: Throwable) {
            }
        }
        tokenizer = parsed
        return parsed
    }

    private fun runInference(activeSession: OrtSession, ids: LongArray): FloatArray {
        val env = OrtEnvironment.getEnvironment()
        val shape = longArrayOf(1L, ids.size.toLong())
        val tensors = LinkedHashMap<String, OnnxTensor>()
        try {
            tensors["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape)
            if ("attention_mask" in activeSession.inputNames) {
                tensors["attention_mask"] = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), shape)
            }
            activeSession.run(tensors).use { results ->
                val outputName = activeSession.outputNames.firstOrNull { it == "waveform" }
                    ?: activeSession.outputNames.first()
                val tensor = results.get(outputName).orElse(null) as? OnnxTensor
                    ?: error("MMS output '$outputName' is not a tensor")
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
        tokenizer = null
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 16_000
    }
}
