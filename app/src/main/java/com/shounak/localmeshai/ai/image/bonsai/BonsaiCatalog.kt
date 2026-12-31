package com.shounak.localmeshai.ai.image.bonsai

import com.shounak.localmeshai.models.ArtifactRole
import com.shounak.localmeshai.models.ArtifactSource
import com.shounak.localmeshai.models.DownloadArtifactSpec
import com.shounak.localmeshai.models.ModelBundle
import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.models.ModelDownloadSpec
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelPackage
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelTask
import com.shounak.localmeshai.models.ModelType
import java.io.File

/**
 * Resolved local installation of Bonsai Image Ternary 4B (LiteRT CompiledModel T2I).
 */
data class InstalledBonsaiModel(
    val id: String,
    val name: String,
    val modelsDir: File,
    val primaryFile: File,
    val readySizes: List<Int> = emptyList(),
    val is512Ready: Boolean = false
)

/**
 * Catalog and discovery registry for litert-community/Bonsai-Image-ternary-4B.
 */
object BonsaiCatalog {
    const val BONSAI_MODEL_ID = "bonsai-image-ternary-4b"
    const val BONSAI_REPO = "litert-community/Bonsai-Image-ternary-4B"
    const val BONSAI_PAGE_URL = "https://huggingface.co/litert-community/Bonsai-Image-ternary-4B"

    const val FILE_TEXTENC = "textenc_int4.tflite"
    const val FILE_DIT_256 = "dit_256_int4b32.tflite"
    const val FILE_VAE_256 = "vae_dec_256_fp32.tflite"
    const val FILE_DIT_512 = "dit_int4b32.tflite"
    const val FILE_VAE_512 = "vae_dec_fp32.tflite"

    const val SIZE_TEXTENC = 1_798_100_240L
    const val SIZE_DIT_256 = 2_267_356_304L
    const val SIZE_VAE_256 = 198_831_180L
    const val SIZE_DIT_512 = 2_267_355_872L
    const val SIZE_VAE_512 = 198_831_180L

    const val TOTAL_256_SIZE_BYTES = SIZE_TEXTENC + SIZE_DIT_256 + SIZE_VAE_256
    const val TOTAL_512_ADDON_BYTES = SIZE_DIT_512 + SIZE_VAE_512

    fun hfResolveUrl(fileName: String): String =
        "https://huggingface.co/$BONSAI_REPO/resolve/main/$fileName?download=true"

    val REQUIRED_256_FILES = listOf(FILE_TEXTENC, FILE_DIT_256, FILE_VAE_256)
    val OPTIONAL_512_FILES = listOf(FILE_DIT_512, FILE_VAE_512)

    val HD_512_ARTIFACTS = listOf(
        DownloadArtifactSpec(
            downloadUrl = hfResolveUrl(FILE_DIT_512),
            fileName = FILE_DIT_512,
            role = ArtifactRole.Main,
            expectedSizeBytes = SIZE_DIT_512,
            expectedSha256 = null
        ),
        DownloadArtifactSpec(
            downloadUrl = hfResolveUrl(FILE_VAE_512),
            fileName = FILE_VAE_512,
            role = ArtifactRole.Main,
            expectedSizeBytes = SIZE_VAE_512,
            expectedSha256 = null
        )
    )

    val BONSAI_DOWNLOAD_SPEC: ModelDownloadSpec = ModelDownloadSpec(
        modelId = BONSAI_MODEL_ID,
        repository = BONSAI_REPO,
        revision = "main",
        artifacts = listOf(
            DownloadArtifactSpec(
                downloadUrl = hfResolveUrl(FILE_TEXTENC),
                fileName = FILE_TEXTENC,
                role = ArtifactRole.Main,
                expectedSizeBytes = SIZE_TEXTENC,
                expectedSha256 = null
            ),
            DownloadArtifactSpec(
                downloadUrl = hfResolveUrl(FILE_DIT_256),
                fileName = FILE_DIT_256,
                role = ArtifactRole.Main,
                expectedSizeBytes = SIZE_DIT_256,
                expectedSha256 = null
            ),
            DownloadArtifactSpec(
                downloadUrl = hfResolveUrl(FILE_VAE_256),
                fileName = FILE_VAE_256,
                role = ArtifactRole.Main,
                expectedSizeBytes = SIZE_VAE_256,
                expectedSha256 = null
            )
        ),
        packageType = ModelPackage.SingleFile,
        capabilities = ModelCapabilities(
            supportsText = false,
            supportsVision = false,
            supportsAudio = false,
            task = ModelTask.ImageGeneration,
            contextLength = QwenTokenizer.SEQ_LEN
        ),
        format = ModelFormat.TensorFlowLite
    )

    fun createCatalogModelInfo(): ModelInfo = ModelInfo(
        id = BONSAI_MODEL_ID,
        name = "Bonsai Image 4B (Ternary FLUX.2)",
        size = "3.97 GiB",
        status = ModelStatus.NotDownloaded,
        type = ModelType.Text,
        fileName = FILE_TEXTENC,
        packageType = ModelPackage.SingleFile,
        description = "PrismML Bonsai Image Ternary 4B (FLUX.2-klein-4B, Apache 2.0) running 100% offline via LiteRT CompiledModel + XNNPACK. Downloads textenc_int4.tflite (1.80 GB) plus the 256×256 DiT & VAE working graphs (3.97 GiB total); optional 512×512 HD graphs (+2.30 GiB) can be added anytime.",
        backend = "LiteRT XNNPACK CPU",
        deviceTarget = "8 GB+ RAM (12 GB+ rec)",
        url = hfResolveUrl(FILE_TEXTENC),
        modelPageUrl = BONSAI_PAGE_URL,
        requiresHuggingFaceToken = false,
        contextWindowTokens = QwenTokenizer.SEQ_LEN,
        downloadSpec = BONSAI_DOWNLOAD_SPEC
    )

