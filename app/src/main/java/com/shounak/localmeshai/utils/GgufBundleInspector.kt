package com.shounak.localmeshai.utils

import android.util.Log
import com.shounak.localmeshai.ai.LlamaCppEngine
import com.shounak.localmeshai.ai.LlamaModelInspectionResult
import com.shounak.localmeshai.ai.image.StableDiffusionCatalog
import com.shounak.localmeshai.models.ArtifactRole
import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.models.ModelTask
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Metadata record for an inspected GGUF file or file descriptor.
 */
data class GgufArtifactInspection(
    val location: String,
    val displayName: String,
    val sizeBytes: Long,
    val valid: Boolean,
    val isSupported: Boolean,
    val architecture: String = "",
    val name: String = "",
    val splitNo: Int = -1,
    val splitCount: Int = -1,
    val isProjector: Boolean = false,
    val isDiffusion: Boolean = false,
    val hasVision: Boolean = false,
    val hasAudio: Boolean = false,
    val trainContextLength: Int = 0,
    val chatTemplate: String = "",
    val error: String = ""
)

/**
 * Result of validating a complete GGUF bundle (single file, split shards, and optional projector).
 */
data class GgufBundleValidationResult(
    val isValid: Boolean,
    val orderedMainArtifacts: List<GgufArtifactInspection> = emptyList(),
    val projectorArtifact: GgufArtifactInspection? = null,
    val capabilities: ModelCapabilities = ModelCapabilities(supportsText = true),
    val backendLabel: String = "llama.cpp GGUF",
    val primaryName: String = "",
    val contextLength: Int = capabilities.contextLength,
    val errorMessage: String? = null,
    val structuredError: ModelOperationError? = null
)

/**
 * Shared native GGUF inspector and bundle validator.
 * Validates GGUF headers, architecture compatibility, split shard sequence completeness,
 * and multimodal projector capabilities without loading tensor weights into memory.
 */
object GgufBundleInspector {
    private const val TAG = "GgufBundleInspector"

    /**
     * Inspects a single GGUF artifact by path or `/proc/self/fd/<fd>`.
     */
    fun inspectArtifact(
        location: String,
        displayName: String,
        sizeBytes: Long = 0L
    ): GgufArtifactInspection {
        val inspection = try {
            LlamaCppEngine.inspectModel(location)
        } catch (t: Throwable) {
            Log.w(TAG, "Native GGUF inspection failed for $displayName at $location: ${t.message}")
            return GgufArtifactInspection(
                location = location,
                displayName = displayName,
                sizeBytes = sizeBytes,
                valid = false,
                isSupported = false,
                error = "Inspection exception: ${t.message}"
            )
        }

        if (!inspection.valid || !inspection.isSupported || inspection.error.isNotBlank()) {
            val errorDetail = when {
                inspection.error.isNotBlank() -> inspection.error
                !inspection.valid -> "Invalid or corrupted GGUF format"
                !inspection.isSupported -> "Architecture '${inspection.architecture}' is not supported by runtime"
                else -> "Unsupported GGUF model"
            }
            return GgufArtifactInspection(
                location = location,
                displayName = displayName,
                sizeBytes = sizeBytes,
                valid = inspection.valid,
                isSupported = inspection.isSupported,
                architecture = inspection.architecture,
                name = inspection.name,
                splitNo = inspection.splitNo,
                splitCount = inspection.splitCount,
                error = errorDetail
            )
        }

        val lowerArch = inspection.architecture.lowercase(Locale.ROOT)
        val lowerFile = displayName.lowercase(Locale.ROOT)
        val isProj = inspection.isProjector || lowerArch == "clip" || lowerArch == "projector" ||
            lowerFile.contains("mmproj") || lowerFile.contains("projector")
        val isDiff = !isProj && (inspection.isDiffusion || isDiffusionArchitecture(inspection.architecture))
        val hasVis = inspection.clipHasVisionEncoder

        return GgufArtifactInspection(
            location = location,
            displayName = displayName,
            sizeBytes = sizeBytes,
            valid = true,
            isSupported = true,
            architecture = inspection.architecture,
            name = inspection.name.ifBlank { displayName.substringBeforeLast('.') },
            splitNo = inspection.splitNo,
            splitCount = inspection.splitCount,
            isProjector = isProj,
            isDiffusion = isDiff,
            hasVision = hasVis,
            hasAudio = inspection.clipHasAudioEncoder,
            trainContextLength = inspection.trainContextLength,
            chatTemplate = inspection.chatTemplate,
            error = ""
        )
    }

