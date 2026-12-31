package com.shounak.localmeshai.utils

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import com.shounak.localmeshai.BuildConfig
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelType
import java.util.Locale

enum class InferenceBackend {
    MEDIAPIPE,
    LITERT_NPU,
    LITERT_GPU,
    LITERT_CPU
}

object DeviceUtils {
    private const val MIN_RAM_GIB_FOR_SAFE_2B_LITERT_LM = 5.0

    fun getTotalRamGB(context: Context): Double {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 6.0
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return memoryInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
    }

    fun isLowRamDevice(context: Context): Boolean {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (activityManager?.isLowRamDevice == true) return true
        return getTotalRamGB(context) < 6.0
    }

    fun recommendedContextWindow(context: Context, modelParamsB: Float? = null): Int {
        return recommendedContextWindowForRam(getTotalRamGB(context), modelParamsB)
    }

    fun recommendedContextWindowForRam(totalRamGB: Double, modelParamsB: Float? = null): Int {
        val isSmallModel = (modelParamsB != null && modelParamsB <= 2.0f)
        return when {
            totalRamGB < 4.5 -> if (isSmallModel) 1536 else 1024
            totalRamGB < 7.0 -> 2048
            totalRamGB < 11.0 -> 4096
            else -> 8192
        }
    }

    fun recommendedThreadCount(context: Context): Int {
        return com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolve(context).cpuThreads
    }

    /**
     * Checks if the current app process is running in 64-bit mode.
     * Solus dropped armeabi-v7a (32-bit ARM) and requires 64-bit architectures (arm64-v8a, x86_64).
     */
    fun is64BitDevice(): Boolean {
        return android.os.Process.is64Bit()
    }

    /**
     * Validates that the device provides supported 64-bit native ABIs.
     */
    fun isSupportedAbi(): Boolean {
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""
        return (primaryAbi == "arm64-v8a" || primaryAbi == "x86_64") && is64BitDevice()
    }

    fun recommendedThreadCountForCoresAndRam(cores: Int, totalRamGB: Double): Int {
        return when {
            totalRamGB < 4.5 -> minOf(2, maxOf(1, cores / 2))
            cores <= 4 -> maxOf(1, cores - 1)
            else -> 4
        }
    }

    fun recommendedBatchSize(context: Context): Pair<Int, Int> {
        return recommendedBatchSizeForRam(getTotalRamGB(context))
    }

    fun recommendedBatchSizeForRam(totalRamGB: Double): Pair<Int, Int> {
        return when {
            totalRamGB < 4.5 -> 256 to 128
            totalRamGB < 7.0 -> 512 to 256
            else -> 512 to 512
        }
    }

    fun getAvailableRamMb(context: Context): Long {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 2048L
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return memoryInfo.availMem / (1024L * 1024L)
    }

    fun getBatteryTemperatureCelsius(context: Context): Float? {
        return runCatching {
            val intent = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val temp10ths = intent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (temp10ths > 0) temp10ths / 10f else null
        }.getOrNull()
    }

    fun selectBackend(modelInfo: ModelInfo, availableRamMb: Long): InferenceBackend {
        return selectBackend(modelInfo.fileName, availableRamMb)
    }

    fun selectBackend(fileName: String, availableRamMb: Long): InferenceBackend {
        val isLiteRTModel = fileName.endsWith(".litertlm", ignoreCase = true)
        val isHighRam = availableRamMb > 6_000

        return when {
            !isLiteRTModel -> InferenceBackend.MEDIAPIPE
            isHighRam && supportsLiteRtLmGpu() -> InferenceBackend.LITERT_GPU
            else -> InferenceBackend.LITERT_CPU
        }
    }

    fun selectBackendForModelFile(context: Context, fileName: String): InferenceBackend {
        return selectBackend(fileName, getAvailableRamMb(context))
    }

    fun checkModelSafetyProfile(
        context: Context,
        modelInfo: ModelInfo
    ): Pair<Boolean, String> {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true to ""
        val total = runCatching {
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            info.totalMem / (1024.0 * 1024.0 * 1024.0)
        }.getOrNull() ?: return true to ""
        val requested = com.shounak.localmeshai.features.WorkspacePreferences.get(context).profile(modelInfo.id).contextTokens ?: 2048
        val capacity = modelInfo.bundle?.capabilities?.contextLength ?: modelInfo.downloadSpec?.capabilities?.contextLength
        val effective = effectiveContextTokens(modelInfo.bundle?.format ?: ModelFormat.fromFileName(modelInfo.fileName), total, requested, capacity, estimateModelParametersB(modelInfo.name, modelInfo.size))
        return ModelMemoryAssessment.check(total, modelInfo, effective)
    }

