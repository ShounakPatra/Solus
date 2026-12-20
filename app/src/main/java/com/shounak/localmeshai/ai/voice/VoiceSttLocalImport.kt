package com.shounak.localmeshai.ai.voice

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Imports a Whisper ONNX model folder picked with the system folder picker. The folder must hold
 * an encoder .onnx, a merged decoder .onnx, tokenizer.json and config.json (generation_config.json
 * is optional). Files are copied into app-private storage under the names the recognizer loads.
 */
object VoiceSttLocalImport {
    const val ENCODER_FILE = VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME
    const val DECODER_FILE = VoiceModelCatalog.WHISPER_DECODER_LOCAL_NAME
    const val TOKENIZER_FILE = "tokenizer.json"
    const val CONFIG_FILE = "config.json"
    const val GENERATION_CONFIG_FILE = "generation_config.json"

    val REQUIRED_FILES: List<String> = listOf(ENCODER_FILE, DECODER_FILE, TOKENIZER_FILE, CONFIG_FILE)

    private const val MAX_NAME_LENGTH = 40

    /** Source names chosen from a folder listing; [copyPlan] maps each to its local name. */
    data class Selection(
        val encoderSource: String,
        val decoderSource: String,
        val tokenizerSource: String,
        val configSource: String,
        val generationConfigSource: String?
    ) {
        fun copyPlan(): List<Pair<String, String>> = buildList {
            add(encoderSource to ENCODER_FILE)
            add(decoderSource to DECODER_FILE)
            add(tokenizerSource to TOKENIZER_FILE)
            add(configSource to CONFIG_FILE)
            generationConfigSource?.let { add(it to GENERATION_CONFIG_FILE) }
        }
    }

    sealed interface Validation {
        data class Valid(val selection: Selection) : Validation
        data class Invalid(val missing: List<String>) : Validation {
            val message: String
                get() = "This folder is not a complete Whisper model. Missing: " + missing.joinToString(", ") + "."
        }
    }

    /**
     * Pure check over a folder listing (file names only, directories excluded).
     * Matching is case-insensitive. When several candidates match, quantized variants are
     * preferred, then names sort alphabetically, so the choice is deterministic.
     */
    fun validate(fileNames: List<String>): Validation {
        val names = fileNames.filter { it.isNotBlank() }
        val encoder = pick(names.filter { isOnnx(it) && it.contains("encoder", ignoreCase = true) && !it.contains("decoder", ignoreCase = true) })
        val decoder = pick(names.filter { isOnnx(it) && it.contains("decoder", ignoreCase = true) && it.contains("merged", ignoreCase = true) })
        val tokenizer = names.firstOrNull { it.equals(TOKENIZER_FILE, ignoreCase = true) }
        val config = names.firstOrNull { it.equals(CONFIG_FILE, ignoreCase = true) }
        val generation = names.firstOrNull { it.equals(GENERATION_CONFIG_FILE, ignoreCase = true) }

        val missing = buildList {
            if (encoder == null) add("encoder .onnx (name contains \"encoder\")")
            if (decoder == null) add("merged decoder .onnx (name contains \"decoder\" and \"merged\")")
            if (tokenizer == null) add(TOKENIZER_FILE)
            if (config == null) add(CONFIG_FILE)
        }
        if (missing.isNotEmpty()) return Validation.Invalid(missing)
        return Validation.Valid(
            Selection(
                encoderSource = encoder!!,
                decoderSource = decoder!!,
                tokenizerSource = tokenizer!!,
                configSource = config!!,
                generationConfigSource = generation
            )
        )
    }

    private fun isOnnx(name: String) = name.endsWith(".onnx", ignoreCase = true)

    private fun pick(candidates: List<String>): String? =
        candidates.sortedWith(compareBy<String>({ if (isQuantized(it)) 0 else 1 }, { it })).firstOrNull()

    private fun isQuantized(name: String): Boolean {
        val lower = name.lowercase()
        return "quantized" in lower || "q4" in lower || "int8" in lower
    }

    private data class ChildDocument(val documentId: String, val name: String, val sizeBytes: Long)

    /**
     * Copies the picked folder into `filesDir/voice/<new id>/` and registers it as a selectable
     * model. On any failure the partial copy is removed and the error is returned.
     */
    suspend fun importFromTree(
        context: Context,
        treeUri: Uri,
        onProgress: (Float) -> Unit = {}
    ): Result<VoiceModelSpec> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = listChildren(context, treeUri, rootId)
            val selection = when (val result = validate(children.map { it.name })) {
                is Validation.Valid -> result.selection
                is Validation.Invalid -> throw IllegalArgumentException(result.message)
            }
            val byName = children.associateBy { it.name }
            val plan = selection.copyPlan().map { (source, local) ->
                Triple(byName.getValue(source), local, source)
            }
            val totalBytes = plan.sumOf { it.first.sizeBytes.coerceAtLeast(0L) }.coerceAtLeast(1L)

            val folderName = displayName(context, treeUri, rootId)
            val id = VoiceSttModels.LOCAL_ID_PREFIX + UUID.randomUUID().toString().take(8)
            val dir = VoiceModelCatalog.directoryForId(context, id)
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IOException("Cannot create ${dir.absolutePath}")
            }
            try {
                var copied = 0L
                for ((child, localName, _) in plan) {
                    currentCoroutineContext().ensureActive()
                    val input = resolver.openInputStream(
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId)
                    ) ?: throw IOException("Cannot read ${child.name}")
                    val part = File(dir, "$localName.part")
                    input.use { src ->
                        part.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = src.read(buffer)
                                if (n <= 0) break
                                out.write(buffer, 0, n)
                                copied += n
                                onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
                            }
                        }
                    }
                    val target = File(dir, localName)
                    if (target.exists()) target.delete()
                    if (!part.renameTo(target)) throw IOException("Could not save $localName")
                }
            } catch (t: Throwable) {
                dir.deleteRecursively()
                throw t
            }

            val model = LocalSttModel(id = id, name = folderName.take(MAX_NAME_LENGTH))
            VoiceSttModels.registerLocal(context, model)
            VoiceSttModels.localSpec(context, model)
        }
    }

    private fun listChildren(context: Context, treeUri: Uri, rootId: String): List<ChildDocument> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val result = mutableListOf<ChildDocument>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val mime = cursor.getString(3)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                result += ChildDocument(
                    documentId = cursor.getString(0),
                    name = cursor.getString(1).orEmpty(),
                    sizeBytes = if (cursor.isNull(2)) 0L else cursor.getLong(2)
                )
            }
        }
        return result
    }

    private fun displayName(context: Context, treeUri: Uri, rootId: String): String {
        val fromProvider = runCatching {
            context.contentResolver.query(
                DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return fromProvider?.takeIf { it.isNotBlank() }
            ?: treeUri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Imported model"
    }
}
