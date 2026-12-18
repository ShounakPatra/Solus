package com.shounak.localmeshai.rag.embedding

import android.content.Context
import android.net.Uri
import com.shounak.localmeshai.ai.hub.HubCompatibleModels
import com.shounak.localmeshai.ai.hub.HubEmbedderCandidate
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.abortTransportOnCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Catalog of optional on-device embedding models for RAG, plus models imported from a phone folder.
 *
 * Catalog files are pinned to an immutable Hugging Face commit and verified by SHA-256, the same policy
 * the main model downloader uses. An entry whose SHA-256 is empty gets its commit and checksums from the
 * Hub on first download, then keeps them in [EmbeddingModelRegistry] so later downloads are identical.
 */
object EmbeddingModels {

    data class RemoteFile(
        val remotePath: String,
        val localName: String,
        val sizeBytes: Long,
        val sha256: String,
        /** Asset name of this file on the Solus GitHub release used as a mirror. */
        val mirrorName: String = localName
    )

    data class Spec(
        val id: String,
        val displayName: String,
        val repository: String,
        val revision: String,
        val dimension: Int,
        val queryPrefix: String,
        val calibrationFloor: Float,
        val calibrationSpan: Float,
        val model: RemoteFile,
        /** Vocabulary or tokenizer file. Its name selects the format: `vocab.txt` is WordPiece, `tokenizer.json` is HF. */
        val vocab: RemoteFile,
        /** Release-asset folder tried when Hugging Face is unreachable; same SHA-256 checks apply. */
        val mirrorBaseUrl: String? = null,
        /** Short language note shown in the model picker. */
        val languageNote: String
    ) {
        val files: List<RemoteFile> get() = listOf(model, vocab)
        val downloadBytes: Long get() = files.sumOf { it.sizeBytes }

        /** False for a model imported from a folder, which has no download source. */
        val isRemote: Boolean get() = repository.isNotBlank()

        /** True when checksums are still unknown and must be resolved from the Hub before downloading. */
        val needsHashes: Boolean get() = isRemote && files.any { it.sha256.isEmpty() }

        val tokenizerFormat: TokenizerFormat get() = TokenizerFormat.fromFileName(vocab.localName)

        fun url(file: RemoteFile) = "https://huggingface.co/$repository/resolve/$revision/${file.remotePath}"
        fun urls(file: RemoteFile): List<String> = listOfNotNull(url(file), mirrorBaseUrl?.let { "$it/${file.mirrorName}" })
    }

    /** Built-in lexical hashing engine. Needs no download. */
    const val LEXICAL_ID = "universal-fnv1a-384"

    /**
     * MinishLab potion-base-2M, static Model2Vec ONNX export. 2M parameters, 64 dimensions.
     * Pinned to revision 389b9f64be5aa4ae7a6bc6fe95ef20ce485ae5da.
     * Calibration maps 0.20..0.70 raw cosine onto the app's 0..1 relevance scale.
     */
    val POTION_BASE_2M = Spec(
        id = "potion-base-2M",
        displayName = "potion-base-2M",
        repository = "minishlab/potion-base-2M",
        revision = "389b9f64be5aa4ae7a6bc6fe95ef20ce485ae5da",
        dimension = 64,
        queryPrefix = "",
        calibrationFloor = 0.15f,
        calibrationSpan = 0.50f,
        model = RemoteFile(
            remotePath = "onnx/model.onnx",
            localName = "model.onnx",
            sizeBytes = 7_563_349L,
            sha256 = "92d4a7576de7d39055924b4d9d3979c8c3b2de272010f76f99e2ac14c7b2e5a8"
        ),
        vocab = RemoteFile(
            remotePath = "vocab.txt",
            localName = "vocab.txt",
            sizeBytes = 219_690L,
            sha256 = "1394523a67ddd404a825428018c0582a6998bcfa044ecbcbf1f4d71adb94c61c"
        ),
        languageNote = "English"
    )

    /**
     * MinishLab potion-multilingual-128M, static Model2Vec ONNX export in fp32 (about 512 MB).
     * 256 dimensions. Tokenized by the XLM-R family SentencePiece Unigram model in `tokenizer.json`,
     * covering 100+ languages including Spanish.
     *
     * Revision is `main`: the commit and file checksums are resolved from the Hub on first download and
     * then pinned. Calibration is copied from potion-base-2M and has NOT been tuned for this model.
     */
    val POTION_MULTILINGUAL_128M = Spec(
        id = "potion-multilingual-128M",
        displayName = "potion-multilingual-128M",
        repository = "minishlab/potion-multilingual-128M",
        revision = "main",
        dimension = 256,
        queryPrefix = "",
        calibrationFloor = 0.15f, // Untuned: copied from potion-base-2M.
        calibrationSpan = 0.50f,  // Untuned: copied from potion-base-2M.
        model = RemoteFile(
            remotePath = "onnx/model.onnx",
            localName = "model.onnx",
            sizeBytes = 512_365_657L,
            sha256 = ""
        ),
        vocab = RemoteFile(
            remotePath = "tokenizer.json",
            localName = "tokenizer.json",
            sizeBytes = 18_616_131L,
            sha256 = ""
        ),
        languageNote = "100+ languages incl. Spanish"
    )

