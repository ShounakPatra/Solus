package com.shounak.localmeshai.rag.workspace

import android.content.Context
import android.net.Uri
import com.shounak.localmeshai.features.RagPassage
import com.shounak.localmeshai.models.state.KnowledgeWorkspaceMetadata
import com.shounak.localmeshai.models.state.WorkspaceCitation
import com.shounak.localmeshai.models.state.WorkspaceIndexStatus
import com.shounak.localmeshai.models.state.WorkspaceRagUiState
import com.shounak.localmeshai.rag.RagCoreLogicNative
import com.shounak.localmeshai.rag.RagManager
import com.shounak.localmeshai.rag.RetrievalRelevance
import com.shounak.localmeshai.rag.chunking.TextChunker
import com.shounak.localmeshai.rag.chunkText as kotlinChunkText
import com.shounak.localmeshai.rag.embedding.SemanticEmbeddingEngine
import com.shounak.localmeshai.rag.embedding.VectorEmbedding
import com.shounak.localmeshai.rag.parsing.ContentBlockType
import com.shounak.localmeshai.rag.parsing.MultimodalBlockFormatter
import com.shounak.localmeshai.rag.parsing.MultimodalContentBlock
import com.shounak.localmeshai.rag.parsing.MultimodalDocumentExtractor
import com.shounak.localmeshai.rag.scoreRelevance as kotlinScoreRelevance
import com.shounak.localmeshai.rag.store.RagDocumentSummary
import com.shounak.localmeshai.utils.AtomicJsonFile
import com.shounak.localmeshai.utils.AtomicReadResult
import com.shounak.localmeshai.utils.DocumentExtractionBudget
import com.shounak.localmeshai.utils.DocumentTextExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

data class WorkspaceQueryResponse(
    val citations: List<WorkspaceCitation> = emptyList(),
    val warnings: List<String> = emptyList(),
    val passages: List<RagPassage> = emptyList(),
    val contextBlock: String = ""
) {
    /** Distinct readable image figure paths retrieved in relevance order (capped when passed to VLM). */
    val retrievedImagePaths: List<String>
        get() = citations.mapNotNull { citation ->
            citation.mediaPath?.takeIf { path ->
                path.isNotBlank() && File(path).isFile
            }
        }.distinct()
}

internal interface WorkspaceNativeOps {
    fun readMeta(path: String, expectedEmbedderId: String, expectedDimension: Int): String
    fun upsertChunks(
        path: String,
        workspaceId: String,
        name: String,
        embedderId: String,
        dimension: Int,
        distanceMetric: String,
        chunksJson: String,
        replaceDocumentId: String?,
        allowReembedHeader: Boolean
    ): Long

    fun removeDocument(path: String, documentId: String): Boolean
    fun listDocuments(path: String): String
    fun hybridSearch(
        path: String,
        query: String,
        queryEmbeddingJson: String,
        expectedEmbedderId: String,
        expectedDimension: Int,
        topK: Int,
        minScore: Double,
        vectorWeight: Double
    ): String

    fun exportSnapshot(path: String): String
}

/**
 * Delegates workspace operations to Rust `librag_rs.so` via JNI on Android devices and falls back
 * transparently to the binary-compatible JVM SLWS codec during host-only JVM unit tests.
 */
internal object DefaultWorkspaceNativeOps : WorkspaceNativeOps {
    private fun <T> withRustFallback(jniCall: () -> T, jvmFallback: () -> T): T {
        return try {
            jniCall()
        } catch (_: UnsatisfiedLinkError) {
            jvmFallback()
        } catch (_: NoClassDefFoundError) {
            jvmFallback()
        }
    }

    override fun readMeta(path: String, expectedEmbedderId: String, expectedDimension: Int): String =
        withRustFallback(
            jniCall = { RagCoreLogicNative.workspaceReadMeta(path, expectedEmbedderId, expectedDimension) },
            jvmFallback = { JvmSlwsCodec.readMeta(File(path), expectedEmbedderId, expectedDimension) }
        )

    override fun upsertChunks(
        path: String,
        workspaceId: String,
        name: String,
        embedderId: String,
        dimension: Int,
        distanceMetric: String,
        chunksJson: String,
        replaceDocumentId: String?,
        allowReembedHeader: Boolean
    ): Long = withRustFallback(
        jniCall = {
            RagCoreLogicNative.workspaceUpsertChunks(
                path, workspaceId, name, embedderId, dimension, distanceMetric, chunksJson,
                replaceDocumentId, allowReembedHeader
            )
        },
        jvmFallback = {
            JvmSlwsCodec.upsertChunks(
                File(path), workspaceId, name, embedderId, dimension, distanceMetric,
                chunksJson, replaceDocumentId, allowReembedHeader
            )
        }
    )

    override fun removeDocument(path: String, documentId: String): Boolean =
        withRustFallback(
            jniCall = { RagCoreLogicNative.workspaceRemoveDocument(path, documentId) },
            jvmFallback = { JvmSlwsCodec.removeDocument(File(path), documentId) }
        )

    override fun listDocuments(path: String): String =
        withRustFallback(
            jniCall = { RagCoreLogicNative.workspaceListDocuments(path) },
            jvmFallback = { JvmSlwsCodec.listDocuments(File(path)) }
        )

    override fun hybridSearch(
        path: String,
        query: String,
        queryEmbeddingJson: String,
        expectedEmbedderId: String,
        expectedDimension: Int,
        topK: Int,
        minScore: Double,
        vectorWeight: Double
    ): String = withRustFallback(
        jniCall = {
            RagCoreLogicNative.workspaceHybridSearch(
                path, query, queryEmbeddingJson, expectedEmbedderId, expectedDimension, topK, minScore, vectorWeight
            )
        },
        jvmFallback = {
            JvmSlwsCodec.hybridSearch(
                File(path), query, queryEmbeddingJson, expectedEmbedderId, expectedDimension, topK, minScore, vectorWeight
            )
        }
    )

