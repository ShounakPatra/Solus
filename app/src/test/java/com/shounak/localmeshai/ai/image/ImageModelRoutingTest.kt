package com.shounak.localmeshai.ai.image

import com.shounak.localmeshai.utils.GgufBundleInspector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageModelRoutingTest {
    @Test
    fun sdxlGgufIsRecognisedAsAnImageModelNotAText() {
        // ComfyUI-style SDXL conversion: architecture "sdxl", UNet tensors, no tokenizer.
        assertTrue(
            GgufBundleInspector.isDiffusionGgufMetadata(
                architecture = "sdxl",
                tensorNames = listOf("model.diffusion_model.input_blocks.0.0.weight"),
                kvKeys = listOf("general.architecture", "general.name")
            )
        )
        // A text model carries a tokenizer and is never an image model.
        assertFalse(
            GgufBundleInspector.isDiffusionGgufMetadata(
                architecture = "llama",
                tensorNames = listOf("token_embd.weight"),
                kvKeys = listOf("general.architecture", "tokenizer.ggml.tokens")
            )
        )
    }

    @Test
    fun sdxlIsDetectedFromMetadataOrFileName() {
        assertEquals(ImageModelFamily.Sdxl, ImageModelFamilyDetector.detect("sdxl", "anything.gguf"))
        assertEquals(ImageModelFamily.Sdxl, ImageModelFamilyDetector.detect(null, "RealVisXL_V5.0-Q5_K_M.gguf"))
        assertEquals(ImageModelFamily.Flux, ImageModelFamilyDetector.detect(null, "flux1-dev-Q4_K_S.gguf"))
        assertEquals(ImageModelFamily.Sd15, ImageModelFamilyDetector.detect(null, "dreamshaper-7-lcm-q4_0.gguf"))
        assertEquals(ImageModelFamily.Unknown, ImageModelFamilyDetector.detect(null, "mystery.gguf"))
        assertTrue(ImageModelFamily.Sdxl.isSupported)
    }

    @Test
    fun wanVideoModelsAreReportedAsUnsupportedWithAClearMessage() {
        val family = ImageModelFamilyDetector.detect("wan", "wan2.1_t2v.gguf")
        assertFalse(family.isSupported)
        assertTrue(family.unsupportedReason!!.contains("aren't supported yet"))
        assertTrue(ImageGenerationDiagnostics.isExpected(UnsupportedImageModelException("x")))
        assertTrue(ImageGenerationDiagnostics.isExpected(RuntimeException("wrapped", UnsupportedImageModelException("x"))))
        assertFalse(ImageGenerationDiagnostics.isExpected(IllegalStateException("boom")))
    }

    @Test
    fun aSelectedModelNeverFallsThroughToAnotherEngine() {
        // A selected SDXL GGUF (stable-diffusion.cpp) must not be handed to MiniT2I.
        assertFalse(imageFallbackAllowed(ImageBackendKind.StableDiffusionCpp, ImageBackendKind.OnnxMiniT2i))
        assertFalse(imageFallbackAllowed(ImageBackendKind.Bonsai, ImageBackendKind.OnnxMiniT2i))
        assertTrue(imageFallbackAllowed(ImageBackendKind.OnnxMiniT2i, ImageBackendKind.OnnxMiniT2i))
        // /imagine with a chat model selected may use whichever image engine is installed.
        assertTrue(imageFallbackAllowed(null, ImageBackendKind.OnnxMiniT2i))
    }

    @Test
    fun nativeFailureMessageNamesTheRealContextInsteadOfUnknownError() {
        val message = ImageGenerationDiagnostics.describeFailure(
            nativeMessage = "Image generation failed: unknown error",
            family = ImageModelFamily.Sdxl,
            modelFileBytes = 4_800L * 1024 * 1024,
            availableRamMb = 3_000L,
            width = 512,
            height = 512
        )
        assertFalse(message.contains("unknown error"))
        assertTrue(message.contains("Stable Diffusion XL"))
        assertTrue(message.contains("stable-diffusion.cpp CPU"))
        assertTrue(message.contains("512×512"))
        assertTrue("low memory should be called out", message.contains("running out of memory"))

        val withNative = ImageGenerationDiagnostics.describeFailure(
            "Image generation failed: alloc compute buffer failed", ImageModelFamily.Sd15, 1L shl 30, 12_000L, 512, 512
        )
        assertTrue(withNative.contains("alloc compute buffer failed"))
        assertFalse(withNative.contains("running out of memory"))
    }
}
