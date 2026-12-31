package com.shounak.localmeshai.ai

import ai.onnxruntime.OrtEnvironment
import android.content.Context
import android.os.Build
import com.shounak.localmeshai.BuildConfig
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.utils.InitCrashGuard
import java.io.File
import java.util.Locale

enum class NpuVendor(val displayName: String) {
    QUALCOMM("Qualcomm Snapdragon"),
    MEDIATEK("MediaTek Dimensity"),
    NONE("Unsupported / Generic SoC")
}

enum class NpuBackendSupport {
    SUPPORTED,
    UNSUPPORTED_SOC,
    NATIVE_LIBRARY_MISSING
}

data class FormatNpuCapability(
    val supported: Boolean,
    val backendLabel: String,
    val status: NpuBackendSupport,
    val reason: String
)

data class NpuCapabilitySnapshot(
    val vendor: NpuVendor,
    val manufacturer: String,
    val chipsetName: String,
    val socModelRaw: String,
    val qnnLibrariesDetected: Boolean,
    val neuroPilotLibrariesDetected: Boolean,
    val litertLm: FormatNpuCapability,
    val gguf: FormatNpuCapability,
    val onnx: FormatNpuCapability,
    val summaryReason: String,
    val npuWarningMessage: String? = null
) {
    val anyNpuSupported: Boolean
        get() = litertLm.supported || gguf.supported || onnx.supported

    val hasNpuWarning: Boolean
        get() = !npuWarningMessage.isNullOrBlank()

    val exactNpuName: String
        get() = NpuCapabilityDetector.resolveExactNpuName(vendor, socModelRaw, chipsetName, manufacturer)

    val primaryBadgeLabel: String
        get() = exactNpuName

    fun capabilityForFormat(format: ModelFormat?): FormatNpuCapability = when (format) {
        ModelFormat.LiteRtLm, ModelFormat.MediaPipeTask -> litertLm
        ModelFormat.GGUF -> gguf
        ModelFormat.Onnx -> onnx
        else -> FormatNpuCapability(
            supported = false,
            backendLabel = "CPU",
            status = NpuBackendSupport.UNSUPPORTED_SOC,
            reason = "NPU acceleration is not configured for this model format."
        )
    }
}

/**
 * Hardware-probing detector for Qualcomm Snapdragon NPU (QNN / Hexagon HTP) and
 * MediaTek Dimensity NPU (NeuroPilot APU). Safely falls back across API 30-37 without crashing.
 */
object NpuCapabilityDetector {
    private val QUALCOMM_CHIPSET_REGEX = Regex("""\b(SM\d{4}[A-Z0-9-]*|SDM\d{3,4}|MSM\d{4}|QCS\d{4}|QCM\d{4})\b""", RegexOption.IGNORE_CASE)
    private val MEDIATEK_DIMENSITY_REGEX = Regex("""\b(MT68\d{2}[A-Z0-9]*|MT69\d{2}[A-Z0-9]*|MT8\d{3}[A-Z0-9]*)\b""", RegexOption.IGNORE_CASE)

    private val QNN_SEARCH_LIBS = listOf(
        "libQnnHtp.so",
        "libQnnSystem.so",
        "libQnnHtpPrepare.so",
        "libcdsprpc.so"
    )
    private val NEUROPILOT_SEARCH_LIBS = listOf(
        "libneuron_adapter.so",
        "libneuron_adapter_mgvi.so",
        "libneuropilot_hal_utils.so",
        "libapu_mdw.so"
    )

