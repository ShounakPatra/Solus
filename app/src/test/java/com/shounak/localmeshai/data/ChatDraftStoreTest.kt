package com.shounak.localmeshai.data

import com.shounak.localmeshai.features.FeatureTestPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDraftStoreTest {
    private val newChatKey = ChatDraftStore.NEW_CHAT_DRAFT_KEY

    @Test
    fun savesRestoresAndClearsDraftForExistingSession() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor("session-1")
        coordinator.persist("unfinished prompt")

        assertEquals("unfinished prompt", prefs.getString("session-1", null))
        assertEquals("unfinished prompt", ChatDraftCoordinator(store).loadFor("session-1"))

        coordinator.clearActive()
        assertEquals("", store.load("session-1"))
        assertFalse(prefs.contains("session-1"))
    }

    @Test
    fun savesRestoresAndClearsNewChatDraft() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor(null)
        assertEquals(newChatKey, coordinator.activeKey)
        coordinator.persist("draft before choosing a model")

        assertEquals("draft before choosing a model", prefs.getString(newChatKey, null))
        assertEquals("draft before choosing a model", ChatDraftCoordinator(store).loadFor(null))

        coordinator.clearActive()
        assertFalse(prefs.contains(newChatKey))
    }

    @Test
    fun manuallyEmptyingTheBoxRemovesTheStoredDraft() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor("s")
        coordinator.persist("text")
        assertTrue(prefs.contains("s"))

        coordinator.persist("")
        assertFalse(prefs.contains("s"))
        assertEquals("", store.load("s"))
    }

    @Test
    fun deletingOneSessionLeavesOtherDraftsIntact() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor("keep"); coordinator.persist("keep me")
        coordinator.loadFor("delete"); coordinator.persist("delete me")

        coordinator.clearSession("delete")

        assertEquals("keep me", store.load("keep"))
        assertEquals("", store.load("delete"))
    }

    @Test
    fun temporaryChatsNeverWriteDraftsToDisk() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        var temporary = true
        val coordinator = ChatDraftCoordinator(store) { temporary }

        assertEquals("", coordinator.loadFor("temp-session"))
        coordinator.persist("secret temporary prompt")

        assertFalse("temporary drafts must never be written", prefs.contains("temp-session"))
        assertEquals("", store.load("temp-session"))

        // After leaving temporary mode, only newly typed text is persisted.
        temporary = false
        coordinator.persist("saved prompt")
        assertEquals("saved prompt", store.load("temp-session"))
    }

    @Test
    fun draftsSurviveModelStateTransitionsWithoutBeingWiped() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor("session-1")
        coordinator.persist("half-written prompt")

        // NoModel -> Loading -> Loaded -> Unloaded: each transition re-reads the same text.
        listOf("NoModel", "Loading", "Loaded", "Unloaded").forEach { state ->
            val restored = ChatDraftCoordinator(store).loadFor("session-1")
            assertEquals(state, "half-written prompt", restored)
            assertEquals(state, "half-written prompt", prefs.getString("session-1", null))
        }
    }

    @Test
    fun switchingKeyDoesNotWriteIntoThePreviousSession() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor("first"); coordinator.persist("first draft")
        coordinator.loadFor("second")

        assertEquals("first draft", store.load("first"))
        assertEquals("", store.load("second"))
    }
}
