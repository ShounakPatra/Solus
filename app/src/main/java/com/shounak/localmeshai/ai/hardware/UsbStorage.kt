package com.shounak.localmeshai.ai.hardware

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject

/**
 * The folder or USB drive the user granted through the Storage Access Framework. Android does not give apps raw
 * mass-storage access, so only a tree the user picked in Settings is ever readable, and only read-only.
 */
internal class StorageGrant(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The granted tree, or null when none was granted or Android revoked the persisted permission. */
    fun treeUri(): Uri? {
        val stored = prefs.getString(KEY_TREE_URI, null)?.let { Uri.parse(it) } ?: return null
        val persisted = appContext.contentResolver.persistedUriPermissions.any { it.uri == stored && it.isReadPermission }
        return if (persisted) stored else null
    }

    fun grant(uri: Uri) {
        runCatching { treeUri()?.let { release(it) } }
        appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putString(KEY_TREE_URI, uri.toString()).apply()
    }

    fun revoke() {
        val stored = prefs.getString(KEY_TREE_URI, null)?.let { Uri.parse(it) }
        if (stored != null) release(stored)
        prefs.edit().remove(KEY_TREE_URI).apply()
    }

    private fun release(uri: Uri) {
        runCatching { appContext.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Human readable name of the granted tree root (drive label or folder name). */
    fun displayName(): String? {
        val tree = treeUri() ?: return null
        val rootDocId = DocumentsContract.getTreeDocumentId(tree)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, rootDocId)
        return runCatching {
            appContext.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: rootDocId.substringAfterLast(':').ifBlank { rootDocId }
    }

    companion object {
        private const val PREFS = "solus_hardware"
        private const val KEY_TREE_URI = "storage_tree_uri"
    }
}

/** Read-only listing and text reading inside a [StorageGrant] tree, via DocumentsContract queries. */
internal class UsbStorage(context: Context, private val grant: StorageGrant = StorageGrant(context)) {
    private val resolver = context.applicationContext.contentResolver

    private class Entry(val docId: String, val name: String, val mime: String, val size: Long) {
        val isDir get() = mime == DocumentsContract.Document.MIME_TYPE_DIR
    }

    private val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE
    )

    /** Streams children of [parentDocId]; [visit] returns false to stop early. */
    private fun forEachChild(tree: Uri, parentDocId: String, visit: (Entry) -> Boolean) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId)
        resolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val entry = Entry(
                    c.getString(0).orEmpty(), c.getString(1).orEmpty(), c.getString(2).orEmpty(),
                    if (c.isNull(3)) -1L else c.getLong(3)
                )
                if (!visit(entry)) break
            }
        }
    }

    /** Resolves validated path segments to a document by name; null when a segment does not exist. */
    private fun resolve(tree: Uri, segments: List<String>): Entry? {
        var current = Entry(DocumentsContract.getTreeDocumentId(tree), "", DocumentsContract.Document.MIME_TYPE_DIR, -1L)
        for (segment in segments) {
            if (!current.isDir) return null
            var next: Entry? = null
            forEachChild(tree, current.docId) { if (it.name == segment) { next = it; false } else true }
            current = next ?: return null
        }
        return current
    }

    fun browse(path: String?, offset: Int): String {
        val tree = grant.treeUri() ?: return notGranted()
        val segments = SafPath.segments(path).getOrElse { return failure(it.message) }
        val dir = resolve(tree, segments) ?: return failure("path not found in the granted folder")
        if (!dir.isDir) return failure("path is a file; use read_storage_file")
        val start = offset.coerceAtLeast(0)
        val entries = JSONArray()
        var index = 0
        var more = false
        forEachChild(tree, dir.docId) { e ->
            if (index >= start + MAX_ENTRIES) { more = true; false } else {
                if (index >= start) entries.put(JSONObject().put("name", e.name).put("mime", e.mime)
                    .put("size", if (e.size >= 0) e.size else JSONObject.NULL).put("isDir", e.isDir))
                index++
                true
            }
        }
        val result = JSONObject().put("status", "ok").put("path", segments.joinToString("/")).put("offset", start)
            .put("count", entries.length()).put("entries", entries)
        if (more) result.put("next_offset", start + entries.length())
        return result.toString()
    }

    fun readText(path: String?): String {
        val tree = grant.treeUri() ?: return notGranted()
        val segments = SafPath.segments(path).getOrElse { return failure(it.message) }
        if (segments.isEmpty()) return failure("path is required")
        val file = resolve(tree, segments) ?: return failure("file not found in the granted folder")
        if (file.isDir) return failure("path is a folder; use browse_storage")
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, file.docId)
        val buffer = ByteArray(MAX_READ_BYTES + 1)
        var total = 0
        resolver.openInputStream(uri)?.use { input ->
            while (total < buffer.size) {
                val n = input.read(buffer, total, buffer.size - total)
                if (n < 0) break
                total += n
            }
        } ?: return failure("could not open the file")
        val truncated = total > MAX_READ_BYTES
        val bytes = buffer.copyOf(minOf(total, MAX_READ_BYTES))
        if (bytes.any { it == 0.toByte() }) return failure("binary file; only text files can be read")
        return JSONObject().put("status", "ok").put("name", file.name).put("mime", file.mime)
            .put("bytes_read", bytes.size).put("truncated", truncated)
            .put("text", HardwarePayload.toDisplayText(bytes)).toString()
    }

    private fun notGranted() = JSONObject().put("status", "storage_not_granted")
        .put("note", "The user has not granted access to a USB drive or folder. Ask them to use Settings > Agent & Tools > Connected hardware > Grant access.").toString()

    private fun failure(message: String?) = JSONObject().put("status", "error").put("message", message ?: "invalid request").toString()

    companion object {
        const val MAX_ENTRIES = 200
        const val MAX_READ_BYTES = 64 * 1024
    }
}
