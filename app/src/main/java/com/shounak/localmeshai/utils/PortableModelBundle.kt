package com.shounak.localmeshai.utils

import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.models.ModelFormat
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The supported causal-LM contract is deliberately explicit; a file extension is not a task. */
internal object PortableModelBundle {
    private const val MAX_JSON = 32L * 1024 * 1024
    fun format(name: String): ModelFormat? = when (name.substringAfterLast('.').lowercase()) {
        "onnx" -> ModelFormat.Onnx
        "tflite" -> ModelFormat.TensorFlowLite
        "safetensors" -> ModelFormat.Safetensors
        else -> null
    }

    fun json(file: File): JSONObject {
        require(file.isFile && file.length() in 2..MAX_JSON) { "Missing or oversized ${file.name}" }
        return JSONObject(file.readText())
    }

    /** One metadata contract for import and inference. JSON null means absent. */
    fun eosTokens(config: JSONObject, generation: JSONObject? = null): Set<Int> {
        val value = listOf(generation, config, config.optJSONObject("text_config"))
            .firstNotNullOfOrNull { it?.opt("eos_token_id")?.takeUnless { v -> v == JSONObject.NULL } }
        requireNotNull(value) { "Missing eos_token_id in config.json, text_config or generation_config.json; import the complete model configuration" }
        fun token(v: Any?): Int {
            require(v is Number && v.toDouble().isFinite() && v.toDouble() >= 0 &&
                v.toDouble() <= Int.MAX_VALUE && v.toDouble() == v.toInt().toDouble()) { "Invalid eos_token_id" }
            return v.toInt()
        }
        val result = if (value is org.json.JSONArray) (0 until value.length()).map { token(value.get(it)) }.toSet()
            else setOf(token(value))
        require(result.isNotEmpty()) { "Invalid eos_token_id: empty array" }
        return result
    }

