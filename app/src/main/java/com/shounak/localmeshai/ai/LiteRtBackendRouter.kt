package com.shounak.localmeshai.ai

import android.content.Context
import com.shounak.localmeshai.models.ModelBundle
import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.models.ModelCatalog
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.InferenceBackend
import com.shounak.localmeshai.utils.InitCrashGuard
import com.shounak.localmeshai.utils.NativeModelInfoResult
import com.shounak.localmeshai.utils.NonGgufBundleInspector
import java.io.File
import java.util.Locale

/**
 * Pure and context-aware hardware router for LiteRT-LM models.
 *
 * Custom/imported `.litertlm` models never auto-select an NPU delegate unless the bundle
 * metadata explicitly verifies NPU support matching the device vendor/SoC.
 */
internal object LiteRtBackendRouter {

    private val CATALOG_MODEL_IDS: Set<String> by lazy {
        ModelCatalog.defaultModels.map { it.id }.toSet()
    }

    fun isCustomOrImportedModel(modelId: String, bundle: ModelBundle? = null): Boolean {
        if (bundle?.isStorageImport == true) return true
        val trimmed = modelId.trim()
        if (trimmed.isBlank()) return true
        if (trimmed.startsWith("custom_", ignoreCase = true) ||
            trimmed.startsWith("storage_", ignoreCase = true) ||
            trimmed.startsWith("local_", ignoreCase = true)
        ) {
            return true
        }
        return trimmed !in CATALOG_MODEL_IDS
    }

    fun resolveExplicitNpuSupport(
        capabilities: ModelCapabilities?,
        nativeInfo: NativeModelInfoResult.Success?,
        deviceVendor: NpuVendor,
        deviceSocModel: String
    ): Boolean {
        if (deviceVendor == NpuVendor.NONE) return false
        val backends = nativeInfo?.supportedBackends?.takeIf { it.isNotEmpty() }
            ?: capabilities?.supportedBackends.orEmpty()
        if ("NPU" !in backends) return false

        val brand = nativeInfo?.npuBrand ?: capabilities?.npuBrand
        if (!brand.isNullOrBlank() && !brand.equals("UNKNOWN", ignoreCase = true)) {
            val expectedBrand = when (deviceVendor) {
                NpuVendor.MEDIATEK -> "MEDIATEK"
                NpuVendor.QUALCOMM -> "QUALCOMM"
                NpuVendor.NONE -> return false
            }
            if (!brand.equals(expectedBrand, ignoreCase = true)) return false
        }

        val targetSoc = (nativeInfo?.socName ?: capabilities?.npuSocName)?.trim().orEmpty()
        val deviceSoc = deviceSocModel.trim()
        if (targetSoc.isNotBlank() && deviceSoc.isNotBlank()) {
            val targetLower = targetSoc.lowercase(Locale.US)
            val deviceLower = deviceSoc.lowercase(Locale.US)
            if (targetLower != deviceLower &&
                !deviceLower.contains(targetLower) &&
                !targetLower.contains(deviceLower)
            ) {
                return false
            }
        }
        return true
    }

    fun selectBackend(
        preferredBackend: String,
        isCustomModel: Boolean,
        npuDeviceSupported: Boolean,
        modelSupportsNpu: Boolean,
        modelHasBackendMetadata: Boolean,
        modelSupportsGpu: Boolean,
        gpuDeviceSafe: Boolean,
        isNpuBlacklisted: Boolean,
        isGpuBlacklisted: Boolean,
        tunedReceiptBackend: String?
    ): InferenceBackend {
        val pref = preferredBackend.trim().uppercase(Locale.US)
        return when (pref) {
            "CPU" -> InferenceBackend.LITERT_CPU
            "VULKAN", "GPU" -> InferenceBackend.LITERT_GPU
            "NPU" -> when {
                npuDeviceSupported -> InferenceBackend.LITERT_NPU
                gpuDeviceSafe -> InferenceBackend.LITERT_GPU
                else -> InferenceBackend.LITERT_CPU
            }
            else -> {
                val canAutoNpu = npuDeviceSupported && !isNpuBlacklisted &&
                    if (isCustomModel) modelSupportsNpu else (!modelHasBackendMetadata || modelSupportsNpu)
                val canAutoGpu = gpuDeviceSafe && !isGpuBlacklisted && modelSupportsGpu

                when (tunedReceiptBackend?.trim()?.uppercase(Locale.US)) {
                    "NPU" -> when {
                        canAutoNpu -> InferenceBackend.LITERT_NPU
                        canAutoGpu -> InferenceBackend.LITERT_GPU
                        else -> InferenceBackend.LITERT_CPU
                    }
                    "GPU" -> if (canAutoGpu) InferenceBackend.LITERT_GPU else InferenceBackend.LITERT_CPU
                    "CPU" -> InferenceBackend.LITERT_CPU
                    else -> when {
                        canAutoNpu -> InferenceBackend.LITERT_NPU
                        canAutoGpu -> InferenceBackend.LITERT_GPU
                        else -> InferenceBackend.LITERT_CPU
                    }
                }
            }
        }
    }

