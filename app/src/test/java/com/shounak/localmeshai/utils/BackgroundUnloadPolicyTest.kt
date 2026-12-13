package com.shounak.localmeshai.utils

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackgroundUnloadPolicyTest {

    private fun testAppContext(): Application {
        val tempDir = Files.createTempDirectory("solus_bg_unload_test").toFile().apply { deleteOnExit() }
        return object : Application() {
            override fun getApplicationContext() = this
            override fun getFilesDir(): File = tempDir
        }
    }

    @Test
    fun `background idle unload skips while foregrounded or while inference is busy and releases when idle in background`() = runBlocking {
        val coordinator = CacheCleanupCoordinator(testAppContext())
        var releaseCount = 0

        // Foregrounded -> must not unload
        coordinator.onAppForegrounded()
        val unloadedWhenForeground = coordinator.runBackgroundIdleUnloadIfEligible(
            isBusyProvider = { false },
            releaseAction = { releaseCount++ }
        )
        assertFalse(unloadedWhenForeground)
        assertEqualsCount(0, releaseCount)

        // Backgrounded while inference is in flight -> must not unload
        coordinator.onAppBackgrounded(timeoutMinutesOverride = 0)
        val unloadedWhenBusy = coordinator.runBackgroundIdleUnloadIfEligible(
            isBusyProvider = { true },
            releaseAction = { releaseCount++ }
        )
        assertFalse(unloadedWhenBusy)
        assertEqualsCount(0, releaseCount)

        // Backgrounded and idle -> releases native runtimes cleanly
        val unloadedWhenIdle = coordinator.runBackgroundIdleUnloadIfEligible(
            isBusyProvider = { false },
            releaseAction = { releaseCount++ }
        )
        assertTrue(unloadedWhenIdle)
        assertEqualsCount(1, releaseCount)
    }

    private fun assertEqualsCount(expected: Int, actual: Int) {
        org.junit.Assert.assertEquals(expected, actual)
    }
}
