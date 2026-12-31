package com.shounak.localmeshai.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.utils.PortableModelBundle
import org.json.JSONArray
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer

/** One request at a time, including shutdown. CPU execution preserves the app's runtime ownership gate. */
internal class PortableTextEngine private constructor(private val file: File, private val format: ModelFormat, contextTokens: Int) : AutoCloseable {
    var contextTokens: Int = contextTokens
        private set
    private var tokenizer = 0L
    private var onnx: OrtSession? = null
    private var onnxDecoder: OnnxTextSession? = null
    private var tflite: Interpreter? = null
    private var tflitePlan: TfliteTextPlan? = null
    private var tfliteLogitsBuffer: ByteBuffer? = null
    private var lastTfliteSeqLen: Int = -1
    private var promptHasSpecialTokens = false
    private var turnStops: List<String> = emptyList()
    private val configJson by lazy {
        PortableModelBundle.json(File(file.parentFile, "config.json"))
    }
    private val tokenizerConfigJson by lazy {
        File(file.parentFile, "tokenizer_config.json").takeIf { it.isFile }?.let(PortableModelBundle::json)
            ?: org.json.JSONObject()
    }
    private val registeredPromptTokens by lazy {
        File(file.parentFile, "tokenizer.json").takeIf { it.isFile }
            ?.let { PortablePrompt.registeredTokens(PortableModelBundle.json(it)) }.orEmpty()
    }
    private val eos: Set<Int>
    @Volatile private var stopped = false
    private val lifecycle = kotlinx.coroutines.sync.Mutex()

    init {
        val generation = File(file.parentFile, "generation_config.json").takeIf { it.isFile }?.let(PortableModelBundle::json)
        eos = PortableModelBundle.eosTokens(configJson, generation)
    }

    companion object {
        fun open(file: File, format: ModelFormat, requestedContext: Int, cpuThreads: Int = 2): PortableTextEngine {
            if (format == ModelFormat.Onnx && com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isSingleGraphT2iPath(file.absolutePath)) {
                throw IllegalStateException("Single-graph MiniT2I image models must run via OnnxImageGenerator, not the ONNX text loader.")
            }
            val caps = PortableModelBundle.inspect(file, format)
            PortableModelBundle.runtimeRestriction(file, format)?.let { throw IllegalArgumentException(it.reason) }
            val engine = PortableTextEngine(file, format, minOf(caps.contextLength, requestedContext.coerceAtLeast(2)))
            try {
                val weights = if (format == ModelFormat.Safetensors) com.shounak.localmeshai.utils.PortableModelProfile.weights(file) else emptyArray()
                engine.tokenizer = CandleBridge.create(requireNotNull(file.parent), weights, engine.contextTokens)
                when (format) {
                    ModelFormat.Onnx -> {
                        val threads = cpuThreads.coerceIn(1, 6)
                        val env = OrtEnvironment.getEnvironment()
                        fun baseOptions() = OrtSession.SessionOptions().apply {
                            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                            setIntraOpNumThreads(threads)
                            setInterOpNumThreads(1)
                            setMemoryPatternOptimization(true)
                        }
                        val xnnOpts = baseOptions()
                        val loadedWithXnn = runCatching {
                            xnnOpts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                        }.isSuccess
                        engine.onnx = if (loadedWithXnn) {
                            try {
                                env.createSession(file.absolutePath, xnnOpts)
                            } catch (_: Throwable) {
                                baseOptions().use { fallbackOpts ->
                                    env.createSession(file.absolutePath, fallbackOpts)
                                }
                            } finally {
                                runCatching { xnnOpts.close() }
                            }
                        } else {
                            runCatching { xnnOpts.close() }
                            baseOptions().use { fallbackOpts ->
                                env.createSession(file.absolutePath, fallbackOpts)
                            }
                        }
                        val session = requireNotNull(engine.onnx)
                        engine.onnxDecoder = OnnxTextSession(session, PortableModelBundle.json(File(file.parentFile, "config.json")))
                    }
                    ModelFormat.TensorFlowLite -> {
                        val tfliteOptions = Interpreter.Options()
                            .setNumThreads(cpuThreads.coerceIn(1, 6))
                            .setUseXNNPACK(true)
                        engine.tflite = Interpreter(file, tfliteOptions)
                        val interpreter = requireNotNull(engine.tflite)
                        fun describe(tensor: org.tensorflow.lite.Tensor) = TfliteTextPlan.Tensor(
                            tensor.name(), tensor.shape(), tensor.shapeSignature().takeIf { it.isNotEmpty() } ?: tensor.shape(), tensor.dataType())
                        val config = PortableModelBundle.json(File(file.parentFile, "config.json"))
                        val plan = TfliteTextPlan((0 until interpreter.inputTensorCount).map { describe(interpreter.getInputTensor(it)) },
                            (0 until interpreter.outputTensorCount).map { describe(interpreter.getOutputTensor(it)) },
                            config.optString("model_type"), config.optInt("vocab_size"))
                        engine.tflitePlan = plan
                        plan.fixedSequence?.let { engine.contextTokens = minOf(engine.contextTokens, it) }
                    }
                    ModelFormat.Safetensors -> Unit
                    else -> error("Unsupported portable runtime")
                }
                return engine
            } catch (t: Throwable) {
                runCatching { engine.close() }.exceptionOrNull()?.let(t::addSuppressed)
                throw t
            }
        }
        internal fun tokenInputName(name: String): String = name.substringAfterLast('/').removePrefix("serving_default_").substringBefore(':')
    }

