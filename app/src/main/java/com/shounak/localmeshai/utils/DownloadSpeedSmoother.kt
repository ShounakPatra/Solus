package com.shounak.localmeshai.utils

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Computes a smoothed average download throughput (bytes/sec) and stable ETA using an
 * exponentially weighted moving average blended with the session-average rate so brief
 * speed fluctuations do not make ETA jump wildly.
 */
class DownloadSpeedSmoother(
    private val ewmaAlpha: Double = DEFAULT_ALPHA,
    private val minSampleIntervalMs: Long = MIN_SAMPLE_INTERVAL_MS
) {
    data class Estimate(
        val bytesPerSecond: Long,
        val etaSeconds: Long
    )

    private var startedAtMs: Long = -1L
    private var startBytes: Long = 0L
    private var lastSampleAtMs: Long = -1L
    private var lastSampleBytes: Long = 0L
    private var smoothedSpeedBps: Double = 0.0
    private var lastEtaSeconds: Long = -1L

    fun reset(initialBytes: Long = 0L, nowMs: Long = System.currentTimeMillis()) {
        startedAtMs = nowMs
        startBytes = initialBytes.coerceAtLeast(0L)
        lastSampleAtMs = nowMs
        lastSampleBytes = startBytes
        smoothedSpeedBps = 0.0
        lastEtaSeconds = -1L
    }

    fun update(downloadedBytes: Long, totalBytes: Long, nowMs: Long = System.currentTimeMillis()): Estimate {
        val currentBytes = downloadedBytes.coerceAtLeast(0L)
        if (startedAtMs < 0L || currentBytes < lastSampleBytes) {
            reset(currentBytes, nowMs)
            return Estimate(0L, -1L)
        }

        val elapsedSinceSampleMs = nowMs - lastSampleAtMs
        if (elapsedSinceSampleMs >= minSampleIntervalMs) {
            val deltaBytes = (currentBytes - lastSampleBytes).coerceAtLeast(0L)
            val instantSpeedBps = deltaBytes * 1000.0 / elapsedSinceSampleMs.coerceAtLeast(1L)
            val totalElapsedMs = (nowMs - startedAtMs).coerceAtLeast(1L)
            val sessionAvgBps = (currentBytes - startBytes).coerceAtLeast(0L) * 1000.0 / totalElapsedMs

            smoothedSpeedBps = when {
                instantSpeedBps <= 0.0 && smoothedSpeedBps > 0.0 -> {
                    // Gently decay during brief stalls without collapsing ETA to infinity.
                    (smoothedSpeedBps * (1.0 - ewmaAlpha * 0.5)).coerceAtLeast(sessionAvgBps * 0.35)
                }
                smoothedSpeedBps <= 0.0 -> {
                    if (sessionAvgBps > 0.0) sessionAvgBps else instantSpeedBps
                }
                totalElapsedMs < WARMUP_WINDOW_MS -> {
                    // Blend heavily toward the cumulative session average early in a download.
                    sessionAvgBps * 0.70 + instantSpeedBps * 0.30
                }
                else -> {
                    // Steady EWMA anchored lightly to session average so ETA tracks trends smoothly.
                    val ewma = smoothedSpeedBps * (1.0 - ewmaAlpha) + instantSpeedBps * ewmaAlpha
                    ewma * 0.75 + sessionAvgBps * 0.25
                }
            }
            lastSampleAtMs = nowMs
            lastSampleBytes = currentBytes
        }

        val reportedSpeed = smoothedSpeedBps.roundToLong().coerceAtLeast(0L)
        val etaSeconds = if (reportedSpeed > 0L && totalBytes > currentBytes) {
            val rawEta = ((totalBytes - currentBytes).toDouble() / reportedSpeed.toDouble())
                .roundToLong()
                .coerceAtLeast(1L)
            val stabilized = if (lastEtaSeconds > 0L && kotlin.math.abs(rawEta - lastEtaSeconds) <= etaDeadband(lastEtaSeconds)) {
                lastEtaSeconds
            } else {
                rawEta
            }
            lastEtaSeconds = stabilized
            stabilized
        } else {
            lastEtaSeconds = -1L
            -1L
        }
        return Estimate(reportedSpeed, etaSeconds)
    }

    companion object {
        private const val DEFAULT_ALPHA = 0.15
        private const val MIN_SAMPLE_INTERVAL_MS = 1_000L
        private const val WARMUP_WINDOW_MS = 8_000L

        private fun etaDeadband(seconds: Long): Long = when {
            seconds >= 1800L -> 30L
            seconds >= 300L -> 10L
            seconds >= 60L -> 3L
            else -> 1L
        }

        fun formatEta(secondsLeft: Long): String {
            if (secondsLeft <= 0L) return ""
            val rounded = when {
                secondsLeft >= 1800L -> ((secondsLeft + 30L) / 60L) * 60L
                secondsLeft >= 300L -> ((secondsLeft + 7L) / 15L) * 15L
                secondsLeft >= 60L -> ((secondsLeft + 2L) / 5L) * 5L
                else -> secondsLeft
            }.coerceAtLeast(1L)
            val hours = rounded / 3600L
            val minutes = (rounded % 3600L) / 60L
            val seconds = rounded % 60L
            return when {
                hours > 0L -> String.format(Locale.US, "%dh %dm", hours, minutes)
                minutes > 0L -> if (seconds > 0L && rounded < 600L) {
                    String.format(Locale.US, "%dm %ds", minutes, seconds)
                } else {
                    String.format(Locale.US, "%dm", minutes)
                }
                else -> String.format(Locale.US, "%ds", seconds)
            }
        }
    }
}
