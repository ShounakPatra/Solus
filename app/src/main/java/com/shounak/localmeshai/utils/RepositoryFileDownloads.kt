package com.shounak.localmeshai.utils

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.shounak.localmeshai.services.RepositoryFileDownloadService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class RepositoryFileDownloadState(
    val description: String,
    val localPath: String? = null,
    val repoId: String = "",
    val filePath: String = "",
    val revision: String = "",
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Long = -1L,
    val canCancel: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val isActive: Boolean
        get() = canCancel || description == "Queued" || description.startsWith("Downloading")
    val isCompleted: Boolean
        get() = !localPath.isNullOrBlank() && File(localPath).isFile
    val isFailed: Boolean
        get() = description.startsWith("Download failed") || description.startsWith("Could not")
    val isInterrupted: Boolean
        get() = description.startsWith("Interrupted")
}

internal object RepositoryFileDownloads {
    private const val INDEX_FILE_NAME = "repository-files-index.json"
    private val mutableStates = MutableStateFlow<Map<String, RepositoryFileDownloadState>>(emptyMap())
    val states = mutableStates.asStateFlow()
    private val cancelledKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val indexLock = Any()
    @Volatile private var hydrated = false

    fun isCancelled(key: String): Boolean = key in cancelledKeys
    fun clearCancelled(key: String) { cancelledKeys.remove(key) }
    fun clearCancelledAll() { cancelledKeys.clear() }

    private fun indexFile(context: Context): File = File((context.applicationContext ?: context).filesDir, INDEX_FILE_NAME)

    fun huggingFaceRepoUrl(repoId: String): String? {
        val clean = repoId.trim().trim('/')
        if (clean.isBlank() || clean == "Repository file") return null
        val parts = clean.split('/')
        if (parts.size != 2) return null
        if (parts.any { it.isBlank() || it == "." || it == ".." || it.any(Char::isWhitespace) }) return null
        return "https://huggingface.co/${parts[0]}/${parts[1]}"
    }

