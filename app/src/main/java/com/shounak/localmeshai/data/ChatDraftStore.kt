package com.shounak.localmeshai.data

import android.content.Context
import android.content.SharedPreferences

/** Storage boundary for unsent composer drafts: preferences in production, in-memory in tests. */
interface ChatDraftStorage {
    fun load(key: String): String
    fun save(key: String, text: String)
    fun clear(key: String)
}

/**
 * Durable, per-session storage for unsent composer text.
 * Temporary chats never reach this class; [ChatDraftCoordinator] enforces that.
 */
class ChatDraftStore internal constructor(private val prefs: SharedPreferences) : ChatDraftStorage {
    override fun load(key: String): String = prefs.getString(key, null).orEmpty()

    override fun save(key: String, text: String) {
        if (text.isBlank()) {
            clear(key)
            return
        }
        prefs.edit().putString(key, text).commit()
    }

    override fun clear(key: String) {
        prefs.edit().remove(key).commit()
    }

    companion object {
        /** Draft key used before a session exists, i.e. an unsaved new chat. */
        const val NEW_CHAT_DRAFT_KEY = "__new_chat_draft__"

        private const val PREFS_NAME = "chat_drafts"

        @Volatile
        private var instance: ChatDraftStore? = null

        fun get(context: Context): ChatDraftStore =
            instance ?: synchronized(this) {
                instance ?: ChatDraftStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }

        fun keyFor(sessionId: String?): String =
            sessionId?.takeIf { it.isNotBlank() } ?: NEW_CHAT_DRAFT_KEY
    }
}

/**
 * Keeps the composer draft keyed to the chat that owns it.
 *
 * Nothing here depends on model state: drafts are read and written through the same key whether a
 * model is unloaded, loading, loaded or unloaded again, so a model transition can never erase them.
 * Temporary chats are memory-only, so every disk write is suppressed while [isTemporaryChat] is true.
 */
class ChatDraftCoordinator(
    private val storage: ChatDraftStorage,
    private val isTemporaryChat: () -> Boolean = { false }
) {
    var activeKey: String = ChatDraftStore.NEW_CHAT_DRAFT_KEY
        private set

    /** Makes [sessionId] the active key and returns its stored draft without consuming it. */
    fun loadFor(sessionId: String?): String {
        activeKey = ChatDraftStore.keyFor(sessionId)
        if (isTemporaryChat()) return ""
        return storage.load(activeKey)
    }

    /** Moves the active key after a session id is assigned, without reading or writing a draft. */
    fun rekey(sessionId: String?) {
        activeKey = ChatDraftStore.keyFor(sessionId)
    }

    fun persist(text: String) {
        if (isTemporaryChat()) return
        storage.save(activeKey, text)
    }

    fun clearActive() {
        storage.clear(activeKey)
    }

    fun clearSession(sessionId: String) {
        storage.clear(ChatDraftStore.keyFor(sessionId))
    }
}
