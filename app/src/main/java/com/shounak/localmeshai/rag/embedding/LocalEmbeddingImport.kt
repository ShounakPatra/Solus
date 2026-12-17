package com.shounak.localmeshai.rag.embedding

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Which files of a picked folder make up the model, and the embedding width declared in its config. */
internal data class LocalImportPlan(
    /** File name in the folder that becomes `model.onnx`. */
    val modelSource: String,
    /** `tokenizer.json` or `vocab.txt`, kept under its own name. */
    val tokenizerSource: String,
    val dimension: Int
)

private const val MAX_DIMENSION = 8192
private const val SPACE_MARGIN_BYTES = 64L * 1024 * 1024
private const val MAX_CONFIG_BYTES = 1L * 1024 * 1024

/**
 * Checks the names of a candidate model folder. [configJson] is the content of `config.json`, or null
 * when the file is absent. Pure, so it can be tested on the JVM. The failure message lists every missing item.
 */
internal fun planLocalImport(fileNames: Collection<String>, configJson: String?): Result<LocalImportPlan> {
    val names = fileNames.toSet()
    val missing = mutableListOf<String>()

    val onnxFiles = names.filter { it.endsWith(".onnx", ignoreCase = true) }.sorted()
    val model: String? = when {
        "model.onnx" in names -> "model.onnx"
        onnxFiles.size == 1 -> onnxFiles.single()
        onnxFiles.isEmpty() -> { missing += "a model .onnx file"; null }
        else -> { missing += "a single .onnx file (found ${onnxFiles.size}; or name the model model.onnx)"; null }
    }

    val tokenizer: String? = when {
        "tokenizer.json" in names -> "tokenizer.json"
        "vocab.txt" in names -> "vocab.txt"
        else -> { missing += "tokenizer.json or vocab.txt"; null }
    }

    val dimension = configJson?.let { parseEmbeddingDimension(it) }
    if (dimension == null) missing += "config.json with a hidden_dim or dimension field"

    if (model == null || tokenizer == null || dimension == null) {
        return Result.failure(IllegalArgumentException("This folder is not a complete embedding model. Missing: ${missing.joinToString("; ")}."))
    }
    return Result.success(LocalImportPlan(modelSource = model, tokenizerSource = tokenizer, dimension = dimension))
}

/** Reads `hidden_dim`, else `dimension`, from a model config. Returns null when neither is a sane width. */
internal fun parseEmbeddingDimension(configJson: String): Int? {
    val config = try {
        JSONObject(configJson)
    } catch (e: JSONException) {
        return null
    }
    for (key in listOf("hidden_dim", "dimension")) {
        val value = config.optInt(key, 0)
        if (value in 1..MAX_DIMENSION) return value
    }
    return null
}

/** Stable, filesystem-safe id for an imported folder: `local-<slug>-<base36 time>`. */
internal fun localModelId(folderName: String, nowMillis: Long): String {
    val slug = folderName.lowercase(Locale.ROOT)
        .map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
        .joinToString("")
        .split('-')
        .filter { it.isNotEmpty() }
        .joinToString("-")
        .take(24)
        .ifEmpty { "folder" }
    return "local-$slug-${java.lang.Long.toString(nowMillis, 36)}"
}

private data class ChildDocument(val documentId: String, val sizeBytes: Long)

/**
 * Copies a model folder picked with ACTION_OPEN_DOCUMENT_TREE into `filesDir/embeddings/<id>/` and
 * registers it. Runs on Dispatchers.IO. Any failure, including cancellation, deletes the partial copy.
 */
internal suspend fun importLocalFolder(context: Context, treeUri: Uri): EmbeddingModels.Spec = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val folderName = readFolderName(resolver, treeUri)
    val children = listChildren(resolver, treeUri)
    val configJson = children["config.json"]?.takeIf { it.sizeBytes <= MAX_CONFIG_BYTES }?.let {
        readText(resolver, treeUri, it.documentId)
    }
    val plan = planLocalImport(children.keys, configJson).getOrThrow()

    val known = children.getValue(plan.modelSource).sizeBytes.coerceAtLeast(0L) +
        children.getValue(plan.tokenizerSource).sizeBytes.coerceAtLeast(0L)
    if (context.filesDir.usableSpace < known + SPACE_MARGIN_BYTES) {
        throw IOException("Not enough free storage. The model needs about ${(known + 500_000L) / 1_000_000L} MB.")
    }

    val id = localModelId(folderName, System.currentTimeMillis())
    val dir = File(context.filesDir, "embeddings/$id")
    dir.mkdirs()
    try {
        val modelBytes = copyDocument(resolver, treeUri, children.getValue(plan.modelSource).documentId, File(dir, "model.onnx"))
        val tokenizerBytes = copyDocument(resolver, treeUri, children.getValue(plan.tokenizerSource).documentId, File(dir, plan.tokenizerSource))
        val entry = LocalModelEntry(
            id = id,
            folderName = folderName,
            dimension = plan.dimension,
            modelBytes = modelBytes,
            tokenizerFileName = plan.tokenizerSource,
            tokenizerBytes = tokenizerBytes
        )
        EmbeddingModelRegistry.from(context).putLocal(entry)
        entry.toSpec()
    } catch (e: Throwable) {
        dir.deleteRecursively()
        throw e
    }
}

private fun readFolderName(resolver: ContentResolver, treeUri: Uri): String {
    val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
    val name = resolver.query(rootUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
    return name?.takeIf { it.isNotBlank() } ?: "folder"
}

/** Lists the regular files directly inside the picked folder, keyed by file name. */
private fun listChildren(resolver: ContentResolver, treeUri: Uri): Map<String, ChildDocument> {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
    val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_MIME_TYPE
    )
    val children = LinkedHashMap<String, ChildDocument>()
    resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
        while (cursor.moveToNext()) {
            if (cursor.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR) continue
            val name = cursor.getString(1) ?: continue
            val size = if (cursor.isNull(2)) -1L else cursor.getLong(2)
            children[name] = ChildDocument(documentId = cursor.getString(0), sizeBytes = size)
        }
    }
    return children
}

private fun readText(resolver: ContentResolver, treeUri: Uri, documentId: String): String {
    val source = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
    val input = resolver.openInputStream(source) ?: throw IOException("Cannot read config.json")
    return input.use { it.readBytes().toString(Charsets.UTF_8) }
}

/** Streams one document into [target] through a `.part` file, then renames it. Returns the bytes copied. */
private suspend fun copyDocument(resolver: ContentResolver, treeUri: Uri, documentId: String, target: File): Long {
    val source = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
    val partial = File(target.parentFile, target.name + ".part")
    try {
        val input = resolver.openInputStream(source) ?: throw IOException("Cannot open ${target.name}")
        var total = 0L
        input.use { stream ->
            partial.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = stream.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    total += read
                }
                output.fd.sync()
            }
        }
        if (total == 0L) throw IOException("${target.name} is empty")
        if (!partial.renameTo(target)) throw IOException("Could not save ${target.name}")
        return total
    } finally {
        partial.delete()
    }
}
