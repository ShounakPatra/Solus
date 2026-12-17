package com.shounak.localmeshai.advisor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfilerTest {

    @Test
    fun bigCoresAreAboveEightyPercentOfMax() {
        assertEquals(2, DeviceProfiler.countBigCores(listOf(1_800_000L, 1_800_000L, 2_400_000L, 3_000_000L)))
        assertEquals(0, DeviceProfiler.countBigCores(emptyList()))
        assertEquals(4, DeviceProfiler.countBigCores(listOf(2_000_000L, 2_000_000L, 2_000_000L, 2_000_000L)))
    }

    @Test
    fun probeReturnsPositiveFiniteOrNull() {
        val result = DeviceProfiler.probeBandwidthGBs(bufferBytes = 4 shl 20, budgetMs = 50)
        assertTrue(result == null || (result > 0 && result.isFinite()))
    }
}
