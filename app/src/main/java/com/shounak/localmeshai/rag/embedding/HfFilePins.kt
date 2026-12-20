package com.shounak.localmeshai.rag.embedding

import com.shounak.localmeshai.utils.abortTransportOnCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Commit a catalog entry was resolved to, and the SHA-256 of each of its files in that commit. */
internal data class ModelPin(val commit: String, val sha256ByPath: Map<String, String>) {
    fun covers(spec: EmbeddingModels.Spec): Boolean = spec.files.all { sha256ByPath.containsKey(it.remotePath) }
}

/** One file as listed by the Hub tree API. [sha256] is the LFS object id. */
internal data class HubFileEntry(val path: String, val sizeBytes: Long, val sha256: String)

/**
 * Resolves catalog entries that ship without pinned checksums (`sha256 == ""`) from the Hugging Face
 * Hub API: the commit behind a revision, then the LFS sha256 and size of every file in it.
 */
internal object HfFilePins {
    const val HUB_BASE = "https://huggingface.co"
    private val SHA256_HEX = Regex("^[0-9a-f]{64}$")

    /** Reads `sha` from GET /api/models/{repo}/revision/{revision}. */
    internal fun parseCommitSha(json: String): String {
        val sha = parseObject(json).optString("sha", "").trim().lowercase(Locale.ROOT)
        if (sha.isEmpty()) throw IOException("Hugging Face returned no commit for this revision")
        return sha
    }

    /**
     * Reads GET /api/models/{repo}/tree/{commit}[/{dir}]. Only regular files with a valid LFS sha256 are
     * kept; the size comes from `lfs.size`, falling back to the top-level `size`.
     */
    internal fun parseTreeEntries(json: String): Map<String, HubFileEntry> {
        val array = try {
            JSONArray(json)
        } catch (e: JSONException) {
            throw IOException("Hugging Face returned an unreadable file list", e)
        }
        val entries = LinkedHashMap<String, HubFileEntry>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            if (item.optString("type", "file") != "file") continue
            val path = item.optString("path", "")
            if (path.isEmpty()) continue
            val lfs = item.optJSONObject("lfs") ?: continue
            val oid = lfs.optString("oid", "").trim().lowercase(Locale.ROOT)
            if (!SHA256_HEX.matches(oid)) continue
            val size = lfs.optLong("size", item.optLong("size", -1L))
            entries[path] = HubFileEntry(path = path, sizeBytes = size, sha256 = oid)
        }
        return entries
    }

    /**
     * Resolves [spec] against the Hub: its revision becomes a commit, and every file gets the sha256
     * the Hub lists for it. Fails when a file is missing or its size differs from the catalog size.
     */
    suspend fun resolve(client: OkHttpClient, spec: EmbeddingModels.Spec, hubBase: String = HUB_BASE): EmbeddingModels.Spec {
        val commit = parseCommitSha(getText(client, "$hubBase/api/models/${spec.repository}/revision/${spec.revision}"))
        val listed = HashMap<String, HubFileEntry>()
        spec.files.map { it.remotePath.substringBeforeLast('/', "") }.distinct().forEach { dir ->
            val suffix = if (dir.isEmpty()) "" else "/$dir"
            listed.putAll(parseTreeEntries(getText(client, "$hubBase/api/models/${spec.repository}/tree/$commit$suffix")))
        }
        val checksums = HashMap<String, String>()
        for (file in spec.files) {
            val entry = listed[file.remotePath]
                ?: throw IOException("Hugging Face does not list ${file.remotePath} in ${spec.repository}")
            if (entry.sizeBytes != file.sizeBytes) {
                throw IOException("${file.remotePath} on Hugging Face is ${entry.sizeBytes} bytes, expected ${file.sizeBytes}")
            }
            checksums[file.remotePath] = entry.sha256
        }
        return spec.withPins(ModelPin(commit = commit, sha256ByPath = checksums))
    }

    private suspend fun getText(client: OkHttpClient, url: String): String = withContext(Dispatchers.IO) {
        val call = client.newCall(
            Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "Solus/1.0 Android")
                .build()
        )
        val cancellation = coroutineContext[Job]?.abortTransportOnCancellation { call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Hugging Face request failed (HTTP ${response.code})")
                response.body.string()
            }
        } finally {
            cancellation?.dispose()
        }
    }

    private fun parseObject(json: String): JSONObject = try {
        JSONObject(json)
    } catch (e: JSONException) {
        throw IOException("Hugging Face returned unreadable repository metadata", e)
    }
}

/** Copies a resolved commit and its checksums into [spec]; the URLs then point at the immutable commit. */
internal fun EmbeddingModels.Spec.withPins(pin: ModelPin): EmbeddingModels.Spec {
    fun EmbeddingModels.RemoteFile.pinned(): EmbeddingModels.RemoteFile = copy(
        sha256 = pin.sha256ByPath[remotePath] ?: throw IOException("No pinned checksum for $remotePath")
    )
    return copy(revision = pin.commit, model = model.pinned(), vocab = vocab.pinned())
}

/** The pin that reproduces this spec's commit and checksums. */
internal fun EmbeddingModels.Spec.toPin(): ModelPin =
    ModelPin(commit = revision, sha256ByPath = files.associate { it.remotePath to it.sha256 })
