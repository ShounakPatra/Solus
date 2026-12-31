package com.shounak.localmeshai.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationWatchdogTest {
    private var now = 0L

    private fun watchdog() = GenerationWatchdog({ now }, limitBeforeOutputMs = 1_000, limitAfterOutputMs = 200)

    @Test
    fun silentGenerationTripsOnlyOnceAfterItsLimit() {
        val watchdog = watchdog()
        now = 900
        assertFalse(watchdog.tripIfStalled())
        now = 1_100
        assertTrue(watchdog.tripIfStalled())
        assertFalse("must only trip once", watchdog.tripIfStalled())
        assertTrue(watchdog.hasTripped)
    }

    @Test
    fun progressResetsTheClockAndOutputShortensTheLimit() {
        val watchdog = watchdog()
        now = 900
        watchdog.touch()
        now = 1_800
        assertFalse(watchdog.isStalled())
        watchdog.touch(isOutput = true)
        now = 2_100
        assertFalse(watchdog.isStalled())
        now = 2_300
        assertTrue("after output the shorter limit applies", watchdog.isStalled())
    }
}