    fun stop() { stopped = true }

    private var promptTurns: List<Pair<String, String>> = emptyList()
    private var promptMemory = ""
    private var promptThinking = false

    fun renderPrompt(messages: List<Pair<String, String>>?, fallback: String, memory: String, thinking: Boolean = false): String {
        promptTurns = messages?.takeIf { it.isNotEmpty() } ?: listOf("user" to fallback)
        promptMemory = memory
        promptThinking = thinking
        val raw = messages?.takeIf { it.isNotEmpty() } ?: listOf("user" to fallback)
        val turns = if (memory.isNotBlank() && raw.none { it.first == "system" }) listOf("system" to memory) + raw else raw
        val override = configJson.optString("solus_prompt_format")
        val template = PortablePrompt.template(tokenizerConfigJson)
        if (override.isBlank() && !template.isNullOrBlank()) {
            fun special(name: String): String = when (val value = tokenizerConfigJson.opt(name)) {
                is String -> value
                is org.json.JSONObject -> value.optString("content")
                null -> ""
                else -> ""
            }
            val history = JSONArray().apply { turns.forEach { (role, content) -> put(org.json.JSONObject().put("role", role).put("content", content)) } }
            promptHasSpecialTokens = true
            turnStops = PortablePrompt.stopSequences(template)
            return LlamaCppEngine.nativeRenderPortableChat(template, history.toString(), special("bos_token"), special("eos_token"), thinking)
        }
        val promptFormat = PortablePrompt.fallbackFormat(configJson, tokenizerConfigJson, registeredPromptTokens)
        turnStops = PortablePrompt.stopSequences(promptFormat)
        promptHasSpecialTokens = promptFormat !in setOf("plain", "completion", "phi")
        return PortablePrompt.render(promptFormat, turns)
    }

