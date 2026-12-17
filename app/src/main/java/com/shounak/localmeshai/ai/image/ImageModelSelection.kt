package com.shounak.localmeshai.ai.image

import android.content.Context
import com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog
import com.shounak.localmeshai.ai.image.bonsai.InstalledBonsaiModel
import com.shounak.localmeshai.models.ModelInfo

/** The three on-device image engines Solus can run. */
enum class ImageEngineKind { StableDiffusion, OnnxT2i, Bonsai }

/**
 * One installed image model resolved to the concrete engine that runs it. Exactly one of [sd], [onnx], [bonsai]
 * is non-null and matches [engine].
 */
data class SelectedImageModel(
    val id: String,
    val name: String,
    val engine: ImageEngineKind,
    val sd: InstalledSdGgufModel? = null,
    val onnx: InstalledOnnxT2iModel? = null,
    val bonsai: InstalledBonsaiModel? = null
)

/**
 * Shared source of the image model the user last generated with. The chat composer and the chat image tool both
 * resolve through here, so "the selected image model" means the same thing everywhere.
 */
object ImageModelSelection {
    private const val PREFS = "image_model_selection"
    private const val KEY_LAST_MODEL_ID = "last_model_id"

    fun rememberLastUsed(context: Context, modelId: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_MODEL_ID, modelId).apply()
    }

    fun lastUsedId(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST_MODEL_ID, null)

    /** Last-used model when it is still installed, otherwise the first installed image model in catalog order. */
    fun resolveSelected(context: Context, installed: List<SelectedImageModel>): SelectedImageModel? {
        val last = lastUsedId(context)
        return installed.firstOrNull { it.id == last } ?: installed.firstOrNull()
    }

    /** Every runnable installed image model. Stable Diffusion entries need a plain readable file (no content URIs). */
    fun installed(models: List<ModelInfo>): List<SelectedImageModel> = buildList {
        StableDiffusionCatalog.findInstalledModels(models)
            .filter { it.modelFile.isFile && it.modelFile.canRead() }
            .forEach { add(SelectedImageModel(it.id, it.name, ImageEngineKind.StableDiffusion, sd = it)) }
        OnnxT2iCatalog.findInstalledModels(models)
            .forEach { add(SelectedImageModel(it.id, it.name, ImageEngineKind.OnnxT2i, onnx = it)) }
        BonsaiCatalog.findInstalledModels(models)
            .filter { it.readySizes.isNotEmpty() }
            .forEach { add(SelectedImageModel(it.id, it.name, ImageEngineKind.Bonsai, bonsai = it)) }
    }
}