    fun detect(context: Context, modelIdForCrashCheck: String? = null): NpuCapabilitySnapshot {
        val (manufacturer, socModel) = readBuildSocProperties()
        val cpuInfoHw = readCpuInfoHardware()
        val roHardware = Build.HARDWARE.orEmpty()
        val nativeLibDir = context.applicationInfo?.nativeLibraryDir

        val hasQnnLibs = hasAnyVendorLibrary(nativeLibDir, QNN_SEARCH_LIBS)
        val hasNeuroPilotLibs = hasAnyVendorLibrary(nativeLibDir, NEUROPILOT_SEARCH_LIBS)
        val hasOrtQnnEp = probeOnnxQnnProvider()
        val guardId = modelIdForCrashCheck?.takeIf { it.isNotBlank() }
        val npuNeedsWarning = guardId?.let { InitCrashGuard.shouldShowNpuWarning(context, it) } ?: true
        val npuHadEarlierFailure = guardId?.let { InitCrashGuard.hadNpuFailure(context, it) } ?: false

        return evaluate(
            manufacturer = manufacturer,
            socModel = socModel,
            cpuInfoHardware = cpuInfoHw,
            roHardware = roHardware,
            hasQnnLibs = hasQnnLibs,
            hasHexagonGgufBackend = BuildConfig.QNN_SDK_CONFIGURED,
            hasNeuroPilotLibs = hasNeuroPilotLibs,
            hasOrtQnnEp = hasOrtQnnEp,
            npuNeedsWarning = npuNeedsWarning,
            npuHadEarlierFailure = npuHadEarlierFailure
        )
    }

    /**
     * Pure deterministic evaluator suitable for host unit tests and runtime policy decisions.
     */
    fun evaluate(
        manufacturer: String,
        socModel: String,
        cpuInfoHardware: String = "",
        roHardware: String = "",
        hasQnnLibs: Boolean,
        hasHexagonGgufBackend: Boolean,
        hasNeuroPilotLibs: Boolean,
        hasOrtQnnEp: Boolean,
        npuNeedsWarning: Boolean = false,
        npuHadEarlierFailure: Boolean = false
    ): NpuCapabilitySnapshot {
        val combined = listOf(manufacturer, socModel, cpuInfoHardware, roHardware)
            .filter { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.US) }
            .joinToString(" ")
        val lower = combined.lowercase(Locale.US)

        val qualcommMatch = QUALCOMM_CHIPSET_REGEX.find(combined)?.value?.uppercase(Locale.US)
        val mediatekMatch = MEDIATEK_DIMENSITY_REGEX.find(combined)?.value?.uppercase(Locale.US)

        val vendor = when {
            lower.contains("qualcomm") || lower.contains("qti") || lower.contains("qcom") ||
                lower.contains("snapdragon") || qualcommMatch != null -> NpuVendor.QUALCOMM
            lower.contains("mediatek") || lower.contains("mtk") ||
                lower.contains("dimensity") || mediatekMatch != null -> NpuVendor.MEDIATEK
            else -> NpuVendor.NONE
        }

        val resolvedRawModel = socModel.ifBlank { qualcommMatch ?: mediatekMatch ?: roHardware }.trim()
        val resolvedManufacturer = manufacturer.ifBlank { runCatching { Build.MANUFACTURER.orEmpty() }.getOrDefault("") }.trim()
        val exactNpuName = resolveExactNpuName(vendor, resolvedRawModel, "", resolvedManufacturer)
        val chipsetName = when (vendor) {
            NpuVendor.QUALCOMM -> {
                val label = resolvedRawModel.ifBlank { "Snapdragon" }
                if (label.contains("Qualcomm", ignoreCase = true)) label else "Qualcomm $label"
            }
            NpuVendor.MEDIATEK -> {
                val label = resolvedRawModel.ifBlank { "Dimensity" }
                if (label.contains("MediaTek", ignoreCase = true)) label else "MediaTek $label"
            }
            NpuVendor.NONE -> combined.ifBlank { "Generic ARM64 SoC" }
        }

        val qcomNpuChip = qualcommMatch == null ||
            qualcommMatch.startsWith("SM8") ||
            qualcommMatch.startsWith("SM7") ||
            qualcommMatch.startsWith("SM6") ||
            qualcommMatch.startsWith("QCS") ||
            qualcommMatch.startsWith("QCM")