    fun effectiveContextTokens(format: ModelFormat?, ramGiB: Double, requested: Int, capacity: Int? = null, modelParamsB: Float? = null): Int {
        val runtimeLimit = when (format) {
            ModelFormat.GGUF -> recommendedContextWindowForRam(ramGiB, modelParamsB)
            ModelFormat.LiteRtLm -> if (ramGiB < 7.6 && modelParamsB != null && modelParamsB >= 3.0f) {
                recommendedContextWindowForRam(ramGiB, modelParamsB)
            } else {
                8192
            }
            ModelFormat.MediaPipeTask -> 4096
            else -> Int.MAX_VALUE
        }
        return minOf(requested.coerceAtLeast(2), capacity?.takeIf { it > 0 } ?: Int.MAX_VALUE, runtimeLimit)
    }

    fun checkModelSafetyProfileForRam(
        totalRamGB: Double,
        modelInfo: ModelInfo
    ): Pair<Boolean, String> = ModelMemoryAssessment.check(totalRamGB, modelInfo)

    fun isDeviceCompatible(context: Context): Pair<Boolean, String> {
        val ram = getTotalRamGB(context)
        return true to "Device ready: ${String.format(Locale.US, "%.1f", ram)} GiB usable RAM, ${deviceChipLabel()}"
    }

    fun canInitializeLiteRtLm(
        context: Context,
        modelId: String,
        modelName: String = "",
        modelSize: String = "",
        isVision: Boolean = false,
        fileName: String = "",
        backendLabel: String = "",
        supportsAudioInput: Boolean = false,
        modelFilePath: String? = null
    ): Pair<Boolean, String> {
        // Chipset lists choose a backend; lack of a whitelist entry is not proof of incompatibility.
        val model = ModelInfo(modelId, modelName, modelSize, com.shounak.localmeshai.models.ModelStatus.Available,
            if (isVision) ModelType.Vision else ModelType.Text, fileName.ifBlank { "$modelId.litertlm" },
            description = "", backend = backendLabel, deviceTarget = "", supportsAudioInput = supportsAudioInput,
            localPath = modelFilePath)
        return checkModelSafetyProfile(context, model)
    }

    fun checkAvailableRamForModel(
        context: Context,
        modelPath: String,
        modelSize: String = "",
        bundle: com.shounak.localmeshai.models.ModelBundle? = null,
        format: ModelFormat? = null,
        isNpuBackend: Boolean = false
    ): Pair<Boolean, String> {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return true to ""
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val fileBytes = bundle?.totalSizeBytes?.takeIf { it > 0L }
            ?: modelPath.takeIf { it.isNotBlank() }?.let { java.io.File(it).takeIf { f -> f.isFile }?.length() }
                ?.takeIf { it > 0L }
            ?: ModelMemoryAssessment.parseDeclaredSizeBytes(modelSize)
            ?: 0L
        val resolvedFormat = format ?: bundle?.format ?: modelPath.takeIf { it.isNotBlank() }?.let { ModelFormat.fromFileName(it) }
        val reclaimableBytes = ModelMemoryAssessment.estimateReclaimableRamBytes(memoryInfo.availMem, memoryInfo.totalMem)
        return ModelMemoryAssessment.checkAvailableRam(
            availableBytes = memoryInfo.availMem,
            lowMemory = memoryInfo.lowMemory,
            modelBytes = fileBytes,
            format = resolvedFormat,
            isNpuBackend = isNpuBackend,
            reclaimableBytes = reclaimableBytes
        )
    }

    fun checkBonsaiAvailableRam(
        context: Context,
        size: Int = 256
    ): Pair<Boolean, String> {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return true to ""
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return ModelMemoryAssessment.checkBonsaiAvailableRam(
            availableBytes = memoryInfo.availMem,
            lowMemory = memoryInfo.lowMemory,
            size = size
        )
    }

    internal fun assessAvailableRamForModel(
        context: Context,
        model: ModelInfo,
        isDownload: Boolean,
        isNpuBackend: Boolean = false
    ): ModelMemoryAssessment.AvailableRamAssessment {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return ModelMemoryAssessment.AvailableRamAssessment(
                exceedsAvailableRam = false,
                availableRamBytes = 0L,
                reclaimableRamBytes = 0L,
                totalRamBytes = 0L,
                modelSizeBytes = ModelMemoryAssessment.resolveDeclaredModelBytes(model),
                estimatedRequiredBytes = 0L,
                lowMemory = false
            )
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return ModelMemoryAssessment.assessAvailableRam(
            availableBytes = memoryInfo.availMem,
            totalBytes = memoryInfo.totalMem,
            lowMemory = memoryInfo.lowMemory,
            model = model,
            isDownload = isDownload,
            isNpuBackend = isNpuBackend
        )
    }