    /**
     * Returns true when a filename looks like a llama.cpp multimodal projector (e.g. `mmproj-Q8_0.gguf`,
     * `Qwen3.5-4B-mmproj-Q8_0.gguf`).
     */
    fun isLikelyMmprojFileName(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        return lower.endsWith(".gguf") && (lower.contains("mmproj") || lower.contains("projector"))
    }

    private val QUANT_OR_PROJECTOR_SUFFIX_REGEX = Regex(
        """([-_](?:mmproj|projector|f16|f32|bf16|q[0-9]_[0-9a-z_]+|iq[0-9]_[a-z]+|ud-q[0-9]_[a-z_]+))+$""",
        RegexOption.IGNORE_CASE
    )

    internal fun normalizeModelBasePrefix(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
            .removeSuffix(".gguf").removeSuffix(".GGUF")
        return base.replace(QUANT_OR_PROJECTOR_SUFFIX_REGEX, "")
            .lowercase(Locale.ROOT)
            .trim('-', '_', ' ', '.')
    }

    /**
     * Finds the best matching companion `mmproj` GGUF filename for [modelFileName] using normalized
     * common prefix matching (e.g. `Qwen3.5-4B-Q3_K_S.gguf` pairs with `Qwen3.5-4B-mmproj-Q8_0.gguf`).
     */
    fun findMatchingMmprojCandidate(modelFileName: String, candidateFileNames: List<String>): String? {
        if (isLikelyMmprojFileName(modelFileName)) return null
        val modelPrefix = normalizeModelBasePrefix(modelFileName)
        if (modelPrefix.length < 3) return null
        return candidateFileNames
            .filter { isLikelyMmprojFileName(it) }
            .firstOrNull { candidate ->
                val projPrefix = normalizeModelBasePrefix(candidate)
                projPrefix == modelPrefix ||
                    (projPrefix.length >= 3 && (modelPrefix.startsWith(projPrefix) || projPrefix.startsWith(modelPrefix)))
            }
    }

    private val DIFFUSION_ARCHITECTURES = setOf(
        "sd1", "sd1.5", "sd2", "sdxl", "sd3", "flux", "wan",
        "chroma", "qwen_image", "z_image", "stable-diffusion",
        "stable_diffusion", "diffusion", "ldm", "unet"
    )

    private val DIFFUSION_TENSOR_PREFIXES = listOf(
        "model.diffusion_model.",
        "diffusion_model.",
        "cond_stage_model.",
        "first_stage_model.",
        "double_blocks.",
        "single_blocks."
    )

    fun isDiffusionArchitecture(arch: String): Boolean {
        if (arch.isBlank()) return false
        return arch.lowercase(Locale.ROOT).trim() in DIFFUSION_ARCHITECTURES
    }

    fun isDiffusionGgufMetadata(
        architecture: String = "",
        tensorNames: Collection<String> = emptyList(),
        kvKeys: Collection<String> = emptyList(),
        isProjector: Boolean = false,
        repoPipelineTag: String? = null
    ): Boolean {
        if (isProjector) return false
        val hasTokenizerKey = kvKeys.any {
            it.equals("tokenizer.ggml.tokens", ignoreCase = true) ||
                it.equals("tokenizer.ggml.model", ignoreCase = true)
        }
        if (hasTokenizerKey) return false
        val hasDiffTensors = tensorNames.any { tensor ->
            DIFFUSION_TENSOR_PREFIXES.any { prefix -> tensor.startsWith(prefix) }
        }
        val isDiffArch = isDiffusionArchitecture(architecture)
        val isDiffRepo = repoPipelineTag.equals("text-to-image", ignoreCase = true)
        return hasDiffTensors || isDiffArch || isDiffRepo
    }

    /**
     * Fallback GGUF v2/v3 header parser for diffusion checkpoints whose tensor names exceed
     * llama.cpp's 64-byte `GGML_MAX_NAME` limit (stable-diffusion.cpp builds with 160).
     */
    fun tryInspectDiffusionHeader(location: String): LlamaModelInspectionResult? {
        if (location.isBlank() || location.startsWith("/proc/self/fd/")) return null
        val file = File(location)
        if (!file.isFile || !file.canRead() || file.length() < 24L) return null
        return runCatching {
            FileInputStream(file).use { fis ->
                tryInspectDiffusionHeaderFromStream(fis, file.length())
            }
        }.getOrNull()
    }

