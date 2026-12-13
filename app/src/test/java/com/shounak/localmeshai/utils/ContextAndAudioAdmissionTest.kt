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
    @Test fun availableRamAssessmentFlagsOversizedDownloadAndAllowsReclaimableHeadroom() {
        val model = com.shounak.localmeshai.models.ModelInfo(
            id = "test_large",
            name = "Large Model 4B",
            size = "4.10 GB",
            status = com.shounak.localmeshai.models.ModelStatus.NotDownloaded,
            type = com.shounak.localmeshai.models.ModelType.Text,
            fileName = "large-q4.gguf",
            description = "Test",
            backend = "GGUF",
            deviceTarget = "All"
        )
        // 8 GB total -> +768 MiB (~805 MB) reclaimable headroom on init, 0 on download.
        // 2.8 GB avail vs 4.10 GB model -> warns on download directly against available RAM!
        val lowDownload = ModelMemoryAssessment.assessAvailableRam(
            availableBytes = 2_800_000_000L,
            totalBytes = 8_000_000_000L,
            lowMemory = false,
            model = model,
            isDownload = true
        )
        assertTrue(lowDownload.exceedsAvailableRam)

        // 4.5 GB avail -> download ok
        val downloadOk = ModelMemoryAssessment.assessAvailableRam(
            availableBytes = 4_500_000_000L,
            totalBytes = 8_000_000_000L,
            lowMemory = false,
            model = model,
            isDownload = true
        )
        assertFalse(downloadOk.exceedsAvailableRam)

        // Small model 3.0 GB on 3.0 GB avail + 768 MiB reclaimable -> init (~3.66 GB) fits via background app compression
        val slightOverAvail = model.copy(size = "3.0 GB")
        val reclaimableOk = ModelMemoryAssessment.assessAvailableRam(
            availableBytes = 3_000_000_000L,
            totalBytes = 8_000_000_000L,
            lowMemory = false,
            model = slightOverAvail,
            isDownload = false
        )
        assertFalse(reclaimableOk.exceedsAvailableRam)
        assertTrue(reclaimableOk.reclaimableRamBytes > 0L)

        // 2.8 GB avail vs 4.10 GB model (~5.0 GB runtime) -> init warns cleanly
        val initWarn = ModelMemoryAssessment.assessAvailableRam(
            availableBytes = 2_800_000_000L,
            totalBytes = 8_000_000_000L,
            lowMemory = false,
            model = model,
            isDownload = false
        )
        assertTrue(initWarn.exceedsAvailableRam)
    }
}