    fun inspect(primary: File, expected: ModelFormat, companions: Map<String, File> = emptyMap(), logicalName: String = primary.name): ModelCapabilities {
        require(format(logicalName) == expected && primary.isFile && primary.length() > 8) { "Invalid model artifact" }
        val dir = requireNotNull(primary.parentFile)
        fun companion(name: String) = companions[name] ?: File(dir, name)
        val pipelineFile = companion("model_index.json")
        val pipeline = pipelineFile.takeIf { it.isFile }?.let(::json)
        val tflite = if (expected == ModelFormat.TensorFlowLite) TfliteExportInspector.file(primary) else null
        val configFile = companion("config.json")
        val isMiniT2iFile = primary.name.equals("minit2i.onnx", ignoreCase = true) ||
            logicalName.substringAfterLast('/').equals("minit2i.onnx", ignoreCase = true)
        if (expected == ModelFormat.Onnx && pipeline == null && (!configFile.isFile || isMiniT2iFile)) {
            val t2iSpec = OnnxBundleValidation.inspectSingleGraphT2i(primary)
                ?: if (isMiniT2iFile) com.shounak.localmeshai.ai.image.OnnxT2iCatalog.defaultMiniT2iGraphSpec() else null
            if (t2iSpec != null) {
                OnnxBundleValidation.validate(primary, companions, logicalPath = logicalName)
                val vocabFile = companion("vocab.json")
                val tokenizerFile = companion("tokenizer.json")
                if (!vocabFile.isFile && !tokenizerFile.isFile) {
                    throw MissingModelFilesException("Single-graph ONNX T2I requires vocab.json or tokenizer.json alongside the .onnx weights.")
                }
                if (vocabFile.isFile) {
                    require(vocabFile.length() in 16..MAX_JSON) { "Invalid vocab.json" }
                } else {
                    require(tokenizerFile.length() in 16..MAX_JSON) { "Invalid tokenizer.json" }
                }
                return ModelCapabilities(
                    supportsText = false,
                    supportsVision = false,
                    supportsAudio = false,
                    task = com.shounak.localmeshai.models.ModelTask.ImageGeneration,
                    chatTemplate = null,
                    contextLength = t2iSpec.sequenceLength
                )
            }
        }
        val config = configFile.takeIf { it.isFile }?.let(::json) ?: tflite?.config ?: JSONObject()
        tflite?.check(config)
        val task = PortableModelProfile.task(config, pipeline)
        val context = config.optInt("max_position_embeddings", config.optInt("n_positions", 2048))
        require(context in 2..1_048_576) { "Invalid model context length" }
        if (task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition && PortableModelProfile.isCtc(config)) {
            require(json(companion("vocab.json")).length() > 0) { "CTC speech recognition needs vocab.json" }
        } else if (task == com.shounak.localmeshai.models.ModelTask.Chat || task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition || task == com.shounak.localmeshai.models.ModelTask.VisionLanguage) {
            val tokenizerFile = companion("tokenizer.json")
            if (tokenizerFile.isFile) {
                val tokenizer = json(tokenizerFile)
                val vocab = tokenizer.getJSONObject("model").opt("vocab")
                require((vocab is JSONObject && vocab.length() > 0) || (vocab is org.json.JSONArray && vocab.length() > 0)) { "tokenizer.json must contain a nonempty Hugging Face vocabulary" }
            } else {
                if (!companion("vocab.json").isFile || !companion("merges.txt").isFile) {
                    throw MissingModelFilesException("tokenizer.json or BPE vocab.json and merges.txt were not found. The model weights are kept. Retry to fetch companion files, or import the tokenizer supplied by the model author together with the weights.")
                }
                require(config.optString("model_type") == "gpt2") {
                    "This model requires tokenizer.json; generic BPE fallback is supported only for GPT-2."
                }
                require(json(companion("vocab.json")).length() > 0) { "Empty BPE vocabulary" }
            }
            val generation = companion("generation_config.json").takeIf { it.isFile }?.let(::json)
            eosTokens(config, generation)
        }
        require(config.optString("solus_prompt_format") in setOf("", "chatml", "plain", "llama2", "llama3", "gemma", "phi3", "phi", "mistral", "completion")) { "Unsupported solus_prompt_format" }
        when (expected) {
            ModelFormat.Safetensors -> {
                val indexFile = companion("model.safetensors.index.json")
                require(pipeline != null || companions.keys.count { format(it) == ModelFormat.Safetensors } <= 1 || indexFile.isFile) {
                    "Missing model.safetensors.index.json for the downloaded weight shards"
                }
                val files = if (pipeline != null) {
                    companions.filterKeys { format(it) == ModelFormat.Safetensors }.values.toList().ifEmpty { listOf(primary) }
                } else if (indexFile.exists()) {
                    val map = json(indexFile).getJSONObject("weight_map")
                    require(map.length() > 0)
                    map.keys().asSequence().map { map.getString(it) }.distinct().map { name ->
                        require(File(name).name == name && !name.contains('\\') && !name.contains('/')) { "Invalid weight shard path" }
                        companion(name)
                    }.toList()
                } else listOf(primary)
                require(primary in files) { "Selected weights are not referenced by the safetensors index" }
                files.forEach(::validateSafetensors)
            }
            ModelFormat.TensorFlowLite -> RandomAccessFile(primary, "r").use {
                val header = ByteArray(8); it.readFully(header)
                require(String(header, 4, 4, Charsets.US_ASCII) == "TFL3") { "Invalid TensorFlow Lite header" }
            }
            ModelFormat.Onnx -> {
                OnnxBundleValidation.validate(primary, companions, logicalPath = logicalName)
                companions.filterKeys { it.endsWith(".onnx", true) }.forEach { (name, file) ->
                    if (file != primary) OnnxBundleValidation.validate(file, companions, logicalPath = name)
                }
            }
            else -> error("Not a portable model")
        }
        val template = if (task in setOf(com.shounak.localmeshai.models.ModelTask.Chat, com.shounak.localmeshai.models.ModelTask.VisionLanguage)) {
            companion("tokenizer_config.json").takeIf { it.isFile }?.let(::json)?.let(com.shounak.localmeshai.ai.PortablePrompt::template)
        } else null
        return ModelCapabilities(supportsText = task == com.shounak.localmeshai.models.ModelTask.Chat,
            supportsVision = task in setOf(com.shounak.localmeshai.models.ModelTask.ImageClassification, com.shounak.localmeshai.models.ModelTask.VisionLanguage),
            supportsAudio = task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition,
            task = task, chatTemplate = template, contextLength = context)
    }