    fun tryInspectDiffusionHeaderFromStream(
        input: InputStream,
        fileSize: Long = 0L
    ): LlamaModelInspectionResult? {
        val stream = CountingGgufReader(BufferedInputStream(input, 32 * 1024))
        val magic = stream.readExactBytes(4) ?: return null
        if (magic[0] != 'G'.code.toByte() || magic[1] != 'G'.code.toByte() ||
            magic[2] != 'U'.code.toByte() || magic[3] != 'F'.code.toByte()
        ) {
            return null
        }

        val version = stream.readLeU32() ?: return null
        if (version !in 2L..3L) return null
        val nTensors = stream.readLeI64() ?: return null
        val nKv = stream.readLeI64() ?: return null
        if (nTensors <= 0L || nTensors > 500_000L || nKv < 0L || nKv > 500_000L) return null

        var arch = ""
        var name = ""
        var alignment = 32L
        var splitNo = -1
        var splitCount = -1
        var isProjectorMeta = false
        var hasTokenizerMeta = false

        for (i in 0L until nKv) {
            val key = stream.readGgufString(maxCaptureBytes = 512) ?: return null
            val rawType = stream.readLeI32() ?: return null
            if (key == "tokenizer.ggml.tokens" || key == "tokenizer.ggml.model") {
                hasTokenizerMeta = true
            }
            if (key == "clip.projector_type" || key == "clip.vision.projector_type" ||
                key == "clip.audio.projector_type" || key == "clip.has_vision_encoder" ||
                key == "clip.has_audio_encoder"
            ) {
                isProjectorMeta = true
            }
            when {
                rawType == GGUF_TYPE_STRING && (key == "general.architecture" || key == "general.name") -> {
                    val v = stream.readGgufString(maxCaptureBytes = 512) ?: return null
                    if (key == "general.architecture") arch = v
                    else if (key == "general.name") name = v
                }
                key == "general.alignment" && rawType in INTEGER_GGUF_TYPES -> {
                    val v = stream.readIntAsLong(rawType) ?: return null
                    if (v <= 0L || (v and (v - 1L)) != 0L) return null
                    alignment = v
                }
                (key == "split.no" || key == "split.count") && rawType in INTEGER_GGUF_TYPES -> {
                    val v = stream.readIntAsLong(rawType)?.toInt() ?: return null
                    if (key == "split.no") splitNo = v else splitCount = v
                }
                else -> {
                    if (!stream.skipGgufValue(rawType)) return null
                }
            }
        }

        val lowerArch = arch.lowercase(Locale.ROOT).trim()
        val isProj = isProjectorMeta || lowerArch == "clip" || lowerArch == "projector"
        if (isProj || hasTokenizerMeta) return null

        var hasDiffusionTensors = false
        val quantCounts = linkedMapOf<String, Int>()
        var ctxSize = 0L

        for (i in 0L until nTensors) {
            val tName = stream.readGgufString(maxCaptureBytes = 4096) ?: return null
            if (tName.isEmpty()) return null
            if (!hasDiffusionTensors && DIFFUSION_TENSOR_PREFIXES.any { tName.startsWith(it) }) {
                hasDiffusionTensors = true
            }
            val nDims = stream.readLeI32() ?: return null
            if (nDims !in 1..4) return null
            var ne0 = 0L
            var nElem = 1L
            for (d in 0 until nDims) {
                val dim = stream.readLeI64() ?: return null
                if (dim <= 0L) return null
                if (d == 0) ne0 = dim
                if (nElem > Long.MAX_VALUE / dim) return null
                nElem *= dim
            }
            val ttype = stream.readLeI32() ?: return null
            val offset = stream.readLeI64() ?: return null
            val typeInfo = ggmlTypeLayout(ttype) ?: return null
            if (typeInfo.blockSize <= 0 || ne0 % typeInfo.blockSize != 0L) return null
            if (offset != ctxSize) return null
            val nBytes = (nElem / typeInfo.blockSize) * typeInfo.typeSize
            val paddedBytes = ((nBytes + alignment - 1L) / alignment) * alignment
            if (ctxSize > Long.MAX_VALUE - paddedBytes) return null
            ctxSize += paddedBytes
            quantCounts[typeInfo.name] = (quantCounts[typeInfo.name] ?: 0) + 1
        }

        if (!hasDiffusionTensors && !isDiffusionArchitecture(lowerArch)) {
            return null
        }

        val headerBytes = stream.bytesRead
        val alignedDataOffset = ((headerBytes + alignment - 1L) / alignment) * alignment
        if (fileSize > 0L && alignedDataOffset + ctxSize > fileSize) {
            return null
        }

        val primaryQuant = quantCounts.entries
            .filter { it.key != "F32" && it.key != "F16" }
            .maxByOrNull { it.value }
            ?.key
            ?: quantCounts.keys.firstOrNull()
            ?: "unknown"

        return LlamaModelInspectionResult(
            valid = true,
            version = version.toInt(),
            architecture = arch.ifBlank { "stable-diffusion" },
            name = name,
            tensorCount = nTensors,
            primaryQuantization = primaryQuant,
            isSupported = true,
            error = "",
            splitNo = splitNo,
            splitCount = splitCount,
            isProjector = false,
            isDiffusion = true
        )
    }

