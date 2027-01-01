package com.shounak.localmeshai.data

import android.content.Context
import android.content.SharedPreferences

/** Storage boundary for unsent composer drafts: preferences in production, in-memory in tests. */
interface ChatDraftStorage {
    fun load(key: String): String
    fun save(key: String, text: String)
    fun clear(key: String)
    /** Keys that currently hold a non-blank draft (bookkeeping keys excluded). */
    fun draftKeys(): Set<String> = emptySet()
    fun loadLastTarget(): String? = null
    fun saveLastTarget(key: String) {}
    fun clearLastTarget() {}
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
        prefs.edit().putString(key, text).apply()
    }

    override fun clear(key: String) {
        prefs.edit().apply {
            remove(key)
            if (loadLastTarget() == key) {
                remove(LAST_DRAFT_TARGET_KEY)
            }
        }.apply()
    }

    override fun draftKeys(): Set<String> =
        prefs.all.entries
            .filter { (key, value) -> key != LAST_DRAFT_TARGET_KEY && value is String && value.isNotBlank() }
            .map { it.key }
            .toSet()

    override fun loadLastTarget(): String? =
        prefs.getString(LAST_DRAFT_TARGET_KEY, null)?.takeIf { it.isNotBlank() }

    override fun saveLastTarget(key: String) {
        prefs.edit().putString(LAST_DRAFT_TARGET_KEY, key).apply()
    }

    override fun clearLastTarget() {
        prefs.edit().remove(LAST_DRAFT_TARGET_KEY).apply()
    }

    companion object {
        /** Draft key used before a session exists, i.e. an unsaved new chat. */
        const val NEW_CHAT_DRAFT_KEY = "__new_chat_draft__"
        const val LAST_DRAFT_TARGET_KEY = "__last_draft_target__"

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
        val loaded = storage.load(activeKey)
        if (loaded.isNotBlank()) {
            storage.saveLastTarget(activeKey)
        }
        return loaded
    }

    /** Moves the active key after a session id is assigned, without reading or writing a draft. */
    fun rekey(sessionId: String?) {
        val previousKey = activeKey
        val nextKey = ChatDraftStore.keyFor(sessionId)
        activeKey = nextKey
        if (!isTemporaryChat() && storage.loadLastTarget() == previousKey) {
            if (storage.load(nextKey).isNotBlank()) {
                storage.saveLastTarget(nextKey)
            } else {
                storage.clearLastTarget()
            }
        }
    }

    fun persist(text: String) {
        if (isTemporaryChat()) return
        storage.save(activeKey, text)
        if (text.isNotBlank()) {
            storage.saveLastTarget(activeKey)
        }
    }

    fun clearActive() {
        if (isTemporaryChat()) return
        storage.clear(activeKey)
    }

    fun clearSession(sessionId: String) {
        storage.clear(ChatDraftStore.keyFor(sessionId))
    }

    /**
     * Ids of saved chats that hold an unsent, non-blank draft. The unsaved "new chat" draft is not a
     * listed chat, so it is excluded; temporary chats never reach storage.
     */
    fun sessionIdsWithDrafts(): Set<String> {
        if (isTemporaryChat()) return emptySet()
        return storage.draftKeys().filter { it != ChatDraftStore.NEW_CHAT_DRAFT_KEY }.toSet()
    }

    /** Returns the last chat key that still holds a non-blank draft, clearing stale pointers. */
    fun peekLastRestorableTarget(): String? {
        if (isTemporaryChat()) return null
        val target = storage.loadLastTarget() ?: return null
        if (storage.load(target).isBlank()) {
            storage.clearLastTarget()
            return null
        }
        return target
    }
}
