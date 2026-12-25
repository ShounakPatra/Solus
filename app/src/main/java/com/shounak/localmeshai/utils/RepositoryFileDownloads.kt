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
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Long = -1L,
    val canCancel: Boolean = false
) {
    val isActive: Boolean
        get() = canCancel || description == "Queued" || description.startsWith("Downloading")
}

internal object RepositoryFileDownloads {
    private val mutableStates = MutableStateFlow<Map<String, RepositoryFileDownloadState>>(emptyMap())
    val states = mutableStates.asStateFlow()
    private val cancelledKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun isCancelled(key: String): Boolean = key in cancelledKeys
    fun clearCancelled(key: String) { cancelledKeys.remove(key) }
    fun clearCancelledAll() { cancelledKeys.clear() }

    fun update(key: String, state: RepositoryFileDownloadState) {
        mutableStates.update { current ->
            val prev = current[key]
            val merged = state.copy(
                repoId = state.repoId.ifBlank { prev?.repoId.orEmpty() },
                filePath = state.filePath.ifBlank { prev?.filePath.orEmpty() }
            )
            current + (key to merged)
        }
    }

    fun dismiss(key: String) {
        mutableStates.update { current ->
            val existing = current[key] ?: return@update current
            if (existing.isActive) current else current - key
        }
    }

    fun interruptPending(reason: String = "Interrupted; select again to retry") {
        mutableStates.update { states -> states.mapValues { (_, state) ->
            if (state.isActive) {
                state.copy(
                    description = reason,
                    bytesPerSecond = 0L,
                    etaSeconds = -1L,
                    canCancel = false
                )
            } else state
        } }
    }
    fun root(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "repository-files")
    fun queue(context: Context) = File(context.filesDir, "repository-file-queue").apply { mkdirs() }
    fun restoreCompleted(context: Context, repo: ResolvedRepoInfo, files: List<RepoFile>) {
        val transfer = RepositoryFileTransfer(root(context), okhttp3.OkHttpClient())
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
                        bytesDownloaded = target.length(),
                        totalBytes = file.sizeBytes.takeIf { it > 0 } ?: target.length()
                    )
                )
            }
        }
    }
    fun interruptQueued(context: Context, reason: String) {
        interruptPending(reason)
        queue(context).listFiles().orEmpty().filter { it.extension == "json" }.forEach { file ->
            try {
                val batch = JSONObject(file.readText())
                val repo = batch.getString("repo")
                val files = batch.getJSONArray("files")
                for (i in 0 until files.length()) {
                    val path = files.getJSONObject(i).getString("path")
                    val key = RepositoryFileTransfer.key(repo, batch.getString("revision"), path)
                    if (mutableStates.value[key]?.localPath == null) {
                        update(key, RepositoryFileDownloadState(reason, repoId = repo, filePath = path))
                    }
                }
            } catch (_: Exception) {
            }
        }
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
                canCancel = false
            ))
        }
        runCatching {
            context.startService(
                Intent(context, RepositoryFileDownloadService::class.java)
                    .setAction(RepositoryFileDownloadService.ACTION_CANCEL_ITEM)
                    .putExtra(RepositoryFileDownloadService.EXTRA_ITEM_KEY, key)
            )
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
                    totalBytes = it.sizeBytes.takeIf { s -> s > 0 } ?: -1L,
                    canCancel = true
                )
            )
        }
        try { ContextCompat.startForegroundService(context, Intent(context, RepositoryFileDownloadService::class.java)) }
        catch (failure: Exception) {
            selected.forEach {
                update(
                    RepositoryFileTransfer.key(repo.repoId, repo.commitSha, it.path),
                    RepositoryFileDownloadState(
                        description = "Could not start download",
                        repoId = repo.repoId,
                        filePath = it.path
                    )
                )
            }
            throw failure
        }
    }
}