    fun runtimeRestriction(primary: File, expected: ModelFormat, companions: Map<String, File> = emptyMap()): com.shounak.localmeshai.models.LoadRestriction? {
        fun file(name: String) = companions[name] ?: File(primary.parentFile, name)
        val configFile = file("config.json")
        val pipelineFile = file("model_index.json")
        val isMiniT2iFile = primary.name.equals("minit2i.onnx", ignoreCase = true)
        if (expected == ModelFormat.Onnx && !pipelineFile.isFile && (!configFile.isFile || isMiniT2iFile)) {
            val t2iSpec = OnnxBundleValidation.inspectSingleGraphT2i(primary)
                ?: if (isMiniT2iFile) com.shounak.localmeshai.ai.image.OnnxT2iCatalog.defaultMiniT2iGraphSpec() else null
            if (t2iSpec != null) {
                if (!file("vocab.json").isFile && !file("tokenizer.json").isFile) {
                    return com.shounak.localmeshai.models.LoadRestriction(
                        "Single-graph ONNX image model is missing vocab.json or tokenizer.json.",
                        com.shounak.localmeshai.models.LoadRestrictionCategory.RuntimeIncompatibility
                    )
                }
                return null
            }
        }
        val config = configFile.takeIf { it.isFile }?.let(::json)
            ?: if (expected == ModelFormat.TensorFlowLite) TfliteExportInspector.file(primary).config ?: JSONObject() else JSONObject()
        val pipeline = pipelineFile.takeIf { it.isFile }?.let(::json)
        val task = PortableModelProfile.task(config, pipeline)
        return metadataRestriction(expected, config, pipeline, { file(it).isFile }, { json(file(it)) })
    }