    internal fun assessAvailableRamForDeclaredSize(
        context: Context,
        modelBytes: Long,
        isDownload: Boolean
    ): ModelMemoryAssessment.AvailableRamAssessment {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return ModelMemoryAssessment.AvailableRamAssessment(
                exceedsAvailableRam = false,
                availableRamBytes = 0L,
                reclaimableRamBytes = 0L,
                totalRamBytes = 0L,
                modelSizeBytes = modelBytes,
                estimatedRequiredBytes = modelBytes,
                lowMemory = false
            )
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val requiredBytes = if (modelBytes > 0L) maxOf((modelBytes * 1.22).toLong(), modelBytes + 400L * 1024L * 1024L) else 0L
        val reclaimableBytes = if (isDownload) 0L else ModelMemoryAssessment.estimateReclaimableRamBytes(memoryInfo.availMem, memoryInfo.totalMem)
        val effectiveAvailable = memoryInfo.availMem + reclaimableBytes
        val exceeds = if (memoryInfo.availMem <= 0L) {
            memoryInfo.lowMemory
        } else if (isDownload) {
            memoryInfo.lowMemory || (modelBytes > 0L && modelBytes > memoryInfo.availMem)
        } else {
            memoryInfo.lowMemory || (modelBytes > 0L && (modelBytes > effectiveAvailable || requiredBytes > effectiveAvailable))
        }
        return ModelMemoryAssessment.AvailableRamAssessment(
            exceedsAvailableRam = exceeds,
            availableRamBytes = memoryInfo.availMem,
            reclaimableRamBytes = reclaimableBytes,
            totalRamBytes = memoryInfo.totalMem,
            modelSizeBytes = modelBytes,
            estimatedRequiredBytes = requiredBytes,
            lowMemory = memoryInfo.lowMemory
        )
    }

    fun canUseGemma4LiteRtCpuFallback(
        context: Context,
        modelId: String,
        modelName: String = "",
        modelSize: String = "",
        fileName: String = "",
        isMultimodalLiteRt: Boolean = false
    ): Boolean {
        val effectiveFileName = fileName.ifBlank { "$modelId.litertlm" }
        if (!effectiveFileName.endsWith(".litertlm", ignoreCase = true)) return false
        val paramsB = estimateModelParametersB(modelName.ifBlank { modelId }, modelSize)
        val isSafeCompact = isGemma4E2bLiteRt(modelId, modelName, effectiveFileName) || (paramsB != null && paramsB <= 2.2f)
        if (!isSafeCompact) return false
        if (selectBackendForModelFile(context, effectiveFileName) != InferenceBackend.LITERT_CPU) return false
        return getTotalRamGB(context) >= MIN_RAM_GIB_FOR_SAFE_2B_LITERT_LM
    }

    fun supportsLiteRtLmGpu(): Boolean {
        val soc = deviceSoCText()
        return !isBlockedLiteRtLmGpuChipset(soc) && isHighEndLiteRtLmChipset(soc)
    }

    data class RamMemoryInfo(
        val availableBytes: Long,
        val totalBytes: Long,
        val availableGb: Double,
        val totalGb: Double,
        val usedPercentage: Float
    )

    fun getRamMemoryInfo(context: Context): RamMemoryInfo {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        if (activityManager != null) {
            activityManager.getMemoryInfo(memoryInfo)
        }
        val avail = memoryInfo.availMem
        val total = if (memoryInfo.totalMem > 0) memoryInfo.totalMem else 6L * 1024L * 1024L * 1024L
        val availGb = avail / (1024.0 * 1024.0 * 1024.0)
        val totalGb = total / (1024.0 * 1024.0 * 1024.0)
        val usedRatio = ((total - avail).toFloat() / total.toFloat()).coerceIn(0f, 1f)
        return RamMemoryInfo(
            availableBytes = avail,
            totalBytes = total,
            availableGb = availGb,
            totalGb = totalGb,
            usedPercentage = usedRatio
        )
    }

    /**
     * Gathers comprehensive hardware, OS, memory, storage, and runtime diagnostics for crash reporting.
     */
    fun getFullDeviceDiagnostics(context: Context): Map<String, String> {
        val map = linkedMapOf<String, String>()

        // 1. Device Identification
        map["Manufacturer"] = Build.MANUFACTURER
        map["Model"] = Build.MODEL
        map["Brand"] = Build.BRAND
        map["Product"] = Build.PRODUCT
        map["Device"] = Build.DEVICE
        map["Board"] = Build.BOARD
        map["Hardware"] = Build.HARDWARE
        map["Bootloader"] = Build.BOOTLOADER
        map["Display Build"] = Build.DISPLAY
        map["Fingerprint"] = Build.FINGERPRINT

        // 2. Android OS & Kernel
        map["Android OS"] = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
        map["Security Patch"] = runCatching { Build.VERSION.SECURITY_PATCH }.getOrDefault("Unknown")
        map["Supported ABIs"] = Build.SUPPORTED_ABIS.joinToString(", ")
        map["Is 64-Bit Process"] = is64BitDevice().toString()
        map["Supported 64-Bit ABI"] = isSupportedAbi().toString()

        // 3. Processor & SoC
        val soc = getDeviceSoCInfo(context)
        map["Chipset / SoC"] = "${soc.title} (${soc.details})"
        if (soc.modelNumber.isNotBlank()) {
            map["SoC Model Number"] = soc.modelNumber
        }
        map["CPU Architecture"] = System.getProperty("os.arch") ?: "Unknown"
        map["CPU Cores"] = Runtime.getRuntime().availableProcessors().toString()

        // 4. Memory (RAM)
        val ram = getRamMemoryInfo(context)
        map["Total RAM"] = String.format(Locale.US, "%.2f GiB (%,d bytes)", ram.totalGb, ram.totalBytes)
        map["Available RAM"] = String.format(Locale.US, "%.2f GiB (%,d bytes)", ram.availableGb, ram.availableBytes)
        map["RAM Usage"] = String.format(Locale.US, "%.1f%%", ram.usedPercentage * 100f)
        map["Low-RAM Device Flag"] = isLowRamDevice(context).toString()

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am != null) {
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            map["System Low Memory State"] = memInfo.lowMemory.toString()
            map["Low Memory Threshold"] = "${memInfo.threshold / (1024L * 1024L)} MiB"
            map["Large Heap Limit"] = "${am.largeMemoryClass} MiB"
            map["Standard Heap Limit"] = "${am.memoryClass} MiB"
        }

