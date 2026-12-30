package com.shounak.localmeshai.ai.image

import java.util.Locale

/**
 * Plain-language guidance for importing custom diffusion models into the stable-diffusion.cpp engine.
 * Large Flux/SD3/Krea-class checkpoints usually ship the diffusion model only and need separate
 * VAE / CLIP / T5 files; a native init failure alone does not tell the user that.
 */
object SdModelRequirements {
    const val ACCELERATION_NOTE =
        "stable-diffusion.cpp image models run on CPU (Vulkan GPU where supported). " +
            "NPU acceleration applies only to supported LiteRT-LM and ONNX paths, not to GGUF diffusion models."

    const val SAFETENSORS_NOTE =
        "A single .safetensors image model cannot be loaded directly. Use a GGUF conversion of the model " +
            "(a stable-diffusion.cpp compatible .gguf) or a complete pipeline with its VAE and text encoders."

    private val COMPANION_FAMILIES = listOf(
        listOf("flux", "krea", "nitro") to "Flux-class models need a separate VAE (ae), a CLIP-L text encoder and a T5-XXL text encoder next to the diffusion GGUF.",
        listOf("sd3", "sd_3", "stable-diffusion-3") to "SD3-class models need a separate VAE plus CLIP-L, CLIP-G and T5-XXL text encoders.",
        listOf("chroma") to "Chroma needs a separate VAE and a T5-XXL text encoder.",
        listOf("qwen_image", "qwen-image", "z_image", "z-image") to "This model family needs a separate VAE and its LLM text encoder.",
        listOf("wan") to "Wan video models need a separate VAE and a umT5 text encoder; Solus only generates still images."
    )

    /** Returns a companion-file hint for [modelNameOrArch], or null when the model is likely self-contained. */
    fun companionHint(modelNameOrArch: String): String? {
        val key = modelNameOrArch.lowercase(Locale.ROOT)
        return COMPANION_FAMILIES.firstOrNull { (keys, _) -> keys.any { key.contains(it) } }?.second
    }

    fun enrichInitError(nativeError: String, modelNameOrArch: String): String {
        val hint = companionHint(modelNameOrArch) ?: return "$nativeError\n$ACCELERATION_NOTE"
        return "$nativeError\n$hint\n$ACCELERATION_NOTE"
    }
}
