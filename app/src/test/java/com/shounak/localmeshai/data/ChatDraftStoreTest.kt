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

    @Test
    fun sendingFirstNewChatMessageClearsNewChatKeyBeforeRekeyingAndKeepsSessionsIsolated() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        // Write a draft in New Chat, switch to an older chat, write there too, and switch back.
        assertEquals("", coordinator.loadFor(null))
        coordinator.persist("unsent new chat draft")

        assertEquals("", coordinator.loadFor("older-session"))
        coordinator.persist("older session draft")

        assertEquals("unsent new chat draft", coordinator.loadFor(null))
        assertEquals("older session draft", store.load("older-session"))

        // Submitting New Chat clears NEW_CHAT_DRAFT_KEY before rekeying to the newly created session ID.
        coordinator.clearActive()
        coordinator.rekey("created-session")

        assertEquals("", store.load(newChatKey))
        assertEquals("", coordinator.loadFor(null))
        assertEquals("older session draft", coordinator.loadFor("older-session"))
    }

    @Test
    fun lastDraftTargetTracksMultimodalNonMultimodalAndNewChatAcrossRestarts() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)

        // Old non-multimodal chat left a draft, then New Chat had an unrelated draft.
        val session1 = ChatDraftCoordinator(store)
        session1.loadFor(null)
        session1.persist("old new chat text")
        assertEquals(newChatKey, session1.peekLastRestorableTarget())

        // User opens an older multimodal chat and types a draft, then closes app.
        assertEquals("", session1.loadFor("vision:v1"))
        session1.persist("multimodal question")
        assertEquals("vision:v1", session1.peekLastRestorableTarget())

        // Reopen app: last drafted chat is vision:v1, not old new chat text or another text chat.
        val reopened = ChatDraftCoordinator(store)
        val launchTarget = reopened.peekLastRestorableTarget()
        assertEquals("vision:v1", launchTarget)
        assertEquals("multimodal question", reopened.loadFor(launchTarget))

        // Switch to New Chat (has existing draft) and verify its draft wasn't cleared and becomes active target.
        assertEquals("old new chat text", reopened.loadFor(null))
        assertEquals("old new chat text", reopened.loadFor(reopened.peekLastRestorableTarget()))

        // Switch to older non-multimodal chat, type draft, and verify reopen lands there.
        assertEquals("", reopened.loadFor("text-42"))
        reopened.persist("non multimodal draft")
        assertEquals("text-42", ChatDraftCoordinator(store).peekLastRestorableTarget())
        assertEquals("non multimodal draft", ChatDraftCoordinator(store).loadFor("text-42"))
        assertEquals("multimodal question", store.load("vision:v1"))
    }

    @Test
    fun sendingOrDeletingLastDraftedChatClearsLastTargetPointer() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor("vision:v1")
        coordinator.persist("draft about image")
        assertEquals("vision:v1", coordinator.peekLastRestorableTarget())

        coordinator.clearActive()
        assertEquals(null, coordinator.peekLastRestorableTarget())

        coordinator.loadFor("text-9")
        coordinator.persist("draft about text")
        assertEquals("text-9", coordinator.peekLastRestorableTarget())

        coordinator.clearSession("text-9")
        assertEquals(null, coordinator.peekLastRestorableTarget())
    }

    @Test
    fun reportsChatsWithUnsentDraftsAndIgnoresBlankOnes() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        val coordinator = ChatDraftCoordinator(store)

        coordinator.loadFor("chat-a")
        coordinator.persist("half written")
        coordinator.loadFor("chat-b")
        coordinator.persist("   \n ")
        coordinator.loadFor(null)
        coordinator.persist("new chat draft")

        // Only saved chats with real text get the pencil: not whitespace-only drafts, not the unsaved new chat.
        assertEquals(setOf("chat-a"), coordinator.sessionIdsWithDrafts())

        coordinator.clearSession("chat-a")
        assertTrue(coordinator.sessionIdsWithDrafts().isEmpty())
    }

    @Test
    fun temporaryChatsNeverShowDraftIndicators() {
        val prefs = FeatureTestPreferences()
        val store = ChatDraftStore(prefs)
        ChatDraftCoordinator(store).apply { loadFor("chat-a"); persist("typed") }
        assertTrue(ChatDraftCoordinator(store) { true }.sessionIdsWithDrafts().isEmpty())
    }
}
