package com.shounak.localmeshai.ai.tts

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.shounak.localmeshai.ai.voice.VoiceModelCatalog
import com.shounak.localmeshai.ai.voice.VoiceModelSpec
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Imports a Piper voice from a folder picked with the system folder picker. The folder must hold
 * exactly one `*.onnx` model and its `<same name>.onnx.json` config. Only Spanish voices that use
 * espeak phonemes are accepted for now. Files are copied into `filesDir/voice/piper-local-<id>/`.
 */
object PiperLocalImport {
    const val LANGUAGE_REJECTION = "Only Spanish Piper voices are supported for now"
    private const val ONNX_SUFFIX = ".onnx"
    private const val CONFIG_SUFFIX = ".onnx.json"
    private const val MAX_NAME_LENGTH = 40

    /** Source names chosen from a folder listing. */
    data class Selection(val onnxSource: String, val configSource: String)

    sealed interface Validation {
        data class Valid(val selection: Selection) : Validation
        data class Invalid(val message: String) : Validation
    }

    /**
     * Pure check over a folder listing (file names only). Matching is case-insensitive. The config
     * must be named after the model, e.g. `es_MX-claude-high.onnx` and `es_MX-claude-high.onnx.json`.
     */
    fun validateFolder(fileNames: List<String>): Validation {
        val names = fileNames.filter { it.isNotBlank() }
        val onnx = names.filter { it.endsWith(ONNX_SUFFIX, ignoreCase = true) }
        return when {
            onnx.isEmpty() -> Validation.Invalid("No .onnx model found. Choose the folder that holds a Piper voice (.onnx and .onnx.json).")
            onnx.size > 1 -> Validation.Invalid("Found ${onnx.size} .onnx models. The folder must contain exactly one Piper voice.")
            else -> {
                val model = onnx.single()
                val expectedConfig = model + ".json"
                val config = names.firstOrNull { it.equals(expectedConfig, ignoreCase = true) }
                if (config == null) {
                    Validation.Invalid("Missing $expectedConfig next to $model. Piper voices need both files.")
                } else {
                    Validation.Valid(Selection(onnxSource = model, configSource = config))
                }
            }
        }
    }

    /**
     * Null when the config describes a Spanish, espeak-phoneme voice this app can run; otherwise
     * the message to show the user.
     */
    fun configRejection(configJson: String): String? {
        val config = try {
            PiperVoiceConfig.parse(configJson)
        } catch (e: IllegalArgumentException) {
            return e.message ?: "This is not a valid Piper voice config."
        }
        if (!config.espeakVoice.startsWith("es", ignoreCase = true)) return LANGUAGE_REJECTION
        if (config.phonemeType != "espeak") return "Only Piper voices with espeak phonemes are supported."
        return null
    }

    private data class ChildDocument(val documentId: String, val name: String, val sizeBytes: Long)

    /**
     * Copies the picked folder's voice into a new `voice/piper-local-<id>/` directory and selects it.
     * On any failure the partial copy is removed and the error is returned.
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
            val selection = when (val result = validateFolder(children.map { it.name })) {
                is Validation.Valid -> result.selection
                is Validation.Invalid -> throw IllegalArgumentException(result.message)
            }
            val byName = children.associateBy { it.name }
            val onnxChild = byName.getValue(selection.onnxSource)
            val configChild = byName.getValue(selection.configSource)

            // Check the language before copying the large model file.
            val configText = resolver.openInputStream(
                DocumentsContract.buildDocumentUriUsingTree(treeUri, configChild.documentId)
            )?.use { it.readBytes().toString(Charsets.UTF_8) } ?: throw IOException("Cannot read ${configChild.name}")
            configRejection(configText)?.let { throw IllegalArgumentException(it) }

            val totalBytes = onnxChild.sizeBytes.coerceAtLeast(1L) + configText.toByteArray().size
            val folderName = displayName(context, treeUri, rootId)
            val id = TtsEngineSettings.LOCAL_PIPER_PREFIX + UUID.randomUUID().toString().take(8)
            val dir = VoiceModelCatalog.directoryForId(context, id)
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IOException("Cannot create ${dir.absolutePath}")
            }
            try {
                val modelInput = resolver.openInputStream(
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, onnxChild.documentId)
                ) ?: throw IOException("Cannot read ${onnxChild.name}")
                modelInput.use { source ->
                    copyWithProgress(source, File(dir, VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME), totalBytes, 0L, onProgress)
                }
                File(dir, VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME).writeText(configText, Charsets.UTF_8)
                onProgress(1f)
            } catch (t: Throwable) {
                dir.deleteRecursively()
                throw t
            }

            val voice = LocalPiperVoice(id = id, name = folderName.take(MAX_NAME_LENGTH))
            TtsEngineSettings.registerLocal(context, voice)
            TtsEngineSettings.localSpec(context, voice)
        }
    }

    private suspend fun copyWithProgress(
        source: java.io.InputStream,
        target: File,
        totalBytes: Long,
        startBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        val part = File(target.parentFile, "${target.name}.part")
        var copied = startBytes
        part.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = source.read(buffer)
                if (n <= 0) break
                out.write(buffer, 0, n)
                copied += n
                onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
            }
        }
        if (target.exists() && !target.delete()) throw IOException("Could not replace ${target.name}")
        if (!part.renameTo(target)) throw IOException("Could not save ${target.name}")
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
            ?: "Imported voice"
    }
}
