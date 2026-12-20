package com.shounak.localmeshai.ai.tools

import android.content.Context
import com.shounak.localmeshai.ai.SharedRequestCoordinator
import com.shounak.localmeshai.ai.image.ImageEngineKind
import com.shounak.localmeshai.ai.image.ImageModelSelection
import com.shounak.localmeshai.ai.image.OnnxImageGenerator
import com.shounak.localmeshai.ai.image.SelectedImageModel
import com.shounak.localmeshai.ai.image.StableDiffusionEngine
import com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator
import com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline
import com.shounak.localmeshai.models.state.T2iRamGate
import com.shounak.localmeshai.utils.DeviceUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Lets any chat model ask for an image. The tool only validates the request and queues it on [PendingImageQueue];
 * ChatViewModel generates it after the reply has finished, when the chat model can be released from memory.
 * Running an image engine inside the tool call would need the chat model resident, which 8 GB devices cannot afford.
 */
class ImageGenerationTool(context: Context) : ChatTool {
    private val appContext = context.applicationContext
    override val name: String = NAME
    override fun getToolDescriptionJsonString(): String = schemaJson()

    override fun execute(paramsJsonString: String): String {
        val installed = ImageModelSelection.installed(SharedRequestCoordinator.imageModelCandidates())
        val model = ImageModelSelection.resolveSelected(appContext, installed) ?: return NO_MODEL_MESSAGE
        val limits = ImageEngineLimits.of(model)
        val request = when (val parsed = ImageRequestParser.parse(paramsJsonString, limits)) {
            is ImageRequestParser.Result.Invalid -> return "Error: ${parsed.message}"
            is ImageRequestParser.Result.Ok -> parsed.request
        }
        val queued = PendingImageQueue.enqueue(PendingImageRequest(
            prompt = request.prompt,
            negativePrompt = request.negativePrompt,
            width = request.width,
            height = request.height,
            steps = request.steps,
            modelId = model.id
        ))
        if (!queued) return "Error: Images can only be queued during a chat reply in the app."
        return pendingResultJson(model.name, request.width, request.height, request.steps)
    }

    companion object {
        const val NAME = "generate_image"
        const val PENDING_MEDIA_KIND = "generated_image_pending"
        const val PENDING_MESSAGE = "The image will be generated right after this reply and shown below it. Do not describe it as already visible."
        const val MAX_PROMPT_CHARS = 1000
        const val NO_MODEL_MESSAGE = "No image model is installed. Install one from Model Manager → Image."
        const val DESCRIPTION = "Generate an image with the image model installed on this device and show it to the user in the chat. " +
            "Use it only when the user asks for a picture, illustration or image. " +
            "Write the prompt as a concise English visual description (subject, style, lighting, composition) even when the conversation is in another language, because image models understand English best. " +
            "The image is generated after your reply, so do not describe it as already visible."

        fun pendingResultJson(modelName: String, width: Int, height: Int, steps: Int?): String = JSONObject()
            .put("solus_skill_media", PENDING_MEDIA_KIND)
            .put("message", PENDING_MESSAGE)
            .put("model", modelName)
            .put("width", width)
            .put("height", height)
            .apply { steps?.let { put("steps", it) } }
            .toString()

        fun schemaJson(): String = JSONObject()
            .put("name", NAME)
            .put("description", DESCRIPTION)
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("prompt", JSONObject().put("type", "string").put("description",
                        "Concise English visual prompt: subject, style, lighting and composition. Up to $MAX_PROMPT_CHARS characters."))
                    .put("negative_prompt", JSONObject().put("type", "string").put("description",
                        "Optional things to avoid. Used only by engines that support it."))
                    .put("size", JSONObject().put("type", "string").put("description",
                        "Output size as WIDTHxHEIGHT. Default 512x512. Use a size the installed model supports, typically 256x256, 384x384 or 512x512.")
                        .put("default", "512x512"))
                    .put("steps", JSONObject().put("type", "integer").put("description",
                        "Optional number of diffusion steps. Clamped to the installed model's allowed range.")))
                .put("required", JSONArray().put("prompt"))
                .put("additionalProperties", false))
            .toString()
    }
}

/** One image request accepted during a reply. [modelId] is resolved again when the queue is drained. */
internal data class PendingImageRequest(
    val prompt: String,
    val negativePrompt: String,
    val width: Int,
    val height: Int,
    val steps: Int?,
    val modelId: String
)

/**
 * Requests accepted while one chat reply runs. ChatViewModel opens it when the reply starts, drains it when the reply
 * ends, and cancels it on user stop. Requests are refused outside an open reply (for example from the local API).
 */
internal object PendingImageQueue {
    const val MAX_PER_REPLY = 4
    private val lock = Any()
    private var openSessionId: String? = null
    private var cancelled = false
    private val items = mutableListOf<PendingImageRequest>()

    fun open(sessionId: String) = synchronized(lock) {
        openSessionId = sessionId
        cancelled = false
        items.clear()
    }