    private const val GGUF_TYPE_UINT8 = 0
    private const val GGUF_TYPE_INT8 = 1
    private const val GGUF_TYPE_UINT16 = 2
    private const val GGUF_TYPE_INT16 = 3
    private const val GGUF_TYPE_UINT32 = 4
    private const val GGUF_TYPE_INT32 = 5
    private const val GGUF_TYPE_FLOAT32 = 6
    private const val GGUF_TYPE_BOOL = 7
    private const val GGUF_TYPE_STRING = 8
    private const val GGUF_TYPE_ARRAY = 9
    private const val GGUF_TYPE_UINT64 = 10
    private const val GGUF_TYPE_INT64 = 11
    private const val GGUF_TYPE_FLOAT64 = 12
    private val INTEGER_GGUF_TYPES = setOf(
        GGUF_TYPE_UINT8, GGUF_TYPE_INT8,
        GGUF_TYPE_UINT16, GGUF_TYPE_INT16,
        GGUF_TYPE_UINT32, GGUF_TYPE_INT32,
        GGUF_TYPE_UINT64, GGUF_TYPE_INT64
    )

    private data class GgmlTypeLayout(val name: String, val blockSize: Int, val typeSize: Int)

    private fun ggmlTypeLayout(ttype: Int): GgmlTypeLayout? = when (ttype) {
        0 -> GgmlTypeLayout("F32", 1, 4)
        1 -> GgmlTypeLayout("F16", 1, 2)
        2 -> GgmlTypeLayout("Q4_0", 32, 18)
        3 -> GgmlTypeLayout("Q4_1", 32, 20)
        6 -> GgmlTypeLayout("Q5_0", 32, 22)
        7 -> GgmlTypeLayout("Q5_1", 32, 24)
        8 -> GgmlTypeLayout("Q8_0", 32, 34)
        9 -> GgmlTypeLayout("Q8_1", 32, 36)
        10 -> GgmlTypeLayout("Q2_K", 256, 84)
        11 -> GgmlTypeLayout("Q3_K", 256, 110)
        12 -> GgmlTypeLayout("Q4_K", 256, 144)
        13 -> GgmlTypeLayout("Q5_K", 256, 176)
        14 -> GgmlTypeLayout("Q6_K", 256, 210)
        15 -> GgmlTypeLayout("Q8_K", 256, 292)
        16 -> GgmlTypeLayout("IQ2_XXS", 256, 66)
        17 -> GgmlTypeLayout("IQ2_XS", 256, 74)
        18 -> GgmlTypeLayout("IQ3_XXS", 256, 98)
        19 -> GgmlTypeLayout("IQ1_S", 256, 50)
        20 -> GgmlTypeLayout("IQ4_NL", 32, 18)
        21 -> GgmlTypeLayout("IQ3_S", 256, 110)
        22 -> GgmlTypeLayout("IQ2_S", 256, 82)
        23 -> GgmlTypeLayout("IQ4_XS", 256, 136)
        24 -> GgmlTypeLayout("I8", 1, 1)
        25 -> GgmlTypeLayout("I16", 1, 2)
        26 -> GgmlTypeLayout("I32", 1, 4)
        27 -> GgmlTypeLayout("I64", 1, 8)
        28 -> GgmlTypeLayout("F64", 1, 8)
        29 -> GgmlTypeLayout("IQ1_M", 256, 56)
        30 -> GgmlTypeLayout("BF16", 1, 2)
        34 -> GgmlTypeLayout("TQ1_0", 256, 54)
        35 -> GgmlTypeLayout("TQ2_0", 256, 66)
        else -> null
    }