    internal fun metadataRestriction(expected: ModelFormat, config: JSONObject, pipeline: JSONObject?,
        exists: (String) -> Boolean, readJson: (String) -> JSONObject): com.shounak.localmeshai.models.LoadRestriction? {
        val task = PortableModelProfile.task(config, pipeline)
        val architecture = config.optString("model_type").takeIf { it.isNotBlank() } ?: "unknown"
        val declaredArchs = config.optJSONArray("architectures")?.let { arr ->
            (0 until arr.length()).mapNotNull { idx -> arr.optString(idx).takeIf { it.isNotBlank() } }
        }.orEmpty()
        val hasDeclaredMetadata = architecture != "unknown" || declaredArchs.isNotEmpty()
        val reason = when {
            task == com.shounak.localmeshai.models.ModelTask.Unknown && hasDeclaredMetadata -> {
                val archDetail = if (declaredArchs.isNotEmpty()) " (${declaredArchs.joinToString()})" else ""
                "Unsupported model architecture '$architecture'$archDetail from config.json. Solus cannot run raw $expected checkpoints for this architecture directly—use a GGUF or LiteRT (.task/.litertlm) build instead."
            }
            task == com.shounak.localmeshai.models.ModelTask.Unknown -> "Imported model has no supported task/architecture metadata. Supply its complete configuration and processing assets; weights alone are not an executable pipeline."
            expected == ModelFormat.TensorFlowLite && task == com.shounak.localmeshai.models.ModelTask.ImageGeneration -> "TFLite diffusion requires a separate component-pipeline adapter."
            expected == ModelFormat.TensorFlowLite && task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition && !PortableModelProfile.isCtc(config) -> "TFLite speech currently requires a CTC waveform-to-logits export with vocab.json."
            expected == ModelFormat.Safetensors && task == com.shounak.localmeshai.models.ModelTask.VisionLanguage && (architecture != "paligemma" || config.optJSONObject("text_config")?.optString("model_type", "gemma") != "gemma") -> "Safetensors image questions currently require original PaLiGemma (Gemma + SigLIP); this vision-language architecture needs its own adapter."
            expected == ModelFormat.Safetensors && task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition && architecture != "whisper" -> "Safetensors speech currently requires Whisper; this audio architecture needs its own adapter."
            expected == ModelFormat.Safetensors && task == com.shounak.localmeshai.models.ModelTask.Chat && architecture !in PortableModelProfile.textArchitectures -> "Safetensors architecture '$architecture' (from config.json \"model_type\") needs its own inference adapter. Supported text families: ${PortableModelProfile.textArchitectures.joinToString()}."
            expected == ModelFormat.Safetensors && task == com.shounak.localmeshai.models.ModelTask.ImageClassification && architecture != "vit" -> "Safetensors image classification currently requires the ViT architecture; '$architecture' needs its own adapter."
            task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition && !PortableModelProfile.isCtc(config) && !exists("tokenizer.json") -> "Whisper needs a complete tokenizer.json including its language and task special tokens."
            task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition && !PortableModelProfile.isCtc(config) && expected == ModelFormat.Onnx &&
                listOf("encoder_model.onnx", "decoder_model.onnx").any { !exists(it) && !exists("onnx/$it") } -> "Whisper ONNX needs both encoder_model.onnx and the no-cache decoder_model.onnx with its tokenizer and configuration."
            expected == ModelFormat.Safetensors && config.has("quantization_config") && !config.isNull("quantization_config") -> "Imported prequantized safetensors layout needs a quantization-specific adapter."
            expected == ModelFormat.Safetensors && !config.isNull("rope_scaling") && architecture != "llama" -> "Imported scaled RoPE checkpoint cannot run in this architecture adapter."
            task == com.shounak.localmeshai.models.ModelTask.ImageGeneration && expected == ModelFormat.Safetensors &&
                listOf("text_encoder/config.json", "text_encoder/model.safetensors", "unet/diffusion_pytorch_model.safetensors", "vae/diffusion_pytorch_model.safetensors").any { name ->
                    !exists(name) && !exists(name.replace("/", "--"))
                } -> "Imported diffusion weights need the complete text_encoder, unet, vae and tokenizer folders. Import the whole Diffusers pipeline, or use a stable-diffusion.cpp compatible .gguf conversion (Flux/Krea-class GGUF models also need their VAE, CLIP and T5 files in the same folder)."
            task == com.shounak.localmeshai.models.ModelTask.ImageGeneration && pipeline?.optString("_class_name") !in setOf("StableDiffusionPipeline", "OnnxStableDiffusionPipeline", "ORTStableDiffusionPipeline") -> "Image generation requires a complete supported Diffusers pipeline, not an isolated UNet, VAE or LoRA checkpoint."
            task == com.shounak.localmeshai.models.ModelTask.ImageGeneration && expected == ModelFormat.Safetensors && pipeline?.optString("_class_name") != "StableDiffusionPipeline" -> "Safetensors diffusion needs a Diffusers StableDiffusionPipeline checkpoint. For Flux/Krea/other single-file checkpoints, use a stable-diffusion.cpp compatible .gguf conversion instead."
            task == com.shounak.localmeshai.models.ModelTask.ImageGeneration && listOf("text_encoder/model.onnx", "unet/model.onnx", "vae_decoder/model.onnx").any { !exists(it) } && expected == ModelFormat.Onnx -> "ONNX image generation needs the complete text_encoder, unet and vae_decoder component graphs."
            task == com.shounak.localmeshai.models.ModelTask.ImageGeneration &&
                !exists("tokenizer/tokenizer.json") && !(exists("tokenizer/vocab.json") && exists("tokenizer/merges.txt")) -> "Image generation needs the pipeline's CLIP tokenizer assets."
            task == com.shounak.localmeshai.models.ModelTask.ImageGeneration && !exists("scheduler/scheduler_config.json") -> "Image generation needs scheduler/scheduler_config.json to interpret the denoiser output."
            task == com.shounak.localmeshai.models.ModelTask.ImageGeneration && !supportsDiffusionSchedule(readJson("scheduler/scheduler_config.json")) -> "This image pipeline uses a noise schedule or prediction type outside the supported SD1/SD2 DDIM adapter."
            else -> return null
        }
        return com.shounak.localmeshai.models.LoadRestriction(reason, com.shounak.localmeshai.models.LoadRestrictionCategory.RuntimeIncompatibility)
    }

    internal fun supportsDiffusionSchedule(config: JSONObject): Boolean =
        config.optInt("num_train_timesteps", 1000) == 1000 &&
        config.optString("beta_schedule", "scaled_linear") == "scaled_linear" &&
        kotlin.math.abs(config.optDouble("beta_start", 0.00085) - 0.00085) < 1e-9 &&
        kotlin.math.abs(config.optDouble("beta_end", 0.012) - 0.012) < 1e-9 &&
        config.optString("prediction_type", "epsilon") in setOf("epsilon", "v_prediction") &&
        !config.optBoolean("clip_sample", false) && !config.optBoolean("set_alpha_to_one", false)

