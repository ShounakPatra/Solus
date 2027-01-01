package com.shounak.localmeshai.ai.image

import java.util.Locale

/** The three on-device image engines, used to keep a selected model on the engine that owns it. */
enum class ImageBackendKind { OnnxMiniT2i, StableDiffusionCpp, Bonsai }

/**
 * Decides whether an image request may fall back to [candidate] when the selected model's own engine
 * could not be resolved. A model that belongs to one engine must never be silently handed to another
 * (for example an SDXL GGUF falling through to MiniT2I): only with no selected image model, or when the
 * candidate is the selected model's own engine, is a fallback allowed.
 */
fun imageFallbackAllowed(selectedKind: ImageBackendKind?, candidate: ImageBackendKind): Boolean =
    selectedKind == null || selectedKind == candidate

/** Diffusion architectures Solus can recognise from GGUF metadata or a file name. */
enum class ImageModelFamily(
    val label: String,
    /** Non-null when stable-diffusion.cpp in Solus cannot produce a still image from this family. */
    val unsupportedReason: String? = null
) {
    Sd15("Stable Diffusion 1.x"),
    Sd2("Stable Diffusion 2.x"),
    Sdxl("Stable Diffusion XL"),
    Sd3("Stable Diffusion 3"),
    Flux("Flux"),
    Chroma("Chroma"),
    QwenImage("Qwen-Image"),
    ZImage("Z-Image"),
    Wan("Wan", unsupportedReason = "Wan video models aren't supported yet; Solus only generates still images."),
    Unknown("diffusion");

    val isSupported: Boolean get() = unsupportedReason == null
}

object ImageModelFamilyDetector {
    private val ARCHITECTURES = mapOf(
        "sd1" to ImageModelFamily.Sd15, "sd1.5" to ImageModelFamily.Sd15,
        "sd2" to ImageModelFamily.Sd2,
        "sdxl" to ImageModelFamily.Sdxl,
        "sd3" to ImageModelFamily.Sd3,
        "flux" to ImageModelFamily.Flux,
        "chroma" to ImageModelFamily.Chroma,
        "qwen_image" to ImageModelFamily.QwenImage,
        "z_image" to ImageModelFamily.ZImage,
        "wan" to ImageModelFamily.Wan
    )

    // Ordered: the first matching family wins, so more specific names come first.
    private val FILE_NAME_HINTS = listOf(
        listOf("wan2", "wan_2", "wan-2") to ImageModelFamily.Wan,
        listOf("qwen_image", "qwen-image") to ImageModelFamily.QwenImage,
        listOf("z_image", "z-image") to ImageModelFamily.ZImage,
        listOf("chroma") to ImageModelFamily.Chroma,
        listOf("flux") to ImageModelFamily.Flux,
        listOf("sd3", "sd_3", "stable-diffusion-3") to ImageModelFamily.Sd3,
        listOf("sdxl", "realvis", "juggernaut", "pony", "animagine", "_xl", "-xl", "xl_", "xl-") to ImageModelFamily.Sdxl,
        listOf("sd2", "sd_2", "v2-1", "v2_1") to ImageModelFamily.Sd2,
        listOf("sd15", "sd_1", "sd-1", "v1-5", "v1_5", "dreamshaper", "lcm") to ImageModelFamily.Sd15
    )

    /** Architecture metadata is authoritative; the file name is only a hint when metadata is missing. */
    fun detect(architecture: String?, vararg names: String): ImageModelFamily {
        val arch = architecture?.lowercase(Locale.ROOT)?.trim().orEmpty()
        ARCHITECTURES[arch]?.let { return it }
        val haystack = names.joinToString(" ").lowercase(Locale.ROOT)
        if (haystack.isBlank()) return ImageModelFamily.Unknown
        return FILE_NAME_HINTS.firstOrNull { (keys, _) -> keys.any { haystack.contains(it) } }?.second
            ?: ImageModelFamily.Unknown
    }
}

/** A diffusion model that stable-diffusion.cpp cannot run; an expected outcome, not a crash. */
class UnsupportedImageModelException(message: String) : IllegalStateException(message)

/** Turns a native image-generation failure into a message that says what was running and why it likely failed. */
object ImageGenerationDiagnostics {
    private const val MB = 1024L * 1024L

    fun describeFailure(
        nativeMessage: String?,
        family: ImageModelFamily,
        modelFileBytes: Long,
        availableRamMb: Long,
        width: Int,
        height: Int,
        backend: String = "stable-diffusion.cpp CPU"
    ): String {
        val reason = nativeMessage?.trim()?.removePrefix("Image generation failed:")?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("unknown error", ignoreCase = true) }
            ?: "the native runtime reported no error text"
        val modelMb = modelFileBytes / MB
        val memoryHint = if (availableRamMb in 1L until (modelMb * 3L / 2L + 1500L)) {
            " Only $availableRamMb MB of memory was free for a $modelMb MB model, so running out of memory is the most likely cause; close other apps or use a smaller quantization."
        } else ""
        return "Image generation failed (${family.label}, $backend, ${width}×$height): $reason.$memoryHint"
    }

    /** Failures the user can act on or that are simply not supported: no crash report should be filed. */
    fun isExpected(t: Throwable): Boolean =
        t is UnsupportedImageModelException || generateSequence(t.cause) { it.cause }.any { it is UnsupportedImageModelException }
}
