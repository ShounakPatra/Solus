package com.shounak.localmeshai.ai.image.bonsai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.shounak.localmeshai.ai.image.ImageGallerySaver
import com.shounak.localmeshai.utils.NativeBreadcrumbStore
import com.shounak.localmeshai.utils.DeviceUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class BonsaiGenerationResult(
    val imageFile: File,
    val seed: Long,
    val width: Int,
    val height: Int,
    val elapsedMs: Long,
    val stageTimingsSummary: String,
    val modelName: String
)

data class BonsaiHdDownloadState(
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val label: String = "",
    val errorMessage: String? = null
)

/**
 * Offline LiteRT CompiledModel generator + asset manager for Bonsai Image Ternary 4B.
 * Ensures sequential graph execution and strict cooperative cancellation for 8 GB+ phones.
 */
class BonsaiImageGenerator private constructor(private val appContext: Context) {

    private val genMutex = Mutex()
    private val addonScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var cachedMeta: JSONObject? = null
    @Volatile private var cachedTokenizer: QwenTokenizer? = null
    @Volatile private var activePipeline: BonsaiPipeline? = null
    private var hdDownloadJob: Job? = null

    private val _hdDownloadState = MutableStateFlow(BonsaiHdDownloadState())
    val hdDownloadState: StateFlow<BonsaiHdDownloadState> = _hdDownloadState.asStateFlow()

    private val _hdRevision = MutableStateFlow(0L)
    val hdRevision: StateFlow<Long> = _hdRevision.asStateFlow()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun getOrLoadMeta(): JSONObject {
        cachedMeta?.let { return it }
        synchronized(this) {
            cachedMeta?.let { return it }
            val json = appContext.assets.open(ASSET_META).use { input ->
                JSONObject(input.bufferedReader(Charsets.UTF_8).readText())
            }
            cachedMeta = json
            return json
        }
    }

    suspend fun getOrLoadTokenizer(): QwenTokenizer = withContext(Dispatchers.IO) {
        cachedTokenizer?.let { return@withContext it }
        val bundled = runCatching {
            appContext.assets.open(ASSET_VOCAB).use { v ->
                appContext.assets.open(ASSET_MERGES).use { m ->
                    QwenTokenizer(v, m)
                }
            }
        }.getOrNull()
        val cacheDir = File(appContext.filesDir, "bonsai_tokenizer").apply { mkdirs() }
        val vocabFile = File(cacheDir, "vocab.json")
        val mergesFile = File(cacheDir, "merges.txt")
        if (bundled == null) {
            if (!vocabFile.isFile || vocabFile.length() == 0L) {
                downloadTokenizerFile(TOKENIZER_VOCAB_URL, vocabFile)
            }
            if (!mergesFile.isFile || mergesFile.length() == 0L) {
                downloadTokenizerFile(TOKENIZER_MERGES_URL, mergesFile)
            }
        }
        synchronized(this@BonsaiImageGenerator) {
            cachedTokenizer?.let { return@synchronized it }
            val tok = bundled ?: vocabFile.inputStream().use { v ->
                mergesFile.inputStream().use { m ->
                    QwenTokenizer(v, m)
                }
            }
            cachedTokenizer = tok
            tok
        }
    }