    /** Refresh version-dependent runtime policy using small metadata files, never tensor contents. */
    fun refreshRuntimeMetadata(bundle: com.shounak.localmeshai.models.ModelBundle): com.shounak.localmeshai.models.ModelBundle {
        if (!bundle.format.isPortable) return bundle
        return runCatching {
            val primary = bundle.mainArtifacts.firstOrNull()?.source as? com.shounak.localmeshai.models.ArtifactSource.AppManaged ?: return bundle
            val file = File(primary.path)
            val root = PortableModelProfile.root(file)
            val configFile = File(root, "config.json")
            val pipelineFile = File(root, "model_index.json")
            val isSingleGraphT2i = bundle.format == ModelFormat.Onnx && !pipelineFile.isFile &&
                (bundle.id == com.shounak.localmeshai.ai.image.OnnxT2iCatalog.MINIT2I_MODEL_ID ||
                    file.name.equals("minit2i.onnx", ignoreCase = true) ||
                    OnnxBundleValidation.inspectSingleGraphT2i(file) != null)
            if (!configFile.isFile && !pipelineFile.isFile && bundle.format != ModelFormat.TensorFlowLite && !isSingleGraphT2i) return bundle
            val companions = bundle.mainArtifacts.mapNotNull { artifact ->
                val source = artifact.source as? com.shounak.localmeshai.models.ArtifactSource.AppManaged ?: return@mapNotNull null
                val component = File(source.path)
                component.relativeTo(root).invariantSeparatorsPath to component
            }.toMap()
            if (isSingleGraphT2i) {
                val old = bundle.loadRestriction
                val restriction = if (old == null || old.category == com.shounak.localmeshai.models.LoadRestrictionCategory.RuntimeIncompatibility)
                    runtimeRestriction(file, bundle.format, companions) else old
                return bundle.copy(
                    capabilities = bundle.capabilities.copy(
                        task = com.shounak.localmeshai.models.ModelTask.ImageGeneration,
                        chatTemplate = null,
                        supportsText = false,
                        supportsVision = false,
                        supportsAudio = false
                    ),
                    loadRestriction = restriction
                )
            }
            val config = configFile.takeIf { it.isFile }?.let(::json) ?: PortableModelProfile.config(file)
            val task = PortableModelProfile.task(config, pipelineFile.takeIf { it.isFile }?.let(::json))
            val old = bundle.loadRestriction
            val restriction = if (old == null || old.category == com.shounak.localmeshai.models.LoadRestrictionCategory.RuntimeIncompatibility)
                runtimeRestriction(file, bundle.format, companions) else old
            val template = if (task in setOf(com.shounak.localmeshai.models.ModelTask.Chat, com.shounak.localmeshai.models.ModelTask.VisionLanguage)) {
                File(root, "tokenizer_config.json").takeIf { it.isFile }?.let(::json)?.let(com.shounak.localmeshai.ai.PortablePrompt::template)
            } else null
            bundle.copy(capabilities = bundle.capabilities.copy(task = task,
                chatTemplate = template,
                supportsText = task == com.shounak.localmeshai.models.ModelTask.Chat,
                supportsVision = task in setOf(com.shounak.localmeshai.models.ModelTask.ImageClassification, com.shounak.localmeshai.models.ModelTask.VisionLanguage),
                supportsAudio = task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition), loadRestriction = restriction)
        }.getOrDefault(bundle)
    }

    fun validateSafetensors(file: File) {
        require(file.isFile && file.length() > 8) { "Missing safetensors shard: ${file.name}" }
        RandomAccessFile(file, "r").use { input ->
            val prefix = ByteArray(8); input.readFully(prefix)
            val length = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN).long
            require(length in 2..MAX_JSON && length <= input.length() - 8) { "Invalid safetensors header length" }
            val header = ByteArray(length.toInt()); input.readFully(header)
            val metadata = JSONObject(String(header, Charsets.UTF_8))
            var tensors = 0
            metadata.keys().forEach { name ->
                if (name != "__metadata__") {
                    val tensor = metadata.getJSONObject(name)
                    val offsets = tensor.getJSONArray("data_offsets")
                    val start = offsets.getLong(0); val end = offsets.getLong(1)
                    require(start >= 0 && end >= start && end <= input.length() - 8 - length) { "Truncated safetensors tensor $name" }
                    require(tensor.has("dtype") && tensor.has("shape")) { "Invalid safetensors tensor $name" }
                    tensors++
                }
            }
            require(tensors > 0) { "Safetensors file contains no tensors" }
        }
    }
}
