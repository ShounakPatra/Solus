package com.shounak.localmeshai.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModelRuntimeCoordinatorAwaitTest {

    @Test
    fun `awaitReleaseJob returns true for null or completed job`() = runBlocking {
        assertTrue(ModelRuntimeCoordinator.awaitReleaseJob(null, timeoutMs = 50L))
        val completed = Job().apply { complete() }
        assertTrue(ModelRuntimeCoordinator.awaitReleaseJob(completed, timeoutMs = 50L))
    }

    @Test
    fun `awaitReleaseJob returns false on real timeout`() = runBlocking {
        val hanging = Job()
        try {
            assertFalse(ModelRuntimeCoordinator.awaitReleaseJob(hanging, timeoutMs = 40L))
        } finally {
            hanging.cancel()
        }
    }

    @Test
    fun `awaitReleaseJob rethrows outer CancellationException instead of reporting false timeout`() = runBlocking {
        val slowRelease = launch {
            delay(5_000L)
        }
        var caughtCancellation = false
        val caller = launch {
            try {
                ModelRuntimeCoordinator.awaitReleaseJob(slowRelease, timeoutMs = 5_000L)
                fail("Expected CancellationException when caller coroutine is cancelled")
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
        }
        delay(20L)
        caller.cancel()
        caller.join()
        slowRelease.cancel()
        assertTrue("Outer cancellation must propagate instead of returning false", caughtCancellation)
    }
}