    private suspend fun downloadTokenizerFile(url: String, dest: File) {
        val part = File(dest.parentFile, "${dest.name}.part")
        val req = Request.Builder().url(url).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Failed to fetch ${dest.name} (HTTP ${resp.code})")
            }
            FileOutputStream(part, false).use { out ->
                resp.body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var read = input.read(buf)
                    while (read >= 0) {
                        if (!coroutineContext.isActive) throw CancellationException("Download cancelled")
                        out.write(buf, 0, read)
                        read = input.read(buf)
                    }
                }
            }
        }
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    }

    fun tryGetCachedTokenizer(): QwenTokenizer? = cachedTokenizer

    fun cancelActive() {
        activePipeline?.cancelled = true
    }

    suspend fun generate(
        model: InstalledBonsaiModel,
        prompt: String,
        seed: Long,
        size: Int,
        steps: Int,
        threads: Int = BonsaiPipeline.DEFAULT_THREADS,
        outputDir: File,
        onStageProgress: (BonsaiPipeline.Progress) -> Unit = {}
    ): BonsaiGenerationResult = genMutex.withLock {
        val meta = getOrLoadMeta()
        val tokenizer = getOrLoadTokenizer()

        val refusal = PromptRules.refusal(prompt, tokenizer)
        if (refusal != null) throw IllegalArgumentException(refusal)

        val missing = BonsaiPipeline.missingFilesForSize(model.modelsDir, meta, size)
        if (missing.isNotEmpty()) throw BonsaiPipeline.MissingModels(missing)

        return@withLock withContext(Dispatchers.Default) {
            val (ramOk, ramWarning) = DeviceUtils.checkBonsaiAvailableRam(appContext, size)
            if (!ramOk) {
                throw IllegalStateException(ramWarning)
            }
            val t0 = System.currentTimeMillis()
            val pipeline = BonsaiPipeline(model.modelsDir, meta)
            activePipeline = pipeline
            val parentJob = coroutineContext[Job]
            val cancelHandle = parentJob?.invokeOnCompletion { cause ->
                if (cause != null) pipeline.cancelled = true
            }
            try {
                NativeBreadcrumbStore.record(
                    context = appContext,
                    lastAction = "bonsai_t2i_${size}",
                    activeModelName = model.name,
                    modelFormat = "LiteRT",
                    activeBackend = "XNNPACK CPU",
                    contextWindow = QwenTokenizer.SEQ_LEN,
                    freeRamMb = DeviceUtils.getAvailableRamMb(appContext)
                )
                val result = pipeline.generate(
                    tokenizer = tokenizer,
                    prompt = prompt.trim(),
                    seed = seed,
                    steps = steps,
                    size = size,
                    threads = threads,
                    progress = onStageProgress
                )
                if (!isActive || pipeline.cancelled) {
                    throw CancellationException("Bonsai image generation cancelled.")
                }

                val bitmap = rgbToBitmap(result.rgb, result.size, result.size)
                val outFile = try {
                    outputDir.mkdirs()
                    val file = File(outputDir, "bonsai_${seed}_${System.currentTimeMillis()}.png")
                    FileOutputStream(file).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    file
                } finally {
                    bitmap.recycle()
                }
                val elapsedMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                BonsaiGenerationResult(
                    imageFile = outFile,
                    seed = seed,
                    width = result.size,
                    height = result.size,
                    elapsedMs = elapsedMs,
                    stageTimingsSummary = result.timings.formatSummary(),
                    modelName = "${model.name} (${result.size}×${result.size})"
                )
            } catch (cancelled: BonsaiPipeline.Cancelled) {
                throw CancellationException(cancelled.message ?: "Bonsai image generation cancelled.", cancelled)
            } finally {
                cancelHandle?.dispose()
                if (activePipeline === pipeline) {
                    activePipeline = null
                }
                NativeBreadcrumbStore.markIdle(appContext)
            }
        }
    }

    fun startHd512AddonDownload(targetDir: File, hfToken: String? = null) {
        if (hdDownloadJob?.isActive == true) return
        hdDownloadJob = addonScope.launch {
            _hdDownloadState.value = BonsaiHdDownloadState(
                isDownloading = true,
                progress = 0.01f,
                label = "Preparing 512×512 HD download…"
            )
            try {
                targetDir.mkdirs()
                val artifacts = BonsaiCatalog.HD_512_ARTIFACTS
                val totalBytes = artifacts.sumOf { it.expectedSizeBytes }
                var completedBytes = 0L

                for (artifact in artifacts) {
                    val dest = File(targetDir, artifact.fileName)
                    if (dest.isFile && dest.length() == artifact.expectedSizeBytes) {
                        completedBytes += artifact.expectedSizeBytes
                        continue
                    }
                    val part = File(targetDir, "${artifact.fileName}.part")
                    val existingPart = if (part.isFile) part.length() else 0L
                    val reqBuilder = Request.Builder().url(artifact.downloadUrl)
                    if (!hfToken.isNullOrBlank()) {
                        reqBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
                    }
                    if (existingPart in 1 until artifact.expectedSizeBytes) {
                        reqBuilder.header("Range", "bytes=$existingPart-")
                    }

                    val call = httpClient.newCall(reqBuilder.build())
                    val cancelHandle = coroutineContext[kotlinx.coroutines.Job]?.let { job ->
                        val signal = kotlinx.coroutines.Job(job)
                        val h = signal.invokeOnCompletion { cause ->
                            if (cause != null) {
                                try { call.cancel() } catch (_: Throwable) {}
                            }
                        }
                        kotlinx.coroutines.DisposableHandle {
                            h.dispose()
                            signal.complete()
                        }
                    }
                    try {
                        call.execute().use { resp ->
                            if (!resp.isSuccessful && resp.code != 206) {
                                throw IllegalStateException("Download failed for ${artifact.fileName} (HTTP ${resp.code})")
                            }
                            val body = resp.body
                            val append = resp.code == 206 && existingPart > 0L
                            var fileDownloaded = if (append) existingPart else 0L
                            var lastEmitMs = 0L
                            java.io.BufferedOutputStream(FileOutputStream(part, append), 128 * 1024).use { out ->
                                body.byteStream().use { input ->
                                    val buf = ByteArray(1024 * 128)
                                    var read = input.read(buf)
                                    while (read >= 0) {
                                        if (!isActive) throw CancellationException("Download cancelled")
                                        out.write(buf, 0, read)
                                        fileDownloaded += read
                                        val nowMs = System.currentTimeMillis()
                                        if (nowMs - lastEmitMs >= 150L) {
                                            lastEmitMs = nowMs
                                            val overall = (completedBytes + fileDownloaded).toFloat() / totalBytes.toFloat()
                                            _hdDownloadState.value = BonsaiHdDownloadState(
                                                isDownloading = true,
                                                progress = overall.coerceIn(0.01f, 0.99f),
                                                label = "Downloading ${artifact.fileName} (${fileDownloaded / (1024 * 1024)} / ${artifact.expectedSizeBytes / (1024 * 1024)} MiB)"
                                            )
                                        }
                                        read = input.read(buf)
                                    }
                                }
                            }
                        }
                    } finally {
                        cancelHandle?.dispose()
                    }
                    if (!part.renameTo(dest)) {
                        part.copyTo(dest, overwrite = true)
                        part.delete()
                    }
                    completedBytes += dest.length()
                }

                _hdDownloadState.value = BonsaiHdDownloadState(isDownloading = false, progress = 1f)
                _hdRevision.value++
            } catch (e: CancellationException) {
                _hdDownloadState.value = BonsaiHdDownloadState(isDownloading = false, progress = 0f, errorMessage = null)
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "512x512 HD download failed", t)
                _hdDownloadState.value = BonsaiHdDownloadState(
                    isDownloading = false,
                    progress = 0f,
                    errorMessage = t.message ?: "512×512 download failed"
                )
            }
        }
    }

    fun cancelHd512Download() {
        hdDownloadJob?.cancel()
        hdDownloadJob = null
        _hdDownloadState.value = BonsaiHdDownloadState(isDownloading = false, progress = 0f)
    }

    fun deleteHd512Graphs(targetDir: File) {
        cancelHd512Download()
        BonsaiCatalog.OPTIONAL_512_FILES.forEach { name ->
            try { File(targetDir, name).delete() } catch (_: Throwable) {}
            try { File(targetDir, "$name.part").delete() } catch (_: Throwable) {}
        }
        _hdRevision.value++
    }

    private fun rgbToBitmap(rgb: ByteArray, width: Int, height: Int): Bitmap {
        val pixels = IntArray(width * height)
        var p = 0
        for (i in pixels.indices) {
            val r = rgb[p].toInt() and 0xFF
            val g = rgb[p + 1].toInt() and 0xFF
            val b = rgb[p + 2].toInt() and 0xFF
            pixels[i] = Color.rgb(r, g, b)
            p += 3
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    companion object {
        private const val TAG = "BonsaiImageGen"
        private const val ASSET_META = "bonsai/pipeline_meta.json"
        private const val ASSET_VOCAB = "bonsai/vocab.json"
        private const val ASSET_MERGES = "bonsai/merges.txt"
        private const val TOKENIZER_VOCAB_URL =
            "https://huggingface.co/litert-community/Bonsai-Image-ternary-4B/resolve/main/tokenizer/vocab.json?download=true"
        private const val TOKENIZER_MERGES_URL =
            "https://huggingface.co/litert-community/Bonsai-Image-ternary-4B/resolve/main/tokenizer/merges.txt?download=true"

        @Volatile
        private var INSTANCE: BonsaiImageGenerator? = null

        fun getInstance(context: Context): BonsaiImageGenerator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BonsaiImageGenerator(context.applicationContext).also { INSTANCE = it }
            }
        }

        fun isBusyIfInitialized(): Boolean {
            val existing = INSTANCE ?: return false
            return existing.genMutex.isLocked || existing.activePipeline != null
        }
    }
}