    data class RoutingDecision(
        val backend: InferenceBackend,
        val effectivePreference: String,
        val isCustomModel: Boolean,
        val canTryNpu: Boolean,
        val npuSnapshot: NpuCapabilitySnapshot,
        val nativeInfo: NativeModelInfoResult.Success?
    )

    fun resolveForModel(
        context: Context,
        modelId: String,
        modelPath: String,
        detectedFormat: ModelFormat?,
        configuredContextWindow: Int?,
        globalOrOverridePreference: String,
        capabilities: ModelCapabilities? = null,
        bundle: ModelBundle? = null,
        hasExplicitPreferenceOverride: Boolean = false
    ): RoutingDecision {
        val profileBackend = if (hasExplicitPreferenceOverride) {
            null
        } else {
            runCatching {
                com.shounak.localmeshai.features.WorkspacePreferences.get(context).profile(modelId).backendPreference
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        val effectivePref = (profileBackend ?: globalOrOverridePreference).trim().uppercase(Locale.US)
            .ifBlank { "AUTO" }

        val npuSnapshot = NpuCapabilityDetector.detect(context, modelId)
        val isCustom = isCustomOrImportedModel(modelId, bundle)
        val isSupportedContainer = detectedFormat == ModelFormat.LiteRtLm || detectedFormat == ModelFormat.MediaPipeTask

        val nativeInfo = if (detectedFormat == ModelFormat.LiteRtLm && modelPath.isNotBlank() && File(modelPath).isFile) {
            NonGgufBundleInspector.nativeModelInfoReader.inspect(modelPath) as? NativeModelInfoResult.Success
        } else {
            null
        }

        val verifiedBackends = nativeInfo?.supportedBackends?.takeIf { it.isNotEmpty() }
            ?: capabilities?.supportedBackends.orEmpty()
        val hasBackendMetadata = verifiedBackends.isNotEmpty()
        val modelSupportsNpu = resolveExplicitNpuSupport(
            capabilities = capabilities,
            nativeInfo = nativeInfo,
            deviceVendor = npuSnapshot.vendor,
            deviceSocModel = npuSnapshot.socModelRaw
        )
        val modelSupportsGpu = !hasBackendMetadata || "GPU" in verifiedBackends

        val npuBlacklisted = InitCrashGuard.isBackendBlacklisted(context, modelId, InitCrashGuard.BACKEND_NPU)
        val gpuBlacklisted = InitCrashGuard.isBackendBlacklisted(context, modelId, InitCrashGuard.BACKEND_GPU) ||
            RuntimeSpeedTuner.isGpuVetoed(context, modelId, modelPath) ||
            InitCrashGuard.blockedCrashMayHaveUsedGpu(context, modelId)

        val receiptBackend = RuntimeSpeedTuner.readLiteRtReceiptBackend(
            context = context,
            id = modelId,
            path = modelPath,
            tokens = configuredContextWindow
        )

        val npuDeviceSupported = isSupportedContainer && npuSnapshot.litertLm.supported
        val backend = selectBackend(
            preferredBackend = effectivePref,
            isCustomModel = isCustom,
            npuDeviceSupported = npuDeviceSupported,
            modelSupportsNpu = modelSupportsNpu,
            modelHasBackendMetadata = hasBackendMetadata,
            modelSupportsGpu = modelSupportsGpu,
            gpuDeviceSafe = DeviceUtils.supportsLiteRtLmGpu(),
            isNpuBlacklisted = npuBlacklisted,
            isGpuBlacklisted = gpuBlacklisted,
            tunedReceiptBackend = receiptBackend
        )

        val canTryNpu = npuDeviceSupported && !npuBlacklisted &&
            if (isCustom) modelSupportsNpu else (!hasBackendMetadata || modelSupportsNpu)

        return RoutingDecision(
            backend = backend,
            effectivePreference = effectivePref,
            isCustomModel = isCustom,
            canTryNpu = canTryNpu,
            npuSnapshot = npuSnapshot,
            nativeInfo = nativeInfo
        )
    }
}
