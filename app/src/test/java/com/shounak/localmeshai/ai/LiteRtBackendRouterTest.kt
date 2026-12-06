package com.shounak.localmeshai.ai

import com.shounak.localmeshai.features.ModelProfile
import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.utils.InferenceBackend
import com.shounak.localmeshai.utils.ModelMemoryAssessment
import com.shounak.localmeshai.utils.NativeModelInfoResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteRtBackendRouterTest {

    @Test
    fun `custom litertlm model without NPU metadata is never routed to MediaTek NPU`() {
        assertTrue(LiteRtBackendRouter.isCustomOrImportedModel("custom_text_lfm3_1_7b"))
        assertFalse(LiteRtBackendRouter.isCustomOrImportedModel("gemma4_e2b_litertlm"))

        // MediaTek Dimensity 7300 (MT6878): NPU 655 supported on SoC, GPU unsafe (Mali-G615 blocked).
        // Custom LFM3-1.7B without NPU metadata must route to CPU, never NPU.
        val backendOnMt6878 = LiteRtBackendRouter.selectBackend(
            preferredBackend = "AUTO",
            isCustomModel = true,
            npuDeviceSupported = true,
            modelSupportsNpu = false,
            modelHasBackendMetadata = false,
            modelSupportsGpu = true,
            gpuDeviceSafe = false,
            isNpuBlacklisted = false,
            isGpuBlacklisted = false,
            tunedReceiptBackend = null
        )
        assertEquals(InferenceBackend.LITERT_CPU, backendOnMt6878)

        // Even if a stale speed receipt said NPU, custom model without verified NPU metadata must skip NPU.
        val backendWithStaleReceipt = LiteRtBackendRouter.selectBackend(
            preferredBackend = "AUTO",
            isCustomModel = true,
            npuDeviceSupported = true,
            modelSupportsNpu = false,
            modelHasBackendMetadata = true,
            modelSupportsGpu = true,
            gpuDeviceSafe = false,
            isNpuBlacklisted = false,
            isGpuBlacklisted = false,
            tunedReceiptBackend = "NPU"
        )
        assertEquals(InferenceBackend.LITERT_CPU, backendWithStaleReceipt)
    }

    @Test
    fun `custom litertlm model defaults to GPU when safe and CPU when GPU unsafe or blacklisted`() {
        val gpuDefault = LiteRtBackendRouter.selectBackend(
            preferredBackend = "AUTO",
            isCustomModel = true,
            npuDeviceSupported = true,
            modelSupportsNpu = false,
            modelHasBackendMetadata = true,
            modelSupportsGpu = true,
            gpuDeviceSafe = true,
            isNpuBlacklisted = false,
            isGpuBlacklisted = false,
            tunedReceiptBackend = null
        )
        assertEquals(InferenceBackend.LITERT_GPU, gpuDefault)

        val gpuBlacklistedFallback = LiteRtBackendRouter.selectBackend(
            preferredBackend = "AUTO",
            isCustomModel = true,
            npuDeviceSupported = true,
            modelSupportsNpu = false,
            modelHasBackendMetadata = true,
            modelSupportsGpu = true,
            gpuDeviceSafe = true,
            isNpuBlacklisted = false,
            isGpuBlacklisted = true,
            tunedReceiptBackend = "GPU"
        )
        assertEquals(InferenceBackend.LITERT_CPU, gpuBlacklistedFallback)
    }

    @Test
    fun `custom litertlm model only auto-selects NPU when metadata explicitly verifies matching NPU`() {
        val noNpuCaps = ModelCapabilities(supportedBackends = setOf("CPU", "GPU"))
        assertFalse(
            LiteRtBackendRouter.resolveExplicitNpuSupport(
                capabilities = noNpuCaps,
                nativeInfo = null,
                deviceVendor = NpuVendor.MEDIATEK,
                deviceSocModel = "MT6878"
            )
        )

        val qualcommOnlyCaps = ModelCapabilities(
            supportedBackends = setOf("CPU", "GPU", "NPU"),
            npuBrand = "QUALCOMM",
            npuSocName = "SM8650"
        )
        assertFalse(
            LiteRtBackendRouter.resolveExplicitNpuSupport(
                capabilities = qualcommOnlyCaps,
                nativeInfo = null,
                deviceVendor = NpuVendor.MEDIATEK,
                deviceSocModel = "MT6878"
            )
        )

        val matchingMediaTekNative = NativeModelInfoResult.Success(
            isEmbedding = false,
            supportsVision = false,
            supportsAudio = false,
            maxContextTokens = 2048,
            supportedBackends = setOf("CPU", "NPU"),
            npuBrand = "MEDIATEK",
            socName = "MT6878"
        )
        assertTrue(
            LiteRtBackendRouter.resolveExplicitNpuSupport(
                capabilities = null,
                nativeInfo = matchingMediaTekNative,
                deviceVendor = NpuVendor.MEDIATEK,
                deviceSocModel = "MT6878"
            )
        )

        val selected = LiteRtBackendRouter.selectBackend(
            preferredBackend = "AUTO",
            isCustomModel = true,
            npuDeviceSupported = true,
            modelSupportsNpu = true,
            modelHasBackendMetadata = true,
            modelSupportsGpu = true,
            gpuDeviceSafe = false,
            isNpuBlacklisted = false,
            isGpuBlacklisted = false,
            tunedReceiptBackend = null
        )
        assertEquals(InferenceBackend.LITERT_NPU, selected)
    }

    @Test
    fun `manual override in model profile selects requested backend and serializes cleanly`() {
        val profile = ModelProfile(
            systemPrompt = "Be brief",
            contextTokens = 2048,
            backendPreference = "CPU"
        )
        val roundTripped = ModelProfile.fromJson(JSONObject(profile.toJson().toString()))
        assertEquals("CPU", roundTripped.backendPreference)

        assertEquals(
            InferenceBackend.LITERT_NPU,
            LiteRtBackendRouter.selectBackend(
                preferredBackend = "NPU",
                isCustomModel = true,
                npuDeviceSupported = true,
                modelSupportsNpu = false,
                modelHasBackendMetadata = false,
                modelSupportsGpu = true,
                gpuDeviceSafe = true,
                isNpuBlacklisted = true,
                isGpuBlacklisted = false,
                tunedReceiptBackend = null
            )
        )
    }

    @Test
    fun `liteRtCpuThreads caps CPU threads at 4 and available RAM check guards against LMK`() {
        val eightCore = RuntimeExecutionPolicy.resolve(
            availableProcessors = 8,
            totalRamGb = 12.0,
            isPowerSaveMode = false,
            tunedThreads = 6
        )
        assertEquals(6, eightCore.cpuThreads)
        assertEquals(4, RuntimeExecutionPolicy.liteRtCpuThreads(eightCore))

        val model18Gb = 1_800_000_000L
        val tooLow = ModelMemoryAssessment.checkAvailableRam(
            availableBytes = 1_950_000_000L,
            lowMemory = false,
            modelBytes = model18Gb
        )
        assertFalse(tooLow.first)
        assertTrue(tooLow.second.contains("critically low", ignoreCase = true))
        assertFalse(RuntimeExecutionPolicy.isRecoverableInitFailure(IllegalStateException(tooLow.second)))

        val sufficient = ModelMemoryAssessment.checkAvailableRam(
            availableBytes = 2_600_000_000L,
            lowMemory = false,
            modelBytes = model18Gb
        )
        assertTrue(sufficient.first)

        val tfliteUnpackTooLow = ModelMemoryAssessment.checkAvailableRam(
            availableBytes = 2_600_000_000L,
            lowMemory = false,
            modelBytes = model18Gb,
            format = com.shounak.localmeshai.models.ModelFormat.TensorFlowLite
        )
        assertFalse(tfliteUnpackTooLow.first)
        assertTrue(tfliteUnpackTooLow.second.contains(".tflite", ignoreCase = true))

        val npu23GbModel = 2_300_000_000L
        val npu28GbFree = ModelMemoryAssessment.checkAvailableRam(
            availableBytes = 2_800_000_000L,
            lowMemory = false,
            modelBytes = npu23GbModel,
            format = com.shounak.localmeshai.models.ModelFormat.LiteRtLm,
            isNpuBackend = true
        )
        assertFalse(npu28GbFree.first)
        assertTrue(npu28GbFree.second.contains("NPU", ignoreCase = true))
    }
}