    override fun exportSnapshot(path: String): String =
        withRustFallback(
            jniCall = { RagCoreLogicNative.workspaceExportSnapshot(path) },
            jvmFallback = { JvmSlwsCodec.exportSnapshot(File(path)) }
        )
}

/**
 * Pure-JVM mirror of Rust `solus-rag-rs/src/workspace.rs` SLWS binary format & hybrid search
 * so JVM tests run cleanly without ARM64 native `.so` binaries.
 */
internal object JvmSlwsCodec {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'L'.code.toByte(), 'W'.code.toByte(), 'S'.code.toByte())
    private const val VERSION: Byte = 2
    private const val LEGACY_VERSION: Byte = 1

    data class StoredHeader(
        val workspaceId: String,
        var name: String,
        var embedderId: String,
        var dimension: Int,
        var distanceMetric: String,
        val createdAtMs: Long,
        var updatedAtMs: Long
    )

    data class StoredChunk(
        val id: String,
        val documentId: String,
        val documentName: String,
        val chunkIndex: Int,
        val text: String,
        val embedding: FloatArray,
        val timestampMs: Long,
        val contentFingerprint: String?,
        val sectionHeading: String? = null,
        val blockType: String = "text",
        val pageIdx: Int? = null,
        val mediaPath: String? = null
    )

    data class StoredWorkspace(val header: StoredHeader, val chunks: MutableList<StoredChunk>)

    fun load(file: File): StoredWorkspace {
        val bytes = file.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 5) throw IllegalStateException("Corrupt workspace file: unexpected EOF")
        val magic = ByteArray(4).also { buf.get(it) }
        if (!magic.contentEquals(MAGIC)) throw IllegalStateException("Invalid workspace magic header")
        val version = buf.get()
        if (version != VERSION && version != LEGACY_VERSION) {
            throw IllegalStateException("Unsupported workspace binary version: $version")
        }

        val metaStr = readString(buf)
        val meta = JSONObject(metaStr)
        val dim = meta.getInt("dimension").also { require(it > 0) { "Invalid dimension" } }
        val header = StoredHeader(
            workspaceId = meta.getString("workspaceId"),
            name = meta.optString("name", "Workspace"),
            embedderId = meta.getString("embedderId"),
            dimension = dim,
            distanceMetric = meta.optString("distanceMetric", "cosine"),
            createdAtMs = meta.optLong("createdAtMs", 0L),
            updatedAtMs = meta.optLong("updatedAtMs", 0L)
        )
        val count = buf.getInt()
        val chunks = ArrayList<StoredChunk>(count.coerceAtMost(100_000))
        repeat(count) {
            val id = readString(buf)
            val docId = readString(buf)
            val docName = readString(buf)
            val chunkIdx = buf.getInt()
            val text = readString(buf)
            val ts = buf.getLong()
            val fp = if (buf.get().toInt() != 0) readString(buf) else null
            val sectionHeading: String?
            val blockType: String
            val pageIdx: Int?
            val mediaPath: String?
            if (version >= 2) {
                sectionHeading = if (buf.get().toInt() != 0) readString(buf) else null
                blockType = readString(buf).trim().lowercase().ifBlank { "text" }
                pageIdx = if (buf.get().toInt() != 0) buf.getInt() else null
                mediaPath = if (buf.get().toInt() != 0) readString(buf) else null
            } else {
                sectionHeading = null
                blockType = "text"
                pageIdx = null
                mediaPath = null
            }
            val embLen = buf.getInt()
            if (embLen != dim) {
                throw IllegalStateException("IncompatibleVectorStoreException: chunk vector dim $embLen != $dim")
            }
            val emb = FloatArray(embLen) {
                buf.getFloat().also { v -> require(v.isFinite()) { "Non-finite embedding float" } }
            }
            chunks.add(
                StoredChunk(
                    id = id,
                    documentId = docId,
                    documentName = docName,
                    chunkIndex = chunkIdx,
                    text = text,
                    embedding = emb,
                    timestampMs = ts,
                    contentFingerprint = fp,
                    sectionHeading = sectionHeading,
                    blockType = blockType,
                    pageIdx = pageIdx,
                    mediaPath = mediaPath
                )
            )
        }
        return StoredWorkspace(header, chunks)
    }

    fun save(file: File, store: StoredWorkspace) {
        file.parentFile?.mkdirs()
        val meta = JSONObject().apply {
            put("workspaceId", store.header.workspaceId)
            put("name", store.header.name)
            put("embedderId", store.header.embedderId)
            put("dimension", store.header.dimension)
            put("distanceMetric", store.header.distanceMetric)
            put("createdAtMs", store.header.createdAtMs)
            put("updatedAtMs", store.header.updatedAtMs)
        }.toString()

        val out = ByteArrayOutputStream(128 + meta.length + store.chunks.size * 256)
        out.write(MAGIC)
        out.write(VERSION.toInt())
        writeString(out, meta)
        writeInt(out, store.chunks.size)
        store.chunks.forEach { c ->
            writeString(out, c.id)
            writeString(out, c.documentId)
            writeString(out, c.documentName)
            writeInt(out, c.chunkIndex)
            writeString(out, c.text)
            writeLong(out, c.timestampMs)
            if (c.contentFingerprint != null) {
                out.write(1)
                writeString(out, c.contentFingerprint)
            } else {
                out.write(0)
            }
            if (!c.sectionHeading.isNullOrBlank()) {
                out.write(1)
                writeString(out, c.sectionHeading)
            } else {
                out.write(0)
            }
            writeString(out, c.blockType.trim().lowercase().ifBlank { "text" })
            if (c.pageIdx != null) {
                out.write(1)
                writeInt(out, c.pageIdx)
            } else {
                out.write(0)
            }
            if (!c.mediaPath.isNullOrBlank()) {
                out.write(1)
                writeString(out, c.mediaPath)
            } else {
                out.write(0)
            }
            writeInt(out, c.embedding.size)
            c.embedding.forEach { writeFloat(out, it) }
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(out.toByteArray())
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun checkCompatibility(header: StoredHeader, expectedEmbedderId: String, expectedDimension: Int): String? {
        if (expectedEmbedderId.isNotEmpty() && header.embedderId != expectedEmbedderId) {
            return "EmbedderMismatchException: Workspace '${header.name}' uses embedder '${header.embedderId}' (dim ${header.dimension}), expected '$expectedEmbedderId' (dim $expectedDimension). Re-index required."
        }
        if (expectedDimension > 0 && header.dimension != expectedDimension) {
            return "EmbedderMismatchException: Workspace '${header.name}' has vector dimension ${header.dimension}, expected $expectedDimension. Re-index required."
        }
        return null
    }

    fun readMeta(file: File, expectedEmbedderId: String, expectedDimension: Int): String {
        val store = load(file)
        val mismatch = checkCompatibility(store.header, expectedEmbedderId, expectedDimension)
        val docIds = store.chunks.mapTo(HashSet()) { it.documentId }
        return JSONObject().apply {
            put("workspaceId", store.header.workspaceId)
            put("name", store.header.name)
            put("embedderId", store.header.embedderId)
            put("dimension", store.header.dimension)
            put("distanceMetric", store.header.distanceMetric)
            put("createdAtMs", store.header.createdAtMs)
            put("updatedAtMs", store.header.updatedAtMs)
            put("documentCount", docIds.size)
            put("chunkCount", store.chunks.size)
            put("compatible", mismatch == null)
            put("mismatchReason", mismatch ?: JSONObject.NULL)
        }.toString()
    }

    fun upsertChunks(
        file: File,
        workspaceId: String,
        name: String,
        embedderId: String,
        dimension: Int,
        distanceMetric: String,
        chunksJson: String,
        replaceDocumentId: String?,
        allowReembedHeader: Boolean
    ): Long {
        require(workspaceId.isNotBlank() && embedderId.isNotBlank() && dimension > 0) { "Invalid workspace header" }
        val arr = JSONArray(chunksJson)
        val incoming = ArrayList<StoredChunk>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val embArr = obj.getJSONArray("embedding")
            require(embArr.length() == dimension) { "Chunk dim ${embArr.length()} != $dimension" }
            val vec = FloatArray(dimension) { j ->
                embArr.getDouble(j).toFloat().also { require(it.isFinite()) }
            }
            incoming.add(
                StoredChunk(
                    id = obj.getString("id"),
                    documentId = obj.getString("documentId"),
                    documentName = obj.getString("documentName"),
                    chunkIndex = obj.getInt("chunkIndex"),
                    text = obj.getString("text"),
                    embedding = vec,
                    timestampMs = obj.optLong("timestamp", System.currentTimeMillis()),
                    contentFingerprint = obj.optString("contentFingerprint").takeIf { it.isNotBlank() },
                    sectionHeading = obj.optString("sectionHeading").takeIf { it.isNotBlank() },
                    blockType = obj.optString("blockType", "text").trim().lowercase().ifBlank { "text" },
                    pageIdx = if (obj.has("pageIdx") && !obj.isNull("pageIdx")) obj.optInt("pageIdx", -1).takeIf { it >= 0 } else null,
                    mediaPath = obj.optString("mediaPath").takeIf { it.isNotBlank() }
                )
            )
        }

        val now = System.currentTimeMillis()
        val store = if (file.isFile) {
            load(file).also { existing ->
                if (!allowReembedHeader) {
                    checkCompatibility(existing.header, embedderId, dimension)?.let { err ->
                        throw IllegalStateException(err)
                    }
                } else {
                    existing.chunks.clear()
                    existing.header.embedderId = embedderId
                    existing.header.dimension = dimension
                    existing.header.distanceMetric = distanceMetric
                }
                existing.header.name = name
                existing.header.updatedAtMs = now
            }
        } else {
            StoredWorkspace(
                StoredHeader(workspaceId, name, embedderId, dimension, distanceMetric, now, now),
                mutableListOf()
            )
        }
        if (!replaceDocumentId.isNullOrBlank()) {
            store.chunks.removeAll { it.documentId == replaceDocumentId }
        }
        store.chunks.addAll(incoming)
        save(file, store)
        return store.chunks.size.toLong()
    }

    fun removeDocument(file: File, documentId: String): Boolean {
        if (!file.isFile) return false
        val store = load(file)
        val removed = store.chunks.removeAll { it.documentId == documentId }
        if (removed) {
            store.header.updatedAtMs = System.currentTimeMillis()
            save(file, store)
        }
        return removed
    }

    fun listDocuments(file: File): String {
        if (!file.isFile) return "[]"
        val store = load(file)
        val arr = JSONArray()
        store.chunks.groupBy { it.documentId }.map { (docId, list) ->
            val first = list.first()
            JSONObject().apply {
                put("documentId", docId)
                put("documentName", first.documentName)
                put("chunkCount", list.size)
                put("totalChars", list.sumOf { it.text.length })
                put("addedAt", first.timestampMs)
                first.contentFingerprint?.let { put("contentFingerprint", it) }
            }
        }.sortedByDescending { it.getLong("addedAt") }.forEach { arr.put(it) }
        return arr.toString()
    }

    fun hybridSearch(
        file: File,
        query: String,
        queryEmbeddingJson: String,
        expectedEmbedderId: String,
        expectedDimension: Int,
        topK: Int,
        minScore: Double,
        vectorWeight: Double
    ): String {
        if (!file.isFile) return "[]"
        val store = load(file)
        checkCompatibility(store.header, expectedEmbedderId, expectedDimension)?.let { err ->
            throw IllegalStateException(err)
        }
        val qArr = JSONArray(queryEmbeddingJson)
        val qVec = FloatArray(qArr.length()) { i -> qArr.getDouble(i).toFloat() }
        if (qVec.isNotEmpty() && qVec.size != store.header.dimension) {
            throw IllegalStateException("EmbedderMismatchException: Query vector dim ${qVec.size} != ${store.header.dimension}")
        }
        val wVec = if (qVec.isEmpty()) 0.0 else vectorWeight.coerceIn(0.0, 1.0)
        val wLex = 1.0 - wVec
        val trimQ = query.trim()

        data class Hit(val c: StoredChunk, val dense: Double, val lex: Double, val hybrid: Double)
        val hits = store.chunks.mapNotNull { chunk ->
            val dense = if (qVec.isNotEmpty()) VectorEmbedding.cosineSimilarity(qVec, chunk.embedding).toDouble().coerceIn(0.0, 1.0) else 0.0
            val lex = if (trimQ.isNotEmpty()) kotlinScoreRelevance(trimQ, chunk.text).coerceIn(0.0, 1.0) else 0.0
            val baseHybrid = (wVec * dense + wLex * lex).coerceIn(0.0, 1.0)
            val boost = RetrievalRelevance.modalityBoost(trimQ, chunk.blockType, baseHybrid)
            val hybrid = (baseHybrid + boost).coerceIn(0.0, 1.0)
            if (hybrid >= minScore) Hit(chunk, dense, lex, hybrid) else null
        }.sortedWith(compareByDescending<Hit> { it.hybrid }.thenBy { it.c.chunkIndex }).take(topK)

        return JSONArray().apply {
            hits.forEach { h ->
                put(
                    JSONObject().apply {
                        put("chunkId", h.c.id)
                        put("documentId", h.c.documentId)
                        put("documentName", h.c.documentName)
                        put("chunkIndex", h.c.chunkIndex)
                        put("text", h.c.text)
                        put("denseScore", h.dense)
                        put("lexicalScore", h.lex)
                        put("hybridScore", h.hybrid)
                        h.c.sectionHeading?.takeIf { it.isNotBlank() }?.let { put("sectionHeading", it) }
                        put("blockType", h.c.blockType)
                        h.c.pageIdx?.let { put("pageIdx", it) }
                        h.c.mediaPath?.takeIf { it.isNotBlank() }?.let { put("mediaPath", it) }
                    }
                )
            }
        }.toString()
    }

    fun exportSnapshot(file: File): String {
        val store = load(file)
        return JSONObject().apply {
            put("workspaceId", store.header.workspaceId)
            put("name", store.header.name)
            put("embedderId", store.header.embedderId)
            put("dimension", store.header.dimension)
            put("distanceMetric", store.header.distanceMetric)
            put("createdAtMs", store.header.createdAtMs)
            put("updatedAtMs", store.header.updatedAtMs)
            put(
                "chunks",
                JSONArray().apply {
                    store.chunks.forEach { c ->
                        put(
                            JSONObject().apply {
                                put("id", c.id)
                                put("documentId", c.documentId)
                                put("documentName", c.documentName)
                                put("chunkIndex", c.chunkIndex)
                                put("text", c.text)
                                put("timestamp", c.timestampMs)
                                c.contentFingerprint?.let { put("contentFingerprint", it) }
                                c.sectionHeading?.takeIf { it.isNotBlank() }?.let { put("sectionHeading", it) }
                                put("blockType", c.blockType)
                                c.pageIdx?.let { put("pageIdx", it) }
                                c.mediaPath?.takeIf { it.isNotBlank() }?.let { put("mediaPath", it) }
                                put("embedding", JSONArray().apply { c.embedding.forEach { put(it.toDouble()) } })
                            }
                        )
                    }
                }
            )
        }.toString()
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
    }

    private fun writeLong(out: ByteArrayOutputStream, v: Long) {
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
    }

    private fun writeFloat(out: ByteArrayOutputStream, v: Float) {
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array())
    }

    private fun writeString(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(StandardCharsets.UTF_8)
        writeInt(out, bytes.size)
        out.write(bytes)
    }

    private fun readString(buf: ByteBuffer): String {
        val len = buf.getInt()
        require(len >= 0 && len <= buf.remaining()) { "Corrupt string length $len" }
        val bytes = ByteArray(len)
        buf.get(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }
}

