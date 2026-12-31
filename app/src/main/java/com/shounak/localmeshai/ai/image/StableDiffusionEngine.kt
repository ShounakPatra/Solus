package com.shounak.localmeshai.ai.image

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.InitCrashGuard
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class SdSampleMethod(val nativeId: Int, val cliName: String, val displayName: String) {
    AUTO(0, "auto", "Auto"),
    LCM(1, "lcm", "LCM"),
    EULER_A(2, "euler_a", "Euler a"),
    EULER(3, "euler", "Euler"),
    DPM_PP_2M(4, "dpm++2m", "DPM++ 2M"),
    DDIM_TRAILING(5, "ddim_trailing", "DDIM Trailing"),
    TCD(6, "tcd", "TCD")
}

fun interface SdProgressCallback {
    fun onProgress(stage: String, step: Int, totalSteps: Int, elapsedSec: Float)
}

data class SdGenerationDefaults(
    val width: Int,
    val height: Int,
    val sampler: SdSampleMethod,
    val steps: Int,
    val minSteps: Int,
    val maxSteps: Int,
    val cfgScale: Float,
    val isLcm: Boolean
) {
    companion object {
        const val DEFAULT_SIZE = 512
        const val LCM_STEPS = 4
        const val LCM_MIN_STEPS = 1
        const val LCM_MAX_STEPS = 20
        const val LCM_CFG = 1.5f
        const val STANDARD_STEPS = 20
        const val STANDARD_MIN_STEPS = 1
        const val STANDARD_MAX_STEPS = 50
        const val STANDARD_CFG = 7.0f

        private val LCM_TOKEN_REGEX = Regex("(^|[^a-z0-9])lcm([^a-z0-9]|$)", RegexOption.IGNORE_CASE)

        fun isLcmModel(modelName: String, fileName: String = "", metadata: String = ""): Boolean {
            return LCM_TOKEN_REGEX.containsMatchIn(modelName) ||
                LCM_TOKEN_REGEX.containsMatchIn(fileName) ||
                LCM_TOKEN_REGEX.containsMatchIn(metadata)
        }

        fun forModel(modelName: String, fileName: String = "", metadata: String = ""): SdGenerationDefaults {
            val lcm = isLcmModel(modelName = modelName, fileName = fileName, metadata = metadata)
            return if (lcm) {
                SdGenerationDefaults(
                    width = DEFAULT_SIZE,
                    height = DEFAULT_SIZE,
                    sampler = SdSampleMethod.LCM,
                    steps = LCM_STEPS,
                    minSteps = LCM_MIN_STEPS,
                    maxSteps = LCM_MAX_STEPS,
                    cfgScale = LCM_CFG,
                    isLcm = true
                )
            } else {
                SdGenerationDefaults(
                    width = DEFAULT_SIZE,
                    height = DEFAULT_SIZE,
                    sampler = SdSampleMethod.EULER_A,
                    steps = STANDARD_STEPS,
                    minSteps = STANDARD_MIN_STEPS,
                    maxSteps = STANDARD_MAX_STEPS,
                    cfgScale = STANDARD_CFG,
                    isLcm = false
                )
            }
        }
    }
}

data class SdGenerationResult(
    val imagePath: String,
    val seed: Long,
    val elapsedMs: Long,
    val modelName: String,
    val width: Int,
    val height: Int,
    val steps: Int,
    val cfgScale: Float,
    val sampler: SdSampleMethod,
    val backend: String = "stable-diffusion.cpp CPU"
)

class StableDiffusionEngine private constructor(private val appContext: Context) {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val engineDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val sessionMutex = Mutex()
    private val activeCtxPtr = AtomicLong(0L)
    private val cancelFlag = AtomicBoolean(false)

    private var loadedModelId: String? = null
    private var loadedModelPath: String? = null
    private var loadedVaeTiling: Boolean = true

    private val _isSessionLoaded = MutableStateFlow(false)
    val isSessionLoaded: StateFlow<Boolean> = _isSessionLoaded.asStateFlow()

    suspend fun generate(
        modelId: String,
        modelName: String,
        modelPath: String,
        prompt: String,
        negativePrompt: String = "",
        width: Int = SdGenerationDefaults.DEFAULT_SIZE,
        height: Int = SdGenerationDefaults.DEFAULT_SIZE,
        steps: Int = 4,
        cfgScale: Float = 1.5f,
        sampleMethod: SdSampleMethod = SdSampleMethod.LCM,
        seed: Long = -1L,
        threads: Int = recommendedThreads(),
        vaeTiling: Boolean = true,
        beforeNativeInit: (suspend () -> Unit)? = null,
        onStageChanged: (String) -> Unit = {},
        onStepProgress: (stage: String, step: Int, totalSteps: Int, elapsedSec: Float) -> Unit = { _, _, _, _ -> },
        savePng: suspend (pngBytes: ByteArray, usedSeed: Long) -> String
    ): SdGenerationResult = withContext(engineDispatcher) {
        if (!isLibraryLoaded) {
            throw IllegalStateException("Native library libsolus_sd.so is unavailable on this device ABI.")
        }
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotBlank()) { "Prompt must not be blank." }