    suspend fun generate(prompt: String, limit: Int, temperature: Float, topP: Float, topK: Int, onText: (String) -> Unit, onToken: (Int) -> Unit): String {
        lifecycle.lock()
        try {
            check(tokenizer != 0L) { "Model has been closed" }
            stopped = false
            CandleBridge.reset(tokenizer)
            onnxDecoder?.reset()
            fun encode(text: String) = if (promptHasSpecialTokens) CandleBridge.encodeRendered(tokenizer, text) else CandleBridge.encode(tokenizer, text)
            var lastMsgs: List<Pair<String, String>>? = null
            var lastPromptText: String? = null
            var lastRenderedPrompt = prompt
            var lastEncodedIds: IntArray? = null
            val enforced = PortableHistoryBudget.enforce(
                contextWindow = contextTokens,
                requestedOutputTokens = limit,
                messages = promptTurns,
                prompt = prompt,
                tokenCounter = { msgs, p ->
                    val rendered = if (msgs != null) renderPrompt(msgs, "", promptMemory, promptThinking) else p
                    val ids = encode(rendered)
                    lastMsgs = msgs
                    lastPromptText = p
                    lastRenderedPrompt = rendered
                    lastEncodedIds = ids
                    ids.size
                }
            )
            val fit = when (enforced) {
                is PortableHistoryBudget.BudgetResult.ExceedsContextLimit ->
                    throw ContextCapacityException(contextTokens, enforced.promptTokens, enforced.warningMessage)
                is PortableHistoryBudget.BudgetResult.Fit -> enforced
            }
            val cachedIds = lastEncodedIds
            val promptIds = if (cachedIds != null &&
                ((fit.messages != null && fit.messages == lastMsgs) || (fit.messages == null && fit.prompt == lastPromptText))
            ) {
                cachedIds
            } else {
                val finalPrompt = if (fit.messages != null) {
                    renderPrompt(fit.messages, "", promptMemory, promptThinking)
                } else {
                    fit.prompt
                }
                if (finalPrompt == lastRenderedPrompt && cachedIds != null) cachedIds else encode(finalPrompt)
            }
            val effectiveLimit = minOf(limit.coerceAtLeast(1), fit.outputReserve)
            if (promptIds.size + PortableHistoryBudget.MIN_OUTPUT_RESERVE > contextTokens) {
                throw ContextCapacityException(contextTokens, promptIds.size)
            }
            // Decoding omits registered special tokens, so stop single-token boundaries before decoding.
            val turnEos = eos + turnStops.mapNotNull { marker ->
                CandleBridge.encodeRendered(tokenizer, marker).singleOrNull()
            }
            return PortableTokenLoop.generate(promptIds, contextTokens, effectiveLimit, turnEos, { stopped },
                next = { tokens, step ->
                    val logits = when (format) {
                        ModelFormat.Safetensors -> CandleBridge.forward(tokenizer, if (step == 0) promptIds else intArrayOf(tokens.last()), if (step == 0) 0 else tokens.size - 1)
                        ModelFormat.Onnx -> requireNotNull(onnxDecoder).logits(tokens)
                        ModelFormat.TensorFlowLite -> tfliteLogits(tokens)
                        else -> error("Unsupported runtime")
                    }
                    sample(logits, temperature, topP, topK)
                }, decode = { CandleBridge.decode(tokenizer, it) }, onText = { delta ->
                    onText(delta)
                }, onToken = onToken, stopSequences = turnStops)
        } finally { onnxDecoder?.reset(); lifecycle.unlock() }
    }

    private fun tfliteLogits(tokens: List<Int>): FloatArray {
        val interpreter = requireNotNull(tflite)
        val plan = requireNotNull(tflitePlan)
        val sequence = plan.sequenceLength(tokens.size)
        var resized = false
        for (i in plan.inputs.indices) {
            if (plan.inputs[i].signature.any { it == -1 } && lastTfliteSeqLen != sequence) {
                interpreter.resizeInput(i, intArrayOf(1, sequence), true)
                resized = true
            }
        }
        if (resized || lastTfliteSeqLen < 0) {
            interpreter.allocateTensors()
            lastTfliteSeqLen = sequence
        }
        val inputs = Array<Any>(interpreter.inputTensorCount) { i -> plan.input(i, tokens, eos.firstOrNull() ?: 0) }
        val output = interpreter.getOutputTensor(plan.logitsIndex)
        val shape = output.shape()
        val offset = plan.logitsOffset(shape, tokens.size)
        require(output.dataType() == DataType.FLOAT32 && output.numBytes() in 4..(256 * 1024 * 1024)) { "Logits exceed the supported output size" }
        val neededBytes = output.numBytes()
        val cached = tfliteLogitsBuffer
        val buffer = if (cached != null && cached.capacity() >= neededBytes) {
            cached.clear()
            cached.limit(neededBytes)
            cached
        } else {
            ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder()).also { tfliteLogitsBuffer = it }
        }
        interpreter.runForMultipleInputsOutputs(inputs, mutableMapOf<Int, Any>(plan.logitsIndex to buffer))
        buffer.position(offset)
        return FloatArray(shape.last()) { buffer.float }
    }

    override fun close() {
        stopped = true
        // The caller's runtime gate waits for generation to finish before shutdown.
        check(lifecycle.tryLock()) { "Cannot close portable model during generation" }
        try {
            onnxDecoder?.close(); onnxDecoder = null
            onnx?.close(); onnx = null
            tflite?.close(); tflite = null
            tfliteLogitsBuffer = null
            if (tokenizer != 0L) { CandleBridge.close(tokenizer); tokenizer = 0L }
        } finally { lifecycle.unlock() }
    }

    internal fun sample(logits: FloatArray, temperature: Float, topP: Float, topK: Int): Int {
        return PortableSampler.sample(logits, temperature, topP, topK)
    }
}