    fun enqueue(request: PendingImageRequest): Boolean = synchronized(lock) {
        if (openSessionId == null || cancelled || items.size >= MAX_PER_REPLY) return false
        items.add(request)
        true
    }

    /** Ends the reply: returns its requests unless the user stopped it, and stops accepting. */
    fun close(sessionId: String): List<PendingImageRequest> = synchronized(lock) {
        val result = if (openSessionId == sessionId && !cancelled) items.toList() else emptyList()
        openSessionId = null
        cancelled = false
        items.clear()
        result
    }

    /** User pressed stop: queued requests are dropped and new ones refused until the next [open]. */
    fun cancelAll() = synchronized(lock) {
        cancelled = true
        items.clear()
    }
}

/** Memory guard shared with the composer image path: the absolute RAM floor for ONNX and Bonsai. */
internal object ImageMemoryPolicy {
    const val LOW_RAM_MESSAGE = "Image generation on this device needs at least 8 GB of RAM."

    fun refusal(totalRamGiB: Double, enforceRamFloor: Boolean): String? =
        if (enforceRamFloor && totalRamGiB < T2iRamGate.MIN_TOTAL_RAM_GIB) LOW_RAM_MESSAGE else null
}

/** Result of one engine run. [steps] is null for engines without a step input. */
internal data class ImageRunResult(
    val imagePath: String,
    val modelName: String,
    val width: Int,
    val height: Int,
    val steps: Int?,
    val seed: Long,
    val elapsedMs: Long
)

/**
 * Runs one queued request on the image engine of its model. Called by ChatViewModel after the chat model is released.
 * Cancellation is handled by the caller through the engines' cancel calls, as for the composer image path.
 */
internal object ImageEngineRunner {
    suspend fun run(
        context: Context,
        model: SelectedImageModel,
        request: ImageRequest,
        onProgress: (stage: String, step: Int, totalSteps: Int) -> Unit
    ): ImageRunResult {
        ImageMemoryPolicy.refusal(DeviceUtils.getTotalRamGB(context), enforceRamFloor = model.engine != ImageEngineKind.StableDiffusion)
            ?.let { throw IllegalStateException(it) }
        val outputDir = File(context.cacheDir, "generated_images").apply { mkdirs() }
        fun savePng(bytes: ByteArray): String = File(outputDir, "generated_${UUID.randomUUID()}.png")
            .also { it.writeBytes(bytes) }.absolutePath
        return withContext(Dispatchers.IO) {
            when (model.engine) {
                ImageEngineKind.StableDiffusion -> {
                    val sd = requireNotNull(model.sd)
                    val engine = StableDiffusionEngine.getInstance(context)
                    try {
                        val result = engine.generate(
                            modelId = sd.id,
                            modelName = sd.name,
                            modelPath = sd.modelFile.absolutePath,
                            prompt = request.prompt,
                            negativePrompt = request.negativePrompt,
                            width = request.width,
                            height = request.height,
                            steps = request.steps ?: sd.defaults.steps,
                            cfgScale = sd.defaults.cfgScale,
                            sampleMethod = sd.defaults.sampler,
                            seed = -1L,
                            vaeTiling = true,
                            onStageChanged = { stage -> onProgress(stage, 0, 0) },
                            onStepProgress = { stage, step, total, _ -> onProgress(stage, step, total) },
                            savePng = { bytes, _ -> savePng(bytes) }
                        )
                        ImageRunResult(result.imagePath, model.name, result.width, result.height, result.steps, result.seed, result.elapsedMs)
                    } finally {
                        // The chat model reloads lazily on its next turn; do not keep diffusion weights resident meanwhile.
                        engine.unload()
                    }
                }
                ImageEngineKind.OnnxT2i -> {
                    val result = OnnxImageGenerator.getInstance(context).generate(
                        model = requireNotNull(model.onnx),
                        prompt = request.prompt,
                        seed = OnnxImageGenerator.nextRandomSeed(),
                        releaseAfterGeneration = true,
                        onStageChanged = { stage -> onProgress(stage, 0, 0) },
                        savePng = { bytes, _ -> savePng(bytes) }
                    )
                    ImageRunResult(result.imagePath, model.name, result.width, result.height, null, result.seed, result.elapsedMs)
                }
                ImageEngineKind.Bonsai -> {
                    val bonsai = requireNotNull(model.bonsai)
                    val (ramOk, ramMessage) = DeviceUtils.checkBonsaiAvailableRam(context, request.width)
                    if (!ramOk) throw IllegalStateException(ramMessage)
                    val steps = request.steps ?: ImageEngineLimits.BONSAI_DEFAULT_STEPS
                    val result = BonsaiImageGenerator.getInstance(context).generate(
                        model = bonsai,
                        prompt = request.prompt,
                        seed = OnnxImageGenerator.nextRandomSeed(),
                        size = request.width,
                        steps = steps,
                        outputDir = File(context.cacheDir, "bonsai_out").apply { mkdirs() }
                    ) { stage ->
                        if (stage is BonsaiPipeline.Progress.Step) onProgress("Denoising step ${stage.k}/${stage.steps}", stage.k, stage.steps)
                    }
                    ImageRunResult(result.imageFile.absolutePath, model.name, result.width, result.height, steps, result.seed, result.elapsedMs)
                }
            }
        }
    }
}