        val mtkNpuChip = mediatekMatch != null && (
            mediatekMatch.startsWith("MT68") ||
                mediatekMatch.startsWith("MT69") ||
                mediatekMatch.startsWith("MT8")
            )

        val litertCap = evaluateLiteRt(vendor, exactNpuName, qcomNpuChip, mtkNpuChip, hasQnnLibs, hasNeuroPilotLibs)
        val ggufCap = evaluateGguf(vendor, exactNpuName, qcomNpuChip, hasHexagonGgufBackend)
        val onnxCap = evaluateOnnx(vendor, exactNpuName, qcomNpuChip, hasQnnLibs, hasOrtQnnEp)

        val anySupported = litertCap.supported || ggufCap.supported || onnxCap.supported
        val npuWarning: String? = null

        val summary = when {
            vendor == NpuVendor.NONE -> "SoC ($chipsetName) uses Vulkan GPU & tuned ARM CPU (no QNN/NeuroPilot NPU)."
            anySupported -> "$exactNpuName ready on $chipsetName."
            else -> litertCap.reason
        }

        return NpuCapabilitySnapshot(
            vendor = vendor,
            manufacturer = manufacturer,
            chipsetName = chipsetName,
            socModelRaw = resolvedRawModel,
            qnnLibrariesDetected = hasQnnLibs,
            neuroPilotLibrariesDetected = hasNeuroPilotLibs,
            litertLm = litertCap,
            gguf = ggufCap,
            onnx = onnxCap,
            summaryReason = summary,
            npuWarningMessage = npuWarning
        )
    }

    fun resolveExactNpuName(
        vendor: NpuVendor,
        socModelRaw: String,
        chipsetName: String = "",
        manufacturer: String = ""
    ): String {
        val qcomCode = QUALCOMM_CHIPSET_REGEX.find(socModelRaw)?.value?.uppercase(Locale.US)
            ?: QUALCOMM_CHIPSET_REGEX.find(chipsetName)?.value?.uppercase(Locale.US)
        val mtkCode = MEDIATEK_DIMENSITY_REGEX.find(socModelRaw)?.value?.uppercase(Locale.US)
            ?: MEDIATEK_DIMENSITY_REGEX.find(chipsetName)?.value?.uppercase(Locale.US)
        val manufacturerFallback = manufacturer.trim()
            .takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            ?: runCatching { Build.MANUFACTURER?.trim() }.getOrNull()
                ?.takeIf { !it.isNullOrBlank() && !it.equals("unknown", ignoreCase = true) }
            ?: "NPU"
        return when (vendor) {
            NpuVendor.QUALCOMM -> {
                if (!qcomCode.isNullOrBlank()) "Hexagon NPU ($qcomCode)" else "Hexagon NPU"
            }
            NpuVendor.MEDIATEK -> when {
                mtkCode == null -> if (socModelRaw.isNotBlank()) "MediaTek (${socModelRaw.uppercase(Locale.US)})" else "MediaTek CPU"
                mtkCode.startsWith("MT6991") -> "MediaTek NPU 890"
                mtkCode.startsWith("MT6989") -> "MediaTek APU 790"
                mtkCode.startsWith("MT6985") -> "MediaTek APU 690"
                mtkCode.startsWith("MT6983") -> "MediaTek APU 590"
                mtkCode.startsWith("MT6899") -> "MediaTek NPU 880"
                mtkCode.startsWith("MT6897") -> "MediaTek APU 780"
                mtkCode.startsWith("MT6896") || mtkCode.startsWith("MT6895") -> "MediaTek APU 580"
                mtkCode.startsWith("MT6893") || mtkCode.startsWith("MT6891") || mtkCode.startsWith("MT6885") -> "MediaTek APU 3.0"
                mtkCode.startsWith("MT6886") -> "MediaTek APU 650"
                mtkCode.startsWith("MT6878") -> "MediaTek NPU 655"
                else -> "MediaTek APU ($mtkCode)"
            }
            NpuVendor.NONE -> manufacturerFallback
        }
    }

    private fun evaluateLiteRt(
        vendor: NpuVendor,
        exactNpuName: String,
        qcomNpuChip: Boolean,
        mtkNpuChip: Boolean,
        hasQnnLibs: Boolean,
        hasNeuroPilotLibs: Boolean
    ): FormatNpuCapability {
        if (vendor == NpuVendor.NONE) {
            return FormatNpuCapability(false, "GPU / CPU", NpuBackendSupport.UNSUPPORTED_SOC, "Device SoC does not expose Qualcomm QNN or MediaTek NeuroPilot NPU.")
        }
        return when (vendor) {
            NpuVendor.QUALCOMM -> when {
                !qcomNpuChip -> FormatNpuCapability(false, "GPU / CPU", NpuBackendSupport.UNSUPPORTED_SOC, "This Snapdragon tier lacks Hexagon HTP LLM acceleration.")
                !hasQnnLibs -> FormatNpuCapability(false, "GPU / CPU", NpuBackendSupport.NATIVE_LIBRARY_MISSING, "Qualcomm QNN runtime libraries (libQnnHtp.so / libcdsprpc.so) were not found on device or in NPU SDK jniLibs.")
                else -> FormatNpuCapability(true, exactNpuName, NpuBackendSupport.SUPPORTED, "LiteRT-LM Backend.NPU via $exactNpuName (QNN HTP).")
            }
            NpuVendor.MEDIATEK -> when {
                !mtkNpuChip -> FormatNpuCapability(false, "GPU / CPU", NpuBackendSupport.UNSUPPORTED_SOC, "MediaTek SoC is not a Dimensity MT68xx/MT69xx APU generation.")
                !hasNeuroPilotLibs -> FormatNpuCapability(false, "GPU / CPU", NpuBackendSupport.NATIVE_LIBRARY_MISSING, "MediaTek NeuroPilot libraries (libneuron_adapter.so) were not found on device or in NPU SDK jniLibs.")
                else -> FormatNpuCapability(true, exactNpuName, NpuBackendSupport.SUPPORTED, "LiteRT-LM Backend.NPU via $exactNpuName (NeuroPilot).")
            }
            NpuVendor.NONE -> FormatNpuCapability(false, "GPU / CPU", NpuBackendSupport.UNSUPPORTED_SOC, "Unsupported SoC.")
        }
    }

    private fun evaluateGguf(
        vendor: NpuVendor,
        exactNpuName: String,
        qcomNpuChip: Boolean,
        hasHexagonGgufBackend: Boolean
    ): FormatNpuCapability {
        return when (vendor) {
            NpuVendor.QUALCOMM -> when {
                !qcomNpuChip -> FormatNpuCapability(false, "Vulkan GPU / CPU", NpuBackendSupport.UNSUPPORTED_SOC, "Qualcomm Hexagon HTP backend requires SM6xxx/7xxx/8xxx class.")
                !hasHexagonGgufBackend -> FormatNpuCapability(false, "Vulkan GPU / CPU", NpuBackendSupport.NATIVE_LIBRARY_MISSING, "Hexagon SDK not configured during build (set hexagon.sdk.dir & hexagon.tools.dir in local.properties).")
                else -> FormatNpuCapability(true, exactNpuName, NpuBackendSupport.SUPPORTED, "llama.cpp GGML $exactNpuName backend.")
            }
            NpuVendor.MEDIATEK -> FormatNpuCapability(false, "Vulkan GPU / CPU", NpuBackendSupport.UNSUPPORTED_SOC, "llama.cpp has no universal MediaTek NeuroPilot GGUF backend; Solus routes GGUF to Vulkan GPU / tuned ARM CPU.")
            NpuVendor.NONE -> FormatNpuCapability(false, "Vulkan GPU / CPU", NpuBackendSupport.UNSUPPORTED_SOC, "GGUF routes to Vulkan GPU or tuned ARM CPU.")
        }
    }

    private fun evaluateOnnx(
        vendor: NpuVendor,
        exactNpuName: String,
        qcomNpuChip: Boolean,
        hasQnnLibs: Boolean,
        hasOrtQnnEp: Boolean
    ): FormatNpuCapability {
        return when (vendor) {
            NpuVendor.QUALCOMM -> when {
                !qcomNpuChip -> FormatNpuCapability(false, "XNNPACK CPU", NpuBackendSupport.UNSUPPORTED_SOC, "Qualcomm QNN EP requires SM6xxx/7xxx/8xxx Hexagon HTP.")
                hasQnnLibs && hasOrtQnnEp -> FormatNpuCapability(true, exactNpuName, NpuBackendSupport.SUPPORTED, "ONNX Runtime QNN Execution Provider ($exactNpuName).")
                else -> FormatNpuCapability(false, "XNNPACK CPU", NpuBackendSupport.NATIVE_LIBRARY_MISSING, "ORT QNN EP unavailable in current runtime; using XNNPACK (4 threads).")
            }
            NpuVendor.MEDIATEK -> FormatNpuCapability(false, "XNNPACK CPU", NpuBackendSupport.UNSUPPORTED_SOC, "MediaTek ONNX models default to XNNPACK (4 performance threads) for mixed int8/fp16 stability.")
            NpuVendor.NONE -> FormatNpuCapability(false, "XNNPACK CPU", NpuBackendSupport.UNSUPPORTED_SOC, "ONNX Runtime uses XNNPACK (4 performance threads).")
        }
    }

    private fun readBuildSocProperties(): Pair<String, String> {
        var manufacturer = ""
        var model = ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manufacturer = Build.SOC_MANUFACTURER.orEmpty().takeUnless { it.equals(Build.UNKNOWN, ignoreCase = true) }.orEmpty()
            model = Build.SOC_MODEL.orEmpty().takeUnless { it.equals(Build.UNKNOWN, ignoreCase = true) }.orEmpty()
        }
        if (manufacturer.isBlank()) manufacturer = readSysProp("ro.soc.manufacturer")
        if (model.isBlank()) {
            model = readSysProp("ro.soc.model")
                .ifBlank { readSysProp("ro.mediatek.platform") }
                .ifBlank { readSysProp("ro.vendor.mediatek.platform") }
                .ifBlank { readSysProp("ro.board.platform") }
        }
        return manufacturer to model
    }

    private fun readSysProp(key: String): String = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val method = cls.getMethod("get", String::class.java, String::class.java)
        (method.invoke(null, key, "") as? String)?.trim().orEmpty()
    }.getOrDefault("")

    private fun readCpuInfoHardware(): String = runCatching {
        File("/proc/cpuinfo").useLines { lines ->
            lines.firstOrNull { line ->
                line.startsWith("Hardware", ignoreCase = true) || line.startsWith("Model", ignoreCase = true)
            }?.substringAfter(":")?.trim().orEmpty()
        }
    }.getOrDefault("")

    private fun hasAnyVendorLibrary(appNativeLibDir: String?, libNames: List<String>): Boolean {
        val dirs = buildList {
            if (!appNativeLibDir.isNullOrBlank()) add(appNativeLibDir)
            add("/vendor/lib64")
            add("/vendor/lib64/egl")
            add("/system/vendor/lib64")
            add("/odm/lib64")
        }
        return dirs.any { dir ->
            libNames.any { lib ->
                runCatching { File(dir, lib).exists() }.getOrDefault(false)
            }
        }
    }

    private fun probeOnnxQnnProvider(): Boolean = runCatching {
        OrtEnvironment.getAvailableProviders().any { provider ->
            provider.name.contains("QNN", ignoreCase = true)
        }
    }.getOrDefault(false)
}
