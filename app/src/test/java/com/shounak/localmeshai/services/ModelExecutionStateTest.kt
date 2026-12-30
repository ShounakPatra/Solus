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
    }

    @Test
    fun loadingPreparingGeneratingImageAndStopping_allStayActive() {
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
        assertTrue(preparing.detail.contains("Preparing Gemma"))

        val image = resolveModelExecutionNotificationState(
            enabled = true,
            modelName = "",
            isInitializing = false,
            isGenerating = false,
            isStopping = false,
            isRuntimeBusy = false,
            modelLoadState = ModelLoadState.Unloaded,
            imageState = ImageGenerationState.Generating("sunset", 7L, 512, 512, 500L, "MiniT2I", stageLabel = "Rendering 512×512…")
        )
        assertTrue(image.active)
        assertEquals("Rendering 512×512…", image.detail)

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
        assertTrue(stopping.title.contains("Stopping Qwen 4B"))
    }
}
