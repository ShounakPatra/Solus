package com.shounak.localmeshai.advisor

import android.content.Context
import android.os.Build
import com.shounak.localmeshai.ai.NpuCapabilityDetector
import com.shounak.localmeshai.utils.DeviceUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Builds a [DeviceProfile] for the model advisor. The memory-bandwidth probe runs once per
 * device fingerprint and its measured result is cached in SharedPreferences.
 */
object DeviceProfiler {
    private const val PREFS_NAME = "solus_model_advisor"
    private const val FALLBACK_BANDWIDTH_GBS = 8.0
    private const val GIB = 1024.0 * 1024.0 * 1024.0
    private val CPU_DIR_REGEX = Regex("cpu\\d+")

    suspend fun profile(context: Context, forceProbe: Boolean = false): DeviceProfile =
        withContext(Dispatchers.Default) {
            val ram = runCatching { DeviceUtils.getRamMemoryInfo(context) }.getOrNull()
            val maxFreqsKHz = readCpuMaxFreqsKHz()
            val (bandwidth, measured) = resolveBandwidth(context, forceProbe)
            DeviceProfile(
                totalRamGiB = ram?.totalGb ?: 0.0,
                availableRamGiB = ram?.availableGb ?: 0.0,
                cpuCores = Runtime.getRuntime().availableProcessors(),
                bigCores = countBigCores(maxFreqsKHz),
                socName = readSocName(context),
                hasVulkan = runCatching { DeviceUtils.supportsLiteRtLmGpu() }.getOrDefault(false),
                freeStorageGiB = runCatching { context.filesDir.usableSpace / GIB }.getOrDefault(0.0),
                batteryTempC = runCatching { DeviceUtils.getBatteryTemperatureCelsius(context) }.getOrNull(),
                bandwidthGBs = bandwidth,
                bandwidthMeasured = measured
            )
        }

    /** Counts cores whose max frequency is at least 80% of the fastest core. */
    internal fun countBigCores(maxFreqsKHz: List<Long>): Int {
        if (maxFreqsKHz.isEmpty()) return 0
        val max = maxFreqsKHz.fold(0L) { acc, value -> maxOf(acc, value) }
        // Integer form of `freq >= 0.8 * max`, exact without floating-point rounding.
        return maxFreqsKHz.count { it * 5 >= max * 4 }
    }

    /**
     * Copies a buffer repeatedly for about [budgetMs] and returns the read+write throughput in GB/s.
     * Returns null on any failure (including OutOfMemoryError) or a non-positive, non-finite result.
     */
    internal fun probeBandwidthGBs(bufferBytes: Int = 32 shl 20, budgetMs: Long = 400): Double? {
        return try {
            val src = ByteArray(bufferBytes).also { it.fill(1) }
            val dst = ByteArray(bufferBytes)
            val start = System.nanoTime()
            val deadline = start + budgetMs * 1_000_000L
            var copied = 0L
            do {
                System.arraycopy(src, 0, dst, 0, bufferBytes)
                copied += bufferBytes
            } while (System.nanoTime() < deadline)
            val seconds = (System.nanoTime() - start) / 1e9
            // Read and write both move bytes across the memory bus, hence the factor of 2.
            val gbs = 2.0 * copied / seconds / 1e9
            if (gbs.isFinite() && gbs > 0.0) gbs else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun resolveBandwidth(context: Context, forceProbe: Boolean): Pair<Double, Boolean> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = "bw_" + Build.FINGERPRINT.hashCode()
        if (!forceProbe) {
            val cached = when (val raw = prefs.all[key]) {
                is Float -> raw.toDouble()
                is String -> raw.toDoubleOrNull()
                else -> null
            }
            if (cached != null && cached.isFinite() && cached > 0.0) return cached to true
        }
        val measured = probeBandwidthGBs()
        if (measured != null) {
            prefs.edit().putFloat(key, measured.toFloat()).apply()
            return measured to true
        }
        return FALLBACK_BANDWIDTH_GBS to false
    }

    private fun readCpuMaxFreqsKHz(): List<Long> = runCatching {
        File("/sys/devices/system/cpu").listFiles().orEmpty()
            .filter { CPU_DIR_REGEX.matches(it.name) }
            .mapNotNull { dir ->
                runCatching { File(dir, "cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
            }
    }.getOrDefault(emptyList())

    private fun readSocName(context: Context): String =
        runCatching { NpuCapabilityDetector.detect(context).exactNpuName }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
}