/** Parameters after validation. [steps] is null when the engine has no step count. */
internal data class ImageRequest(
    val prompt: String,
    val negativePrompt: String,
    val width: Int,
    val height: Int,
    val steps: Int?
)

/** What one engine accepts. Sizes are "WIDTHxHEIGHT" labels. */
internal data class ImageEngineLimits(
    val sizes: List<String>,
    val defaultSize: String,
    val steps: IntRange?,
    val defaultSteps: Int,
    val supportsNegativePrompt: Boolean
) {
    companion object {
        const val BONSAI_DEFAULT_STEPS = 4
        private val BONSAI_STEPS = 1..8
        private val STABLE_DIFFUSION_SIZES = listOf("256x256", "384x384", "512x512")

        fun of(model: SelectedImageModel): ImageEngineLimits = when (model.engine) {
            ImageEngineKind.StableDiffusion -> {
                val defaults = requireNotNull(model.sd).defaults
                ImageEngineLimits(
                    sizes = STABLE_DIFFUSION_SIZES,
                    defaultSize = "512x512",
                    steps = defaults.minSteps..defaults.maxSteps,
                    defaultSteps = defaults.steps,
                    supportsNegativePrompt = true
                )
            }
            ImageEngineKind.OnnxT2i -> {
                // The exported graph has a fixed output size and no step input.
                val graph = requireNotNull(model.onnx).graphSpec
                val label = "${graph.imageWidth}x${graph.imageHeight}"
                ImageEngineLimits(listOf(label), label, steps = null, defaultSteps = 1, supportsNegativePrompt = false)
            }
            ImageEngineKind.Bonsai -> {
                val ready = requireNotNull(model.bonsai).readySizes
                val sizes = buildList {
                    if (256 in ready) add("256x256")
                    if (512 in ready) add("512x512")
                }
                ImageEngineLimits(
                    sizes = sizes,
                    defaultSize = if ("512x512" in sizes) "512x512" else sizes.first(),
                    steps = BONSAI_STEPS,
                    defaultSteps = BONSAI_DEFAULT_STEPS,
                    supportsNegativePrompt = false
                )
            }
        }
    }
}

/** Validates tool arguments. Steps are clamped to the engine range; unsupported sizes are rejected with the list. */
internal object ImageRequestParser {
    sealed interface Result {
        data class Ok(val request: ImageRequest) : Result
        data class Invalid(val message: String) : Result
    }

    private val sizePattern = Regex("""^\s*(\d{2,4})\s*[xX×*]\s*(\d{2,4})\s*$""")

    fun parse(paramsJson: String, limits: ImageEngineLimits): Result {
        val args = try { JSONObject(paramsJson) } catch (_: JSONException) { return Result.Invalid("Invalid JSON arguments") }
        val prompt = (args.opt("prompt") as? String)?.trim() ?: return Result.Invalid("prompt must be a string")
        if (prompt.isBlank()) return Result.Invalid("prompt cannot be blank")
        if (prompt.length > ImageGenerationTool.MAX_PROMPT_CHARS) {
            return Result.Invalid("prompt exceeds ${ImageGenerationTool.MAX_PROMPT_CHARS} characters")
        }
        val negative = when (val raw = args.opt("negative_prompt")) {
            null, JSONObject.NULL -> ""
            is String -> raw.trim().take(ImageGenerationTool.MAX_PROMPT_CHARS)
            else -> return Result.Invalid("negative_prompt must be a string")
        }
        val size = when (val raw = args.opt("size")) {
            null, JSONObject.NULL -> limits.defaultSize
            is String -> sizePattern.matchEntire(raw)
                ?.let { "${it.groupValues[1].toInt()}x${it.groupValues[2].toInt()}" }
                ?: return Result.Invalid("size must look like 512x512")
            else -> return Result.Invalid("size must be a string")
        }
        if (size !in limits.sizes) {
            return Result.Invalid("size $size is not supported by the installed image model. Supported sizes: ${limits.sizes.joinToString()}")
        }
        val steps = limits.steps?.let { range ->
            val requested = when (val raw = args.opt("steps")) {
                null, JSONObject.NULL -> limits.defaultSteps
                is Number -> raw.toDouble().takeIf { it.isFinite() }?.roundToInt()
                    ?: return Result.Invalid("steps must be a whole number")
                is String -> raw.trim().toIntOrNull() ?: return Result.Invalid("steps must be a whole number")
                else -> return Result.Invalid("steps must be a whole number")
            }
            requested.coerceIn(range.first, range.last)
        }
        val (width, height) = size.split('x').map { it.toInt() }
        return Result.Ok(ImageRequest(prompt, negative, width, height, steps))
    }
}
