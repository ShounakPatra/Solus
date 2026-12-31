package com.shounak.localmeshai.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DownloadSpeedSmootherTest {

    @Test
    fun smoothsShortSpeedSpikeWithoutWildEtaJump() {
        val smoother = DownloadSpeedSmoother()
        val total = 100_000_000L // 100 MB
        smoother.reset(initialBytes = 0L, nowMs = 0L)

        // Steady 1 MB/s for 10 seconds
        var estimate = DownloadSpeedSmoother.Estimate(0L, -1L)
        for (sec in 1..10) {
            estimate = smoother.update(downloadedBytes = sec * 1_000_000L, totalBytes = total, nowMs = sec * 1_000L)
        }
        val steadyEta = estimate.etaSeconds
        assertEquals(1_000_000L, estimate.bytesPerSecond)
        assertTrue("Expected ETA near 90s, got $steadyEta", abs(steadyEta - 90L) <= 3L)

        // Brief 1-second spike to 5 MB/s should not plummet ETA anywhere near ~17s
        val spiked = smoother.update(downloadedBytes = 15_000_000L, totalBytes = total, nowMs = 11_000L)
        assertTrue("Expected smoothed ETA to stay well above 50s, got ${spiked.etaSeconds}", spiked.etaSeconds > 50L)
        assertTrue("Expected smoothed speed below 2.5 MB/s, got ${spiked.bytesPerSecond}", spiked.bytesPerSecond < 2_500_000L)
    }

    @Test
    fun briefStallDecaysGentlyInsteadOfClearingEta() {
        val smoother = DownloadSpeedSmoother()
        val total = 50_000_000L
        smoother.reset(initialBytes = 0L, nowMs = 0L)
        for (sec in 1..5) {
            smoother.update(downloadedBytes = sec * 1_000_000L, totalBytes = total, nowMs = sec * 1_000L)
        }
        val stalled = smoother.update(downloadedBytes = 5_000_000L, totalBytes = total, nowMs = 6_000L)
        assertTrue(stalled.bytesPerSecond > 0L)
        assertTrue(stalled.etaSeconds > 0L)
    }

    @Test
    fun formatEtaRoundsCleanlyAcrossRanges() {
        assertEquals("", DownloadSpeedSmoother.formatEta(-1L))
        assertEquals("", DownloadSpeedSmoother.formatEta(0L))
        assertEquals("42s", DownloadSpeedSmoother.formatEta(42L))
        assertEquals("1m 5s", DownloadSpeedSmoother.formatEta(63L))
        assertEquals("10m", DownloadSpeedSmoother.formatEta(602L))
        assertEquals("1h 2m", DownloadSpeedSmoother.formatEta(3710L))
    }
}
