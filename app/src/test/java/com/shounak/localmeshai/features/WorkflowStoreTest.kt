package com.shounak.localmeshai.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowStoreTest {
    @Test
    fun builtInCatalogContainsReadyWorkflowsAndBuildsStructuredPrompt() {
        assertTrue(WorkflowCatalog.builtIns.size >= 5)
        val first = WorkflowCatalog.builtIns.first()
        val prompt = first.buildChatPrompt()
        assertTrue(prompt.contains("## Workflow: ${first.title}"))
        assertTrue(prompt.contains("1. ${first.steps.first()}"))
        assertTrue(prompt.contains(first.promptTemplate.lines().first()))
    }

    @Test
    fun customWorkflowCodecRoundTripsAndSkipsMalformedEntries() {
        val custom = WorkflowTemplate(
            id = "wf_test_1",
            title = "Release Notes Draft",
            description = "Summarize commits into release notes",
            category = "Writing",
            steps = listOf("Group changes", "Highlight breaking items"),
            promptTemplate = "Summarize these commits:\n[paste git log]",
            requiresTools = false,
            requiresWebSearch = false,
            requiresRag = true,
            isBuiltIn = false,
            isPinned = true,
            runCount = 3,
            lastRunEpochMs = 1735000000000L
        )
        val encoded = WorkflowCodec.encodeCustom(WorkflowCatalog.builtIns + custom)
        val decoded = WorkflowCodec.decodeCustom(encoded)
        assertEquals(1, decoded.size)
        assertEquals(custom, decoded.first())
        assertTrue(WorkflowCodec.decodeCustom("not-json").isEmpty())
    }

    @Test
    fun storeSupportsCreateTogglePinDuplicateRunAndDelete() {
        val prefs = FeatureTestPreferences()
        val store = WorkflowStore(prefs)
        val initialCount = store.workflows.value.size
        assertEquals(WorkflowCatalog.builtIns.size, initialCount)

        val builtIn = store.workflows.value.first()
        store.recordRun(builtIn.id)
        val afterRun = store.workflows.value.first { it.id == builtIn.id }
        assertEquals(builtIn.runCount + 1, afterRun.runCount)
        assertTrue(afterRun.lastRunEpochMs > 0L)

        // Built-ins cannot be deleted.
        store.delete(builtIn.id)
        assertEquals(initialCount, store.workflows.value.size)

        val duplicate = store.duplicate(builtIn)
        assertFalse(duplicate.isBuiltIn)
        assertEquals(initialCount + 1, store.workflows.value.size)

        store.togglePin(duplicate.id)
        assertTrue(store.workflows.value.first { it.id == duplicate.id }.isPinned)

        // Reloading from SharedPreferences preserves both custom items and built-in metadata.
        val reloaded = WorkflowStore(prefs)
        assertEquals(initialCount + 1, reloaded.workflows.value.size)
        assertEquals(afterRun.runCount, reloaded.workflows.value.first { it.id == builtIn.id }.runCount)
        assertTrue(reloaded.workflows.value.first { it.id == duplicate.id }.isPinned)

        reloaded.delete(duplicate.id)
        assertEquals(initialCount, reloaded.workflows.value.size)
    }
}