        val modelFile = File(modelPath)
        if (!modelPath.startsWith("/proc/self/fd/") && (!modelFile.exists() || !modelFile.canRead())) {
            throw IllegalStateException("Diffusion model file not found or unreadable: $modelPath")
        }

        if (InitCrashGuard.isModelBlocked(appContext, modelId)) {
            throw IllegalStateException(InitCrashGuard.blockedModelMessage())
        }

        // Stop before touching the native engine when this checkpoint family can never run here.
        val family = ImageModelFamilyDetector.detect(null, modelFile.name, modelName)
        family.unsupportedReason?.let { throw UnsupportedImageModelException("${modelName.ifBlank { modelFile.name }}: $it") }

        cancelFlag.set(false)
        val alignedW = alignDim(width)
        val alignedH = alignDim(height)
        val boundedThreads = threads.coerceIn(1, 6)
        val effectiveSeed = if (seed >= 0L) seed else nextRandomSeed()

        beforeNativeInit?.invoke()

        sessionMutex.withLock {
            if (cancelFlag.get()) throw kotlinx.coroutines.CancellationException("Cancelled")

            val availMb = DeviceUtils.getAvailableRamMb(appContext)
            if (availMb in 1L..1600L) {
                throw IllegalStateException(
                    "Low available RAM (${availMb} MB). Close background apps before running offline image diffusion."
                )
            }

            ensureInitializedLocked(
                modelId = modelId,
                modelPath = modelPath,
                threads = boundedThreads,
                vaeTiling = vaeTiling,
                onStageChanged = onStageChanged
            )

            if (cancelFlag.get()) throw kotlinx.coroutines.CancellationException("Cancelled")

            val ctxPtr = activeCtxPtr.get()
            if (ctxPtr == 0L) {
                throw IllegalStateException("Stable Diffusion native context is invalid.")
            }

            onStageChanged("Generating ${alignedW}x${alignedH} image...")
            val startedAt = System.currentTimeMillis()
            val rgbBytes = try {
                nativeGenerate(
                    ctxPtr = ctxPtr,
                    prompt = cleanPrompt,
                    negativePrompt = negativePrompt,
                    width = alignedW,
                    height = alignedH,
                    steps = steps.coerceIn(1, 50),
                    cfgScale = cfgScale.coerceAtLeast(0f),
                    sampleMethod = sampleMethod.nativeId,
                    seed = effectiveSeed,
                    callback = SdProgressCallback { stage, step, totalSteps, elapsedSec ->
                        onStepProgress(stage, step, totalSteps, elapsedSec)
                    }
                )
            } catch (oom: OutOfMemoryError) {
                releaseLocked()
                throw IllegalStateException("Device ran out of memory during image generation.", oom)
            }

            if (cancelFlag.get()) {
                throw kotlinx.coroutines.CancellationException("Cancelled")
            }

            if (rgbBytes == null) {
                throw IllegalStateException(
                    ImageGenerationDiagnostics.describeFailure(
                        nativeMessage = nativeGetLastError(),
                        family = family,
                        modelFileBytes = modelFile.length(),
                        availableRamMb = DeviceUtils.getAvailableRamMb(appContext),
                        width = alignedW,
                        height = alignedH
                    )
                )
            }

            val expectedRgbLen = alignedW * alignedH * 3
            if (rgbBytes.size != expectedRgbLen) {
                throw IllegalStateException(
                    "Unexpected pixel buffer size (${rgbBytes.size} bytes; expected $expectedRgbLen for ${alignedW}x${alignedH})."
                )
            }

            val pngBytes = rgbToPngBytes(rgbBytes, alignedW, alignedH)
            val savedPath = savePng(pngBytes, effectiveSeed)
            val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)