        // 5. Runtime & Native Heap
        val rt = Runtime.getRuntime()
        map["JVM Heap Max"] = "${rt.maxMemory() / (1024L * 1024L)} MiB"
        map["JVM Heap Total"] = "${rt.totalMemory() / (1024L * 1024L)} MiB"
        map["JVM Heap Free"] = "${rt.freeMemory() / (1024L * 1024L)} MiB"
        map["Native Heap Allocated"] = "${Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)} MiB"
        map["Native Heap Free"] = "${Debug.getNativeHeapFreeSize() / (1024L * 1024L)} MiB"
        map["Native Heap Total"] = "${Debug.getNativeHeapSize() / (1024L * 1024L)} MiB"

        // 6. Storage
        val freeStorageMb = runCatching { context.filesDir.freeSpace / (1024L * 1024L) }.getOrDefault(-1L)
        val totalStorageMb = runCatching { context.filesDir.totalSpace / (1024L * 1024L) }.getOrDefault(-1L)
        map["Internal Storage Free"] = if (freeStorageMb >= 0) "$freeStorageMb MiB" else "Unknown"
        map["Internal Storage Total"] = if (totalStorageMb >= 0) "${totalStorageMb / 1024} GiB ($totalStorageMb MiB)" else "Unknown"

        // 7. Battery & Thermal
        try {
            val batteryIntent = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            if (batteryIntent != null) {
                val level = batteryIntent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryIntent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) {
                    map["Battery Level"] = "${(level * 100) / scale}%"
                }
                val temp = batteryIntent.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1)
                if (temp > 0) {
                    map["Battery Temperature"] = "${temp / 10f} °C"
                }
            }
        } catch (_: Throwable) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val thermal = pm?.currentThermalStatus ?: -1
            val thermalLabel = when (thermal) {
                PowerManager.THERMAL_STATUS_NONE -> "None (Normal)"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light Throttling"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate Throttling"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe Throttling"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical Throttling"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency Shutdown Warning"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Thermal Shutdown"
                else -> "Status $thermal"
            }
            map["Thermal Status"] = thermalLabel
        }

        // 8. Graphics & AI Capabilities
        val glEsVersion = am?.deviceConfigurationInfo?.glEsVersion ?: "Unknown"
        map["OpenGL ES Version"] = glEsVersion
        val hasVulkan = context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        map["Vulkan Hardware Level Supported"] = hasVulkan.toString()

        // 9. Solus App Info
        map["Solus Version"] = "${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})"
        map["Native Build ID"] = BuildConfig.NATIVE_BUILD_ID
        map["Build Type"] = BuildConfig.BUILD_TYPE

        return map
    }

    /**
     * Formats full device diagnostics into a markdown list for reports and issues.
     */
    fun formatFullDeviceDiagnostics(context: Context): String {
        val diag = getFullDeviceDiagnostics(context)
        return buildString {
            diag.forEach { (k, v) ->
                appendLine("- **$k:** $v")
            }
        }
    }

    /** Structured SoC information for display in UI. */
    data class SoCInfo(
        /** Primary title to display, e.g. "MediaTek MT6878" or "Qualcomm SM8450" or "Google Tensor G3". */
        val title: String,
        /** Subtitle / details, e.g. "Platform: mt6878 • 8 Cores". */
        val details: String,
        /** Raw model / chip identifier, e.g. "MT6878". Empty if unknown. */
        val modelNumber: String,
        /** Legacy commercialName compatibility. */
        val commercialName: String = title
    )

    private fun getSystemProperty(key: String): String {
        return runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val getMethod = clazz.getMethod("get", String::class.java, String::class.java)
            (getMethod.invoke(null, key, "") as? String)?.trim() ?: ""
        }.getOrDefault("")
    }

    private fun getCpuInfoHardware(): String {
        return runCatching {
            java.io.File("/proc/cpuinfo").useLines { lines ->
                lines.firstOrNull { line ->
                    line.startsWith("Hardware", ignoreCase = true) || line.startsWith("Model", ignoreCase = true)
                }?.substringAfter(":")?.trim() ?: ""
            }
        }.getOrDefault("")
    }

    /**
     * Returns a [SoCInfo] with the authentic device-specific SoC model number and platform details
     * directly from system properties, OS Build APIs, and CPU hardware info.
     */
    fun getDeviceSoCInfo(context: Context? = null): SoCInfo {
        var socModel = ""
        var socManufacturer = ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!Build.SOC_MODEL.equals(Build.UNKNOWN, ignoreCase = true) && Build.SOC_MODEL.isNotBlank()) {
                socModel = Build.SOC_MODEL.trim()
            }
            if (!Build.SOC_MANUFACTURER.equals(Build.UNKNOWN, ignoreCase = true) && Build.SOC_MANUFACTURER.isNotBlank()) {
                socManufacturer = Build.SOC_MANUFACTURER.trim()
            }
        }

        if (socModel.isBlank()) {
            socModel = getSystemProperty("ro.soc.model")
        }
        if (socManufacturer.isBlank()) {
            socManufacturer = getSystemProperty("ro.soc.manufacturer")
        }

        val boardPlatform = getSystemProperty("ro.board.platform")
        val mediatekPlatform = getSystemProperty("ro.mediatek.platform").ifBlank {
            getSystemProperty("ro.vendor.mediatek.platform")
        }
        val chipname = getSystemProperty("ro.chipname")
        val cpuInfoHw = getCpuInfoHardware()
        val hardware = Build.HARDWARE.trim()
        val board = Build.BOARD.trim()

        val allProps = listOf(
            socManufacturer,
            socModel,
            boardPlatform,
            mediatekPlatform,
            chipname,
            cpuInfoHw,
            hardware,
            board,
            Build.MANUFACTURER
        ).filter { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }

        val query = allProps.joinToString(" ").lowercase(Locale.US)

        // 1. Detect Manufacturer
        val detectedManufacturer = when {
            socManufacturer.isNotBlank() -> socManufacturer.trim()
            query.contains("mediatek") || query.contains("mtk") || Regex("""\bmt\d{4,5}""").containsMatchIn(query) -> "MediaTek"
            query.contains("qualcomm") || query.contains("qcom") || query.contains("snapdragon") || Regex("""\bsm\d{4,5}""").containsMatchIn(query) -> "Qualcomm"
            query.contains("samsung") || query.contains("exynos") || Regex("""\bs5e\d{4,5}""").containsMatchIn(query) -> "Samsung"
            query.contains("google") || query.contains("tensor") -> "Google"
            query.contains("unisoc") || query.contains("spreadtrum") || query.contains("sprd") -> "Unisoc"
            else -> ""
        }

        // 2. Detect Specific Model Identifier
        val rawModelNumber: String = when {
            socModel.isNotBlank() -> socModel
            Regex("""(?i)\b(MT\d{4,5}[A-Z]*|SM\d{4,5}(?:-[A-Z0-9]+)?|S5E\d{4,5}|SDM\d{3,4}|MSM\d{4,5}|T\d{3,4})\b""")
                .find(query)?.value != null -> {
                Regex("""(?i)\b(MT\d{4,5}[A-Z]*|SM\d{4,5}(?:-[A-Z0-9]+)?|S5E\d{4,5}|SDM\d{3,4}|MSM\d{4,5}|T\d{3,4})\b""")
                    .find(query)!!.value.uppercase(Locale.US)
            }
            mediatekPlatform.isNotBlank() -> mediatekPlatform.uppercase(Locale.US)
            boardPlatform.isNotBlank() && !boardPlatform.equals("unknown", ignoreCase = true) -> boardPlatform.uppercase(Locale.US)
            cpuInfoHw.isNotBlank() -> cpuInfoHw
            hardware.isNotBlank() && !hardware.equals("unknown", ignoreCase = true) -> hardware.uppercase(Locale.US)
            else -> ""
        }

        // 3. Format primary title
        val title = when {
            socModel.isNotBlank() && detectedManufacturer.isNotBlank() && !socModel.contains(detectedManufacturer, ignoreCase = true) ->
                "$detectedManufacturer $socModel"
            socModel.isNotBlank() ->
                socModel
            rawModelNumber.isNotBlank() && detectedManufacturer.isNotBlank() && !rawModelNumber.contains(detectedManufacturer, ignoreCase = true) ->
                "$detectedManufacturer $rawModelNumber"
            rawModelNumber.isNotBlank() ->
                rawModelNumber
            detectedManufacturer.isNotBlank() ->
                "$detectedManufacturer ${deviceChipLabel()}"
            else ->
                deviceChipLabel().ifBlank { hardware.ifBlank { "Unknown SoC" } }
        }

        // 4. Format details (platform, cores)
        val cores = Runtime.getRuntime().availableProcessors()
        val platformTag = boardPlatform.ifBlank { mediatekPlatform.ifBlank { hardware } }
            .lowercase(Locale.US)
            .takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }

        val details = when {
            platformTag != null && !title.lowercase(Locale.US).contains(platformTag) ->
                "Platform: $platformTag • $cores Cores"
            else ->
                "$cores Cores"
        }

        return SoCInfo(
            title = title,
            details = details,
            modelNumber = rawModelNumber,
            commercialName = title
        )
    }

    /** Legacy single-string accessor kept for backward compatibility. */
    fun getDeviceSocModel(context: Context? = null): String {
        val info = getDeviceSoCInfo(context)
        return info.title
    }

    data class HardwareAcceleratorNames(
        val npuName: String,
        val cpuName: String,
        val gpuName: String,
        val manufacturerName: String
    )

    @Volatile
    private var cachedGlRendererName: String? = null

    fun resolveManufacturerFallback(): String {
        val socMfr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MANUFACTURER.orEmpty()
                .takeUnless { it.equals(Build.UNKNOWN, ignoreCase = true) }
                .orEmpty()
        } else {
            ""
        }.ifBlank { getSystemProperty("ro.soc.manufacturer") }
        val raw = socMfr.ifBlank { Build.MANUFACTURER.orEmpty() }.trim()
        return raw.takeUnless { it.isBlank() || it.equals(Build.UNKNOWN, ignoreCase = true) }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            ?: "Unknown"
    }

    internal fun sanitizeAcceleratorLabel(
        candidate: String?,
        manufacturerFallback: String,
        genericFallback: String
    ): String? {
        val trimmed = candidate?.trim().orEmpty()
        if (trimmed.length < 3 || trimmed.all { it.isDigit() }) return null
        val isGeneric = trimmed.equals("Unknown SoC", ignoreCase = true) ||
            trimmed.equals("Generic ARM64 SoC", ignoreCase = true) ||
            trimmed.equals("unknown", ignoreCase = true) ||
            trimmed.equals("this chipset", ignoreCase = true) ||
            trimmed.equals("AArch64 Processor", ignoreCase = true) ||
            trimmed.equals(manufacturerFallback, ignoreCase = true) ||
            trimmed.equals(genericFallback, ignoreCase = true)
        return if (isGeneric) null else trimmed
    }

    fun getExactCpuName(context: Context? = null): String {
        val mfr = resolveManufacturerFallback()
        val soc = getDeviceSoCInfo(context)
        sanitizeAcceleratorLabel(soc.title, mfr, "CPU")?.let { return it }

        val cpuInfoProcessor = runCatching {
            java.io.File("/proc/cpuinfo").useLines { lines ->
                lines.mapNotNull { line ->
                    val matchesKey = line.startsWith("model name", ignoreCase = true) ||
                        line.startsWith("Processor", ignoreCase = true) ||
                        line.startsWith("Hardware", ignoreCase = true)
                    if (!matchesKey) null
                    else sanitizeAcceleratorLabel(line.substringAfter(":", ""), mfr, "CPU")
                }.firstOrNull()
            }
        }.getOrNull()
        return cpuInfoProcessor ?: "CPU"
    }

    fun getExactGpuName(): String {
        val mfr = resolveManufacturerFallback()
        val vulkanGpu = runCatching {
            com.shounak.localmeshai.ai.LlamaCppEngine.getVulkanDeviceInfo()
                ?.devices
                ?.firstOrNull()
                ?.name
        }.getOrNull()
        sanitizeAcceleratorLabel(vulkanGpu, mfr, "GPU")?.let { return it }

        val glGpu = cachedGlRendererName ?: probeEglGpuRenderer().also {
            if (!it.isNullOrBlank()) cachedGlRendererName = it
        }
        return sanitizeAcceleratorLabel(glGpu, mfr, "GPU") ?: "GPU"
    }

    private fun probeEglGpuRenderer(): String? = runCatching {
        val display = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY)
        if (display == android.opengl.EGL14.EGL_NO_DISPLAY) return@runCatching null
        val version = IntArray(2)
        if (!android.opengl.EGL14.eglInitialize(display, version, 0, version, 1)) return@runCatching null
        var config: android.opengl.EGLConfig? = null
        var surface: android.opengl.EGLSurface = android.opengl.EGL14.EGL_NO_SURFACE
        var eglContext: android.opengl.EGLContext = android.opengl.EGL14.EGL_NO_CONTEXT
        try {
            val attribList = intArrayOf(
                android.opengl.EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGL14.EGL_OPENGL_ES2_BIT,
                android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_PBUFFER_BIT,
                android.opengl.EGL14.EGL_RED_SIZE, 8,
                android.opengl.EGL14.EGL_GREEN_SIZE, 8,
                android.opengl.EGL14.EGL_BLUE_SIZE, 8,
                android.opengl.EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!android.opengl.EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                return@runCatching null
            }
            config = configs[0] ?: return@runCatching null
            val ctxAttribs = intArrayOf(android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE)
            eglContext = android.opengl.EGL14.eglCreateContext(display, config, android.opengl.EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext == android.opengl.EGL14.EGL_NO_CONTEXT) return@runCatching null
            val surfAttribs = intArrayOf(
                android.opengl.EGL14.EGL_WIDTH, 1,
                android.opengl.EGL14.EGL_HEIGHT, 1,
                android.opengl.EGL14.EGL_NONE
            )
            surface = android.opengl.EGL14.eglCreatePbufferSurface(display, config, surfAttribs, 0)
            if (surface == android.opengl.EGL14.EGL_NO_SURFACE) return@runCatching null
            if (!android.opengl.EGL14.eglMakeCurrent(display, surface, surface, eglContext)) return@runCatching null
            val renderer = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER)?.trim()
            val vendor = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_VENDOR)?.trim()
            renderer?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
                ?: vendor?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
        } finally {
            android.opengl.EGL14.eglMakeCurrent(
                display,
                android.opengl.EGL14.EGL_NO_SURFACE,
                android.opengl.EGL14.EGL_NO_SURFACE,
                android.opengl.EGL14.EGL_NO_CONTEXT
            )
            if (surface != android.opengl.EGL14.EGL_NO_SURFACE) android.opengl.EGL14.eglDestroySurface(display, surface)
            if (eglContext != android.opengl.EGL14.EGL_NO_CONTEXT) android.opengl.EGL14.eglDestroyContext(display, eglContext)
            android.opengl.EGL14.eglTerminate(display)
        }
    }.getOrNull()

    fun getHardwareAcceleratorNames(
        context: Context,
        npuSnapshot: com.shounak.localmeshai.ai.NpuCapabilitySnapshot? = null
    ): HardwareAcceleratorNames {
        val mfr = resolveManufacturerFallback()
        val snap = npuSnapshot ?: runCatching { com.shounak.localmeshai.ai.NpuCapabilityDetector.detect(context) }.getOrNull()
        val npuName = if (snap != null && snap.vendor != com.shounak.localmeshai.ai.NpuVendor.NONE) {
            snap.exactNpuName.takeIf { it.isNotBlank() } ?: "NPU"
        } else {
            "NPU"
        }
        val cpuName = getExactCpuName(context)
        val gpuName = getExactGpuName()
        return HardwareAcceleratorNames(
            npuName = npuName,
            cpuName = cpuName,
            gpuName = gpuName,
            manufacturerName = mfr
        )
    }

    fun currentDeviceChipLabel(): String {
        return deviceChipLabel()
    }

    fun shouldPreferLiteRtLmGpu(context: Context): Boolean {
        return selectBackendForModelFile(context, "model.litertlm") == InferenceBackend.LITERT_GPU
    }

    private fun deviceSoCText(): String {
        return deviceSoCValues().joinToString(separator = " ").lowercase(Locale.US)
    }

    private fun deviceSoCValues(): List<String> {
        val values = mutableListOf(
            Build.HARDWARE,
            Build.BOARD,
            Build.DEVICE,
            Build.PRODUCT,
            Build.MODEL,
            Build.MANUFACTURER
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            values.add(Build.SOC_MANUFACTURER)
            values.add(Build.SOC_MODEL)
        }
        return values
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.US) }
    }

    private fun isSupportedChipset(soc: String): Boolean {
        val snapdragonCompatible = listOf(
            "snapdragon 6 gen",
            "snapdragon 6s gen",
            "snapdragon 7 gen",
            "snapdragon 7+ gen",
            "snapdragon 7s gen",
            "snapdragon 7",
            "snapdragon 8 gen",
            "snapdragon 8+ gen",
            "snapdragon 8s gen",
            "snapdragon 8",
            "sm645", "sm647",
            "sm6450", "sm6475",
            "sm7435", "sm7450", "sm7475", "sm7550", "sm7635", "sm7675",
            "sm8450", "sm8475", "sm8550", "sm8650", "sm8750", "sm8850",
            "sm7", "sm8",
            "qcs8550"
        ).any { soc.contains(it) }

        val dimensityCompatible = listOf(
            "dimensity 7000", "dimensity 7020", "dimensity 7030", "dimensity 7050",
            "dimensity 7200", "dimensity 7300", "dimensity 7350", "dimensity 7400",
            "dimensity 8000", "dimensity 8020", "dimensity 8050", "dimensity 8100",
            "dimensity 8200", "dimensity 8250", "dimensity 8300", "dimensity 8350",
            "dimensity 8400", "dimensity 9000", "dimensity 9200", "dimensity 9300",
            "dimensity 9400",
            "dimensity 7",
            "dimensity 8",
            "dimensity 9",
            "mt6877", "mt6878", "mt6886", "mt6893", "mt6895", "mt6896", "mt6897",
            "mt688", "mt689",
            "mt698", "mt699"
        ).any { soc.contains(it) }

        val exynosCompatible = listOf(
            "exynos 1380", "exynos 1480", "exynos 1580",
            "exynos 2200", "exynos 2400", "exynos 2500",
            "s5e8835", "s5e8845", "s5e8855", "s5e9925", "s5e9945", "s5e9955"
        ).any { soc.contains(it) }

        return snapdragonCompatible || dimensityCompatible || exynosCompatible
    }

    private fun isHighEndLiteRtLmChipset(soc: String): Boolean {
        return listOf(
            "snapdragon 8 gen 2",
            "snapdragon 8 gen 3",
            "snapdragon 8 elite",
            "sm8550",
            "sm8650",
            "sm8750",
            "sm8850",
            "kalama",
            "pineapple",
            "dimensity 9300",
            "dimensity 9400",
            "mt6989",
            "mt6991",
            "mt6993",
            "exynos 2400",
            "exynos 2500",
            "s5e9945",
            "s5e9955"
        ).any { soc.contains(it) }
    }

    private fun isBlockedLiteRtLmGpuChipset(soc: String): Boolean {
        return listOf(
            "dimensity 7300",
            "dimensity7300",
            "mt6878",
            "mt6886"
        ).any { soc.contains(it) }
    }

    private fun isGemma4E2bLiteRt(modelId: String, modelName: String, fileName: String): Boolean {
        val source = "$modelId $modelName $fileName".lowercase(Locale.US)
        return source.contains("gemma4_e2b") ||
            source.contains("gemma 4 e2b") ||
            source.contains("gemma-4-e2b")
    }

    fun estimateModelParametersB(modelName: String, modelSize: String): Float? {
        val source = "$modelName $modelSize"
        Regex("""(?i)(?<![\d.])(\d+(?:\.\d+)?)\s*B(?![a-z0-9])""")
            .find(source)
            ?.groupValues
            ?.getOrNull(1)
            ?.toFloatOrNull()
            ?.let { return it }

        Regex("""(?i)(?<![\d.])(\d+(?:\.\d+)?)\s*M(?![a-z0-9])""")
            .find(source)
            ?.groupValues
            ?.getOrNull(1)
            ?.toFloatOrNull()
            ?.let { return it / 1000f }

        return null
    }

    private fun buildRequirementMessage(
        ram: Double,
        ramCompatible: Boolean,
        socCompatible: Boolean
    ): String {
        val ramText = String.format(Locale.US, "%.1f", ram)
        return when {
            !ramCompatible && !socCompatible -> {
                "This phone has $ramText GiB usable RAM and ${deviceChipLabel()} was not recognized as supported. Solus requires 8 GB nominal RAM plus MediaTek Dimensity 7000 series or newer, Qualcomm Snapdragon 6 Gen series or newer, or Samsung Exynos 1380 or newer."
            }
            !ramCompatible -> {
                "This phone has $ramText GiB usable RAM. Local 2B models require an 8 GB nominal phone."
            }
            else -> {
                "${deviceChipLabel()} was not recognized as MediaTek Dimensity 7000 series or newer, Qualcomm Snapdragon 6 Gen series or newer, or Samsung Exynos 1380 or newer."
            }
        }
    }

    private fun deviceChipLabel(): String {
        val values = deviceSoCValues()
        val bestChip = values
            .flatMap(::chipCandidatesFrom)
            .maxWithOrNull(
                compareBy<ChipCandidate> { it.score }
                    .thenBy { it.numericValue }
                    .thenBy { it.label.length }
            )
        if (bestChip != null) return bestChip.label

        return values.firstOrNull() ?: "this chipset"
    }

    private data class ChipCandidate(
        val label: String,
        val score: Int,
        val numericValue: Int
    )

    private fun chipCandidatesFrom(rawValue: String): List<ChipCandidate> {
        val candidates = mutableListOf<ChipCandidate>()
        val lower = rawValue.lowercase(Locale.US)

        Regex("""(?i)\b(mt\d{4,5}|sm\d{4,5}|s5e\d{4,5})\b""")
            .findAll(rawValue)
            .forEach { match ->
                val label = match.value.uppercase(Locale.US)
                candidates.add(
                    ChipCandidate(
                        label = label,
                        score = chipCandidateScore(label),
                        numericValue = label.filter(Char::isDigit).toIntOrNull() ?: 0
                    )
                )
            }

        Regex("""(?i)\b(dimensity\s*\d{3,4}|snapdragon\s*\d(?:\s*[+s]?\s*gen\s*\d|\s*elite)?|exynos\s*\d{4})\b""")
            .findAll(rawValue)
            .forEach { match ->
                val label = match.value
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .replaceFirstChar { it.titlecase(Locale.US) }
                candidates.add(
                    ChipCandidate(
                        label = label,
                        score = chipCandidateScore(label),
                        numericValue = label.filter(Char::isDigit).toIntOrNull() ?: 0
                    )
                )
            }

        val manufacturer = when {
            lower.contains("mediatek") -> "MediaTek"
            lower.contains("qualcomm") -> "Qualcomm"
            lower.contains("samsung") -> "Samsung"
            else -> null
        }
        if (manufacturer != null && rawValue.length > manufacturer.length) {
            candidates.add(
                ChipCandidate(
                    label = rawValue,
                    score = chipCandidateScore(rawValue),
                    numericValue = rawValue.filter(Char::isDigit).toIntOrNull() ?: 0
                )
            )
        }

        return candidates
    }

    private fun chipCandidateScore(label: String): Int {
        val normalized = label.lowercase(Locale.US)
        return when {
            isHighEndLiteRtLmChipset(normalized) -> 4
            isBlockedLiteRtLmGpuChipset(normalized) -> 3
            isSupportedChipset(normalized) -> 2
            Regex("""\b(mt|sm|s5e)\d{4,5}\b""").containsMatchIn(normalized) -> 1
            else -> 0
        }
    }
}