    @Deprecated("Replaced by POTION_BASE_2M", ReplaceWith("POTION_BASE_2M"))
    val BGE_SMALL_EN_V15 = POTION_BASE_2M

    /** Downloadable catalog entries. Imported folder models are listed by [options]. */
    val all: List<Spec> = listOf(POTION_BASE_2M, POTION_MULTILINGUAL_128M)

    /** Catalog lookup only. Use [find] with a context to include imported models. */
    fun find(id: String): Spec? = if (id == "bge-small-en-v1.5-int8") POTION_BASE_2M else all.firstOrNull { it.id == id }

    /** Catalog entry or model imported from a folder. */
    fun find(context: Context, id: String): Spec? =
        find(id) ?: registry(context).localSpecs().firstOrNull { it.id == id }
            ?: registry(context).hubSpecs().firstOrNull { it.id == id }

    /** Every model the picker offers: the catalog, then imported folders, then Hub picks. */
    fun options(context: Context): List<Spec> = all + registry(context).localSpecs() + registry(context).hubSpecs()

    /** Spec for a Hub embedder. Its files are pinned to a commit and checksummed on first download. */
    fun hubSpec(candidate: HubEmbedderCandidate): Spec = Spec(
        id = candidate.id,
        displayName = "HF: ${candidate.repoId}",
        repository = candidate.repoId,
        revision = "main",
        dimension = candidate.dimension,
        queryPrefix = "",
        // Untuned: same calibration as potion-base-2M. Hub models have no reference scores here.
        calibrationFloor = 0.15f,
        calibrationSpan = 0.50f,
        model = RemoteFile(remotePath = candidate.model.relativeUrl, localName = candidate.model.localName, sizeBytes = candidate.model.sizeBytes, sha256 = ""),
        vocab = RemoteFile(remotePath = candidate.vocab.relativeUrl, localName = candidate.vocab.localName, sizeBytes = candidate.vocab.sizeBytes, sha256 = ""),
        languageNote = if (candidate.multilingual) "Hub · multilingual" else "Hub · check model card"
    )

    /** Saves a Hub embedder so it can be downloaded and used like a catalog entry. */
    fun registerHub(context: Context, candidate: HubEmbedderCandidate): Spec {
        registry(context).putHub(candidate)
        return hubSpec(candidate)
    }

    /** Options whose files are on disk. */
    fun installed(context: Context): List<Spec> = options(context).filter { isInstalled(context, it) }

    /**
     * The neural model chosen in settings (`ragEmbeddingModel`). Falls back to potion-base-2M when
     * search is keyword-only, so the picker and the Settings switch always have a model to show.
     */
    fun selectedOrDefault(context: Context): Spec =
        find(context, selectedId(context))
            ?: preferredId(context)?.let { find(context, it) }
            ?: POTION_BASE_2M

    /**
     * The model last picked in the Knowledge Base picker. It is remembered while neural search is
     * off, so turning the switch on uses the model the user chose instead of potion-base-2M.
     */
    fun preferredId(context: Context): String? = try {
        context.applicationContext.getSharedPreferences(CHOICE_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PREFERRED_ID, null)
            ?.takeIf { it.isNotBlank() && it != LEXICAL_ID }
    } catch (_: Throwable) {
        null
    }

    fun setPreferred(context: Context, id: String) {
        if (id == LEXICAL_ID) return
        context.applicationContext.getSharedPreferences(CHOICE_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PREFERRED_ID, id).apply()
    }

    private const val CHOICE_PREFS = "embedding_model_choice"
    private const val KEY_PREFERRED_ID = "preferred_id"

    /** The chosen neural model when its files are on disk. Null when search is built-in keyword search. */
    fun active(context: Context): Spec? =
        find(context, selectedId(context))?.takeIf { isInstalled(context, it) }

    fun directory(context: Context, spec: Spec): File =
        File(context.filesDir, "embeddings/" + spec.id.replace('/', '_'))

    fun isInstalled(context: Context, spec: Spec): Boolean = isInstalled(directory(context, spec), spec)

    internal fun isInstalled(dir: File, spec: Spec): Boolean =
        spec.files.all { File(dir, it.localName).let { f -> f.isFile && f.length() == it.sizeBytes } }

    fun createEngine(context: Context, spec: Spec): SemanticEmbeddingEngine = createEngine(directory(context, spec), spec, context.applicationContext)

