package com.shounak.localmeshai.memory

import android.content.Context
import com.shounak.localmeshai.rag.RagManager
import com.shounak.localmeshai.rag.embedding.SemanticEmbeddingEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Lazily embeds persistent memories with the app's active document-search embedder and caches the
 * vectors on disk at `filesDir/memory_vectors/<algorithmId>.bin`.
 *
 * - A vector is reused while the memory's id, updatedAt and content hash still match.
 * - Switching embedders drops the in-memory cache and deletes cache files of other algorithms.
 * - Embedding runs on [Dispatchers.Default] under a [Mutex]; disk IO runs on [Dispatchers.IO].
 * - Any failure is thrown to the caller, which falls back to keyword retrieval.
 */
class MemoryVectorIndex(
    private val cacheDir: File?,
    private val engineProvider: () -> SemanticEmbeddingEngine?
) {

    /** Vectors for the requested memories, produced by [engine]. */
    class VectorSet(val engine: SemanticEmbeddingEngine, val vectors: Map<String, FloatArray>)

    private class Cached(val updatedAt: Long, val contentHash: Int, val vector: FloatArray)

    private val mutex = Mutex()
    private var cachedAlgorithmId: String? = null
    private val cache = HashMap<String, Cached>()

    /** The embedder for the next call, or null when none is available (no context, or no engine). */
    suspend fun activeEngine(): SemanticEmbeddingEngine? =
        withContext(Dispatchers.Default) { engineProvider() }

    /**
     * Returns vectors for [entries], embedding only missing or changed memories.
     * Cache entries whose ids are not in [universeIds] are dropped when it is given.
     * Returns null when no embedder is available.
     */
    suspend fun vectorsFor(entries: List<MemoryEntry>, universeIds: Set<String>? = null): VectorSet? {
        val engine = activeEngine() ?: return null
        return mutex.withLock {
            val algorithmId = engine.algorithmId
            val dimension = engine.dimension
            if (cachedAlgorithmId != algorithmId) {
                withContext(Dispatchers.IO) { switchTo(algorithmId) }
            }

            var dirty = false
            if (universeIds != null && cache.keys.removeAll { it !in universeIds }) dirty = true

            val stale = entries.distinctBy { it.id }.filter { isStale(it, dimension) }
            if (stale.isNotEmpty()) {
                val vectors = withContext(Dispatchers.Default) {
                    engine.embedBatch(stale.map { it.content })
                }
                check(vectors.size == stale.size) {
                    "Embedder returned ${vectors.size} vectors for ${stale.size} memories"
                }
                stale.forEachIndexed { index, entry ->
                    val vector = vectors[index]
                    check(vector.size == dimension) { "Embedding has ${vector.size} dimensions, expected $dimension" }
                    cache[entry.id] = Cached(entry.updatedAt, entry.content.hashCode(), vector)
                }
                dirty = true
            }

            if (dirty) withContext(Dispatchers.IO) { persist(algorithmId, dimension) }

            VectorSet(
                engine = engine,
                vectors = entries.associate { it.id to cache.getValue(it.id).vector }
            )
        }
    }

    private fun isStale(entry: MemoryEntry, dimension: Int): Boolean {
        val cached = cache[entry.id] ?: return true
        return cached.updatedAt != entry.updatedAt ||
            cached.contentHash != entry.content.hashCode() ||
            cached.vector.size != dimension
    }

    /** Clears the in-memory cache, removes other algorithms' cache files, and loads this algorithm's file. */
    private fun switchTo(algorithmId: String) {
        cache.clear()
        cachedAlgorithmId = algorithmId
        val dir = cacheDir ?: return
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(EXTENSION) && file.name != fileNameFor(algorithmId)) file.delete()
        }
        val file = File(dir, fileNameFor(algorithmId))
        if (file.exists()) {
            val loaded = runCatching { read(file, algorithmId) }.getOrNull()
            if (loaded == null) {
                cache.clear()
                file.delete()
            } else {
                cache.putAll(loaded)
            }
        }
    }

    private fun read(file: File, algorithmId: String): Map<String, Cached>? {
        DataInputStream(BufferedInputStream(file.inputStream())).use { input ->
            if (input.readInt() != MAGIC) return null
            if (input.readUTF() != algorithmId) return null
            val dimension = input.readInt()
            val count = input.readInt()
            if (dimension <= 0 || count < 0) return null
            val loaded = HashMap<String, Cached>(count)
            repeat(count) {
                val id = input.readUTF()
                val updatedAt = input.readLong()
                val contentHash = input.readInt()
                val vector = FloatArray(dimension) { input.readFloat() }
                loaded[id] = Cached(updatedAt, contentHash, vector)
            }
            return loaded
        }
    }

    private fun persist(algorithmId: String, dimension: Int) {
        val dir = cacheDir ?: return
        val target = File(dir, fileNameFor(algorithmId))
        val entries = cache.entries.filter { it.value.vector.size == dimension }
        if (entries.isEmpty()) {
            target.delete()
            return
        }
        dir.mkdirs()
        val temp = File(dir, target.name + ".tmp")
        DataOutputStream(BufferedOutputStream(temp.outputStream())).use { out ->
            out.writeInt(MAGIC)
            out.writeUTF(algorithmId)
            out.writeInt(dimension)
            out.writeInt(entries.size)
            for ((id, cached) in entries) {
                out.writeUTF(id)
                out.writeLong(cached.updatedAt)
                out.writeInt(cached.contentHash)
                for (value in cached.vector) out.writeFloat(value)
            }
        }
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        const val DIRECTORY_NAME = "memory_vectors"
        private const val EXTENSION = ".bin"
        private const val MAGIC = 0x534D5631 // "SMV1"

        fun fileNameFor(algorithmId: String): String =
            algorithmId.replace(Regex("[^A-Za-z0-9._-]"), "_") + EXTENSION

        /** Index backed by the active document-search embedder of [context]; keyword-only without a context. */
        fun forContext(context: Context?): MemoryVectorIndex {
            if (context == null) return MemoryVectorIndex(cacheDir = null) { null }
            return MemoryVectorIndex(
                cacheDir = File(context.filesDir, DIRECTORY_NAME),
                engineProvider = { RagManager.getInstance(context).embeddingEngine }
            )
        }
    }
}