    private class CountingGgufReader(private val input: BufferedInputStream) {
        var bytesRead: Long = 0L
            private set

        fun readExactBytes(count: Int): ByteArray? {
            if (count < 0) return null
            val out = ByteArray(count)
            var off = 0
            while (off < count) {
                val n = input.read(out, off, count - off)
                if (n <= 0) return null
                off += n
                bytesRead += n
            }
            return out
        }

        fun skipExact(count: Long): Boolean {
            var remaining = count
            val buf = ByteArray(4096)
            while (remaining > 0L) {
                val toRead = minOf(remaining, buf.size.toLong()).toInt()
                val n = input.read(buf, 0, toRead)
                if (n <= 0) return false
                remaining -= n
                bytesRead += n
            }
            return true
        }

        fun readLeI32(): Int? {
            val b = readExactBytes(4) ?: return null
            return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
        }

        fun readLeU32(): Long? {
            val v = readLeI32() ?: return null
            return v.toLong() and 0xFFFF_FFFFL
        }

        fun readLeI64(): Long? {
            val b = readExactBytes(8) ?: return null
            return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).long
        }

        fun readGgufString(maxCaptureBytes: Int = 4096): String? {
            val len = readLeI64() ?: return null
            if (len < 0L || len > 10_000_000L) return null
            if (len > maxCaptureBytes) {
                if (!skipExact(len)) return null
                return ""
            }
            val bytes = readExactBytes(len.toInt()) ?: return null
            return String(bytes, StandardCharsets.UTF_8)
        }

