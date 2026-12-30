package com.shounak.localmeshai.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class RuntimeExecutionPolicyTest {

    @Test
    fun testResolvesThreadCountForVariousCpuConfigurations() {
        // High core count, plenty of RAM, normal power
        val highCore = RuntimeExecutionPolicy.resolve(
            availableProcessors = 8,
            totalRamGb = 12.0,
            isPowerSaveMode = false
        )
        assertEquals(4, highCore.cpuThreads)

        // 6 core count: (6 - 2) = 4
        val sixCore = RuntimeExecutionPolicy.resolve(
            availableProcessors = 6,
            totalRamGb = 8.0,
            isPowerSaveMode = false
        )
        assertEquals(4, sixCore.cpuThreads)

        // Missing frequency information falls back to the available cores, up to four.
        val quadCore = RuntimeExecutionPolicy.resolve(
            availableProcessors = 4,
            totalRamGb = 8.0,
            isPowerSaveMode = false
        )
        assertEquals(4, quadCore.cpuThreads)

        // Do not subtract two cores on smaller CPUs.
        val triCore = RuntimeExecutionPolicy.resolve(
            availableProcessors = 3,
            totalRamGb = 8.0,
            isPowerSaveMode = false
        )
        assertEquals(3, triCore.cpuThreads)

        // Single and dual core devices stay within the available core count.
        val dualCore = RuntimeExecutionPolicy.resolve(
            availableProcessors = 2,
            totalRamGb = 8.0,
            isPowerSaveMode = false
        )
        assertEquals(2, dualCore.cpuThreads)

        val singleCore = RuntimeExecutionPolicy.resolve(
            availableProcessors = 1,
            totalRamGb = 8.0,
            isPowerSaveMode = false
        )
        assertEquals(1, singleCore.cpuThreads)
    }

    @Test
    fun testCapsThreadsWhenRamIsLow() {
        // Devices below 4 GiB retain a two-thread memory budget.
        val lowRamPolicy = RuntimeExecutionPolicy.resolve(
            availableProcessors = 8,
            totalRamGb = 3.0,
            isPowerSaveMode = false
        )
        assertEquals(2, lowRamPolicy.cpuThreads)

        // Just below the low-RAM boundary.
        val edgeRamPolicy = RuntimeExecutionPolicy.resolve(
            availableProcessors = 8,
            totalRamGb = 3.9,
            isPowerSaveMode = false
        )
        assertEquals(2, edgeRamPolicy.cpuThreads)

        // At the low-RAM boundary the regular budget applies.
        val sufficientRamPolicy = RuntimeExecutionPolicy.resolve(
            availableProcessors = 8,
            totalRamGb = 4.0,
            isPowerSaveMode = false
        )
        assertEquals(4, sufficientRamPolicy.cpuThreads)
    }

    @Test
    fun testCapsThreadsInPowerSaveMode() {
        // 8 cores with 16GB RAM in power save mode -> capped to 2
        val powerSavePolicy = RuntimeExecutionPolicy.resolve(
            availableProcessors = 8,
            totalRamGb = 16.0,
            isPowerSaveMode = true
        )
        assertEquals(2, powerSavePolicy.cpuThreads)
    }

    @Test
    fun testFlagsPopulatedCorrectly() {
        val lowRamPolicy = RuntimeExecutionPolicy.resolve(
            availableProcessors = 8,
            totalRamGb = 3.0,
            isPowerSaveMode = true
        )
        assertEquals(2, lowRamPolicy.cpuThreads)
        org.junit.Assert.assertTrue(lowRamPolicy.isLowRam)
        org.junit.Assert.assertTrue(lowRamPolicy.isPowerSaveMode)
    }

    @Test fun frequencyClustersAndMeasuredOverridesDriveThreadChoice() {
        val frequencies = listOf(1800000L, 1800000L, 1800000L, 1800000L, 2400000L, 2400000L, 2400000L, 3000000L)
        assertEquals(4, RuntimeExecutionPolicy.resolve(8, 8.0, false, frequencies).cpuThreads)
        assertEquals(6, RuntimeExecutionPolicy.resolve(8, 8.0, false, frequencies, 6).cpuThreads)
        assertEquals(2, RuntimeExecutionPolicy.resolve(8, 8.0, true, frequencies, 6).cpuThreads)
        assertEquals(2, RuntimeExecutionPolicy.resolve(8, 3.0, false, frequencies, 6).cpuThreads)
        assertEquals(8, RuntimeExecutionPolicy.resolve(8, 8.0, false, frequencies, userThreadsOverride = 8).cpuThreads)
        assertEquals(4, RuntimeExecutionPolicy.resolve(8, 3.0, true, frequencies, userThreadsOverride = 4).cpuThreads)
        assertEquals(4, RuntimeExecutionPolicy.resolve(4, 8.0, false, emptyList(), userThreadsOverride = 12).cpuThreads)
        assertEquals("Auto", RuntimeExecutionPolicy.formatThreadPresetBadge(0, 0))
        assertEquals("4C/4T", RuntimeExecutionPolicy.formatThreadPresetBadge(4, 4))
        assertEquals("4C/8T", RuntimeExecutionPolicy.formatThreadPresetBadge(4, 8))
        assertEquals("8C/8T", RuntimeExecutionPolicy.formatThreadPresetBadge(8, 8))
        assertEquals("Auto/8T", RuntimeExecutionPolicy.formatThreadPresetBadge(0, 8))
    }

    @Test
    fun recoveryLadderDisablesGpuThenStepsDownContextWindow() {
        val start = ModelLoadIdentity(
            modelPath = "/models/test.gguf",
            runtimeKind = "LlamaCpp",
            backendPreference = "AUTO",
            threads = 4,
            prefillThreads = 4,
            contextWindow = 4096,
            batchSize = 256,
            ubatchSize = 128,
            gpuLayers = 99
        )

        val step1 = RuntimeExecutionPolicy.nextRecoveryIdentity(start, OutOfMemoryError("KV cache alloc failed"))
        org.junit.Assert.assertNotNull(step1)
        assertEquals("CPU", step1!!.backendPreference)
        assertEquals(0, step1.gpuLayers)
        assertEquals(4096, step1.contextWindow)

        val step2 = RuntimeExecutionPolicy.nextRecoveryIdentity(step1, RuntimeException("Out of memory allocating context"))
        org.junit.Assert.assertNotNull(step2)
        assertEquals(2048, step2!!.contextWindow)
        assertEquals(2, step2.threads)

        val step3 = RuntimeExecutionPolicy.nextRecoveryIdentity(step2, RuntimeException("Out of memory"))
        assertEquals(1024, step3!!.contextWindow)

        val step4 = RuntimeExecutionPolicy.nextRecoveryIdentity(step3, RuntimeException("Out of memory"))
        assertEquals(512, step4!!.contextWindow)

        val exhausted = RuntimeExecutionPolicy.nextRecoveryIdentity(step4, RuntimeException("Out of memory"))
        org.junit.Assert.assertNull(exhausted)
    }

    @Test
    fun nonRecoverableErrorsDoNotTriggerOomStepDown() {
        val identity = ModelLoadIdentity(modelPath = "/models/test.gguf", backendPreference = "CPU", gpuLayers = 0)
        org.junit.Assert.assertNull(
            RuntimeExecutionPolicy.nextRecoveryIdentity(identity, IllegalArgumentException("Model file not found"))
        )
        org.junit.Assert.assertNull(
            RuntimeExecutionPolicy.nextRecoveryIdentity(identity, IllegalStateException("SHA-256 checksum mismatch"))
        )
    }

    @Test
    fun resolveBatchThreadsMatchesDecodeThreadsUnlessExplicitlyOverridden() {
        // 8-core phone (e.g. 4x A78 + 4x A55): auto keeps prefill on the 4 perf cores
        // (matching IRIDIS & PocketPal) so A55 cores don't stall barrier sync.
        assertEquals(
            4,
            RuntimeExecutionPolicy.resolveBatchThreads(
                availableProcessors = 8,
                decodeThreads = 4,
                batchOverride = 0,
                isPowerSaveMode = false,
                isLowRam = false
            )
        )
        // 12-core phone also defaults auto prefill threads to decodeThreads.
        assertEquals(
            4,
            RuntimeExecutionPolicy.resolveBatchThreads(
                availableProcessors = 12,
                decodeThreads = 4,
                batchOverride = 0,
                isPowerSaveMode = false,
                isLowRam = false
            )
        )
        // Power save or low RAM stays conservative at decodeThreads.
        assertEquals(
            4,
            RuntimeExecutionPolicy.resolveBatchThreads(
                availableProcessors = 8,
                decodeThreads = 4,
                batchOverride = 0,
                isPowerSaveMode = true,
                isLowRam = false
            )
        )
        assertEquals(
            2,
            RuntimeExecutionPolicy.resolveBatchThreads(
                availableProcessors = 8,
                decodeThreads = 2,
                batchOverride = 0,
                isPowerSaveMode = false,
                isLowRam = true
            )
        )
        // Explicit user override (e.g. 4C/6T or 4C/8T) always wins.
        assertEquals(
            6,
            RuntimeExecutionPolicy.resolveBatchThreads(
                availableProcessors = 8,
                decodeThreads = 4,
                batchOverride = 6,
                isPowerSaveMode = true,
                isLowRam = true
            )
        )
    }
}