    fun openHuggingFaceRepo(context: Context, repoId: String) {
        val url = huggingFaceRepoUrl(repoId) ?: run {
            android.widget.Toast.makeText(context, "Hugging Face repo link is unavailable for this file.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            android.widget.Toast.makeText(context, "No browser found to open $url", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun update(key: String, state: RepositoryFileDownloadState, context: Context? = null) {
        mutableStates.update { current ->
            val prev = current[key]
            val incomingRepo = state.repoId.takeIf { it.isNotBlank() && it != "Repository file" }
            val resolvedRepo = incomingRepo ?: prev?.repoId.orEmpty().ifBlank { state.repoId }
            val merged = state.copy(
                repoId = resolvedRepo,
                filePath = state.filePath.ifBlank { prev?.filePath.orEmpty() },
                revision = state.revision.ifBlank { prev?.revision.orEmpty() },
                localPath = state.localPath ?: if (state.isActive || state.isFailed) null else prev?.localPath,
                updatedAtMs = System.currentTimeMillis()
            )
            current + (key to merged)
        }
        if (context != null) persistIndex(context)
    }

    fun dismiss(key: String, context: Context? = null) {
        mutableStates.update { current ->
            val existing = current[key] ?: return@update current
            if (existing.isActive || existing.isCompleted) current else current - key
        }
        if (context != null) persistIndex(context)
    }

    fun deleteFile(context: Context, key: String): Boolean {
        val current = mutableStates.value[key]
        if (current?.isActive == true) {
            cancelOne(context, key)
        }
        val path = current?.localPath
        var removed = true
        if (!path.isNullOrBlank()) {
            val file = File(path)
            val rootCanonical = runCatching { root(context).canonicalFile }.getOrNull()
            val fileCanonical = runCatching { file.canonicalFile }.getOrNull()
            if (rootCanonical != null && fileCanonical != null &&
                fileCanonical.path.startsWith(rootCanonical.path + File.separator)
            ) {
                if (fileCanonical.exists()) {
                    removed = fileCanonical.delete()
                }
                // Prune empty hash parent directories created by RepositoryFileTransfer.
                var parent = fileCanonical.parentFile
                while (parent != null && parent != rootCanonical && parent.listFiles().isNullOrEmpty()) {
                    if (!parent.delete()) break
                    parent = parent.parentFile
                }
            }
        }
        // Also delete any staged partial file for this key.
        try {
            val part = File(root(context), "staging/$key.part")
            val meta = File(part.path + ".json")
            if (part.isFile) part.delete()
            if (meta.isFile) meta.delete()
        } catch (_: Exception) {
        }
        if (removed) {
            mutableStates.update { it - key }
            persistIndex(context)
        }
        return removed
    }

    /** Loads saved repository file history and discovers any pre-existing files on disk so nothing disappears across restarts. */
    fun hydrate(context: Context, force: Boolean = false) {
        synchronized(indexLock) {
            if (hydrated && !force) return
            val appCtx = context.applicationContext ?: context
            val merged = mutableMapOf<String, RepositoryFileDownloadState>()
            merged.putAll(mutableStates.value)

            val file = indexFile(appCtx)
            if (file.isFile) {
                try {
                    val arr = JSONArray(file.readText())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val key = obj.optString("key").takeIf { it.isNotBlank() } ?: continue
                        val localPath = obj.optString("localPath").takeIf { it.isNotBlank() }
                        val desc = obj.optString("description").ifBlank {
                            if (localPath != null) "Downloaded (files only)" else "Interrupted; select again to retry"
                        }
                        if (localPath != null && !File(localPath).isFile) {
                            // File was removed externally; drop stale completed record.
                            continue
                        }
                        val normalizedDesc = if (desc == "Queued" || desc.startsWith("Downloading")) {
                            if (localPath != null && File(localPath).isFile) "Downloaded (files only)"
                            else "Interrupted; select again to retry"
                        } else desc
                        val existing = merged[key]
                        if (existing == null || (!existing.isActive && !existing.isCompleted)) {
                            val fileSize = localPath?.let { File(it).length() } ?: obj.optLong("bytesDownloaded", 0L)
                            val total = obj.optLong("totalBytes", -1L).takeIf { it > 0L } ?: fileSize.takeIf { it > 0L } ?: -1L
                            merged[key] = RepositoryFileDownloadState(
                                description = normalizedDesc,
                                localPath = localPath,
                                repoId = obj.optString("repoId"),
                                filePath = obj.optString("filePath"),
                                revision = obj.optString("revision"),
                                bytesDownloaded = fileSize,
                                totalBytes = total,
                                canCancel = false,
                                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                            )
                        }
                    }
                } catch (_: Exception) {
                }
            }

            // Discover any files already stored under repository-files/ (e.g. downloaded before indexing existed).
            val knownPaths = merged.values.mapNotNull { it.localPath }.toMutableSet()
            val storageRoot = root(appCtx)
            if (storageRoot.isDirectory) {
                storageRoot.walkTopDown()
                    .filter { it.isFile && !it.path.contains("${File.separator}staging${File.separator}") }
                    .forEach { diskFile ->
                        val abs = diskFile.absolutePath
                        if (abs !in knownPaths) {
                            val fileKey = diskFile.parentFile?.name?.takeIf { it.length == 64 }
                                ?: RepositoryFileTransfer.key("local", "disk", abs)
                            if (fileKey !in merged) {
                                merged[fileKey] = RepositoryFileDownloadState(
                                    description = "Downloaded (files only)",
                                    localPath = abs,
                                    repoId = "Repository file",
                                    filePath = diskFile.name,
                                    bytesDownloaded = diskFile.length(),
                                    totalBytes = diskFile.length(),
                                    canCancel = false,
                                    updatedAtMs = diskFile.lastModified()
                                )
                                knownPaths.add(abs)
                            }
                        }
                    }
            }

            mutableStates.value = merged
            hydrated = true
            persistIndexLocked(appCtx, merged)
        }
    }

    private fun persistIndex(context: Context) {
        synchronized(indexLock) {
            persistIndexLocked(context.applicationContext ?: context, mutableStates.value)
        }
    }

    private fun persistIndexLocked(context: Context, snapshot: Map<String, RepositoryFileDownloadState>) {
        try {
            val arr = JSONArray()
            snapshot.forEach { (key, st) ->
                if (st.description == "Cancelled" && st.localPath == null) return@forEach
                arr.put(
                    JSONObject()
                        .put("key", key)
                        .put("description", st.description)
                        .put("localPath", st.localPath.orEmpty())
                        .put("repoId", st.repoId)
                        .put("filePath", st.filePath)
                        .put("revision", st.revision)
                        .put("bytesDownloaded", st.bytesDownloaded)
                        .put("totalBytes", st.totalBytes)
                        .put("updatedAtMs", st.updatedAtMs)
                )
            }
            val target = indexFile(context)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$INDEX_FILE_NAME.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(arr.toString())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun interruptPending(reason: String = "Interrupted; select again to retry", context: Context? = null) {
        mutableStates.update { states -> states.mapValues { (_, state) ->
            if (state.isActive) {
                state.copy(
                    description = reason,
                    bytesPerSecond = 0L,
                    etaSeconds = -1L,
                    canCancel = false,
                    updatedAtMs = System.currentTimeMillis()
                )
            } else state
        } }
        if (context != null) persistIndex(context)
    }

    fun root(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "repository-files")
    fun queue(context: Context) = File(context.filesDir, "repository-file-queue").apply { mkdirs() }

    fun restoreCompleted(context: Context, repo: ResolvedRepoInfo, files: List<RepoFile>) {
        val transfer = RepositoryFileTransfer(root(context), okhttp3.OkHttpClient())
        var changed = false
        files.forEach { file ->
            val target = runCatching { transfer.existingTarget(repo.repoId, repo.commitSha, file) }.getOrNull()
            if (target?.isFile == true && (file.sizeBytes <= 0 || target.length() == file.sizeBytes)) {
                update(
                    RepositoryFileTransfer.key(repo.repoId, repo.commitSha, file.path),
                    RepositoryFileDownloadState(
                        description = "Downloaded (files only)",
                        localPath = target.absolutePath,
                        repoId = repo.repoId,
                        filePath = file.path,
                        revision = repo.commitSha,
                        bytesDownloaded = target.length(),
                        totalBytes = file.sizeBytes.takeIf { it > 0 } ?: target.length()
                    )
                )
                changed = true
            }
        }
        if (changed) persistIndex(context)
    }

    fun interruptQueued(context: Context, reason: String) {
        interruptPending(reason, context = null)
        queue(context).listFiles().orEmpty().filter { it.extension == "json" }.forEach { file ->
            try {
                val batch = JSONObject(file.readText())
                val repo = batch.getString("repo")
                val rev = batch.getString("revision")
                val files = batch.getJSONArray("files")
                for (i in 0 until files.length()) {
                    val path = files.getJSONObject(i).getString("path")
                    val key = RepositoryFileTransfer.key(repo, rev, path)
                    if (mutableStates.value[key]?.localPath == null) {
                        update(key, RepositoryFileDownloadState(reason, repoId = repo, filePath = path, revision = rev))
                    }
                }
            } catch (_: Exception) {
            }
        }
        persistIndex(context)
    }

    fun resumePending(context: Context) {
        if (queue(context).listFiles().orEmpty().none { it.extension == "json" }) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, RepositoryFileDownloadService::class.java))
        } catch (_: Exception) {
        }
    }