        fun readIntAsLong(ggufType: Int): Long? = when (ggufType) {
            GGUF_TYPE_UINT8 -> readExactBytes(1)?.let { it[0].toLong() and 0xFFL }
            GGUF_TYPE_INT8 -> readExactBytes(1)?.let { it[0].toLong() }
            GGUF_TYPE_UINT16 -> readExactBytes(2)?.let {
                ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).short.toLong() and 0xFFFFL
            }
            GGUF_TYPE_INT16 -> readExactBytes(2)?.let {
                ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).short.toLong()
            }
            GGUF_TYPE_UINT32 -> readLeU32()
            GGUF_TYPE_INT32 -> readLeI32()?.toLong()
            GGUF_TYPE_UINT64, GGUF_TYPE_INT64 -> readLeI64()
            else -> null
        }

        fun skipGgufValue(ggufType: Int): Boolean = when (ggufType) {
            GGUF_TYPE_UINT8, GGUF_TYPE_INT8, GGUF_TYPE_BOOL -> skipExact(1L)
            GGUF_TYPE_UINT16, GGUF_TYPE_INT16 -> skipExact(2L)
            GGUF_TYPE_UINT32, GGUF_TYPE_INT32, GGUF_TYPE_FLOAT32 -> skipExact(4L)
            GGUF_TYPE_UINT64, GGUF_TYPE_INT64, GGUF_TYPE_FLOAT64 -> skipExact(8L)
            GGUF_TYPE_STRING -> readGgufString(maxCaptureBytes = 0) != null
            GGUF_TYPE_ARRAY -> {
                val elemType = readLeI32() ?: return false
                val count = readLeI64() ?: return false
                if (count < 0L || count > 10_000_000L) return false
                val fixedWidth = when (elemType) {
                    GGUF_TYPE_UINT8, GGUF_TYPE_INT8, GGUF_TYPE_BOOL -> 1L
                    GGUF_TYPE_UINT16, GGUF_TYPE_INT16 -> 2L
                    GGUF_TYPE_UINT32, GGUF_TYPE_INT32, GGUF_TYPE_FLOAT32 -> 4L
                    GGUF_TYPE_UINT64, GGUF_TYPE_INT64, GGUF_TYPE_FLOAT64 -> 8L
                    else -> -1L
                }
                if (fixedWidth > 0L) {
                    skipExact(fixedWidth * count)
                } else {
                    var ok = true
                    for (j in 0L until count) {
                        if (!skipGgufValue(elemType)) {
                            ok = false
                            break
                        }
                    }
                    ok
                }
            }
            else -> false
        }
    }

    private val KNOWN_VISION_ARCHITECTURES = setOf(
        "mllama",
        "minicpmv",
        "minicpm_v",
        "qwen2vl",
        "qwen2_vl",
        "llava",
        "llava-hf",
        "llava_hf",
        "moondream",
        "moondream2",
        "granite-vision",
        "granite_vision",
        "paligemma",
        "paligemma2",
        "chameleon",
        "florence2"
    )

    fun isVisionArchitecture(arch: String): Boolean {
        if (arch.isBlank()) return false
        val norm = arch.lowercase(Locale.ROOT).trim().replace("-", "").replace("_", "")
        return KNOWN_VISION_ARCHITECTURES.any {
            val target = it.replace("-", "").replace("_", "")
            norm == target || norm.contains(target)
        }
    }

    /**
     * Validates an assembled collection of inspected GGUF artifacts as a coherent model bundle.
     * Enforces expected roles, shard completeness, architecture consistency, and derives capabilities.
     *
     * @param inspections List of individual artifact inspection results.
     * @param expectedRoles Optional map of displayName -> expected ArtifactRole to verify role consistency.
     * @param expectedSizes Optional map of displayName -> expected size in bytes (checked if > 0).
     */
    fun validateBundle(
        inspections: List<GgufArtifactInspection>,
        expectedRoles: Map<String, ArtifactRole>? = null,
        expectedSizes: Map<String, Long>? = null
    ): GgufBundleValidationResult {
        if (inspections.isEmpty()) {
            return GgufBundleValidationResult(
                isValid = false,
                errorMessage = "No artifacts were provided for bundle inspection.",
                structuredError = ModelOperationError(
                    reason = ModelErrorReason.Unknown,
                    stage = ModelOperationStage.Inspection,
                    diagnosticDetails = "No artifacts provided"
                )
            )
        }

        // 1. Verify all individual artifacts passed GGUF inspection and size checks
        for (item in inspections) {
            if (!item.valid || !item.isSupported || item.error.isNotBlank()) {
                val reason = when {
                    !item.isSupported -> ModelErrorReason.UnsupportedFormat
                    !item.valid -> ModelErrorReason.EmptyOrDamagedHeader
                    else -> ModelErrorReason.UnsupportedFormat
                }
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Artifact '${item.displayName}' is invalid: ${item.error}",
                    structuredError = ModelOperationError(
                        reason = reason,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = listOf(item.displayName),
                        architectureOrFormat = item.architecture,
                        diagnosticDetails = item.error.ifBlank { "Invalid or unsupported GGUF artifact '${item.displayName}'" }
                    )
                )
            }
            val expectedSize = expectedSizes?.get(item.displayName) ?: 0L
            if (expectedSize > 0L && item.sizeBytes > 0L && item.sizeBytes != expectedSize) {
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Artifact '${item.displayName}' size mismatch: expected $expectedSize bytes, found ${item.sizeBytes} bytes.",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.EmptyOrDamagedHeader,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = listOf(item.displayName),
                        diagnosticDetails = "Size mismatch: expected $expectedSize bytes, found ${item.sizeBytes} bytes"
                    )
                )
            }
        }

        // 2. Separate into candidate projectors and candidate main/shard models
        val projectors = mutableListOf<GgufArtifactInspection>()
        val mainCandidates = mutableListOf<GgufArtifactInspection>()

        for (item in inspections) {
            val declaredRole = expectedRoles?.get(item.displayName)
            if (declaredRole != null) {
                when (declaredRole) {
                    ArtifactRole.Projector -> {
                        if (!item.isProjector) {
                            return GgufBundleValidationResult(
                                isValid = false,
                                errorMessage = "Artifact '${item.displayName}' was declared as a multimodal projector but is not a valid projector (arch=${item.architecture}).",
                                structuredError = ModelOperationError(
                                    reason = ModelErrorReason.UnsupportedFormat,
                                    stage = ModelOperationStage.Inspection,
                                    affectedFilenames = listOf(item.displayName),
                                    architectureOrFormat = item.architecture,
                                    diagnosticDetails = "Not a valid projector (arch=${item.architecture})"
                                )
                            )
                        }
                        projectors.add(item)
                    }
                    ArtifactRole.Main, ArtifactRole.Shard -> {
                        if (item.isProjector) {
                            return GgufBundleValidationResult(
                                isValid = false,
                                errorMessage = "Artifact '${item.displayName}' was declared as a main/shard model but contains projector architecture '${item.architecture}'.",
                                structuredError = ModelOperationError(
                                    reason = ModelErrorReason.UnsupportedFormat,
                                    stage = ModelOperationStage.Inspection,
                                    affectedFilenames = listOf(item.displayName),
                                    architectureOrFormat = item.architecture,
                                    diagnosticDetails = "Declared as main/shard but contains projector arch '${item.architecture}'"
                                )
                            )
                        }
                        mainCandidates.add(item)
                    }
                }
            } else {
                if (item.isProjector) {
                    projectors.add(item)
                } else {
                    mainCandidates.add(item)
                }
            }
        }

        if (mainCandidates.isEmpty()) {
            if (projectors.isNotEmpty()) {
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Vision projector (mmproj) files cannot run standalone. Pair it with a base GGUF model via 'Attach mmproj' in Model Manager or select both files together.",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.ProjectorWithoutMain,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = projectors.map { it.displayName },
                        diagnosticDetails = "Companion projector selected without main model — pair it with a base GGUF via Attach mmproj."
                    )
                )
            }
            return GgufBundleValidationResult(
                isValid = false,
                errorMessage = "No main model files found. Please ensure at least one main GGUF model is present.",
                structuredError = ModelOperationError(
                    reason = ModelErrorReason.EmptyOrDamagedHeader,
                    stage = ModelOperationStage.Inspection,
                    diagnosticDetails = "No main model files found"
                )
            )
        }

        if (projectors.size > 1) {
            return GgufBundleValidationResult(
                isValid = false,
                errorMessage = "Multiple projector files detected (${projectors.map { it.displayName }.joinToString()}). At most one projector is supported per bundle.",
                structuredError = ModelOperationError(
                    reason = ModelErrorReason.UnrelatedModelsSelected,
                    stage = ModelOperationStage.Inspection,
                    affectedFilenames = projectors.map { it.displayName },
                    diagnosticDetails = "Multiple projector files detected"
                )
            )
        }

        // 3. Shard validation
        val orderedMain: List<GgufArtifactInspection>
        val isSplit = mainCandidates.any { it.splitCount > 1 || it.splitNo >= 0 }

        if (isSplit) {
            val splitCounts = mainCandidates.map { it.splitCount }.distinct()
            if (splitCounts.size != 1 || splitCounts.first() <= 0) {
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Split model shards have inconsistent or invalid split counts: $splitCounts.",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.EmptyOrDamagedHeader,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = mainCandidates.map { it.displayName },
                        diagnosticDetails = "Inconsistent split counts: $splitCounts"
                    )
                )
            }
            val expectedCount = splitCounts.first()
            if (mainCandidates.size != expectedCount) {
                val missingIndices = (0 until expectedCount).filter { idx -> mainCandidates.none { it.splitNo == idx } }
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Incomplete split model: found ${mainCandidates.size} parts, but metadata indicates $expectedCount shards.",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.MissingShards,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = mainCandidates.map { it.displayName },
                        foundCount = mainCandidates.size,
                        requiredCount = expectedCount,
                        missingParts = missingIndices,
                        diagnosticDetails = "Found ${mainCandidates.size} of $expectedCount shards"
                    )
                )
            }

            // Verify architecture consistency
            val distinctArchs = mainCandidates.map { it.architecture.lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct()
            if (distinctArchs.size > 1) {
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Split model shards have mismatched architectures: $distinctArchs.",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.UnrelatedModelsSelected,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = mainCandidates.map { it.displayName },
                        diagnosticDetails = "Split model shards have mismatched architectures: $distinctArchs"
                    )
                )
            }

            // Verify contiguous 0..N-1 indices
            val sorted = mainCandidates.sortedBy { it.splitNo }
            val missingIndices = (0 until expectedCount).filter { idx -> mainCandidates.none { it.splitNo == idx } }
            if (missingIndices.isNotEmpty()) {
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Split model shards must have contiguous indices from 0 to ${expectedCount - 1}. Missing shard index ${missingIndices.first()} (found ${mainCandidates.map { it.splitNo }}).",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.MissingShards,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = mainCandidates.map { it.displayName },
                        foundCount = mainCandidates.size,
                        requiredCount = expectedCount,
                        missingParts = missingIndices,
                        diagnosticDetails = "Missing shard index ${missingIndices.first()}"
                    )
                )
            }
            orderedMain = sorted
        } else {
            if (mainCandidates.size > 1) {
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Multiple distinct models provided without GGUF split metadata (${mainCandidates.map { it.displayName }.joinToString()}).",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.UnrelatedModelsSelected,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = mainCandidates.map { it.displayName },
                        diagnosticDetails = "Multiple distinct models provided without GGUF split metadata"
                    )
                )
            }
            orderedMain = mainCandidates
        }

        val projector = projectors.firstOrNull()
        val isDiffusionBundle = orderedMain.any { it.isDiffusion }

        if (isDiffusionBundle) {
            if (projector != null) {
                return GgufBundleValidationResult(
                    isValid = false,
                    errorMessage = "Diffusion GGUF image models do not use multimodal LLM projector files (${projector.displayName}).",
                    structuredError = ModelOperationError(
                        reason = ModelErrorReason.UnrelatedModelsSelected,
                        stage = ModelOperationStage.Inspection,
                        affectedFilenames = listOf(orderedMain.first().displayName, projector.displayName),
                        diagnosticDetails = "Projector paired with diffusion GGUF"
                    )
                )
            }
            val primaryName = orderedMain.first().name.ifBlank {
                orderedMain.first().displayName.substringBeforeLast('.').replace('-', ' ').replace('_', ' ')
            }
            val capabilities = ModelCapabilities(
                supportsText = false,
                supportsVision = false,
                supportsAudio = false,
                chatTemplate = null,
                contextLength = 77,
                visionProjectorMissing = false,
                task = ModelTask.ImageGeneration
            )
            return GgufBundleValidationResult(
                isValid = true,
                orderedMainArtifacts = orderedMain,
                projectorArtifact = null,
                capabilities = capabilities,
                backendLabel = StableDiffusionCatalog.SD_BACKEND_LABEL,
                primaryName = primaryName,
                contextLength = 77,
                errorMessage = null
            )
        }

        // 4. Derive capabilities authoritatively from native inspection metadata.
        //    Media input is only usable when the bundle carries the companion encoder:
        //    a vision-capable architecture without an mmproj can still not consume images,
        //    so it must not advertise media support to the composer.
        val mainHasVision = orderedMain.any { it.hasVision }
        val mainHasAudio = orderedMain.any { it.hasAudio }
        val projectorHasVision = projector != null && projector.hasVision
        val projectorHasAudio = projector?.hasAudio == true
        val mainIsVisionArch = orderedMain.any { isVisionArchitecture(it.architecture) }

        val hasVision = when {
            // The projector itself reports a vision encoder.
            projectorHasVision -> true
            // Projector present but only audio-capable: it cannot feed images.
            projector != null -> false
            // No separate projector: vision is usable only if the main file embeds one.
            else -> mainHasVision
        }
        val isVisionProjectorMissing = !hasVision && mainIsVisionArch && projector == null
        val hasAudio = projectorHasAudio || mainHasAudio

        val detectedContextLength = orderedMain.firstOrNull()?.trainContextLength ?: 0
        val chatTemplate = orderedMain.firstOrNull()?.chatTemplate?.takeIf { it.isNotBlank() }

        val capabilities = ModelCapabilities(
            supportsText = true,
            supportsVision = hasVision,
            supportsAudio = hasAudio,
            chatTemplate = chatTemplate,
            contextLength = detectedContextLength,
            visionProjectorMissing = isVisionProjectorMissing
        )

        val primaryName = orderedMain.first().name.ifBlank {
            orderedMain.first().displayName.substringBeforeLast('.').replace('-', ' ').replace('_', ' ')
        }

        return GgufBundleValidationResult(
            isValid = true,
            orderedMainArtifacts = orderedMain,
            projectorArtifact = projector,
            capabilities = capabilities,
            primaryName = primaryName,
            contextLength = detectedContextLength,
            errorMessage = null
        )
    }

    /**
     * Inspects and validates a list of local files on disk.
     */
    fun inspectAndValidateFiles(
        files: List<File>,
        expectedRoles: Map<String, ArtifactRole>? = null,
        expectedSizes: Map<String, Long>? = null,
        logicalNames: List<String>? = null
    ): GgufBundleValidationResult {
        val inspections = files.mapIndexed { index, file ->
            val logicalName = logicalNames?.getOrNull(index) ?: file.name.removeSuffix(".download")
            inspectArtifact(
                location = file.absolutePath,
                displayName = logicalName,
                sizeBytes = file.length()
            )
        }
        return validateBundle(inspections, expectedRoles, expectedSizes)
    }
}
