package com.shounak.localmeshai.services

import com.shounak.localmeshai.ai.ModelActualConfiguration
import com.shounak.localmeshai.ai.ModelLoadStage
import com.shounak.localmeshai.ai.ModelLoadState
import com.shounak.localmeshai.models.state.ImageGenerationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelExecutionStateTest {

    @Test
    fun disabledSetting_alwaysReturnsInactive() {
        val state = resolveModelExecutionNotificationState(
            enabled = false,
            modelName = "Qwen 3.5",
            isInitializing = true,
            isGenerating = true,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Loading("op1", ModelLoadStage.General),
            imageState = ImageGenerationState.Generating("cat", 1L, 512, 512, 100L, "SDXL")
        )
        assertFalse(state.active)
        assertEquals(ModelExecutionPhase.IDLE, state.phase)
    }

    @Test
    fun idleWhenEnabled_returnsInactive() {
        val state = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 3.5",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = false,
            modelLoadState = ModelLoadState.Ready("op1", ModelActualConfiguration()),
            imageState = ImageGenerationState.Idle
        )
        assertFalse(state.active)
        assertEquals(ModelExecutionPhase.IDLE, state.phase)
    }

    @Test
    fun loadingPreparingGeneratingImageAndStopping_emitAccuratePhasesAndChips() {
        val loading = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 4B",
            isInitializing = true,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Loading("op1", ModelLoadStage.General),
            imageState = ImageGenerationState.Idle
        )
        assertTrue(loading.active)
        assertEquals(ModelExecutionPhase.LOADING, loading.phase)
        assertEquals("Loading model", loading.title)
        assertEquals("Loading", loading.chipText)
        assertEquals("Qwen 4B", loading.modelName)
        assertTrue(loading.detail.contains("Loading Qwen 4B"))

        val generating = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 4B",
            isInitializing = false,
            isGenerating = true,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        assertTrue(generating.active)
        assertEquals(ModelExecutionPhase.GENERATING, generating.phase)
        assertEquals("Generating answer", generating.title)
        assertEquals("Gen…", generating.chipText)
        assertEquals("Qwen 4B", generating.modelName)
        assertTrue(generating.detail.contains("Generating answer with Qwen 4B"))

        val preparing = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Gemma",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        assertTrue(preparing.active)
        assertEquals(ModelExecutionPhase.PREPARING, preparing.phase)
        assertEquals("Preparing model", preparing.title)
        assertEquals("Prep", preparing.chipText)
        assertTrue(preparing.detail.contains("Preparing Gemma"))

        val image = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = false,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Generating(
                prompt = "sunset",
                seed = 7L,
                width = 512,
                height = 512,
                elapsedMs = 500L,
                modelName = "MiniT2I",
                stageLabel = "Rendering 512×512…",
                progressFraction = 0.64f
            )
        )
        assertTrue(image.active)
        assertEquals(ModelExecutionPhase.IMAGE_GEN, image.phase)
        assertEquals("Generating image", image.title)
        assertEquals("Rendering 512×512…", image.detail)
        assertEquals("MiniT2I", image.modelName)
        assertEquals("Img 64%", image.chipText)
        assertEquals(64, image.progressPercent)
        assertFalse(image.indeterminate)

        val stopping = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 4B",
            isInitializing = false,
            isGenerating = false,
            isStopping = true,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        assertTrue(stopping.active)
        assertEquals(ModelExecutionPhase.STOPPING, stopping.phase)
        assertEquals("Stopping", stopping.chipText)
        assertTrue(stopping.title.contains("Stopping Qwen 4B"))
    }

    @Test
    fun combinedState_visionGeneratingNeverMaskedByIdleOrPreparingChat() {
        val chatIdle = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = false, // scoped to Chat owner only
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        val visionGenerating = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Gemma 4 E2B IT",
            isInitializing = false,
            isGenerating = true,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        val combined = resolveCombinedModelExecutionState(chatIdle, visionGenerating)
        assertTrue(combined.active)
        assertEquals(ModelExecutionPhase.GENERATING, combined.phase)
        assertEquals("Gemma 4 E2B IT", combined.modelName)
        assertEquals("Generating answer", combined.title)
        assertTrue(combined.detail.contains("Gemma 4 E2B IT"))

        // Even if Chat somehow remained stuck in PREPARING, Vision GENERATING still wins.
        val chatPreparing = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        val combinedOverPreparing = resolveCombinedModelExecutionState(chatPreparing, visionGenerating)
        assertEquals(ModelExecutionPhase.GENERATING, combinedOverPreparing.phase)
        assertEquals("Gemma 4 E2B IT", combinedOverPreparing.modelName)
    }

    @Test
    fun dispatchThrottle_bypassesOnPhaseTransitionModelChangeAndCompletion() {
        val preparing = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 4B",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        val generating = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 4B",
            isInitializing = false,
            isGenerating = true,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle
        )
        // Regression guard: Preparing -> Generating 120 ms later MUST dispatch immediately.
        assertTrue(
            shouldDispatchExecutionUpdate(
                lastActive = true,
                serviceRunning = true,
                lastPhase = preparing.phase,
                lastModelName = preparing.modelName,
                lastTitle = preparing.title,
                lastDetail = preparing.detail,
                lastChipText = preparing.chipText,
                lastProgressPercent = preparing.progressPercent,
                lastUpdateMs = 1_000L,
                newState = generating,
                nowMs = 1_120L
            )
        )

        // Same-phase update inside 900 ms window IS throttled.
        val img20 = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "MiniT2I",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = false,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Generating("cat", 1L, 512, 512, 100L, "MiniT2I", "Step 2/10", progressFraction = 0.2f)
        )
        val img30 = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "MiniT2I",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = false,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Generating("cat", 1L, 512, 512, 300L, "MiniT2I", "Step 3/10", progressFraction = 0.3f)
        )
        assertFalse(
            shouldDispatchExecutionUpdate(
                lastActive = true,
                serviceRunning = true,
                lastPhase = img20.phase,
                lastModelName = img20.modelName,
                lastTitle = img20.title,
                lastDetail = img20.detail,
                lastChipText = img20.chipText,
                lastProgressPercent = img20.progressPercent,
                lastUpdateMs = 1_000L,
                newState = img30,
                nowMs = 1_250L
            )
        )

        // Same-phase update at 100% completion bypasses throttle immediately.
        val img100 = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "MiniT2I",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = false,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Generating("cat", 1L, 512, 512, 900L, "MiniT2I", "Finishing", progressFraction = 1.0f)
        )
        assertTrue(
            shouldDispatchExecutionUpdate(
                lastActive = true,
                serviceRunning = true,
                lastPhase = img20.phase,
                lastModelName = img20.modelName,
                lastTitle = img20.title,
                lastDetail = img20.detail,
                lastChipText = img20.chipText,
                lastProgressPercent = img20.progressPercent,
                lastUpdateMs = 1_000L,
                newState = img100,
                nowMs = 1_250L
            )
        )

        // Model name change inside same phase bypasses throttle immediately.
        val genRenamed = generating.copy(modelName = "Gemma 4 E2B IT", detail = "Generating answer with Gemma 4 E2B IT…")
        assertTrue(
            shouldDispatchExecutionUpdate(
                lastActive = true,
                serviceRunning = true,
                lastPhase = generating.phase,
                lastModelName = generating.modelName,
                lastTitle = generating.title,
                lastDetail = generating.detail,
                lastChipText = generating.chipText,
                lastProgressPercent = generating.progressPercent,
                lastUpdateMs = 1_000L,
                newState = genRenamed,
                nowMs = 1_100L
            )
        )
    }

    @Test
    fun preparingPrompt_overridesGeneratingUntilFirstTokenArrives() {
        val prefill = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 3.5",
            isInitializing = false,
            isGenerating = true,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle,
            isPreparingPrompt = true
        )
        assertTrue(prefill.active)
        assertEquals(ModelExecutionPhase.PREPARING, prefill.phase)
        assertEquals("Preparing response", prefill.title)
        assertEquals("Prep", prefill.chipText)
        assertTrue(prefill.detail.contains("Preparing answer with Qwen 3.5"))

        val firstToken = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "Qwen 3.5",
            isInitializing = false,
            isGenerating = true,
            isStopping = false,
            isRuntimeBusy = true,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Idle,
            isPreparingPrompt = false
        )
        assertEquals(ModelExecutionPhase.GENERATING, firstToken.phase)
        assertEquals("Generating answer", firstToken.title)
        assertEquals("Gen…", firstToken.chipText)

        assertTrue(
            shouldDispatchExecutionUpdate(
                lastActive = true,
                serviceRunning = true,
                lastPhase = prefill.phase,
                lastModelName = prefill.modelName,
                lastTitle = prefill.title,
                lastDetail = prefill.detail,
                lastChipText = prefill.chipText,
                lastProgressPercent = prefill.progressPercent,
                lastUpdateMs = 2_000L,
                newState = firstToken,
                nowMs = 2_150L
            )
        )
    }
}