    fun cancel(context: Context) {
        context.startService(Intent(context, RepositoryFileDownloadService::class.java).setAction(RepositoryFileDownloadService.ACTION_CANCEL))
    }

    fun cancelOne(context: Context, key: String) {
        cancelledKeys.add(key)
        mutableStates.update { current ->
            val prev = current[key] ?: return@update current
            if (!prev.isActive) current
            else current + (key to prev.copy(
                description = "Cancelled",
                bytesPerSecond = 0L,
                etaSeconds = -1L,
                canCancel = false,
                updatedAtMs = System.currentTimeMillis()
            ))
        }
        persistIndex(context)
        try {
            context.startService(
                Intent(context, RepositoryFileDownloadService::class.java)
                    .setAction(RepositoryFileDownloadService.ACTION_CANCEL_ITEM)
                    .putExtra(RepositoryFileDownloadService.EXTRA_ITEM_KEY, key)
            )
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun enqueue(context: Context, repo: ResolvedRepoInfo, files: List<RepoFile>) {
        require(files.isNotEmpty())
        val transfer = RepositoryFileTransfer(root(context), okhttp3.OkHttpClient())
        files.forEach { transfer.target(repo.repoId, repo.commitSha, it) }
        val queuedFiles = queue(context).listFiles().orEmpty().filter { it.extension == "json" }.flatMap { manifest ->
            runCatching {
                val batch = JSONObject(manifest.readText())
                if (batch.optString("repo") != repo.repoId || batch.optString("revision") != repo.commitSha) emptyList()
                else {
                    val entries = batch.getJSONArray("files")
                    (0 until entries.length()).map(entries::getJSONObject)
                }
            }.getOrDefault(emptyList())
        }
        val selected = files.distinctBy { it.path }.filter { file ->
            val state = mutableStates.value[RepositoryFileTransfer.key(repo.repoId, repo.commitSha, file.path)]
            val pending = state == null || state.isActive
            !pending || queuedFiles.none { it.optString("path") == file.path &&
                it.optLong("size") == file.sizeBytes && it.optString("sha256") == (file.sha256 ?: "") }
        }
        if (selected.isEmpty()) {
            resumePending(context)
            return
        }
        selected.forEach { clearCancelled(RepositoryFileTransfer.key(repo.repoId, repo.commitSha, it.path)) }
        val id = java.util.UUID.randomUUID().toString()
        val manifest = File(queue(context), "$id.json")
        val json = JSONObject().put("repo", repo.repoId).put("revision", repo.commitSha).put("files", JSONArray().apply {
            selected.forEach { put(JSONObject().put("path", it.path).put("size", it.sizeBytes).put("sha256", it.sha256)) }
        })
        // Never replace a manifest that the foreground service is already processing.
        val pending = File(manifest.parentFile, "$id.tmp")
        pending.writeText(json.toString())
        check(pending.renameTo(manifest)) { "Could not queue repository files" }
        selected.forEach {
            update(
                RepositoryFileTransfer.key(repo.repoId, repo.commitSha, it.path),
                RepositoryFileDownloadState(
                    description = "Queued",
                    repoId = repo.repoId,
                    filePath = it.path,
                    revision = repo.commitSha,
                    totalBytes = it.sizeBytes.takeIf { s -> s > 0 } ?: -1L,
                    canCancel = true
                )
            )
        }
        persistIndex(context)
        try { ContextCompat.startForegroundService(context, Intent(context, RepositoryFileDownloadService::class.java)) }
        catch (failure: Exception) {
            selected.forEach {
                update(
                    RepositoryFileTransfer.key(repo.repoId, repo.commitSha, it.path),
                    RepositoryFileDownloadState(
                        description = "Could not start download",
                        repoId = repo.repoId,
                        filePath = it.path,
                        revision = repo.commitSha
                    )
                )
            }
            persistIndex(context)
            throw failure
        }
    }
}
