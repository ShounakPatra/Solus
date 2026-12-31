package com.shounak.localmeshai.ai.image

import java.io.File
import java.util.Locale

/** Companion files found next to a diffusion GGUF (VAE, CLIP-L/G, T5-XXL, LLM text encoder). */
data class SdCompanions(
    val vae: String? = null,
    val clipL: String? = null,
    val clipG: String? = null,
    val t5xxl: String? = null,
    val llm: String? = null
)

object SdCompanionResolver {
    private val EXTENSIONS = listOf(".safetensors", ".gguf")

    /**
     * Models share one folder, so companions are only attached to families that need them. Otherwise a
     * self-contained SD 1.5/SDXL checkpoint would pick up an unrelated Flux VAE or text encoder.
     */
    fun resolve(modelFile: File): SdCompanions {
        if (SdModelRequirements.companionHint(modelFile.name) == null) return SdCompanions()
        return resolveFromNames(dir = modelFile.parentFile, modelFile = modelFile)
    }

    internal fun resolveFromNames(dir: File?, modelFile: File): SdCompanions {
        val files = dir?.listFiles { f -> f.isFile && f != modelFile && EXTENSIONS.any { f.name.lowercase(Locale.ROOT).endsWith(it) } }
            ?.sortedBy { it.name } ?: return SdCompanions()
        fun find(vararg keys: String, exclude: List<String> = emptyList()): String? =
            files.firstOrNull { f ->
                val n = f.name.lowercase(Locale.ROOT)
                keys.any { n.contains(it) } && exclude.none { n.contains(it) }
            }?.absolutePath
        return SdCompanions(
            vae = find("vae", "ae.safetensors", "ae.gguf", "ae_", "ae-"),
            clipL = find("clip_l", "clip-l", "clipl"),
            clipG = find("clip_g", "clip-g", "clipg"),
            t5xxl = find("t5xxl", "t5-xxl", "t5_xxl", "umt5"),
            llm = find("qwen3", "qwen2.5_vl", "qwen_2.5_vl", "text_encoder_llm")
        )
    }
}