    fun isBonsaiEntry(model: ModelInfo): Boolean {
        if (model.id == BONSAI_MODEL_ID) return true
        if (model.downloadSpec?.repository.equals(BONSAI_REPO, ignoreCase = true)) return true
        val dir = model.localPath?.let { File(it) }?.let { if (it.isDirectory) it else it.parentFile }
        if (dir != null && hasBonsaiGraphs(dir)) return true
        return false
    }

    fun isBonsaiPath(path: String, bundle: ModelBundle? = null): Boolean {
        if (bundle?.id == BONSAI_MODEL_ID) return true
        val f = File(path)
        val dir = if (f.isDirectory) f else f.parentFile
        if (dir != null && hasBonsaiGraphs(dir)) return true
        return path.contains(BONSAI_MODEL_ID, ignoreCase = true) ||
            f.name.equals(FILE_TEXTENC, ignoreCase = true)
    }

    /**
     * Whether the selected model itself is Bonsai. Unlike [isBonsaiPath], a different model file that only shares
     * a folder with Bonsai graphs does not match.
     */
    fun isBonsaiSelection(path: String, bundle: ModelBundle? = null, modelId: String = ""): Boolean {
        if (modelId == BONSAI_MODEL_ID || bundle?.id == BONSAI_MODEL_ID) return true
        val f = File(path)
        if (f.name.equals(FILE_TEXTENC, ignoreCase = true) ||
            f.name.equals(FILE_TEXTENC.replace(".tflite", "_fixed.tflite"), ignoreCase = true)
        ) {
            return true
        }
        return f.isDirectory && hasBonsaiGraphs(f)
    }

    fun hasBonsaiGraphs(dir: File): Boolean =
        BonsaiPipeline.resolveModel(FILE_TEXTENC, dir) != null &&
            ((BonsaiPipeline.resolveModel(FILE_DIT_256, dir) != null && BonsaiPipeline.resolveModel(FILE_VAE_256, dir) != null) ||
                (BonsaiPipeline.resolveModel(FILE_DIT_512, dir) != null && BonsaiPipeline.resolveModel(FILE_VAE_512, dir) != null))

    fun missing256Files(dir: File): List<String> =
        REQUIRED_256_FILES.filter { BonsaiPipeline.resolveModel(it, dir) == null }

    fun missing512Files(dir: File): List<String> =
        (listOf(FILE_TEXTENC) + OPTIONAL_512_FILES).filter { BonsaiPipeline.resolveModel(it, dir) == null }

    fun buildVerifiedBundle(model: ModelInfo, dir: File): ModelBundle {
        val textenc = BonsaiPipeline.resolveModel(FILE_TEXTENC, dir) ?: File(dir, FILE_TEXTENC)
        return ModelBundle(
            id = model.id,
            displayName = model.name,
            mainArtifacts = listOfNotNull(
                textenc.takeIf { it.isFile }?.let {
                    com.shounak.localmeshai.models.ModelArtifact(
                        role = ArtifactRole.Main,
                        displayName = it.name,
                        source = ArtifactSource.AppManaged(it.absolutePath),
                        sizeBytes = it.length(),
                        lastModified = it.lastModified()
                    )
                }
            ),
            format = ModelFormat.TensorFlowLite,
            backend = "LiteRT XNNPACK CPU",
            capabilities = ModelCapabilities(
                supportsText = false,
                supportsVision = false,
                supportsAudio = false,
                task = ModelTask.ImageGeneration,
                contextLength = QwenTokenizer.SEQ_LEN
            ),
            contextLength = QwenTokenizer.SEQ_LEN
        )
    }

    fun resolveInstalled(model: ModelInfo): InstalledBonsaiModel? {
        if (!isBonsaiEntry(model)) return null
        val candidate = model.localPath?.let(::File)
            ?: model.bundle?.mainArtifacts?.firstOrNull()?.source?.let {
                (it as? ArtifactSource.AppManaged)?.path?.let(::File)
            }
            ?: return null
        val dir = if (candidate.isDirectory) candidate else candidate.parentFile ?: return null
        val primary = BonsaiPipeline.resolveModel(FILE_TEXTENC, dir) ?: candidate
        if (!hasBonsaiGraphs(dir)) return null
        val ready = buildList {
            if (missing256Files(dir).isEmpty()) add(256)
            if (missing512Files(dir).isEmpty()) add(512)
        }
        return InstalledBonsaiModel(
            id = model.id,
            name = model.cleanDisplayName,
            modelsDir = dir,
            primaryFile = primary,
            readySizes = ready,
            is512Ready = 512 in ready
        )
    }

    fun resolveInstalledFromPath(path: String, id: String? = null, name: String? = null): InstalledBonsaiModel? {
        val file = File(path)
        val dir = if (file.isDirectory) file else file.parentFile ?: return null
        if (!hasBonsaiGraphs(dir)) return null
        val primary = BonsaiPipeline.resolveModel(FILE_TEXTENC, dir) ?: file
        val ready = buildList {
            if (missing256Files(dir).isEmpty()) add(256)
            if (missing512Files(dir).isEmpty()) add(512)
        }
        return InstalledBonsaiModel(
            id = id ?: BONSAI_MODEL_ID,
            name = name?.takeIf { it.isNotBlank() } ?: "Bonsai Image 4B",
            modelsDir = dir,
            primaryFile = primary,
            readySizes = ready,
            is512Ready = 512 in ready
        )
    }

    fun findInstalledModels(models: List<ModelInfo>): List<InstalledBonsaiModel> =
        models.mapNotNull { resolveInstalled(it) }.distinctBy { it.modelsDir.absolutePath }
}
