package com.shounak.localmeshai.utils

import com.shounak.localmeshai.models.ModelFormat
import org.junit.Assert.*
import org.junit.Test

class ContextAndAudioAdmissionTest {
    @Test fun safetyContextUsesRuntimeLimits() {
        assertEquals(4096, DeviceUtils.effectiveContextTokens(ModelFormat.GGUF, 7.3, 131072))
        assertEquals(1536, DeviceUtils.effectiveContextTokens(ModelFormat.GGUF, 4.0, 131072, modelParamsB=.5f))
        assertEquals(8192, DeviceUtils.effectiveContextTokens(ModelFormat.LiteRtLm, 8.0, 131072))
        assertEquals(4096, DeviceUtils.effectiveContextTokens(ModelFormat.LiteRtLm, 7.3, 8192, modelParamsB = 4.0f))
        assertEquals(512, DeviceUtils.effectiveContextTokens(ModelFormat.GGUF, 8.0, 512))
    }
    @Test fun audioAtLimitAccepted() { AudioUtils.validateImportedAudioDuration(30000,30000) }
    @Test(expected=IllegalArgumentException::class) fun longerAudioMustNotSilentlyTruncate() {
        AudioUtils.validateImportedAudioDuration(60000,30000)
    }
    @Test fun availableRamAssessmentFlagsOversizedDownloadAndInit() {
        val model = com.shounak.localmeshai.models.ModelInfo(
            id = "test_large",
            name = "Large Model 4B",
            size = "3.0 GB",
            status = com.shounak.localmeshai.models.ModelStatus.NotDownloaded,
            type = com.shounak.localmeshai.models.ModelType.Text,
            fileName = "large-q4.gguf",
            description = "Test",
            backend = "GGUF",
            deviceTarget = "All"
        )
        // Available RAM < 3.0 GB -> warns on both download and init
        val lowDownload = ModelMemoryAssessment.assessAvailableRam(
            availableBytes = 2_000_000_000L,
            totalBytes = 8_000_000_000L,
            lowMemory = false,
            model = model,
            isDownload = true
        )
        assertTrue(lowDownload.exceedsAvailableRam)

        // Available RAM 3.2 GB -> download ok, init exceeds (~3.66 GB runtime needed)
        val downloadOk = ModelMemoryAssessment.assessAvailableRam(
            availableBytes = 3_200_000_000L,
            totalBytes = 8_000_000_000L,
            lowMemory = false,
            model = model,
            isDownload = true
        )
        assertFalse(downloadOk.exceedsAvailableRam)
        val initWarn = ModelMemoryAssessment.assessAvailableRam(
            availableBytes = 3_200_000_000L,
            totalBytes = 8_000_000_000L,
            lowMemory = false,
            model = model,
            isDownload = false
        )
        assertTrue(initWarn.exceedsAvailableRam)
    }
}