            SdGenerationResult(
                imagePath = savedPath,
                seed = effectiveSeed,
                elapsedMs = elapsedMs,
                modelName = modelName,
                width = alignedW,
                height = alignedH,
                steps = steps,
                cfgScale = cfgScale,
                sampler = sampleMethod
            )
        }
    }

    private fun ensureInitializedLocked(
        modelId: String,
        modelPath: String,
        threads: Int,
        vaeTiling: Boolean,
        onStageChanged: (String) -> Unit
    ) {
        val existingPtr = activeCtxPtr.get()
        if (existingPtr != 0L &&
            loadedModelId == modelId &&
            loadedModelPath == modelPath &&
            loadedVaeTiling == vaeTiling
        ) {
            return
        }

        if (existingPtr != 0L) {
            releaseLocked()
        }

        onStageChanged("Loading $modelId weights...")
        InitCrashGuard.markInitStarted(appContext, modelId, "StableDiffusion CPU")
        val companions = SdCompanionResolver.resolve(java.io.File(modelPath))
        val ptr = nativeInit(
            modelPath = modelPath,
            threads = threads,
            vaeTiling = vaeTiling,
            vaePath = companions.vae.orEmpty(),
            clipLPath = companions.clipL.orEmpty(),
            clipGPath = companions.clipG.orEmpty(),
            t5xxlPath = companions.t5xxl.orEmpty(),
            llmPath = companions.llm.orEmpty()
        )
        if (ptr == 0L) {
            InitCrashGuard.markInitFailed(appContext, modelId)
            val err = nativeGetLastError()?.takeIf { it.isNotBlank() }
                ?: "Failed to initialize Stable Diffusion model."
            throw IllegalStateException(SdModelRequirements.enrichInitError(err, "$modelId ${java.io.File(modelPath).name}"))
        }

        InitCrashGuard.markInitSucceeded(appContext, modelId)
        activeCtxPtr.set(ptr)
        loadedModelId = modelId
        loadedModelPath = modelPath
        loadedVaeTiling = vaeTiling
        _isSessionLoaded.value = true
    }

    fun cancelGeneration() {
        cancelFlag.set(true)
        val ptr = activeCtxPtr.get()
        if (ptr != 0L && isLibraryLoaded) {
            try {
                nativeCancel(ptr)
            } catch (_: Throwable) {}
        }
    }

    suspend fun unload() = withContext(engineDispatcher) {
        sessionMutex.withLock {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        val ptr = activeCtxPtr.getAndSet(0L)
        if (ptr != 0L && isLibraryLoaded) {
            runCatching { nativeRelease(ptr) }
                .onFailure { safeLogW("nativeRelease error: ${it.message}") }
        }
        loadedModelId = null
        loadedModelPath = null
        _isSessionLoaded.value = false
    }

    companion object {
        private const val TAG = "StableDiffusionEngine"

        var isLibraryLoaded: Boolean = false
            private set

        init {
            try {
                System.loadLibrary("solus_sd")
                isLibraryLoaded = true
                safeLogI("Successfully loaded native libsolus_sd.so")
            } catch (t: Throwable) {
                safeLogW("Native libsolus_sd.so not loaded: ${t.message}")
            }
        }

        @Volatile
        private var instance: StableDiffusionEngine? = null

        fun getInstance(context: Context): StableDiffusionEngine {
            return instance ?: synchronized(this) {
                instance ?: StableDiffusionEngine(context.applicationContext).also { instance = it }
            }
        }

        fun isBusyIfInitialized(): Boolean {
            val existing = instance ?: return false
            return existing.sessionMutex.isLocked
        }

        fun releaseIfInitialized() {
            val existing = instance ?: return
            existing.cancelGeneration()
            if (ModelRuntimeCoordinator.shutdownScope.coroutineContext[kotlinx.coroutines.Job]?.isActive == true) {
                ModelRuntimeCoordinator.shutdownScope.launch {
                    existing.unload()
                }
            }
        }

        fun recommendedThreads(): Int {
            val cores = Runtime.getRuntime().availableProcessors()
            return if (cores >= 8) 4 else (cores - 1).coerceIn(1, 4)
        }

        fun nextRandomSeed(): Long {
            return (System.nanoTime() and 0x7FFF_FFFFL).coerceAtLeast(1L)
        }

        @VisibleForTesting
        internal fun alignDim(dim: Int): Int {
            val clamped = dim.coerceIn(256, 1024)
            return ((clamped + 31) / 64 * 64).coerceIn(256, 1024)
        }

        private fun rgbToPngBytes(rgb: ByteArray, width: Int, height: Int): ByteArray {
            val pixelCount = width * height
            val pixels = IntArray(pixelCount)
            var srcIdx = 0
            for (i in 0 until pixelCount) {
                val r = rgb[srcIdx++].toInt() and 0xFF
                val g = rgb[srcIdx++].toInt() and 0xFF
                val b = rgb[srcIdx++].toInt() and 0xFF
                pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            return try {
                bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            } finally {
                bitmap.recycle()
            }
        }

        private fun safeLogI(msg: String) {
            try {
                Log.i(TAG, msg)
            } catch (_: Throwable) {}
        }

        private fun safeLogW(msg: String) {
            try {
                Log.w(TAG, msg)
            } catch (_: Throwable) {}
        }

        @JvmStatic
        external fun nativeInit(
            modelPath: String,
            threads: Int,
            vaeTiling: Boolean,
            vaePath: String,
            clipLPath: String,
            clipGPath: String,
            t5xxlPath: String,
            llmPath: String
        ): Long

        @JvmStatic
        external fun nativeGenerate(
            ctxPtr: Long,
            prompt: String,
            negativePrompt: String,
            width: Int,
            height: Int,
            steps: Int,
            cfgScale: Float,
            sampleMethod: Int,
            seed: Long,
            callback: SdProgressCallback?
        ): ByteArray?

        @JvmStatic
        external fun nativeCancel(ctxPtr: Long)

        @JvmStatic
        external fun nativeRelease(ctxPtr: Long)

        @JvmStatic
        external fun nativeGetLastError(): String?
    }
}
