package com.shounak.localmeshai.ai.image

import com.shounak.localmeshai.models.ArtifactRole
import com.shounak.localmeshai.models.DownloadArtifactSpec
import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.models.ModelDownloadSpec
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelPackage
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelTask
import com.shounak.localmeshai.models.ModelType
import java.io.File

data class InstalledSdGgufModel(
    val id: String,
    val name: String,
    val modelFile: File,
    val sizeBytes: Long,
    val defaults: SdGenerationDefaults
)

object StableDiffusionCatalog {
    const val SD_BACKEND_LABEL = "stable-diffusion.cpp GGUF"
    const val SD_TASK_LABEL = "Image • stable-diffusion.cpp GGUF"

    const val DREAMSHAPER_LCM_Q4_MODEL_ID = "tokforge_dreamshaper_lcm_q4_gguf"
    const val DREAMSHAPER_LCM_Q4_REPO = "darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4"
    const val DREAMSHAPER_LCM_Q4_FILE = "dreamshaper-7-lcm-q4_0.gguf"
    const val DREAMSHAPER_LCM_Q4_URL =
        "https://huggingface.co/darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4/resolve/main/dreamshaper-7-lcm-q4_0.gguf?download=true"
    const val DREAMSHAPER_LCM_Q4_PAGE_URL =
        "https://huggingface.co/darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4"
    const val DREAMSHAPER_LCM_Q4_SHA256 =
        "8b080d29432a3185936585971cca09236eea3a018161dd0af11b6f59b5dc4dfb"
    const val DREAMSHAPER_LCM_Q4_SIZE_BYTES = 1_625_041_920L

    val DREAMSHAPER_LCM_Q4_DOWNLOAD_SPEC: ModelDownloadSpec = ModelDownloadSpec(
        modelId = DREAMSHAPER_LCM_Q4_MODEL_ID,
        repository = DREAMSHAPER_LCM_Q4_REPO,
        revision = "main",
        artifacts = listOf(
            DownloadArtifactSpec(
                downloadUrl = DREAMSHAPER_LCM_Q4_URL,
                fileName = DREAMSHAPER_LCM_Q4_FILE,
                role = ArtifactRole.Main,
                expectedSizeBytes = DREAMSHAPER_LCM_Q4_SIZE_BYTES,
                expectedSha256 = DREAMSHAPER_LCM_Q4_SHA256
            )
        ),
        packageType = ModelPackage.SingleFile,
        capabilities = ModelCapabilities(
            supportsText = false,
            supportsVision = false,
            supportsAudio = false,
            task = ModelTask.ImageGeneration,
            contextLength = 77
        ),
        format = ModelFormat.GGUF
    )

    fun createCatalogModelInfo(): ModelInfo = ModelInfo(
        id = DREAMSHAPER_LCM_Q4_MODEL_ID,
        name = "DreamShaper 7 LCM (Q4_0 GGUF)",
        size = "1.51 GiB",
        status = ModelStatus.NotDownloaded,
        type = ModelType.Text,
        fileName = DREAMSHAPER_LCM_Q4_FILE,
        packageType = ModelPackage.SingleFile,
        description = "TokForge DreamShaper 7 with fused LCM-LoRA (SD 1.5, Q4_0 UNet/CLIP linears + F16 convs/embeddings/VAE, ~1.63 GB) for fast 4–6 step offline image generation via stable-diffusion.cpp.",
        backend = SD_BACKEND_LABEL,
        deviceTarget = "8 GB+ RAM required",
        url = DREAMSHAPER_LCM_Q4_URL,
        modelPageUrl = DREAMSHAPER_LCM_Q4_PAGE_URL,
        sha256 = DREAMSHAPER_LCM_Q4_SHA256,
        expectedFileSizeBytes = DREAMSHAPER_LCM_Q4_SIZE_BYTES,
        downloadSpec = DREAMSHAPER_LCM_Q4_DOWNLOAD_SPEC,
        supportsVisionInput = false,
        contextWindowTokens = 77
    )

    fun isSdGgufEntry(model: ModelInfo): Boolean {
        if (model.id == DREAMSHAPER_LCM_Q4_MODEL_ID) return true
        val bundle = model.bundle
        if (bundle != null && bundle.format == ModelFormat.GGUF && bundle.capabilities.task == ModelTask.ImageGeneration) {
            return true
        }
        val spec = model.downloadSpec
        if (spec != null && spec.effectiveFormat == ModelFormat.GGUF && spec.capabilities.task == ModelTask.ImageGeneration) {
            return true
        }
        if (model.backend.contains("stable-diffusion", ignoreCase = true)) {
            return true
        }
        return false
    }

    fun resolveInstalled(model: ModelInfo): InstalledSdGgufModel? {
        if (!isSdGgufEntry(model)) return null
        if (model.status != ModelStatus.Available) return null
        val path = model.localPath?.takeIf { it.isNotBlank() }
            ?: model.bundle?.mainArtifacts?.firstOrNull()?.source?.location
            ?: return null
        val file = File(path)
        val readableLocalFile = if (path.startsWith("content://")) {
            true
        } else {
            file.isFile && file.canRead() && file.length() > 0L
        }
        if (!readableLocalFile) return null
        val defaults = SdGenerationDefaults.forModel(
            modelName = model.name,
            fileName = model.fileName,
            metadata = model.description
        )
        return InstalledSdGgufModel(
            id = model.id,
            name = model.cleanDisplayName,
            modelFile = file,
            sizeBytes = model.totalBytes.takeIf { it > 0L } ?: file.length(),
            defaults = defaults
        )
    }

    fun findInstalledModels(models: List<ModelInfo>): List<InstalledSdGgufModel> {
        return models.mapNotNull(::resolveInstalled)
    }
}