/**
 * Coordinates persistent cross-chat Workspaces (Knowledge Bases) backed by `librag_rs.so`
 * on-disk `.slws` vector + lexical stores.
 */
class PersistentWorkspaceManager internal constructor(
    private val context: Context?,
    private val workspacesDir: File,
    private val engineProvider: () -> SemanticEmbeddingEngine,
    private val nativeOps: WorkspaceNativeOps = DefaultWorkspaceNativeOps
) {
    private val mutex = Mutex()
    private val registryFile = File(workspacesDir, "registry.json")
    private val _uiState = MutableStateFlow(WorkspaceRagUiState())
    val uiState: StateFlow<WorkspaceRagUiState> = _uiState.asStateFlow()

    @Volatile
    private var entries: MutableList<RegistryEntry> = mutableListOf()
    @Volatile
    private var initialized = false

    private data class RegistryEntry(
        val id: String,
        val name: String,
        val description: String,
        val createdAt: Long
    )

    private fun workspaceFile(workspaceId: String): File {
        val safeId = workspaceId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(workspacesDir, "$safeId.slws")
    }

    private fun ensureRegistryLoadedLocked() {
        if (initialized) return
        workspacesDir.mkdirs()
        val atomic = AtomicJsonFile<List<RegistryEntry>>(registryFile)
        entries = when (val res = atomic.read { raw ->
            val root = JSONObject(raw)
            val arr = root.optJSONArray("workspaces") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.getString("id")
                    if (id.isNotBlank()) {
                        add(
                            RegistryEntry(
                                id = id,
                                name = obj.optString("name", "Workspace"),
                                description = obj.optString("description", ""),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        }) {
            is AtomicReadResult.Success -> res.data.toMutableList()
            else -> mutableListOf()
        }
        initialized = true
    }

    private fun persistRegistryLocked() {
        workspacesDir.mkdirs()
        val atomic = AtomicJsonFile<List<RegistryEntry>>(registryFile)
        atomic.write(entries) { list ->
            JSONObject().apply {
                put("version", 1)
                put(
                    "workspaces",
                    JSONArray().apply {
                        list.forEach { e ->
                            put(
                                JSONObject()
                                    .put("id", e.id)
                                    .put("name", e.name)
                                    .put("description", e.description)
                                    .put("createdAt", e.createdAt)
                            )
                        }
                    }
                )
            }.toString()
        }
    }

    private fun readMetadataLocked(entry: RegistryEntry, activeEngine: SemanticEmbeddingEngine): KnowledgeWorkspaceMetadata {
        val file = workspaceFile(entry.id)
        if (!file.isFile) {
            return KnowledgeWorkspaceMetadata(
                id = entry.id,
                name = entry.name,
                description = entry.description,
                embedderId = activeEngine.algorithmId,
                dimension = activeEngine.dimension,
                createdAt = entry.createdAt,
                updatedAt = entry.createdAt,
                status = WorkspaceIndexStatus.READY
            )
        }
        return try {
            val raw = nativeOps.readMeta(file.absolutePath, activeEngine.algorithmId, activeEngine.dimension)
            val json = JSONObject(raw)
            val chunkCount = json.optInt("chunkCount", 0)
            val docCount = json.optInt("documentCount", 0)
            val compatible = json.optBoolean("compatible", true) || chunkCount == 0
            KnowledgeWorkspaceMetadata(
                id = entry.id,
                name = entry.name,
                description = entry.description,
                embedderId = json.optString("embedderId", activeEngine.algorithmId),
                dimension = json.optInt("dimension", activeEngine.dimension),
                distanceMetric = json.optString("distanceMetric", "cosine"),
                documentCount = docCount,
                chunkCount = chunkCount,
                createdAt = json.optLong("createdAtMs", entry.createdAt),
                updatedAt = json.optLong("updatedAtMs", entry.createdAt),
                status = if (compatible) WorkspaceIndexStatus.READY else WorkspaceIndexStatus.NEEDS_REINDEX,
                statusReason = if (compatible) null else json.optString("mismatchReason", "Embedder changed; re-index required.")
            )
        } catch (t: Throwable) {
            KnowledgeWorkspaceMetadata(
                id = entry.id,
                name = entry.name,
                description = entry.description,
                embedderId = activeEngine.algorithmId,
                dimension = activeEngine.dimension,
                createdAt = entry.createdAt,
                updatedAt = entry.createdAt,
                status = WorkspaceIndexStatus.CORRUPT,
                statusReason = t.message ?: "Unreadable workspace index"
            )
        }
    }

    private fun refreshStateLocked() {
        val engine = engineProvider()
        val list = entries.map { readMetadataLocked(it, engine) }.sortedByDescending { it.updatedAt }
        _uiState.value = _uiState.value.copy(
            workspaces = list,
            activeEmbedderId = engine.algorithmId,
            activeDimension = engine.dimension,
            isLoading = false,
            error = null
        )
    }

    suspend fun refreshWorkspaces(): List<KnowledgeWorkspaceMetadata> = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureRegistryLoadedLocked()
            refreshStateLocked()
            _uiState.value.workspaces
        }
    }

    suspend fun createWorkspace(
        name: String,
        description: String = "",
        explicitId: String? = null
    ): KnowledgeWorkspaceMetadata = withContext(Dispatchers.IO) {
        val trimmedName = name.trim()
        require(trimmedName.isNotEmpty()) { "Workspace name cannot be blank" }
        mutex.withLock {
            ensureRegistryLoadedLocked()
            val engine = engineProvider()
            val id = explicitId?.takeIf { it.isNotBlank() }
                ?: "ws_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val now = System.currentTimeMillis()
            val entry = RegistryEntry(id = id, name = trimmedName, description = description.trim(), createdAt = now)
            entries.removeAll { it.id == id }
            entries.add(entry)
            persistRegistryLocked()

            nativeOps.upsertChunks(
                path = workspaceFile(id).absolutePath,
                workspaceId = id,
                name = trimmedName,
                embedderId = engine.algorithmId,
                dimension = engine.dimension,
                distanceMetric = "cosine",
                chunksJson = "[]",
                replaceDocumentId = null,
                allowReembedHeader = true
            )
            refreshStateLocked()
            _uiState.value.workspaces.first { it.id == id }
        }
    }

    internal fun workspaceMediaDir(workspaceId: String): File =
        File(workspacesDir, "${sanitizeDocSegment(workspaceId)}.media")

    internal fun documentMediaDir(workspaceId: String, documentId: String): File =
        File(workspaceMediaDir(workspaceId), sanitizeDocSegment(documentId))

    private fun sanitizeDocSegment(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }

    suspend fun deleteWorkspace(workspaceId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureRegistryLoadedLocked()
            val removed = entries.removeAll { it.id == workspaceId }
            if (removed) {
                persistRegistryLocked()
                workspaceFile(workspaceId).delete()
                File(workspacesDir, "${workspaceId}.slws.tmp").delete()
                workspaceMediaDir(workspaceId).deleteRecursively()
                refreshStateLocked()
            }
            removed
        }
    }

    suspend fun listWorkspaceDocuments(workspaceId: String): List<RagDocumentSummary> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = workspaceFile(workspaceId)
            if (!file.isFile) return@withContext emptyList()
            val raw = nativeOps.listDocuments(file.absolutePath)
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        RagDocumentSummary(
                            documentId = obj.getString("documentId"),
                            documentName = obj.getString("documentName"),
                            chunkCount = obj.getInt("chunkCount"),
                            totalChars = obj.getInt("totalChars"),
                            addedAt = obj.getLong("addedAt"),
                            contentFingerprint = obj.optString("contentFingerprint").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }
    }

    /**
     * Atomically removes all vectors, text chunks, and extracted document media on disk
     * scoped to [documentId] inside [workspaceId] without affecting sibling documents.
     */
    suspend fun deleteByDocId(workspaceId: String, documentId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureRegistryLoadedLocked()
            val removed = nativeOps.removeDocument(workspaceFile(workspaceId).absolutePath, documentId)
            val mediaDir = documentMediaDir(workspaceId, documentId)
            val mediaDeleted = if (mediaDir.exists()) mediaDir.deleteRecursively() else false
            refreshStateLocked()
            removed || mediaDeleted
        }
    }

    suspend fun removeDocument(workspaceId: String, documentId: String): Boolean =
        deleteByDocId(workspaceId = workspaceId, documentId = documentId)

    suspend fun ingestDocument(
        workspaceId: String,
        uri: Uri,
        fileName: String,
        mimeType: String = "",
        documentId: String = "doc_${UUID.randomUUID().toString().replace("-", "").take(12)}"
    ): Result<Int> = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext Result.failure(IllegalStateException("Context required"))
        val mediaDir = documentMediaDir(workspaceId, documentId)
        if (mediaDir.exists()) mediaDir.deleteRecursively()

        var extractionError: String? = null
        val extracted = MultimodalDocumentExtractor.extractFromUri(
            context = ctx,
            uri = uri,
            fileName = fileName,
            mimeType = mimeType,
            mediaOutputDir = mediaDir,
            onFailure = { extractionError = it }
        )
        if (extracted.blocks.isEmpty() || extractionError != null) {
            if (mediaDir.exists()) mediaDir.deleteRecursively()
            return@withContext Result.failure(
                IllegalStateException(extractionError ?: "Could not extract text from $fileName")
            )
        }
        ingestMultimodalBlocks(
            workspaceId = workspaceId,
            documentName = fileName,
            blocks = extracted.blocks,
            documentId = documentId
        )
    }

    suspend fun ingestMultimodalBlocks(
        workspaceId: String,
        documentName: String,
        blocks: List<MultimodalContentBlock>,
        documentId: String = "doc_${UUID.randomUUID().toString().replace("-", "").take(12)}"
    ): Result<Int> = withContext(Dispatchers.IO) {
        val mediaDir = documentMediaDir(workspaceId, documentId)
        runCatching {
            require(blocks.isNotEmpty()) { "No structured blocks extracted from $documentName" }

            data class PreparedChunk(
                val text: String,
                val sectionHeading: String?,
                val blockType: String,
                val pageIdx: Int,
                val mediaPath: String?
            )

            val prepared = ArrayList<PreparedChunk>()
            for (block in blocks) {
                val formatted = MultimodalBlockFormatter.toIndexedText(block).trim()
                if (formatted.isEmpty()) continue
                val blockType = block.blockType.wireName
                val section = block.sectionHeading?.trim()?.takeIf { it.isNotBlank() }
                val media = MultimodalBlockFormatter.mediaPathOrNull(block)

                if (block is MultimodalContentBlock.TextBlock && formatted.length > TextChunker.DEFAULT_CHUNK_SIZE) {
                    val pieces = chunkTextSafely(formatted)
                    for ((pieceIdx, piece) in pieces.withIndex()) {
                        val withHeading = if (pieceIdx > 0 && section != null && !piece.startsWith("[Section:")) {
                            "[Section: $section]\n$piece"
                        } else {
                            piece
                        }
                        prepared.add(
                            PreparedChunk(
                                text = withHeading,
                                sectionHeading = section,
                                blockType = blockType,
                                pageIdx = block.pageIdx,
                                mediaPath = null
                            )
                        )
                    }
                } else {
                    prepared.add(
                        PreparedChunk(
                            text = formatted,
                            sectionHeading = section,
                            blockType = blockType,
                            pageIdx = block.pageIdx,
                            mediaPath = media
                        )
                    )
                }
            }
            require(prepared.isNotEmpty()) { "Document content is empty" }

            val chunkTexts = prepared.map { it.text }
            val engine = engineProvider()
            val embeddings = engine.embedBatch(chunkTexts)
            require(embeddings.size == prepared.size) { "Embedding count mismatch" }
            val fp = sha256Hex(chunkTexts.joinToString("\n"))

            mutex.withLock {
                ensureRegistryLoadedLocked()
                val entry = entries.firstOrNull { it.id == workspaceId }
                    ?: error("Workspace '$workspaceId' does not exist")
                val meta = readMetadataLocked(entry, engine)
                val adoptHeader = meta.chunkCount == 0
                if (!adoptHeader && meta.status == WorkspaceIndexStatus.NEEDS_REINDEX) {
                    error("Workspace '${entry.name}' uses ${meta.embedderId} (${meta.dimension}d). Re-index it before adding documents with ${engine.algorithmId}.")
                }

                val now = System.currentTimeMillis()
                val jsonArray = JSONArray()
                prepared.forEachIndexed { idx, chunk ->
                    jsonArray.put(
                        JSONObject().apply {
                            put("id", "${documentId}_$idx")
                            put("documentId", documentId)
                            put("documentName", documentName)
                            put("chunkIndex", idx)
                            put("text", chunk.text)
                            put("timestamp", now)
                            put("contentFingerprint", fp)
                            chunk.sectionHeading?.let { put("sectionHeading", it) }
                            put("blockType", chunk.blockType)
                            put("pageIdx", chunk.pageIdx)
                            chunk.mediaPath?.let { put("mediaPath", it) }
                            put("embedding", JSONArray().apply { embeddings[idx].forEach { put(it.toDouble()) } })
                        }
                    )
                }

                nativeOps.upsertChunks(
                    path = workspaceFile(workspaceId).absolutePath,
                    workspaceId = workspaceId,
                    name = entry.name,
                    embedderId = engine.algorithmId,
                    dimension = engine.dimension,
                    distanceMetric = "cosine",
                    chunksJson = jsonArray.toString(),
                    replaceDocumentId = documentId,
                    allowReembedHeader = adoptHeader
                )
                refreshStateLocked()
            }
            prepared.size
        }.onFailure { err ->
            if (mediaDir.exists()) mediaDir.deleteRecursively()
            if (err is CancellationException) throw err
        }
    }

    suspend fun ingestText(
        workspaceId: String,
        documentName: String,
        rawText: String,
        documentId: String = "doc_${UUID.randomUUID().toString().replace("-", "").take(12)}",
        baseDir: File? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Document text is empty"))
        }
        val mediaDir = documentMediaDir(workspaceId, documentId)
        val extracted = MultimodalDocumentExtractor.extractStructuredText(
            rawText = cleaned,
            fileName = documentName,
            baseDir = baseDir,
            mediaOutputDir = mediaDir
        )
        ingestMultimodalBlocks(
            workspaceId = workspaceId,
            documentName = documentName,
            blocks = extracted.blocks,
            documentId = documentId
        )
    }

    suspend fun reindexWorkspace(workspaceId: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val engine = engineProvider()
            val snapshotRaw: String
            val entryName: String
            mutex.withLock {
                ensureRegistryLoadedLocked()
                val entry = entries.firstOrNull { it.id == workspaceId }
                    ?: error("Workspace '$workspaceId' not found")
                entryName = entry.name
                snapshotRaw = nativeOps.exportSnapshot(workspaceFile(workspaceId).absolutePath)
            }
            val snap = JSONObject(snapshotRaw)
            val chunksArr = snap.optJSONArray("chunks") ?: JSONArray()
            val texts = (0 until chunksArr.length()).map { chunksArr.getJSONObject(it).getString("text") }
            val reembedded = if (texts.isNotEmpty()) engine.embedBatch(texts) else emptyList()

            val rebuilt = JSONArray()
            for (i in 0 until chunksArr.length()) {
                val src = chunksArr.getJSONObject(i)
                rebuilt.put(
                    JSONObject(src.toString()).apply {
                        put("embedding", JSONArray().apply { reembedded[i].forEach { put(it.toDouble()) } })
                    }
                )
            }

            mutex.withLock {
                nativeOps.upsertChunks(
                    path = workspaceFile(workspaceId).absolutePath,
                    workspaceId = workspaceId,
                    name = entryName,
                    embedderId = engine.algorithmId,
                    dimension = engine.dimension,
                    distanceMetric = "cosine",
                    chunksJson = rebuilt.toString(),
                    replaceDocumentId = null,
                    allowReembedHeader = true
                )
                refreshStateLocked()
            }
            chunksArr.length()
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun queryWorkspaces(
        workspaceIds: List<String>,
        query: String,
        topK: Int = 4,
        minScore: Float = 0.25f
    ): WorkspaceQueryResponse = withContext(Dispatchers.IO) {
        val cleanIds = workspaceIds.distinct().filter { it.isNotBlank() }
        val trimmedQuery = query.trim()
        if (cleanIds.isEmpty() || trimmedQuery.isEmpty()) return@withContext WorkspaceQueryResponse()

        val engine = engineProvider()
        val queryVec = engine.embedQuery(trimmedQuery)
        val qVecJson = JSONArray().apply { queryVec.forEach { put(it.toDouble()) } }.toString()

        val citations = mutableListOf<WorkspaceCitation>()
        val warnings = mutableListOf<String>()

        mutex.withLock {
            ensureRegistryLoadedLocked()
            for (wsId in cleanIds) {
                val entry = entries.firstOrNull { it.id == wsId } ?: continue
                val meta = readMetadataLocked(entry, engine)
                if (meta.chunkCount == 0) continue
                if (meta.status != WorkspaceIndexStatus.READY) {
                    warnings.add("Workspace '${entry.name}' uses ${meta.embedderId} (${meta.dimension}d) and needs re-indexing for ${engine.algorithmId}.")
                    continue
                }
                try {
                    val hitsJson = nativeOps.hybridSearch(
                        path = workspaceFile(wsId).absolutePath,
                        query = trimmedQuery,
                        queryEmbeddingJson = qVecJson,
                        expectedEmbedderId = engine.algorithmId,
                        expectedDimension = engine.dimension,
                        topK = topK,
                        minScore = engine.rawThreshold(minScore).toDouble().coerceAtLeast(0.05),
                        vectorWeight = 0.72
                    )
                    val arr = JSONArray(hitsJson)
                    for (i in 0 until arr.length()) {
                        val h = arr.getJSONObject(i)
                        citations.add(
                            WorkspaceCitation(
                                workspaceId = wsId,
                                workspaceName = entry.name,
                                documentId = h.getString("documentId"),
                                documentName = h.getString("documentName"),
                                chunkIndex = h.getInt("chunkIndex"),
                                text = h.getString("text"),
                                denseScore = h.optDouble("denseScore", 0.0).toFloat(),
                                lexicalScore = h.optDouble("lexicalScore", 0.0).toFloat(),
                                hybridScore = engine.calibrate(h.optDouble("hybridScore", 0.0).toFloat()),
                                sectionHeading = h.optString("sectionHeading").takeIf { s -> s.isNotBlank() },
                                blockType = h.optString("blockType", "text").trim().lowercase().ifBlank { "text" },
                                pageIdx = if (h.has("pageIdx") && !h.isNull("pageIdx")) h.optInt("pageIdx", -1).takeIf { p -> p >= 0 } else null,
                                mediaPath = h.optString("mediaPath").takeIf { m -> m.isNotBlank() }
                            )
                        )
                    }
                } catch (e: Exception) {
                    warnings.add("Workspace '${entry.name}' search skipped: ${e.message}")
                }
            }
        }

        val ranked = citations.sortedByDescending { it.hybridScore }.take(topK)
        val passages = ranked.map { hit ->
            RagPassage(
                documentId = "ws:${hit.workspaceId}:${hit.documentId}",
                documentName = "${hit.workspaceName} / ${hit.documentName}",
                chunkIndex = hit.chunkIndex,
                text = hit.text,
                sectionHeading = hit.sectionHeading,
                blockType = hit.blockType,
                pageIdx = hit.pageIdx,
                mediaPath = hit.mediaPath
            )
        }
        val block = if (ranked.isEmpty()) "" else buildString {
            appendLine("=== WORKSPACE KNOWLEDGE BASE CONTEXT ===")
            ranked.forEach { hit ->
                val locTag = buildString {
                    if (hit.pageIdx != null && hit.pageIdx >= 0) {
                        val modLabel = when (hit.blockType) {
                            "image" -> ", Figure"
                            "table" -> ", Table"
                            "equation" -> ", Equation"
                            else -> ""
                        }
                        append(" | Page ${hit.pageIdx + 1}$modLabel")
                    }
                    if (!hit.sectionHeading.isNullOrBlank()) {
                        append(" | Section: ${hit.sectionHeading}")
                    }
                }
                appendLine("[Workspace: \"${hit.workspaceName}\" | Source: \"${hit.documentName}\" #${hit.chunkIndex + 1}$locTag (${hit.scorePercent}% match)]")
                val body = if (hit.blockType == ContentBlockType.IMAGE.wireName) {
                    MultimodalBlockFormatter.formatTextOnlyFallbackCitation(
                        pageIdx = hit.pageIdx,
                        sectionHeading = hit.sectionHeading,
                        text = hit.text
                    )
                } else {
                    hit.text.trim()
                }
                appendLine(body)
                appendLine()
            }
            append("=== END WORKSPACE CONTEXT ===")
        }
        WorkspaceQueryResponse(
            citations = ranked,
            warnings = warnings,
            passages = passages,
            contextBlock = block
        )
    }

    /** Exports all workspaces and their chunk payloads/headers for backup archiving. */
    suspend fun exportBackupJson(): JSONArray = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureRegistryLoadedLocked()
            val array = JSONArray()
            entries.forEach { entry ->
                val file = workspaceFile(entry.id)
                val snap = if (file.isFile) {
                    JSONObject(nativeOps.exportSnapshot(file.absolutePath))
                } else {
                    val engine = engineProvider()
                    JSONObject()
                        .put("workspaceId", entry.id)
                        .put("name", entry.name)
                        .put("embedderId", engine.algorithmId)
                        .put("dimension", engine.dimension)
                        .put("distanceMetric", "cosine")
                        .put("createdAtMs", entry.createdAt)
                        .put("updatedAtMs", entry.createdAt)
                        .put("chunks", JSONArray())
                }
                snap.put("description", entry.description)
                array.put(snap)
            }
            array
        }
    }

    /**
     * Imports backed-up workspaces idempotently. Preserves original vectors when embedder/dimension
     * matches, or imports with original header cleanly so `NEEDS_REINDEX` prompts re-indexing safely.
     */
    suspend fun importBackupJson(
        workspacesArray: JSONArray?,
        remapId: (String) -> String
    ): Int = withContext(Dispatchers.IO) {
        if (workspacesArray == null || workspacesArray.length() == 0) return@withContext 0
        var imported = 0
        mutex.withLock {
            ensureRegistryLoadedLocked()
            val existingIds = entries.mapTo(HashSet()) { it.id }
            for (i in 0 until workspacesArray.length()) {
                val snap = workspacesArray.getJSONObject(i)
                val origId = snap.getString("workspaceId")
                val targetId = remapId(origId)
                if (targetId in existingIds) continue

                val name = snap.getString("name").trim().ifEmpty { "Restored Workspace" }
                val description = snap.optString("description", "")
                val embedderId = snap.getString("embedderId")
                val dimension = snap.getInt("dimension")
                val distanceMetric = snap.optString("distanceMetric", "cosine")
                val createdAt = snap.optLong("createdAtMs", System.currentTimeMillis())
                val rawChunks = snap.optJSONArray("chunks") ?: JSONArray()
                val remappedChunks = JSONArray()
                for (j in 0 until rawChunks.length()) {
                    val c = JSONObject(rawChunks.getJSONObject(j).toString())
                    c.put("id", "${targetId}_c_$j")
                    remappedChunks.put(c)
                }

                entries.add(RegistryEntry(id = targetId, name = name, description = description, createdAt = createdAt))
                nativeOps.upsertChunks(
                    path = workspaceFile(targetId).absolutePath,
                    workspaceId = targetId,
                    name = name,
                    embedderId = embedderId,
                    dimension = dimension,
                    distanceMetric = distanceMetric,
                    chunksJson = remappedChunks.toString(),
                    replaceDocumentId = null,
                    allowReembedHeader = true
                )
                existingIds.add(targetId)
                imported++
            }
            persistRegistryLocked()
            refreshStateLocked()
        }
        imported
    }

    private fun chunkTextSafely(text: String): List<String> = try {
        RagCoreLogicNative.chunkText(text, TextChunker.DEFAULT_CHUNK_SIZE, TextChunker.DEFAULT_CHUNK_OVERLAP)
    } catch (_: UnsatisfiedLinkError) {
        kotlinChunkText(text, TextChunker.DEFAULT_CHUNK_SIZE, TextChunker.DEFAULT_CHUNK_OVERLAP)
    } catch (_: NoClassDefFoundError) {
        kotlinChunkText(text, TextChunker.DEFAULT_CHUNK_SIZE, TextChunker.DEFAULT_CHUNK_OVERLAP)
    }

    private fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        @Volatile
        private var INSTANCE: PersistentWorkspaceManager? = null

        fun getInstance(context: Context): PersistentWorkspaceManager =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: PersistentWorkspaceManager(
                    context = context.applicationContext,
                    workspacesDir = File(context.applicationContext.filesDir, "workspaces"),
                    engineProvider = { RagManager.getInstance(context.applicationContext).embeddingEngine }
                ).also { INSTANCE = it }
            }
    }
}