    internal fun createEngine(dir: File, spec: Spec, appContext: Context? = null): SemanticEmbeddingEngine = OnnxBertEmbeddingEngine(
        modelFile = File(dir, spec.model.localName),
        vocabFile = File(dir, spec.vocab.localName),
        algorithmId = spec.id,
        dimension = spec.dimension,
        queryPrefix = spec.queryPrefix,
        calibrationFloor = spec.calibrationFloor,
        calibrationSpan = spec.calibrationSpan,
        appContext = appContext,
        tokenizerFormat = spec.tokenizerFormat
    )

    /** Removes a model's files. An imported model is also forgotten, so it leaves the picker. */
    fun delete(context: Context, spec: Spec) {
        val dir = directory(context, spec)
        check(!dir.exists() || dir.deleteRecursively()) { "Could not remove ${spec.displayName} files. Retry deleting the search model." }
        if (!spec.isRemote) registry(context).removeLocal(spec.id)
        if (spec.id.startsWith(HubCompatibleModels.EMBED_ID_PREFIX)) registry(context).removeHub(spec.id)
    }

    /**
     * Copies a model folder chosen with the system folder picker into app storage and registers it.
     * The folder needs a model `.onnx`, a `tokenizer.json` or `vocab.txt`, and a `config.json` with a
     * `hidden_dim` or `dimension` field. Throws [IllegalArgumentException] with the missing items.
     */
    suspend fun importFolder(context: Context, treeUri: Uri): Spec =
        importLocalFolder(context, treeUri)

    /**
     * Downloads every file of [spec] that is missing, verifying size and SHA-256 before an
     * atomic rename. [onProgress] receives (downloaded bytes, total bytes). Cancellable.
     *
     * For a catalog entry without pinned checksums, the commit and checksums are resolved from the Hub
     * (or read from the registry pin saved by an earlier download) and pinned after success.
     */
    suspend fun download(
        context: Context,
        spec: Spec,
        client: OkHttpClient = defaultClient,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ) {
        require(spec.isRemote) { "${spec.displayName} was imported from a folder and cannot be downloaded" }
        if (!spec.needsHashes) {
            download(directory(context, spec), spec, client, onProgress)
            return
        }
        val store = registry(context)
        val savedPin = store.pin(spec.id)?.takeIf { it.covers(spec) }
        val resolved = if (savedPin != null) spec.withPins(savedPin) else HfFilePins.resolve(client, spec)
        download(directory(context, spec), resolved, client, onProgress)
        if (savedPin == null) store.savePin(spec.id, resolved.toPin())
    }

    internal suspend fun download(
        dir: File,
        spec: Spec,
        client: OkHttpClient,
        onProgress: (Long, Long) -> Unit,
        urlsFor: (RemoteFile) -> List<String> = spec::urls
    ) = withContext(Dispatchers.IO) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.absolutePath}")
        val total = spec.downloadBytes
        var done = 0L
        for (file in spec.files) {
            coroutineContext.ensureActive()
            val target = File(dir, file.localName)
            if (target.isFile && target.length() == file.sizeBytes && sha256(target) == file.sha256) {
                done += file.sizeBytes
                onProgress(done, total)
                continue
            }
            val partial = File(dir, file.localName + ".part")
            try {
                var lastError: IOException? = null
                require(urlsFor(file).isNotEmpty()) { "No download sources" }
                for (url in urlsFor(file)) {
                    coroutineContext.ensureActive()
                    try {
                        fetchVerified(client, url, file, partial) { written -> onProgress(done + written, total) }
                        lastError = null
                        break
                    } catch (e: IOException) {
                        partial.delete()
                        lastError = e
                    }
                }
                lastError?.let { throw it }
                try {
                    Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                done += file.sizeBytes
                onProgress(done, total)
            } finally {
                partial.delete()
            }
        }
    }

    private fun registry(context: Context): EmbeddingModelRegistry = EmbeddingModelRegistry.from(context)

    private fun selectedId(context: Context): String =
        AppSettings.getInstance(context).settings.value.ragEmbeddingModel

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun fetchVerified(
        client: OkHttpClient,
        url: String,
        file: RemoteFile,
        partial: File,
        onBytes: (Long) -> Unit
    ) {
        partial.delete()
        val call = client.newCall(Request.Builder().url(url).build())
        val cancellation = coroutineContext[Job]?.abortTransportOnCancellation { call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Download failed (HTTP ${response.code}) for ${file.remotePath}")
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                response.body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            written += read
                            if (written > file.sizeBytes) throw IOException("${file.remotePath} is larger than expected")
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            onBytes(written)
                        }
                        output.fd.sync()
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                if (written != file.sizeBytes || hash != file.sha256) throw IOException("Checksum mismatch for ${file.remotePath}")
            }
        } catch (error: IOException) {
            coroutineContext.ensureActive()
            throw error
        } finally { cancellation?.dispose() }
    }

    private val defaultClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES)
            .build()
    }
}
