@file:Suppress("DEPRECATION")
package com.shounak.localmeshai.ai

import com.shounak.localmeshai.ai.tools.ConversationToolSettings
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.genai.llminference.AudioModelOptions
import com.google.mediapipe.tasks.genai.llminference.GraphOptions
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import com.shounak.localmeshai.ai.ShutdownResult
import com.shounak.localmeshai.models.ArtifactSource
import com.shounak.localmeshai.models.ModelBundle
import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.models.ModelCapabilitySnapshot
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.utils.AppCacheCleaner
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AudioUtils
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.ErrorClassifier
import com.shounak.localmeshai.utils.InferenceBackend
import com.shounak.localmeshai.utils.InferenceTiming
import com.shounak.localmeshai.utils.InitCrashGuard
import com.shounak.localmeshai.utils.LiteRtRuntimeCache
import com.shounak.localmeshai.utils.ModelArtifactStorage
import com.shounak.localmeshai.utils.ModelDownloader
import com.shounak.localmeshai.utils.ModelOutputSanitizer
import com.shounak.localmeshai.utils.ModelSourceResolver
import com.shounak.localmeshai.utils.NativeBreadcrumbStore
import com.shounak.localmeshai.utils.NonGgufBundleInspector
import com.shounak.localmeshai.utils.StreamingResponsePublisher
import com.shounak.localmeshai.utils.ThinkingModeConfig
import com.shounak.localmeshai.utils.ThinkingTextUtils
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CancellationException as FutureCancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

data class VisionLabel(
    val label: String,
    val score: Float
)

class VisionInferenceManager(context: Context) {
    private val context: Context = context.applicationContext
    private var mediaPipeInference: LlmInference? = null
    private var liteRtEngine: Engine? = null
    private var liteRtConversation: Conversation? = null
    private val toolRecorder = com.shounak.localmeshai.ai.tools.ToolUseRecorder()
    @Volatile private var permissionChatId = ""
    /** Cards for LiteRT's automatic tool calling; runs on the SDK's worker thread (see LiteRtToolPermission). */
    private val liteRtAuthorizer = com.shounak.localmeshai.ai.tools.LiteRtToolPermission.blocking { toolName, argumentsJson ->
        com.shounak.localmeshai.ai.tools.ToolPermissionBroker.authorize(
            chatId = permissionChatId,
            toolName = toolName,
            argumentsJson = argumentsJson,
            askEnabled = AppSettings.getInstance(context).settings.value.askBeforeSensitiveTools,
            isPreApproved = { com.shounak.localmeshai.ai.tools.McpToolRegistry.isPreApproved(it) },
            endpointLookup = { tool, args -> com.shounak.localmeshai.ai.tools.McpToolRegistry.endpointForTool(tool, args) }
        )
    }
    private var toolsDisabledForLoad = false
    private var retryToolsNextTurn = false
    @Volatile private var documentSearchDocumentIds: Set<String> = emptySet()
    private var requestsSinceLoad = 0
    private var warmupMs = 0L
    @Volatile private var lastConversationPrefilled = false
    private var runtimeThreads = 0
    @Volatile private var activeModelDisplayName: String = ""
    @Volatile private var activeModelFormatName: String = ""
    private data class LiteRtLoadSpec(val path: String, val id: String, val backend: InferenceBackend,
        val supportsAudio: Boolean, val contextTokens: Int?)
    private var liteRtLoadSpec: LiteRtLoadSpec? = null
    private var visionEncoderLoaded = false
    private var audioEncoderLoaded = false
    private var seededMemoryPrefix: String? = null

    fun needsMediaEncoders(vision: Boolean, audio: Boolean): Boolean = runtime == RuntimeKind.LiteRtLm &&
        ((vision && !visionEncoderLoaded) || (audio && modelSupportsAudioInput && !audioEncoderLoaded))

    /**
     * Called under the same runtime/IO gate as inference; the caller restores saved history afterward.
     * This reload runs inside the timed request, so it skips the warm-up turn and preface prefill: the
     * request that follows pays the same one-time costs, and the caller rebuilds the conversation when
     * there is history to restore.
     */
    fun prepareMediaEncoders(vision: Boolean, audio: Boolean, thinkingPreference: Boolean? = null) {
        require(!audio || modelSupportsAudioInput) { "This runtime could not initialize the model's audio encoder." }
        if (!needsMediaEncoders(vision, audio)) return
        check(!isBeingClosed) { "The model is being closed" }
        stopRequested = false // A previous stopped turn must not cancel this new initialization.
        thinkingPreference?.let { initialThinkingPreference = it }
        val reloadStart = TtftLog.now()
        val spec = checkNotNull(liteRtLoadSpec)
        val enableVision = vision || visionEncoderLoaded
        val enableAudio = audio || audioEncoderLoaded
        val audioAvailable = spec.supportsAudio && modelSupportsAudioInput
        liteRtConversation?.close()
        liteRtConversation = null
        liteRtEngine?.closeIfInitialized()
        liteRtEngine = null
        liteRtCacheDir?.let { LiteRtRuntimeCache.release(context, it) }
        liteRtCacheDir = null
        runtime = RuntimeKind.None
        requestsSinceLoad = 0
        warmupMs = 0
        try {
            initializeLiteRtLm(spec.path, spec.id, spec.backend, audioAvailable, spec.contextTokens,
                enableVisionEncoder = enableVision, enableAudioEncoder = enableAudio, warmStart = false)
        } catch (failure: Exception) {
            val pref = AppSettings.getInstance(context).settings.value.llamaBackendPreference
            if (failure is CancellationException || stopRequested || isBeingClosed || liteRtEngine != null ||
                (spec.backend != InferenceBackend.LITERT_GPU && spec.backend != InferenceBackend.LITERT_NPU) ||
                pref !in listOf("AUTO", "NPU", "GPU", "VULKAN")) throw failure
            liteRtCacheDir?.let { LiteRtRuntimeCache.release(context, it) }
            liteRtCacheDir = null
            if (spec.backend == InferenceBackend.LITERT_NPU) {
                Log.w(TAG, "NPU reload with media encoders failed; trying GPU/CPU fallback", failure)
                if (DeviceUtils.supportsLiteRtLmGpu() && !RuntimeSpeedTuner.isGpuVetoed(context, spec.id, spec.path)) {
                    try {
                        initializeLiteRtLm(spec.path, spec.id, InferenceBackend.LITERT_GPU, audioAvailable, spec.contextTokens,
                            enableVisionEncoder = enableVision, enableAudioEncoder = enableAudio, warmStart = false)
                        activeBackendDisplayName = "LiteRT-LM GPU"
                    } catch (gpuFailure: Exception) {
                        if (gpuFailure is CancellationException || stopRequested || isBeingClosed) throw gpuFailure
                        RuntimeSpeedTuner.recordGpuFailure(context, spec.id, spec.path)
                        liteRtCacheDir?.let { LiteRtRuntimeCache.release(context, it) }
                        liteRtCacheDir = null
                        Log.w(TAG, "GPU reload fallback failed after NPU failure; falling back to CPU", gpuFailure)
                        initializeLiteRtLm(spec.path, spec.id, InferenceBackend.LITERT_CPU, audioAvailable, spec.contextTokens,
                            enableVisionEncoder = enableVision, enableAudioEncoder = enableAudio, warmStart = false)
                        activeBackendDisplayName = "LiteRT-LM CPU"
                    }
                } else {
                    initializeLiteRtLm(spec.path, spec.id, InferenceBackend.LITERT_CPU, audioAvailable, spec.contextTokens,
                        enableVisionEncoder = enableVision, enableAudioEncoder = enableAudio, warmStart = false)
                    activeBackendDisplayName = "LiteRT-LM CPU"
                }
            } else {
                RuntimeSpeedTuner.recordGpuFailure(context, spec.id, spec.path)
                Log.w(TAG, "GPU reload with media encoders failed; GPU is now vetoed for this model file and it runs on CPU", failure)
                initializeLiteRtLm(spec.path, spec.id, InferenceBackend.LITERT_CPU, audioAvailable, spec.contextTokens,
                    enableVisionEncoder = enableVision, enableAudioEncoder = enableAudio, warmStart = false)
                activeBackendDisplayName = "LiteRT-LM CPU"
            }
        }
        TtftLog.d("vision media-encoder reload ms=${TtftLog.elapsedMs(reloadStart)} vision=$enableVision audio=$enableAudio " +
            "backend=${activeBackendDisplayName.ifBlank { spec.backend.name }} (engine recreated inside the request)")
        require(!audio || audioEncoderLoaded) { "This runtime could not initialize the model's audio encoder." }
    }
    @Volatile private var conversationToolSettings: ConversationToolSettings? = null
    val needsToolSettingsRefresh: Boolean
        get() = retryToolsNextTurn || (runtime == RuntimeKind.LiteRtLm) && conversationToolSettings?.requiresRefresh(
            ConversationToolSettings.from(AppSettings.getInstance(context).settings.value)
        ) == true

    private var conversationHasTools = false
    private var completedLiteRtTurns = 0
    private var conversationBaseConfig: ConversationConfig? = null
    private var lastToolsRequestId = ""
    fun toolsUsedForRequest(requestId: String): List<com.shounak.localmeshai.ai.tools.ToolUse> =
        if (runtime == RuntimeKind.LiteRtLm && requestId == lastToolsRequestId) toolRecorder.snapshot() else emptyList()

    private var liteRtCacheDir: File? = null
    private var llamaCppEngine: LlamaCppEngine? = null
    private var profileModelId: String = ""
    private fun profileSampling(): LlamaSamplingParams {
        val profile = com.shounak.localmeshai.features.WorkspacePreferences.get(context).profile(profileModelId)
        val appData = com.shounak.localmeshai.utils.AppSettings.getInstance(context).settings.value
        val maxTokens = if (appData.defaultMaxLength > 0) appData.defaultMaxLength else 1024
        return LlamaSamplingParams(
            temperature = profile.temperature ?: appData.defaultTemperature,
            topP = profile.topP ?: appData.defaultTopP,
            topK = profile.topK ?: appData.defaultTopK,
            maxTokens = maxTokens
        )
    }

    @Volatile private var currentGgufBundle: ModelBundle? = null
    private var currentGgufModelPath: String = ""
    private var currentGgufThreads: Int = 4
    private var currentGgufPrefillThreads: Int = 4

    /**
     * Applies updated CPU thread count immediately to an active llama.cpp GGUF context.
     * Note: multimodal projector (`mtmd`) threads are fixed at init time and update on reload.
     */
    fun updateCpuThreads(nThreads: Int, nThreadsBatch: Int = nThreads): Boolean {
        val eff = nThreads.coerceIn(1, maxOf(1, Runtime.getRuntime().availableProcessors()))
        val effBatch = nThreadsBatch.coerceIn(1, maxOf(1, Runtime.getRuntime().availableProcessors()))
        runtimeThreads = eff
        currentGgufThreads = eff
        currentGgufPrefillThreads = effBatch
        return llamaCppEngine?.setThreads(eff, effBatch) == true
    }
    private var currentGgufContext: Int = 2048
    private var currentGgufBatch: Int = 512
    private var currentGgufUbatch: Int = 256
    private var currentGgufVerifiedSha: String = ""
    private var currentGgufExpectedBytes: Long = 0L
    @Volatile private var runtime = RuntimeKind.None
    private var portableMediaEngine: PortableMediaEngine? = null
    val generatedImage: File? get() = portableMediaEngine?.generatedImage
    private var activeModelLease: AutoCloseable? = null
    private val runtimeContextCapacity = RuntimeContextCapacity()
    val runtimeCapabilities: ModelCapabilitySnapshot?
        get() = if (!isReady) null else configuredCapabilities?.let { snapshot ->
            val resolvedTemplate = snapshot.capabilities.chatTemplate
                ?: llamaCppEngine?.getMetadata()?.chatTemplate?.takeIf { it.isNotBlank() }
            snapshot.copy(initializedContextTokens = runtimeContextCapacity.tokens, capabilities = snapshot.capabilities.copy(
                chatTemplate = resolvedTemplate,
                supportsVision = snapshot.capabilities.supportsVision && (runtime != RuntimeKind.LlamaCpp || llamaCppEngine?.supportsVision() == true),
                supportsAudio = modelSupportsAudioInput
            ))
        }
    val isReady: Boolean get() = when (runtime) {
        RuntimeKind.LiteRtLm -> liteRtConversation != null
        RuntimeKind.MediaPipeVision -> mediaPipeInference != null
        RuntimeKind.LlamaCpp -> llamaCppEngine?.isInitialized == true
        RuntimeKind.PortableMedia -> portableMediaEngine != null
        RuntimeKind.None -> false
    }
    @Volatile private var activeMediaPipeSession: LlmInferenceSession? = null
    @Volatile private var activeMediaPipeFuture: Future<String>? = null
    @Volatile private var activeMediaPipeCallbackDone: CountDownLatch? = null
    @Volatile private var stopRequested = false
    @Volatile private var activeLiteRtAdapter: LiteRtStreamAdapter? = null
    @Volatile private var lastLiteRtSnapshot: StructuredResponseSnapshot? = null
    var activeBackendDisplayName: String = ""
        private set
    /**
     * Set to true by [close] before it destroys any native resource.
     * [streamMediaPipeVision]'s finally block checks this flag before
     * calling session.close() — if [close] has already claimed and closed
     * the session, the finally block skips it, preventing a double-free
     * native crash (SIGSEGV/SIGABRT) when the user taps Stop then
     * immediately switches tabs or loads a new model.
     */
    @Volatile private var isBeingClosed = false
    @Volatile private var modelSupportsAudioInput = false
    @Volatile private var configuredCapabilities: ModelCapabilitySnapshot? = null
    /**
     * The `enable_thinking` value the live LiteRT-LM conversation was created with, or null when it
     * carries no thinking context or fallback omitted it.
     */
    @Volatile private var liteRtConversationThinking: Boolean? = null
    /** The user's Think preference when the engine loads, so the first conversation already matches it. */
    @Volatile private var initialThinkingPreference = false
    /** False for loads that run inside a request: skip the warm-up turn and preface prefill there. */
    @Volatile private var warmStartLoad = true
    /** True once the live conversation has been sent a message; a fresh one can be reused instead of rebuilt. */
    @Volatile private var liteRtConversationUsed = false
    private var conversationToolChars = 0

    companion object {
        private const val TAG = "VisionInferenceManager"
        private const val DEFAULT_IMAGE_PROMPT = "Describe the image"
        private const val MAX_RESPONSE_TOKENS = 2048
        private const val MEDIA_PIPE_MAX_TOP_K = 200
        private const val DEFAULT_VISION_TEMPERATURE = 0.7f
        private const val RETRY_VISION_TEMPERATURE = 0.2f
    }

    suspend fun initialize(
        modelPath: String,
        modelId: String = "",
        modelName: String = "",
        modelSize: String = "",
        supportsAudioInput: Boolean = false,
        allowUnsafeOverride: Boolean = false,
        contextWindowTokens: Int? = null,
        bundle: ModelBundle? = null,
        initialThinkingPreference: Boolean = false,
        warmStart: Boolean = true
    ) = withContext(Dispatchers.IO) {
        profileModelId = modelId.ifBlank { bundle?.id ?: File(modelPath).nameWithoutExtension }
        val configuredContextWindow = contextWindowTokens

        val file = if (bundle != null && bundle.isStorageImport) null else File(modelPath)
        if (file != null) {
            if (!file.exists()) {
                throw IllegalArgumentException("Image model file not found.")
            }
        }

        val effectiveId = modelId.ifBlank { bundle?.id ?: file?.nameWithoutExtension.orEmpty() }
        val effectiveName = modelName.ifBlank { bundle?.displayName ?: file?.nameWithoutExtension.orEmpty() }
        val shutdownResult = close()
        activeModelDisplayName = effectiveName.ifBlank { effectiveId }
        if (shutdownResult is ShutdownResult.Failed) {
            throw IllegalStateException("Cannot initialize model: previous engine failed to shut down cleanly (${shutdownResult.error.message})", shutdownResult.error)
        }
        com.shounak.localmeshai.data.StartupCoordinator.getInstance(context).awaitCrashGuardChecked()
        var modelLease: AutoCloseable? = file?.let { com.shounak.localmeshai.utils.ModelArtifactStorage.leaseArtifact(it) }
        activeModelLease = modelLease
        try {
            com.shounak.localmeshai.utils.CacheCleanupCoordinator.getInstance(context)
                .requestCleanup(com.shounak.localmeshai.utils.CleanupReason.DeferredReaderCompletion)
            this@VisionInferenceManager.initialThinkingPreference = initialThinkingPreference
            this@VisionInferenceManager.warmStartLoad = warmStart
            configuredCapabilities = ModelCapabilitySnapshot(
                effectiveId,
                ModelCapabilitySnapshot.revision(bundle, modelPath),
                bundle?.capabilities ?: file?.takeIf {
                    NonGgufBundleInspector.detectFormat(it) in setOf(ModelFormat.LiteRtLm, ModelFormat.MediaPipeTask)
                }?.let { NonGgufBundleInspector.inspectFile(it).capabilities } ?: ModelCapabilities(supportsVision = true, supportsAudio = supportsAudioInput)
            )
        val audioInputAvailable = bundle?.capabilities?.supportsAudio ?: supportsAudioInput
        modelSupportsAudioInput = audioInputAvailable
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        stopRequested = false
        isBeingClosed = false   // Reset after close() so initialize() starts clean
        requestsSinceLoad = 0
        warmupMs = 0
        runtimeThreads = RuntimeExecutionPolicy.resolve(context, effectiveId).cpuThreads

        val detectedFormat = bundle?.format ?: file?.let { NonGgufBundleInspector.detectFormat(it) }
        val isGguf = detectedFormat == ModelFormat.GGUF
        val effectivePath = file?.absolutePath
            ?: (bundle?.mainArtifacts?.firstOrNull()?.source as? ArtifactSource.AppManaged)?.path
            ?: bundle?.let {
                val lease = ModelSourceResolver.resolve(context, it)
                modelLease = lease
                activeModelLease = lease
                lease.paths.firstOrNull()
            }
        val effectiveFile: File? = effectivePath?.let { File(it) }
        when {
            isGguf -> {
                val appSettings = AppSettings.getInstance(context)
                val pref = appSettings.settings.value.llamaBackendPreference.uppercase()
                val profile = GgufExecutionProfile.resolve(
                    modelId = effectiveId,
                    context = context,
                    modelNameOrId = effectiveName.ifBlank { effectiveId },
                    modelSize = modelSize,
                    customContextTokens = configuredContextWindow,
                    backendPreference = pref
                )
                val companionSummary = if (bundle != null) {
                    "${bundle.mainArtifacts.size}_parts_${bundle.projectorArtifact?.displayName.orEmpty()}"
                } else ""
                val verifiedSha = if (bundle != null) {
                    GgufGpuValidator.resolveArtifactFingerprint(
                        context = context,
                        bundle = bundle,
                        isCancelled = { stopRequested }
                    )
                } else {
                    GgufGpuValidator.resolveModelSha256(
                        modelPath = file!!.absolutePath,
                        modelId = effectiveId,
                        context = context,
                        isCancelled = { stopRequested }
                    )
                }
                val requestedBackend = when (pref) {
                    "VULKAN", "GPU", "NPU" -> LlamaBackend.VULKAN
                    "CPU" -> LlamaBackend.CPU
                    else -> null
                }
                val decision = GgufBackendPolicy.selectBackend(
                    context = context,
                    modelSha256 = verifiedSha,
                    threads = profile.decodeThreads,
                    contextWindow = profile.contextTokens,
                    nBatch = profile.batchTokens,
                    nUbatch = profile.microBatchTokens,
                    prefillThreads = profile.prefillThreads,
                    requestedBackend = requestedBackend,
                    companionSummary = companionSummary
                )
                var engine = LlamaCppEngine(context)
                var selectedBackend = decision.selectedBackend
                if (!allowUnsafeOverride) {
                    val (ramOk, ramReason) = DeviceUtils.checkAvailableRamForModel(
                        context = context,
                        modelPath = file?.absolutePath ?: modelPath,
                        modelSize = modelSize,
                        bundle = bundle,
                        format = ModelFormat.GGUF
                    )
                    if (!ramOk) {
                        throw IllegalStateException(ramReason)
                    }
                }
                activeModelFormatName = "GGUF"
                fun initializeCandidate() {
                  NativeBreadcrumbStore.withBreadcrumb(
                      context = context,
                      lastAction = if (selectedBackend == LlamaBackend.VULKAN) "gguf_vulkan_load" else "gguf_cpu_load",
                      activeModelName = activeModelDisplayName,
                      modelFormat = "GGUF",
                      activeBackend = selectedBackend.displayName,
                      contextWindow = profile.contextTokens
                  ) {
                  initializeGgufEngine(engine) {
                    if (bundle != null) {
                        engine.initializeBundle(
                            context = context,
                            bundle = bundle,
                            threads = profile.decodeThreads,
                            prefillThreads = profile.prefillThreads,
                            contextWindow = profile.contextTokens,
                            nBatch = profile.batchTokens,
                            nUbatch = profile.microBatchTokens,
                            backend = selectedBackend,
                            nGpuLayers = if (selectedBackend == LlamaBackend.VULKAN) 99 else 0
                        )
                    } else {
                        engine.initialize(
                            modelPath = file!!.absolutePath,
                            threads = profile.decodeThreads,
                            prefillThreads = profile.prefillThreads,
                            contextWindow = profile.contextTokens,
                            nBatch = profile.batchTokens,
                            nUbatch = profile.microBatchTokens,
                            backend = selectedBackend,
                            nGpuLayers = if (selectedBackend == LlamaBackend.VULKAN) 99 else 0
                        )
                    }
                  }
                  warmupMs = RuntimeWarmup.gguf(context, engine)
                  }
                }
                try { initializeCandidate() }
                catch (failure: Throwable) {
                    engine.close()
                    if (failure is CancellationException || stopRequested || selectedBackend != LlamaBackend.VULKAN) throw failure
                    selectedBackend = LlamaBackend.CPU
                    engine = LlamaCppEngine(context)
                    try { initializeCandidate() } catch (cpuFailure: Throwable) { engine.close(); throw cpuFailure }
                }
                llamaCppEngine = engine
                currentGgufBundle = bundle
                currentGgufModelPath = bundle?.mainArtifacts?.firstOrNull()?.source?.location ?: file?.absolutePath.orEmpty()
                currentGgufThreads = profile.decodeThreads
                runtimeThreads = profile.decodeThreads
                Log.i(TAG, "GGUF vision engine ready warmupMs=$warmupMs threads=$runtimeThreads")
                currentGgufPrefillThreads = profile.prefillThreads
                currentGgufContext = engine.actualConfiguration?.contextWindow?.takeIf { it > 0 } ?: profile.contextTokens
                runtimeContextCapacity.initialize(currentGgufContext) { Unit }
                currentGgufBatch = profile.batchTokens
                currentGgufUbatch = profile.microBatchTokens
                currentGgufVerifiedSha = verifiedSha
                currentGgufExpectedBytes = bundle?.totalSizeBytes ?: file?.length() ?: 0L
                runtime = RuntimeKind.LlamaCpp
                activeBackendDisplayName = if (engine.activeBackend == LlamaBackend.VULKAN) "GGUF Vulkan GPU" else "GGUF CPU"
                modelSupportsAudioInput = engine.getMetadata()?.supportsAudio == true
            }
            detectedFormat == ModelFormat.LiteRtLm -> {
                val resolvedModelPath = effectiveFile?.absolutePath ?: modelPath
                val modelIdForLiteRt = modelId.ifBlank { bundle?.id ?: effectiveFile?.nameWithoutExtension.orEmpty() }
                val appSettings = AppSettings.getInstance(context)
                val globalPref = appSettings.settings.value.llamaBackendPreference.uppercase()
                val routing = LiteRtBackendRouter.resolveForModel(
                    context = context,
                    modelId = modelIdForLiteRt,
                    modelPath = resolvedModelPath,
                    detectedFormat = detectedFormat,
                    configuredContextWindow = configuredContextWindow,
                    globalOrOverridePreference = globalPref,
                    capabilities = configuredCapabilities?.capabilities,
                    bundle = bundle
                )
                routing.nativeInfo?.let { native ->
                    configuredCapabilities = configuredCapabilities?.let { snap ->
                        snap.copy(
                            capabilities = snap.capabilities.copy(
                                supportedBackends = native.supportedBackends.ifEmpty { snap.capabilities.supportedBackends },
                                npuBrand = native.npuBrand ?: snap.capabilities.npuBrand,
                                npuSocName = native.socName ?: snap.capabilities.npuSocName,
                                hasSpeculativeDecodingSupport = snap.capabilities.hasSpeculativeDecodingSupport || native.hasSpeculativeDecodingSupport
                            )
                        )
                    }
                }
                val npuSnapshot = routing.npuSnapshot
                val pref = routing.effectivePreference
                val blockedAutoLoad = InitCrashGuard.isModelBlocked(context, modelIdForLiteRt)
                val inferenceBackend = if (blockedAutoLoad && pref == "AUTO") {
                    InferenceBackend.LITERT_CPU
                } else {
                    routing.backend
                }
                if (InitCrashGuard.isModelBlocked(context, modelIdForLiteRt) && (!allowUnsafeOverride || !InitCrashGuard.isRetryAuthorized(context, modelIdForLiteRt))) {
                    throw IllegalStateException(InitCrashGuard.blockedModelMessage())
                }
                // Only an authorised Try Anyway reaches here; keep the GPU tune unless the recorded crash was a GPU attempt.
                if (blockedAutoLoad && InitCrashGuard.blockedCrashMayHaveUsedGpu(context, modelIdForLiteRt)) {
                    RuntimeSpeedTuner.recordGpuFailure(context, modelIdForLiteRt, resolvedModelPath)
                }
                if (!allowUnsafeOverride) {
                    val (ramOk, ramReason) = DeviceUtils.checkAvailableRamForModel(
                        context = context,
                        modelPath = resolvedModelPath,
                        modelSize = modelSize,
                        bundle = bundle,
                        format = ModelFormat.LiteRtLm,
                        isNpuBackend = inferenceBackend == InferenceBackend.LITERT_NPU
                    )
                    if (!ramOk) {
                        throw IllegalStateException(ramReason)
                    }
                }
                if (!allowUnsafeOverride && inferenceBackend == InferenceBackend.LITERT_GPU) {
                    val (allowed, reason) = DeviceUtils.canInitializeLiteRtLm(
                        context = context,
                        modelId = modelIdForLiteRt,
                        modelName = effectiveName,
                        modelSize = modelSize,
                        isVision = true,
                        fileName = effectiveFile?.name.orEmpty(),
                        backendLabel = "LiteRT-LM multimodal",
                        supportsAudioInput = audioInputAvailable,
                        modelFilePath = resolvedModelPath
                    )
                    if (!allowed) {
                        throw IllegalStateException(reason)
                    }
                }
                var loadedBackend = inferenceBackend
                val allowAutoFallback = pref in setOf("AUTO", "NPU", "GPU", "VULKAN")
                try {
                    initializeLiteRtLm(resolvedModelPath, modelIdForLiteRt, loadedBackend, audioInputAvailable, configuredContextWindow)
                } catch (failure: Exception) {
                    if (failure is CancellationException || stopRequested || isBeingClosed || liteRtEngine != null) throw failure
                    if (loadedBackend == InferenceBackend.LITERT_NPU && (pref == "AUTO" || pref == "NPU")) {
                        Log.w(TAG, "Vision LiteRT-LM NPU init failed; falling back to GPU -> CPU", failure)
                        val gpuSafe = DeviceUtils.supportsLiteRtLmGpu() &&
                            !InitCrashGuard.isBackendBlacklisted(context, modelIdForLiteRt, InitCrashGuard.BACKEND_GPU) &&
                            !RuntimeSpeedTuner.isGpuVetoed(context, modelIdForLiteRt, resolvedModelPath) &&
                            !InitCrashGuard.blockedCrashMayHaveUsedGpu(context, modelIdForLiteRt)
                        InitCrashGuard.recordBackendDemotion(
                            context = context,
                            modelId = modelIdForLiteRt,
                            failedBackend = InitCrashGuard.BACKEND_NPU,
                            gpuSafe = gpuSafe,
                            fromNativeCrash = false
                        )
                        liteRtCacheDir?.let { LiteRtRuntimeCache.release(context, it) }
                        liteRtCacheDir = null
                        val nextBackend = if (gpuSafe) InferenceBackend.LITERT_GPU else InferenceBackend.LITERT_CPU
                        loadedBackend = nextBackend
                        warmupMs = 0
                        try {
                            initializeLiteRtLm(resolvedModelPath, modelIdForLiteRt, loadedBackend, audioInputAvailable, configuredContextWindow)
                        } catch (gpuOrCpuFailure: Exception) {
                            if (gpuOrCpuFailure is CancellationException || stopRequested || isBeingClosed || liteRtEngine != null ||
                                loadedBackend != InferenceBackend.LITERT_GPU) throw gpuOrCpuFailure
                            RuntimeSpeedTuner.recordGpuFailure(context, modelIdForLiteRt, resolvedModelPath)
                            InitCrashGuard.recordBackendDemotion(
                                context = context,
                                modelId = modelIdForLiteRt,
                                failedBackend = InitCrashGuard.BACKEND_GPU,
                                gpuSafe = false,
                                fromNativeCrash = false
                            )
                            liteRtCacheDir?.let { LiteRtRuntimeCache.release(context, it) }
                            liteRtCacheDir = null
                            loadedBackend = InferenceBackend.LITERT_CPU
                            warmupMs = 0
                            initializeLiteRtLm(resolvedModelPath, modelIdForLiteRt, loadedBackend, audioInputAvailable, configuredContextWindow)
                        }
                    } else if (inferenceBackend == InferenceBackend.LITERT_GPU && allowAutoFallback) {
                        if (pref == "AUTO") {
                            RuntimeSpeedTuner.recordGpuFailure(context, modelIdForLiteRt, resolvedModelPath)
                            InitCrashGuard.recordBackendDemotion(
                                context = context,
                                modelId = modelIdForLiteRt,
                                failedBackend = InitCrashGuard.BACKEND_GPU,
                                gpuSafe = false,
                                fromNativeCrash = false
                            )
                        }
                        liteRtCacheDir?.let { LiteRtRuntimeCache.release(context, it) }
                        liteRtCacheDir = null
                        loadedBackend = InferenceBackend.LITERT_CPU
                        warmupMs = 0
                        Log.w(TAG, "Vision LiteRT-LM GPU failed (pref=$pref); falling back to CPU", failure)
                        initializeLiteRtLm(resolvedModelPath, modelIdForLiteRt, loadedBackend, audioInputAvailable, configuredContextWindow)
                    } else {
                        throw failure
                    }
                }
                activeBackendDisplayName = when (loadedBackend) {
                    InferenceBackend.LITERT_NPU -> npuSnapshot.primaryBadgeLabel
                    InferenceBackend.LITERT_GPU -> "LiteRT-LM GPU"
                    else -> "LiteRT-LM CPU"
                }
                // AUTO picks GPU only from a Tune speed receipt that measured GPU faster and has no GPU veto.
                TtftLog.d("vision backend pref=$pref selected=$inferenceBackend loaded=$loadedBackend " +
                    "blockedAutoLoad=$blockedAutoLoad threads=$runtimeThreads warmStart=$warmStartLoad " +
                    "initialThinkingPreference=$initialThinkingPreference")
            }
            detectedFormat?.isPortable == true -> {
                val primary = requireNotNull(effectiveFile) { "Portable media requires an app-managed model bundle" }
                val root = com.shounak.localmeshai.utils.PortableModelProfile.root(primary)
                val mediaCaps = com.shounak.localmeshai.utils.PortableModelBundle.inspect(primary, detectedFormat,
                    root.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(root).invariantSeparatorsPath }, primary.relativeTo(root).invariantSeparatorsPath)
                com.shounak.localmeshai.utils.PortableModelBundle.runtimeRestriction(primary, detectedFormat,
                    root.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(root).invariantSeparatorsPath })?.let { error(it.reason) }
                activeModelLease = modelLease ?: ModelArtifactStorage.leaseArtifact(primary)
                if (InitCrashGuard.isModelBlocked(context, effectiveId)) throw IllegalStateException(InitCrashGuard.blockedModelMessage())
                if (!allowUnsafeOverride) {
                    val (ramOk, ramReason) = DeviceUtils.checkAvailableRamForModel(
                        context = context,
                        modelPath = primary.absolutePath,
                        modelSize = modelSize,
                        bundle = bundle,
                        format = detectedFormat
                    )
                    if (!ramOk) {
                        throw IllegalStateException(ramReason)
                    }
                }
                InitCrashGuard.markInitStarted(context, effectiveId)
                portableMediaEngine = try { PortableMediaEngine.open(context, primary, detectedFormat) }
                    catch (failure: Throwable) {
                        if (failure !is CancellationException && !stopRequested && !isBeingClosed) {
                            InitCrashGuard.markInitFailed(context, effectiveId)
                        }
                        throw failure
                    }
                InitCrashGuard.markInitSucceeded(context,effectiveId)
                configuredCapabilities = configuredCapabilities?.copy(capabilities = mediaCaps)
                modelSupportsAudioInput = mediaCaps.supportsAudio
                runtime = RuntimeKind.PortableMedia
                activeBackendDisplayName = "${detectedFormat.backendLabel} ${mediaCaps.task.id} CPU"
            }
            detectedFormat == ModelFormat.MediaPipeTask -> {
                val resolvedModelPath = effectiveFile?.absolutePath ?: modelPath
                if (!allowUnsafeOverride) {
                    val (ramOk, ramReason) = DeviceUtils.checkAvailableRamForModel(
                        context = context,
                        modelPath = resolvedModelPath,
                        modelSize = modelSize,
                        bundle = bundle,
                        format = ModelFormat.MediaPipeTask
                    )
                    if (!ramOk) {
                        throw IllegalStateException(ramReason)
                    }
                }
                val mpBackendPref = AppSettings.getInstance(context).settings.value.llamaBackendPreference
                activeBackendDisplayName = initializeMediaPipeVision(
                    resolvedModelPath,
                    audioInputAvailable,
                    configuredContextWindow,
                    mpBackendPref
                )
            }
            else -> {
                throw IllegalArgumentException("Unsupported vision model format. Solus multimodal models require GGUF, LiteRT (.litertlm), or MediaPipe (.task) bundles.")
            }
        }
        activeModelLease = modelLease ?: activeModelLease ?: effectiveFile?.let { ModelArtifactStorage.leaseArtifact(it) }
        } catch (t: Throwable) {
            runtimeContextCapacity.clear()
            val cleanup = close()
            if (cleanup is ShutdownResult.Failed && cleanup.error !== t) t.addSuppressed(cleanup.error)
            throw t
        }
    }

    /**
     * Streaming ask. Emits partial text to [onUpdate] as the model produces it.
     * Returns a typed [InferenceExecutionResult] with metrics and terminal status.
     */
    suspend fun askStreaming(
        bitmap: Bitmap?,
        question: String,
        audioFile: File? = null,
        audioBytes: ByteArray? = null,
        thinkingMode: Boolean = false,
        preparedImageFile: File? = null,
        requestId: String = "",
        sessionId: String = "",
        timing: InferenceTiming? = null,
        isRetry: Boolean = false,
        onProgress: ((RequestProgress) -> Unit)? = null,
        onSnapshot: ((StructuredResponseSnapshot) -> Unit)? = null,
        messages: List<Pair<String, String>>? = null,
        multiTurnImageFiles: Map<Int, File> = emptyMap(),
        multiTurnAudioFiles: Map<Int, File> = emptyMap(),
        extraImageFiles: List<File> = emptyList(),
        memoryContext: String = "",
        documentSearchDocumentIds: Set<String> = emptySet(),
        onUpdate: (String) -> Unit
    ): InferenceExecutionResult = withContext(Dispatchers.IO) {
        this@VisionInferenceManager.documentSearchDocumentIds = documentSearchDocumentIds.toSet()
        stopRequested = false
        permissionChatId = sessionId
        lastLiteRtSnapshot = null
        val prompt = question
        val responseController = InferenceResponseController(
            thinkingMode = true,
            rawUserText = prompt,
            requestId = requestId,
            initialAttemptId = 1
        )
        val publisher = StreamingResponsePublisher(
            scope = this,
            transform = { rawSnapshot -> responseController.formatSnapshot(rawSnapshot) },
            finalTransform = { rawSnapshot -> responseController.formatSnapshot(rawSnapshot) },
            snapshotProvider = { responseController.snapshot() },
            publishSnapshot = onSnapshot,
            publish = onUpdate
        )
        var currentAttemptId = 1
        val effectiveOnUpdate: (String) -> Unit = { delta ->
            if (delta.isNotEmpty()) {
                responseController.appendDelta(delta, reqId = requestId, attemptId = currentAttemptId)
                if (!responseController.isStructuredMode) {
                    publisher.appendDelta(delta)
                }
            }
        }

        onProgress?.invoke(RequestProgress.ProcessingPrompt)

        val decodedBitmap = if (bitmap == null && preparedImageFile != null && preparedImageFile.exists()) {
            runCatching { BitmapFactory.decodeFile(preparedImageFile.absolutePath) }.getOrNull()
        } else null
        val effectiveBitmap = bitmap ?: decodedBitmap

        var lastGeneratedTokens: Int? = null
        val effectiveContextWindow = runtimeContextCapacity.tokens ?: when (runtime) {
            RuntimeKind.LlamaCpp -> currentGgufContext
            else -> 4096
        }
        var budgetedPrompt = prompt
        var budgetedMessages = messages
        if (runtime == RuntimeKind.LlamaCpp || runtime == RuntimeKind.MediaPipeVision) {
            val sampling = profileSampling()
            val msgsToCheck = if (runtime == RuntimeKind.LlamaCpp) messages else null
            when (val budget = PortableHistoryBudget.enforce(
                contextWindow = effectiveContextWindow,
                requestedOutputTokens = sampling.maxTokens,
                messages = msgsToCheck,
                prompt = prompt
            )) {
                is PortableHistoryBudget.BudgetResult.ExceedsContextLimit -> {
                    timing?.endGeneration()
                    return@withContext InferenceExecutionResult(
                        text = "",
                        status = RequestTerminalStatus.Failed,
                        error = budget.warningMessage,
                        requestId = requestId,
                        attemptId = currentAttemptId,
                        isRecoverableError = true
                    )
                }
                is PortableHistoryBudget.BudgetResult.Fit -> {
                    budgetedPrompt = budget.prompt
                    budgetedMessages = budget.messages
                }
            }
        } else if (runtime == RuntimeKind.LiteRtLm) {
            val kvBefore = runCatching { liteRtConversation?.getTokenCount() ?: 0 }.getOrDefault(0).coerceAtLeast(0)
            val hasImage = effectiveBitmap != null || preparedImageFile != null
            val imageCount = (if (hasImage) 1 else 0) + extraImageFiles
                .distinctBy { it.absolutePath }
                .take(2)
                .count { it.isFile && it.absolutePath != preparedImageFile?.absolutePath }
            val hasAudio = audioFile != null || audioBytes?.isNotEmpty() == true
            val mediaReserve = imageCount * 512 + if (hasAudio) 512 else 0
            val requestedOut = com.shounak.localmeshai.utils.AppSettings.getInstance(context).settings.value.defaultMaxLength
                .takeIf { it > 0 } ?: 1024
            // Reserve extra headroom on >=1k contexts so nearly-full sessions (e.g. 3801/4k)
            // reset up front instead of paying a slow prefill that overflows inside LiteRT-LM and retries.
            val liteRtMinReserve = if (effectiveContextWindow >= 1024) 256 else PortableHistoryBudget.MIN_OUTPUT_RESERVE
            var budget = PortableHistoryBudget.enforce(
                contextWindow = effectiveContextWindow,
                requestedOutputTokens = requestedOut,
                messages = null,
                prompt = prompt,
                priorSessionTokens = kvBefore + mediaReserve,
                minOutputReserve = liteRtMinReserve
            )
            if (budget is PortableHistoryBudget.BudgetResult.ExceedsContextLimit && kvBefore > 0) {
                val freshBudget = PortableHistoryBudget.enforce(
                    contextWindow = effectiveContextWindow,
                    requestedOutputTokens = requestedOut,
                    messages = null,
                    prompt = prompt,
                    priorSessionTokens = mediaReserve,
                    minOutputReserve = liteRtMinReserve
                )
                if (freshBudget is PortableHistoryBudget.BudgetResult.Fit) {
                    Log.i(TAG, "LiteRT-LM vision KV cache near full ($kvBefore/$effectiveContextWindow, mediaReserve=$mediaReserve); resetting conversation up front to avoid overflow retry")
                    resetConversation(thinkingMode = thinkingMode, initialMessages = null)
                    budget = freshBudget
                }
            }
            when (budget) {
                is PortableHistoryBudget.BudgetResult.ExceedsContextLimit -> {
                    timing?.endGeneration()
                    return@withContext InferenceExecutionResult(
                        text = "",
                        status = RequestTerminalStatus.Failed,
                        error = budget.warningMessage,
                        requestId = requestId,
                        attemptId = currentAttemptId,
                        isRecoverableError = true
                    )
                }
                is PortableHistoryBudget.BudgetResult.Fit -> {
                    budgetedPrompt = budget.prompt
                }
            }
        }

        val hasCurrentImage = effectiveBitmap != null || preparedImageFile != null
        val currentExtraImages = extraImageFiles.distinctBy { it.absolutePath }.take(2).count { it.isFile }
        val hasCurrentAudio = audioFile != null || audioBytes?.isNotEmpty() == true
        val priorGgufMediaCount = if (runtime == RuntimeKind.LlamaCpp && !hasCurrentImage && !hasCurrentAudio) {
            (if (multiTurnImageFiles.isNotEmpty()) 1 else 0) + (if (multiTurnAudioFiles.isNotEmpty()) 1 else 0)
        } else 0
        val deadlineMediaCount = (if (hasCurrentImage) 1 else 0) + currentExtraImages + (if (hasCurrentAudio) 1 else 0) + priorGgufMediaCount
        val promptDeadline = PromptDeadline.forPrompt(budgetedPrompt.length, mediaCount = deadlineMediaCount)
        val reportProgress: (RequestProgress) -> Unit = {
            promptDeadline.onProgress(it)
            onProgress?.invoke(it)
        }
        toolRecorder.onProgress = { reportProgress(RequestProgress.UsingTools) }
        if (runtime == RuntimeKind.LiteRtLm && toolsDisabledForLoad) reportProgress(RequestProgress.RetryingWithoutTools)
        try {
            val rawResponse = promptDeadline.run(::cancelGeneration,
                onTimeout = { onProgress?.invoke(RequestProgress.StoppingAfterTimeout) }
            ) { when (runtime) {
                RuntimeKind.PortableMedia -> {
                    // This runtime exposes only a completed answer, not a prefill boundary.
                    NativeBreadcrumbStore.record(
                        context = context,
                        lastAction = "portable_media_generate",
                        activeModelName = activeModelDisplayName,
                        modelFormat = activeModelFormatName.ifBlank { "ONNX" },
                        activeBackend = activeBackendDisplayName.ifBlank { "CPU" },
                        contextWindow = effectiveContextWindow
                    )
                    reportProgress(RequestProgress.Generating)
                    val answer = requireNotNull(portableMediaEngine).generate(effectiveBitmap, audioFile, budgetedPrompt, thinkingMode)
                    if (stopRequested) throw CancellationException("Generation cancelled")
                    if (answer.isNotEmpty()) { timing?.recordFirstToken(); timing?.recordChunk(answer) }
                    effectiveOnUpdate(answer)
                    answer
                }
                RuntimeKind.LiteRtLm -> {
                    NativeBreadcrumbStore.record(
                        context = context,
                        lastAction = "litert_vision_generate",
                        activeModelName = activeModelDisplayName,
                        modelFormat = "LiteRT",
                        activeBackend = activeBackendDisplayName,
                        contextWindow = effectiveContextWindow
                    )
                    streamLiteRtLmVision(
                        bitmap = bitmap,
                        prompt = budgetedPrompt,
                        audioFile = audioFile,
                        audioBytes = audioBytes,
                        thinkingMode = thinkingMode,
                        preparedImageFile = preparedImageFile,
                        extraImageFiles = extraImageFiles,
                        requestId = requestId,
                        timing = timing,
                        onProgress = reportProgress,
                        onTokensGenerated = { lastGeneratedTokens = it },
                        onAttemptChanged = { currentAttemptId = it; lastGeneratedTokens = null; timing?.beginAttempt() },
                        responseSnapshot = publisher::rawText,
                        publisher = publisher,
                        responseController = responseController,
                        onUpdate = effectiveOnUpdate
                    )
                }
                RuntimeKind.MediaPipeVision -> {
                    NativeBreadcrumbStore.record(
                        context = context,
                        lastAction = "mediapipe_vision_generate",
                        activeModelName = activeModelDisplayName,
                        modelFormat = "LiteRT",
                        activeBackend = activeBackendDisplayName,
                        contextWindow = effectiveContextWindow
                    )
                    val mpFallbackBitmap = effectiveBitmap ?: extraImageFiles.firstOrNull { it.isFile }?.let { file ->
                        runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                    }
                    val firstOutput = streamMediaPipeVision(
                        bitmap = mpFallbackBitmap,
                        prompt = budgetedPrompt,
                        audioFile = audioFile,
                        audioBytes = audioBytes,
                        timing = timing,
                        onProgress = reportProgress,
                        onTokensGenerated = { lastGeneratedTokens = it },
                        responseSnapshot = publisher::rawText,
                        onUpdate = effectiveOnUpdate
                    )
                    val cleanedFirst = ModelOutputSanitizer.clean(firstOutput)
                    val visibleFirst = ThinkingTextUtils.finalResponseOrReasoning(cleanedFirst, allowReasoningFallback = true)
                    if (!stopRequested && !isBeingClosed && visibleFirst.isBlank() && responseController.getFinalAnswer().isBlank()) {
                        Log.w(TAG, "MediaPipeVision returned empty response on attempt 1; retrying once")
                        currentAttemptId = 2
                        lastGeneratedTokens = null
                        timing?.beginAttempt()
                        responseController.beginAttempt(2)
                        publisher.beginAttempt(2)
                        streamMediaPipeVision(
                            bitmap = mpFallbackBitmap,
                            prompt = budgetedPrompt,
                            audioFile = audioFile,
                            audioBytes = audioBytes,
                            temperatureOverride = RETRY_VISION_TEMPERATURE,
                            seedSalt = 1,
                            timing = timing,
                            onProgress = reportProgress,
                            onTokensGenerated = { lastGeneratedTokens = it },
                            responseSnapshot = publisher::rawText,
                            onUpdate = effectiveOnUpdate
                        )
                    } else {
                        firstOutput
                    }
                }
                RuntimeKind.LlamaCpp -> {
                    val isVulkan = llamaCppEngine?.activeBackend == LlamaBackend.VULKAN
                    NativeBreadcrumbStore.record(
                        context = context,
                        lastAction = if (isVulkan) "gguf_vulkan_prefill" else "gguf_cpu_prefill",
                        activeModelName = activeModelDisplayName,
                        modelFormat = "GGUF",
                        activeBackend = activeBackendDisplayName.ifBlank { if (isVulkan) "Vulkan GPU" else "CPU" },
                        contextWindow = effectiveContextWindow
                    )
                    streamLlamaCppVision(
                        bitmap = effectiveBitmap,
                        prompt = budgetedPrompt,
                        messages = budgetedMessages.orEmpty(),
                        multiTurnImageFiles = multiTurnImageFiles,
                        multiTurnAudioFiles = multiTurnAudioFiles,
                        extraImageFiles = extraImageFiles,
                        thinkingMode = thinkingMode,
                        requestId = requestId,
                        audioFile = audioFile,
                        audioBytes = audioBytes,
                        timing = timing,
                        onProgress = reportProgress,
                        onTokensGenerated = { lastGeneratedTokens = it },
                        responseController = responseController,
                        publisher = publisher,
                        responseSnapshot = publisher::rawText,
                        onUpdate = effectiveOnUpdate,
                        onAttemptChanged = { currentAttemptId = it; lastGeneratedTokens = null; timing?.beginAttempt() }
                    )
                }
                RuntimeKind.None -> throw IllegalStateException("Choose and initialise a multimodal model first.")
            } }
            responseController.finish(recoverUnclosedOnCompletion = !stopRequested)
            val rawReasoning = if (runtime == RuntimeKind.LiteRtLm) {
                lastLiteRtSnapshot?.reasoningText.orEmpty().ifBlank { responseController.getReasoningText() }
            } else {
                responseController.getReasoningText()
            }
            val controllerAnswer = responseController.getFinalAnswer()
            val cleanResponse = when {
                runtime == RuntimeKind.LiteRtLm -> ModelOutputSanitizer.clean(rawResponse).ifBlank { controllerAnswer }
                controllerAnswer.isNotBlank() -> controllerAnswer
                rawResponse.isNotBlank() -> {
                    val sanitized = ModelOutputSanitizer.clean(rawResponse)
                    ThinkingTextUtils.finalResponseOrReasoning(sanitized, allowReasoningFallback = false)
                }
                else -> ""
            }
            val finalized = ResponseFinalizer.finalize(
                requestId = requestId,
                attemptId = currentAttemptId,
                rawAnswer = cleanResponse,
                rawReasoning = rawReasoning,
                isStopped = stopRequested,
                acceptedAnswerFallback = responseController.acceptedAnswerText(),
                acceptedReasoningFallback = responseController.acceptedReasoningText(),
                thinkingMode = thinkingMode
            )
            val finalFormatted = responseController.formatFinal(finalized.answerText, finalized.reasoningText)
            publisher.finishExplicit(finalFormatted)
            timing?.endGeneration()
            val totalTokens = lastGeneratedTokens ?: maxOf(1, Math.round((finalized.answerText.length + rawReasoning.length) / 3.8).toInt())
            val metrics = timing?.buildMetrics(
                requestId = requestId,
                sessionId = sessionId,
                attempt = currentAttemptId,
                generatedTokens = totalTokens,
                isTokenCountEstimated = true
            )
            finalized.toExecutionResult(metrics)
        } catch (exception: kotlinx.coroutines.CancellationException) {
            responseController.finish(recoverUnclosedOnCompletion = false)
            val acceptedAnswer = responseController.getFinalAnswer()
            val rawReasoning = responseController.getReasoningText()
            timing?.endGeneration()
            val finalized = ResponseFinalizer.finalize(
                requestId = requestId,
                attemptId = currentAttemptId,
                rawAnswer = acceptedAnswer,
                rawReasoning = rawReasoning,
                isStopped = true,
                acceptedAnswerFallback = responseController.acceptedAnswerText(),
                acceptedReasoningFallback = responseController.acceptedReasoningText(),
                thinkingMode = thinkingMode
            )
            val finalFormatted = responseController.formatFinal(finalized.answerText, finalized.reasoningText)
            publisher.finishExplicit(finalFormatted)
            val partialTokens = lastGeneratedTokens ?: maxOf(1, Math.round(finalFormatted.length / 3.8).toInt())
            val metrics = timing?.buildMetrics(
                requestId = requestId,
                sessionId = sessionId,
                attempt = currentAttemptId,
                generatedTokens = partialTokens,
                isTokenCountEstimated = true
            )
            finalized.toExecutionResult(metrics)
        } catch (t: Throwable) {
            responseController.finish(recoverUnclosedOnCompletion = false)
            val acceptedAnswer = responseController.getFinalAnswer()
            val rawReasoning = responseController.getReasoningText()
            timing?.endGeneration()
            val lowerErr = t.message.orEmpty().lowercase(java.util.Locale.US)
            val isContextLimit = t is ContextCapacityException ||
                (t is LlamaExecutionException && t.category == LlamaFailureCategory.ContextCapacityExceeded) ||
                lowerErr.contains("input token ids are too long") ||
                lowerErr.contains("exceeding the maximum number of tokens") ||
                lowerErr.contains("maximum number of tokens allowed") ||
                (lowerErr.contains("status code: 3") && lowerErr.contains("token"))
            if (isContextLimit && runtime == RuntimeKind.LiteRtLm && !stopRequested) {
                runCatching { resetConversation(thinkingMode = thinkingMode, initialMessages = null) }
            }
            val isRecoverable = isContextLimit || ErrorClassifier.isRecoverableInlineError(t, t.message)
            val effectiveError = if (isContextLimit) {
                ContextCapacityException(
                    effectiveContextWindow,
                    0,
                    PortableHistoryBudget.formatContextLimitWarning(effectiveContextWindow)
                )
            } else t
            val finalized = ResponseFinalizer.finalize(
                requestId = requestId,
                attemptId = currentAttemptId,
                rawAnswer = acceptedAnswer,
                rawReasoning = rawReasoning,
                isStopped = stopRequested && t !is PromptTimeoutException,
                sdkError = if (stopRequested && t !is PromptTimeoutException) null else effectiveError,
                acceptedAnswerFallback = responseController.acceptedAnswerText(),
                acceptedReasoningFallback = responseController.acceptedReasoningText(),
                thinkingMode = thinkingMode
            )
            val finalFormatted = responseController.formatFinal(finalized.answerText, finalized.reasoningText)
            publisher.finishExplicit(finalFormatted)
            val partialTokens = lastGeneratedTokens ?: maxOf(1, Math.round(finalFormatted.length / 3.8).toInt())
            val metrics = timing?.buildMetrics(
                requestId = requestId,
                sessionId = sessionId,
                attempt = currentAttemptId,
                generatedTokens = partialTokens,
                isTokenCountEstimated = true
            )
            finalized.toExecutionResult(metrics).copy(isRecoverableError = isRecoverable)
        } finally {
            toolRecorder.onProgress = null
            this@VisionInferenceManager.documentSearchDocumentIds = emptySet()
            NativeBreadcrumbStore.markIdle(context)
            if (decodedBitmap != null && decodedBitmap != bitmap) {
                try { decodedBitmap.recycle() } catch (_: Throwable) {}
            }
        }
    }

    suspend fun classify(bitmap: Bitmap): List<VisionLabel> = withContext(Dispatchers.IO) {
        emptyList()
    }

    /** Retain failed initializations too: native cleanup may require an app restart. */
    internal fun initializeGgufEngine(engine: LlamaCppEngine, initialize: () -> Unit) {
        llamaCppEngine = engine
        initialize()
    }

    fun close(): ShutdownResult {
        val wasMediaPipeVision = runtime == RuntimeKind.MediaPipeVision
        isBeingClosed = true
        cancelGeneration()
        var closeError: Throwable? = null
        if (portableMediaEngine != null) {
            try { portableMediaEngine?.close(); portableMediaEngine = null }
            catch (failure: Throwable) { closeError = failure }
        }

        val sessionToClose = activeMediaPipeSession
        val callbackDone = activeMediaPipeCallbackDone
        if (wasMediaPipeVision) {
            Log.w(TAG, "MediaPipe vision native runtime cannot be safely closed without process restart")
            if (closeError == null) {
                closeError = IllegalStateException("MediaPipe vision native runtime cannot be safely closed without process restart")
            }
        } else if (sessionToClose != null) {
            if (waitForCallbackToReturn(callbackDone)) {
                try {
                    sessionToClose.close()
                    activeMediaPipeSession = null
                    activeMediaPipeCallbackDone = null
                } catch (t: Throwable) {
                    if (closeError == null) closeError = t
                }
            } else {
                Log.w(TAG, "MediaPipe callback did not return before timeout during close")
                if (closeError == null) {
                    closeError = IllegalStateException("MediaPipe callback timed out during close")
                }
            }
        }

        if (!wasMediaPipeVision && mediaPipeInference != null) {
            if (closeError != null) {
                isBeingClosed = false
                return ShutdownResult.Failed(closeError)
            }
            try {
                mediaPipeInference?.close()
                mediaPipeInference = null
            } catch (t: Throwable) {
                closeError = t
            }
        }

        if (liteRtConversation != null) {
            try {
                liteRtConversation?.close()
                liteRtConversation = null
            } catch (t: Throwable) {
                if (closeError == null) closeError = t
            }
        }

        if (liteRtEngine != null) {
            if (closeError != null) {
                isBeingClosed = false
                return ShutdownResult.Failed(closeError)
            }
            try {
                liteRtEngine?.closeIfInitialized()
                liteRtEngine = null
            } catch (t: Throwable) {
                closeError = t
            }
        }

        if (llamaCppEngine != null) {
            try {
                llamaCppEngine?.close()
                llamaCppEngine = null
            } catch (t: Throwable) {
                if (closeError == null) closeError = t
            }
        }

        if (closeError != null) {
            isBeingClosed = false
            return ShutdownResult.Failed(closeError)
        }

        currentGgufBundle = null
        currentGgufModelPath = ""
        currentGgufVerifiedSha = ""

        LiteRtRuntimeCache.release(context, liteRtCacheDir)
        liteRtCacheDir = null

        try {
            activeModelLease?.close()
            activeModelLease = null
        } catch (t: Throwable) {
            isBeingClosed = false
            return ShutdownResult.Failed(t)
        }

        runtimeContextCapacity.clear()
        runtime = RuntimeKind.None
        activeBackendDisplayName = ""
        activeModelDisplayName = ""
        activeModelFormatName = ""
        configuredCapabilities = null
        liteRtConversationThinking = null
        isBeingClosed = false
        com.shounak.localmeshai.utils.CacheCleanupCoordinator.getInstance(context)
            .requestCleanup(com.shounak.localmeshai.utils.CleanupReason.DeferredReaderCompletion)

        return ShutdownResult.Success
    }

    fun cancelGeneration() {
        stopRequested = true
        // A pending permission card must not keep a LiteRT tool callback blocked after Stop.
        com.shounak.localmeshai.ai.tools.ToolPermissionBroker.cancelAll()
        portableMediaEngine?.stop()
        runCatching { llamaCppEngine?.stop() }.onFailure { error ->
            Log.w(TAG, "Native stop failed; shutdown will retain ownership until close succeeds", error)
        }
        activeLiteRtAdapter?.cancel(liteRtConversation)
        try { liteRtConversation?.cancelProcess() } catch (_: Throwable) {}
        val session = activeMediaPipeSession
        if (session != null) {
            try { session.cancelGenerateResponseAsync() } catch (_: Throwable) {}
        }
        val future = activeMediaPipeFuture
        activeMediaPipeFuture = null
        try { future?.cancel(true) } catch (_: Throwable) {}
        activeMediaPipeCallbackDone?.countDown()
    }

    fun resetConversation(
        thinkingMode: Boolean = false,
        initialMessages: List<Message>? = null
    ) {
        if (retryToolsNextTurn) { retryToolsNextTurn = false; toolsDisabledForLoad = false }
        if (runtime != RuntimeKind.LiteRtLm) return
        val engine = liteRtEngine ?: return
        stopRequested = false
        val previousConversation = liteRtConversation
        liteRtConversation = null
        runCatching { previousConversation?.close() }.onFailure { t ->
            Log.w(TAG, "LiteRT-LM vision conversation close during reset failed", t)
        }
        val extraCtx = ThinkingModeConfig.liteRtExtraContext(thinkingMode)

        val configuredMaxTokens = com.shounak.localmeshai.utils.AppSettings.getInstance(context).settings.value.defaultMaxLength
            .takeIf { it > 0 }
        val config = if (!initialMessages.isNullOrEmpty() || extraCtx.isNotEmpty() || configuredMaxTokens != null) {
            ConversationConfig(
                initialMessages = initialMessages.orEmpty(),
                extraContext = extraCtx,
                maxOutputToken = configuredMaxTokens
            )
        } else null
        liteRtConversationThinking = thinkingMode
        val resetStart = TtftLog.now()
        liteRtConversation = createLiteRtConversation(config)
        TtftLog.d("vision conversation.reset ms=${TtftLog.elapsedMs(resetStart)} history=${initialMessages?.size ?: 0} " +
            "thinking=$liteRtConversationThinking (history is re-prefilled on the next send)")
    }

    /**
     * True when the live conversation has never been sent a message and already matches [requestedThinking]
     * and the current tool settings, so with no history to restore it can serve the turn as is.
     */
    fun canReuseFreshConversation(requestedThinking: Boolean, restorationHistoryEmpty: Boolean): Boolean =
        LiteRtConversationReuse.canSkipReset(
            conversationAlive = runtime == RuntimeKind.LiteRtLm && liteRtConversation != null,
            conversationUsed = liteRtConversationUsed,
            restorationHistoryEmpty = restorationHistoryEmpty,
            thinkingMatches = !needsResetForThinkingMode(requestedThinking),
            toolSettingsCurrent = !needsToolSettingsRefresh
        )

    /**
     * True when the live LiteRT-LM conversation was created with a different thinking setting than [requested].
     */
    fun needsResetForThinkingMode(requested: Boolean): Boolean =
        runtime == RuntimeKind.LiteRtLm && liteRtConversationThinking != requested

    /**
     * [prefillPreface] prefills the preface (system turn and tool declarations) while the conversation is
     * created, so a load outside a request takes that cost off the first token. Only used when tools are
     * attached, since without them the preface is a handful of tokens.
     */
    private fun createLiteRtConversation(base: ConversationConfig?, prefillPreface: Boolean = false): Conversation {
        val createStart = TtftLog.now()
        val profile = com.shounak.localmeshai.features.WorkspacePreferences.get(context).profile(profileModelId)
        val appData = AppSettings.getInstance(context).settings.value
        val hasCustomSampling = profile.temperature != null || profile.topP != null || profile.topK != null
        val samplerConfig = if (hasCustomSampling && base?.samplerConfig == null) {
            SamplerConfig(
                topK = (profile.topK ?: appData.defaultTopK).coerceAtLeast(1),
                topP = (profile.topP ?: appData.defaultTopP).toDouble().coerceIn(0.01, 1.0),
                temperature = (profile.temperature ?: appData.defaultTemperature).toDouble().coerceIn(0.0, 2.0)
            )
        } else {
            base?.samplerConfig
        }
        val speculativeConfig = if (configuredCapabilities?.capabilities?.hasSpeculativeDecodingSupport == true) {
            base?.speculativeDecodingConfig ?: SpeculativeDecodingConfig(SpeculativeDecodingMode.ADAPTIVE)
        } else {
            base?.speculativeDecodingConfig
        }
        val enrichedBase = (base ?: ConversationConfig()).copy(
            samplerConfig = samplerConfig,
            speculativeDecodingConfig = speculativeConfig
        )
        val configBase = LiteRtThinkingConfig.apply(enrichedBase, liteRtConversationThinking)
        seededMemoryPrefix = null
        val engine = checkNotNull(liteRtEngine)
        val settings = ConversationToolSettings.from(AppSettings.getInstance(context).settings.value)
        if (conversationToolSettings?.requiresRefresh(settings) == true) toolsDisabledForLoad = false
        conversationToolSettings = settings
        conversationBaseConfig = configBase
        completedLiteRtTurns = 0
        conversationHasTools = false
        conversationToolChars = 0
        lastConversationPrefilled = false
        liteRtConversationUsed = false
        toolRecorder.clear()
        if (!toolsDisabledForLoad && settings.enabled) {
            try {
                val tools = com.shounak.localmeshai.ai.tools.LocalTools
                    .forConversation(context, settings = settings, documentIds = { documentSearchDocumentIds }, permissionGated = true,
                        bridgeAuthorizer = com.shounak.localmeshai.ai.tools.ToolBridgeAuthorizer.create(context) { permissionChatId }) { stopRequested || isBeingClosed }
                val providers = tools.map { com.google.ai.edge.litertlm.tool(toolRecorder.recording(it, liteRtAuthorizer)) }
                if (providers.isNotEmpty()) {
                    val config = com.shounak.localmeshai.ai.tools.LocalTools.conversationConfig(configBase, providers)
                    val toolChars = tools.sumOf { it.getToolDescriptionJsonString().length }
                    val initResult = createLiteRtConversationWithOptionalPrefill(
                        engine = engine,
                        config = config,
                        prefill = prefillPreface,
                        thinkingFallback = liteRtConversationThinking,
                        tag = TAG,
                        shouldCancel = { stopRequested || isBeingClosed }
                    )
                    return initResult.conversation.also {
                        conversationHasTools = true
                        conversationToolChars = toolChars
                        lastConversationPrefilled = initResult.prefacePrefilled
                        TtftLog.d("vision conversation.create ms=${TtftLog.elapsedMs(createStart)} tools=${tools.size} " +
                            "toolChars=$toolChars history=${base?.initialMessages?.size ?: 0} thinking=$liteRtConversationThinking " +
                            "prefillPreface=${initResult.prefacePrefilled}")
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException || stopRequested || isBeingClosed) throw failure
                toolsDisabledForLoad = true
                retryToolsNextTurn = true
                Log.w(TAG, "Vision tools unavailable; using ordinary conversation", failure)
            }
        }
        val initResult = createLiteRtConversationWithOptionalPrefill(
            engine = engine,
            config = configBase,
            prefill = prefillPreface,
            thinkingFallback = liteRtConversationThinking,
            tag = TAG,
            shouldCancel = { stopRequested || isBeingClosed }
        )
        return initResult.conversation.also {
            lastConversationPrefilled = initResult.prefacePrefilled
            TtftLog.d("vision conversation.create ms=${TtftLog.elapsedMs(createStart)} tools=0 " +
                "history=${base?.initialMessages?.size ?: 0} thinking=$liteRtConversationThinking prefillPreface=${initResult.prefacePrefilled}")
        }
    }

    private fun createLiteRtConversationSafely(engine: Engine, config: ConversationConfig): Conversation {
        return createLiteRtConversationSafely(engine, config, TAG) { stopRequested || isBeingClosed }
    }

    private fun initializeLiteRtLm(
        modelPath: String,
        modelId: String,
        inferenceBackend: InferenceBackend,
        supportsAudioInput: Boolean = false,
        contextWindowTokens: Int? = null,
        enableVisionEncoder: Boolean = false,
        enableAudioEncoder: Boolean = false,
        warmStart: Boolean = warmStartLoad
    ) {
        val engineStart = TtftLog.now()
        val guardBackend = when (inferenceBackend) {
            InferenceBackend.LITERT_NPU -> InitCrashGuard.BACKEND_NPU
            InferenceBackend.LITERT_GPU -> InitCrashGuard.BACKEND_GPU
            else -> InitCrashGuard.BACKEND_CPU
        }
        InitCrashGuard.markBackendInitStarted(context, modelId, guardBackend)
        try {
            Engine.setNativeMinLogSeverity(LogSeverity.WARNING)
        } catch (_: Throwable) {
        }
        var engine: Engine? = null
        val prevInitPrio = runCatching { android.os.Process.getThreadPriority(android.os.Process.myTid()) }.getOrNull()
        try {
            try { android.os.Process.setThreadPriority(-4) } catch (_: Throwable) {}
            val executionPolicy = RuntimeExecutionPolicy.resolve(context, modelId)
            val liteRtThreads = RuntimeExecutionPolicy.liteRtCpuThreads(executionPolicy)
            val backend = when (inferenceBackend) {
                InferenceBackend.LITERT_NPU -> Backend.NPU(context.applicationInfo.nativeLibraryDir.orEmpty())
                InferenceBackend.LITERT_GPU -> Backend.GPU()
                InferenceBackend.LITERT_CPU,
                InferenceBackend.MEDIAPIPE -> Backend.CPU(liteRtThreads)
            }
            runtimeThreads = if (backend is Backend.CPU) liteRtThreads else 0
            val runtimeCacheDir = LiteRtRuntimeCache.prepare(context, modelId, inferenceBackend, modelPath)
            liteRtCacheDir = runtimeCacheDir
            val speculativeConfig = if (configuredCapabilities?.capabilities?.hasSpeculativeDecodingSupport == true) {
                SpeculativeDecodingConfig(SpeculativeDecodingMode.ADAPTIVE)
            } else {
                null
            }

            val requestedMaxTokens = (contextWindowTokens ?: 4096).coerceIn(2048, 8192)
            val paramsEstimate = DeviceUtils.estimateModelParametersB(activeModelDisplayName.ifBlank { modelId }, "")
            val effectiveMaxTokens = DeviceUtils.effectiveContextTokens(
                format = ModelFormat.LiteRtLm,
                ramGiB = DeviceUtils.getTotalRamGB(context),
                requested = requestedMaxTokens,
                modelParamsB = paramsEstimate
            ).coerceIn(2048, 8192)
            val breadcrumbBackend = when (inferenceBackend) {
                InferenceBackend.LITERT_NPU -> runCatching { NpuCapabilityDetector.detect(context, modelId).primaryBadgeLabel }.getOrDefault("NPU")
                InferenceBackend.LITERT_GPU -> "LiteRT-LM GPU"
                else -> "LiteRT-LM CPU"
            }
            val breadcrumbAction = when (inferenceBackend) {
                InferenceBackend.LITERT_NPU -> "litert_npu_init"
                InferenceBackend.LITERT_GPU -> "litert_gpu_init"
                else -> "litert_cpu_init"
            }
            activeModelFormatName = "LiteRT"
            NativeBreadcrumbStore.record(
                context = context,
                lastAction = breadcrumbAction,
                activeModelName = activeModelDisplayName.ifBlank { modelId },
                modelFormat = "LiteRT",
                activeBackend = breadcrumbBackend,
                contextWindow = effectiveMaxTokens
            )
            val useVisionEncoder = enableVisionEncoder && configuredCapabilities?.capabilities?.supportsVision == true
            var audioBackendCandidate: Backend? = if (supportsAudioInput && enableAudioEncoder) backend else null
            var initialized = false
            var finalAudioSupported = supportsAudioInput
            var lastInitError: Throwable? = null

            // Try 1: with primary audioBackend matching the main backend (GPU or CPU)
            try {
                val eng = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        visionBackend = if (useVisionEncoder) backend else null,
                        audioBackend = audioBackendCandidate,
                        maxNumTokens = effectiveMaxTokens,
                        cacheDir = runtimeCacheDir.absolutePath,
                        speculativeDecodingConfig = speculativeConfig
                    )
                )
                engine = eng
                runtimeContextCapacity.initialize(effectiveMaxTokens) { eng.initialize() }
                initialized = true
            } catch (t: Throwable) {
                if (t is CancellationException || stopRequested || isBeingClosed) throw t
                lastInitError = t
                Log.w(TAG, "LiteRT-LM init with audioBackend=$audioBackendCandidate and maxTokens=$effectiveMaxTokens failed: ${t.message}", t)
                engine?.closeIfInitialized()
                engine = null
            }

            // Try 2: If primary audio backend was GPU and failed, retry with CPU audioBackend
            if (!initialized && supportsAudioInput && enableAudioEncoder && backend !is Backend.CPU) {
                try {
                    audioBackendCandidate = Backend.CPU(liteRtThreads)
                    val eng = Engine(
                        EngineConfig(
                            modelPath = modelPath,
                            backend = backend,
                            visionBackend = if (useVisionEncoder) backend else null,
                            audioBackend = audioBackendCandidate,
                            maxNumTokens = effectiveMaxTokens,
                            cacheDir = runtimeCacheDir.absolutePath,
                            speculativeDecodingConfig = speculativeConfig
                        )
                    )
                    engine = eng
                    runtimeContextCapacity.initialize(effectiveMaxTokens) { eng.initialize() }
                    initialized = true
                    Log.i(TAG, "LiteRT-LM audio backend fell back to CPU successfully")
                } catch (t: Throwable) {
                    if (t is CancellationException || stopRequested || isBeingClosed) throw t
                    lastInitError = t
                    Log.w(TAG, "LiteRT-LM init with CPU audioBackend failed: ${t.message}", t)
                    engine?.closeIfInitialized()
                    engine = null
                }
            }

            // Try 3: Fall back to no-audio mode so model still runs for vision/text
            if (!initialized) {
                finalAudioSupported = false
                try {
                    val eng = Engine(
                        EngineConfig(
                            modelPath = modelPath,
                            backend = backend,
                            visionBackend = if (useVisionEncoder) backend else null,
                            audioBackend = null,
                            maxNumTokens = effectiveMaxTokens,
                            cacheDir = runtimeCacheDir.absolutePath,
                            speculativeDecodingConfig = speculativeConfig
                        )
                    )
                    engine = eng
                    runtimeContextCapacity.initialize(effectiveMaxTokens) { eng.initialize() }
                    initialized = true
                    Log.w(TAG, "LiteRT-LM initialized with audio disabled")
                } catch (t: Throwable) {
                    if (t is CancellationException || stopRequested || isBeingClosed) throw t
                    lastInitError = t
                    Log.w(TAG, "LiteRT-LM init with audio disabled failed: ${t.message}", t)
                    engine?.closeIfInitialized()
                    engine = null
                }
            }

            // Try 3b: When primary backend is NPU and visionEncoder on NPU failed, keep LLM token generation on NPU
            // while stepping only the vision tower down to GPU/CPU.
            if (!initialized && backend is Backend.NPU && useVisionEncoder) {
                val visionFallbacks = buildList {
                    if (DeviceUtils.supportsLiteRtLmGpu()) add(Backend.GPU())
                    add(Backend.CPU(liteRtThreads))
                }
                for (visionFallback in visionFallbacks) {
                    if (initialized) break
                    try {
                        val eng = Engine(
                            EngineConfig(
                                modelPath = modelPath,
                                backend = backend,
                                visionBackend = visionFallback,
                                audioBackend = null,
                                maxNumTokens = minOf(effectiveMaxTokens, 4096),
                                cacheDir = runtimeCacheDir.absolutePath,
                                speculativeDecodingConfig = speculativeConfig
                            )
                        )
                        engine = eng
                        runtimeContextCapacity.initialize(minOf(effectiveMaxTokens, 4096)) { eng.initialize() }
                        initialized = true
                        Log.i(TAG, "LiteRT-LM NPU LLM initialized with vision fallback=${visionFallback.name}")
                    } catch (t: Throwable) {
                        if (t is CancellationException || stopRequested || isBeingClosed) throw t
                        lastInitError = t
                        Log.w(TAG, "LiteRT-LM NPU + vision fallback=${visionFallback.name} failed: ${t.message}")
                        engine?.closeIfInitialized()
                        engine = null
                    }
                }
            }

            // Try 4: If effectiveMaxTokens > 2048 and still failed, retry with safe 2048 tokens
            if (!initialized && effectiveMaxTokens > 2048) {
                finalAudioSupported = false
                try {
                    val eng = Engine(
                        EngineConfig(
                            modelPath = modelPath,
                            backend = backend,
                            visionBackend = if (useVisionEncoder) backend else null,
                            audioBackend = null,
                            maxNumTokens = 2048,
                            cacheDir = runtimeCacheDir.absolutePath,
                            speculativeDecodingConfig = speculativeConfig
                        )
                    )
                    engine = eng
                    runtimeContextCapacity.initialize(2048) { eng.initialize() }
                    initialized = true
                    Log.w(TAG, "LiteRT-LM initialized with safe 2048 tokens fallback")
                } catch (t: Throwable) {
                    if (t is CancellationException || stopRequested || isBeingClosed) throw t
                    lastInitError = t
                    Log.w(TAG, "LiteRT-LM init with safe 2048 tokens fallback failed: ${t.message}", t)
                    engine?.closeIfInitialized()
                    engine = null
                }
            }

            modelSupportsAudioInput = if (enableAudioEncoder) finalAudioSupported else supportsAudioInput
            visionEncoderLoaded = useVisionEncoder
            audioEncoderLoaded = enableAudioEncoder && finalAudioSupported
            liteRtLoadSpec = LiteRtLoadSpec(modelPath, modelId, inferenceBackend, supportsAudioInput, runtimeContextCapacity.tokens)
            val readyEngine = engine ?: throw IllegalStateException(
                "Failed to initialize LiteRT-LM engine${lastInitError?.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()}",
                lastInitError
            )
            liteRtEngine = readyEngine
            TtftLog.d("vision engine.init ms=${TtftLog.elapsedMs(engineStart)} backend=${backend.name} threads=$runtimeThreads " +
                "visionEncoder=$visionEncoderLoaded audioEncoder=$audioEncoderLoaded maxTokens=${runtimeContextCapacity.tokens}")
            val warmupEnabled = warmStart && RuntimeWarmup.enabled(context)
            val initialExtraContext = ThinkingModeConfig.liteRtExtraContext(initialThinkingPreference)
            val initialConfig = if (initialExtraContext.isNotEmpty()) ConversationConfig(extraContext = initialExtraContext) else null
            toolsDisabledForLoad = false
            retryToolsNextTurn = false
            liteRtConversationThinking = initialThinkingPreference
            val prefillStartMs = android.os.SystemClock.elapsedRealtime()
            liteRtConversation = createLiteRtConversation(initialConfig, prefillPreface = warmupEnabled)
            if (warmupEnabled && lastConversationPrefilled) {
                warmupMs = (android.os.SystemClock.elapsedRealtime() - prefillStartMs).coerceAtLeast(1)
                TtftLog.d("vision warmup reused_preface_prefill=true ms=$warmupMs")
            } else if (warmupEnabled) {
                // Close the un-prefilled conversation first so we never hold two KV caches in RAM at once.
                runCatching { liteRtConversation?.close() }
                liteRtConversation = null
                warmupMs = RuntimeWarmup.liteRt(readyEngine) { liteRtConversation = it }.coerceAtLeast(1)
                TtftLog.d("vision warmup reused_preface_prefill=false ms=$warmupMs")
                liteRtConversation = createLiteRtConversation(initialConfig, prefillPreface = false)
            }
            runtime = RuntimeKind.LiteRtLm
            if (stopRequested || isBeingClosed) throw CancellationException("Model initialization cancelled")
            InitCrashGuard.markBackendInitSucceeded(context, modelId, guardBackend)
            Log.i(TAG, "LiteRT-LM vision engine ready on $backend (audio: $audioEncoderLoaded, vision: $visionEncoderLoaded, availableAudio: $modelSupportsAudioInput) warmupMs=$warmupMs: $modelPath")
        } catch (t: Throwable) {
            if (t !is CancellationException && !stopRequested && !isBeingClosed) {
                InitCrashGuard.markBackendInitFailed(context, modelId, guardBackend)
            }
            try {
                liteRtConversation?.close()
                liteRtConversation = null
                engine?.closeIfInitialized()
                liteRtEngine = null
                liteRtConversation = null
            } catch (closeError: Throwable) {
                liteRtEngine = engine
                if (closeError !== t) t.addSuppressed(closeError)
                throw t
            }
            LiteRtRuntimeCache.release(context, liteRtCacheDir)
            if (t !is CancellationException && !stopRequested && !isBeingClosed) LiteRtRuntimeCache.clear(context, liteRtCacheDir)
            liteRtCacheDir = null
            throw t
        } finally {
            if (prevInitPrio != null) {
                try { android.os.Process.setThreadPriority(prevInitPrio) } catch (_: Throwable) {}
            }
            NativeBreadcrumbStore.markIdle(context)
        }
    }

    private fun initializeMediaPipeVision(
        modelPath: String,
        supportsAudioInput: Boolean,
        contextWindowTokens: Int? = null,
        preferredPref: String = "AUTO"
    ): String {
        val targetTokens = (contextWindowTokens ?: MAX_RESPONSE_TOKENS).coerceIn(1024, 4096)
        val tryGpuFirst = preferredPref.equals("NPU", ignoreCase = true) ||
            preferredPref.equals("VULKAN", ignoreCase = true) ||
            preferredPref.equals("GPU", ignoreCase = true)
        if (tryGpuFirst) {
            try {
                val gpuBuilder = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelPath)
                    .setMaxTokens(targetTokens)
                    .setMaxTopK(MEDIA_PIPE_MAX_TOP_K)
                    .setMaxNumImages(1)
                    .setPreferredBackend(LlmInference.Backend.GPU)
                if (supportsAudioInput) {
                    try {
                        gpuBuilder.setAudioModelOptions(
                            AudioModelOptions.builder()
                                .setMaxAudioSequenceLength(300)
                                .build()
                        )
                    } catch (_: Throwable) {
                    }
                }
                val gpuOptions = gpuBuilder.build()
                mediaPipeInference = runtimeContextCapacity.initialize(targetTokens) { LlmInference.createFromOptions(context, gpuOptions) }
                runtime = RuntimeKind.MediaPipeVision
                return "MediaPipe GPU"
            } catch (t: Throwable) {
                if (t is CancellationException || stopRequested || isBeingClosed) throw t
                Log.w(TAG, "MediaPipe Vision GPU init failed; falling back to CPU: ${t.message}")
            }
        }
        val optionsBuilder = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelPath)
            .setMaxTokens(targetTokens)
            .setMaxTopK(MEDIA_PIPE_MAX_TOP_K)
            .setMaxNumImages(1)
            .setPreferredBackend(LlmInference.Backend.CPU)
        if (supportsAudioInput) {
            runCatching {
                optionsBuilder.setAudioModelOptions(
                    AudioModelOptions.builder()
                        .setMaxAudioSequenceLength(300)
                        .build()
                )
            }.onFailure { Log.w(TAG, "AudioModelOptions not applied: ${it.message}") }
        }
        val options = optionsBuilder.build()
        try {
            mediaPipeInference = runtimeContextCapacity.initialize(targetTokens) { LlmInference.createFromOptions(context, options) }
        } catch (t: Throwable) {
            if (t is CancellationException || stopRequested || isBeingClosed) throw t
            Log.w(TAG, "Failed to initialize MediaPipe with $targetTokens tokens (audio=$supportsAudioInput): ${t.message}, retrying safe fallback", t)
            val fallbackOptions = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(1024)
                .setMaxTopK(MEDIA_PIPE_MAX_TOP_K)
                .setMaxNumImages(1)
                .setPreferredBackend(LlmInference.Backend.CPU)
                .build()
            mediaPipeInference = runtimeContextCapacity.initialize(1024) { LlmInference.createFromOptions(context, fallbackOptions) }
            modelSupportsAudioInput = false
        }
        runtime = RuntimeKind.MediaPipeVision
        return "MediaPipe CPU"
    }


    @OptIn(ExperimentalApi::class)
    private suspend fun streamLiteRtLmVision(
        bitmap: Bitmap?,
        prompt: String,
        audioFile: File?,
        audioBytes: ByteArray?,
        thinkingMode: Boolean,
        preparedImageFile: File?,
        extraImageFiles: List<File> = emptyList(),
        requestId: String = "",
        timing: InferenceTiming? = null,
        onProgress: ((RequestProgress) -> Unit)? = null,
        onTokensGenerated: ((Int) -> Unit)? = null,
        onAttemptChanged: ((Int) -> Unit)? = null, responseSnapshot: () -> String,
        publisher: StreamingResponsePublisher? = null,
        responseController: InferenceResponseController? = null,
        onUpdate: (String) -> Unit
    ): String {
        toolRecorder.clear()
        lastToolsRequestId = requestId
        val textSeen = java.util.concurrent.atomic.AtomicBoolean(false)
        suspend fun attempt(
            attemptId: Int,
            promptOverride: String = prompt,
            forceThinkingMode: Boolean = thinkingMode,
            skipThinkingOverrides: Boolean = false
        ) = streamLiteRtLmVisionAttempt(
            bitmap, promptOverride, audioFile, audioBytes, forceThinkingMode, preparedImageFile, extraImageFiles,
            requestId, attemptId, timing, onProgress, onTokensGenerated, responseSnapshot, publisher,
            responseController, textSeen, skipThinkingOverrides, onUpdate
        )
        try {
            val firstAnswer = attempt(1)
            completedLiteRtTurns++
            if (ModelOutputSanitizer.clean(firstAnswer).isNotBlank() || stopRequested || isBeingClosed) {
                return firstAnswer
            }
            val usedTools = toolRecorder.snapshot()
            if (usedTools.isNotEmpty()) {
                Log.w(
                    TAG,
                    "LiteRT-LM vision finished with blank answer after ${usedTools.size} tool call(s); retrying synthesis without tools"
                )
                val engine = liteRtEngine
                val retryAnswer = if (engine != null) {
                    try {
                        val synthesisPrompt = com.shounak.localmeshai.ai.tools.buildToolSynthesisPrompt(prompt, usedTools)
                        onAttemptChanged?.invoke(2)
                        responseController?.beginAttempt(2)
                        publisher?.beginAttempt(2)
                        val previousConversation = liteRtConversation
                        liteRtConversation = null
                        runCatching { previousConversation?.close() }.onFailure { t ->
                            Log.w(TAG, "LiteRT-LM vision conversation close before synthesis retry failed", t)
                        }
                        val synthesisConfig = LiteRtThinkingConfig.apply(
                            (conversationBaseConfig ?: ConversationConfig()).copy(
                                tools = emptyList(),
                                automaticToolCalling = false
                            ),
                            enabled = false
                        )
                        liteRtConversation = createLiteRtConversationSafely(engine, synthesisConfig)
                        conversationHasTools = false
                        conversationToolChars = 0
                        retryToolsNextTurn = true
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        if (stopRequested || isBeingClosed) throw CancellationException("Generation cancelled")
                        attempt(
                            attemptId = 2,
                            promptOverride = synthesisPrompt,
                            forceThinkingMode = false,
                            skipThinkingOverrides = false
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (retryFailure: Exception) {
                        Log.w(TAG, "LiteRT-LM vision synthesis retry failed; falling back to formatted tool results", retryFailure)
                        ""
                    }
                } else {
                    ""
                }
                if (stopRequested || isBeingClosed) return ""
                if (ModelOutputSanitizer.clean(retryAnswer).isNotBlank()) {
                    return retryAnswer
                }
                val fallback = com.shounak.localmeshai.ai.tools.formatToolResultFallback(usedTools)
                if (fallback.isNotBlank()) {
                    responseController?.appendStructured(
                        answer = fallback,
                        reasoning = "",
                        isThinkingActive = false,
                        reqId = requestId,
                        attemptId = 2,
                        replaceSnapshot = true
                    )
                    try { onUpdate(fallback) } catch (_: Throwable) {}
                    publisher?.notifyStructuredUpdate()
                    return fallback
                }
                return firstAnswer
            }
            val reasoningOnly = !lastLiteRtSnapshot?.reasoningText.isNullOrBlank()
            Log.w(
                TAG,
                "LiteRT-LM vision finished with blank answer (reasoningOnly=$reasoningOnly); retrying once"
            )
            return try {
                onAttemptChanged?.invoke(2)
                responseController?.beginAttempt(2)
                publisher?.beginAttempt(2)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (stopRequested || isBeingClosed) throw CancellationException("Generation cancelled")
                val retryAnswer = attempt(
                    attemptId = 2,
                    promptOverride = prompt,
                    forceThinkingMode = if (thinkingMode && reasoningOnly) false else thinkingMode,
                    skipThinkingOverrides = !(thinkingMode && reasoningOnly)
                )
                if (ModelOutputSanitizer.clean(retryAnswer).isNotBlank()) retryAnswer else firstAnswer
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (retryFailure: Exception) {
                Log.w(TAG, "LiteRT-LM vision blank-answer retry failed", retryFailure)
                firstAnswer
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val lowerMsg = failure.message.orEmpty().lowercase(java.util.Locale.US)
            val isTokenOverflow = lowerMsg.contains("input token ids are too long") ||
                lowerMsg.contains("exceeding the maximum number of tokens") ||
                lowerMsg.contains("maximum number of tokens allowed") ||
                (lowerMsg.contains("status code: 3") && lowerMsg.contains("token"))
            if (isTokenOverflow && (completedLiteRtTurns > 0 || liteRtConversationUsed) &&
                !textSeen.get() && !stopRequested && !isBeingClosed) {
                Log.w(TAG, "LiteRT-LM vision conversation exceeded context limit; resetting and retrying current turn", failure)
                onAttemptChanged?.invoke(2)
                responseController?.beginAttempt(2)
                publisher?.beginAttempt(2)
                resetConversation(thinkingMode = thinkingMode, initialMessages = null)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (stopRequested || isBeingClosed) throw CancellationException("Generation cancelled")
                return attempt(2).also { completedLiteRtTurns++ }
            }
            if (!conversationHasTools || completedLiteRtTurns != 0 || textSeen.get() ||
                stopRequested || isBeingClosed || toolRecorder.snapshot().isNotEmpty()) throw failure
            Log.w(TAG, "First vision tool turn failed before text; retrying without tools", failure)
            onProgress?.invoke(RequestProgress.RetryingWithoutTools)
            toolsDisabledForLoad = true
            retryToolsNextTurn = true
            val used = toolRecorder.snapshot()
            onAttemptChanged?.invoke(2)
            responseController?.beginAttempt(2)
            publisher?.beginAttempt(2)
            val previousConversation = liteRtConversation
            liteRtConversation = null
            runCatching { previousConversation?.close() }.onFailure { t ->
                Log.w(TAG, "LiteRT-LM vision conversation close before tool retry failed", t)
            }
            liteRtConversation = createLiteRtConversation(conversationBaseConfig)
            used.forEach(toolRecorder::add)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (stopRequested || isBeingClosed) throw CancellationException("Generation cancelled")
            return attempt(2).also { completedLiteRtTurns++ }
        }
    }

    private suspend fun streamLiteRtLmVisionAttempt(
        bitmap: Bitmap?,
        prompt: String,
        audioFile: File?,
        audioBytes: ByteArray?,
        thinkingMode: Boolean,
        preparedImageFile: File?,
        extraImageFiles: List<File> = emptyList(),
        requestId: String = "",
        attemptId: Int = 1,
        timing: InferenceTiming? = null,
        onProgress: ((RequestProgress) -> Unit)? = null,
        onTokensGenerated: ((Int) -> Unit)? = null,
        responseSnapshot: () -> String,
        publisher: StreamingResponsePublisher? = null,
        responseController: InferenceResponseController? = null,
        textSeen: java.util.concurrent.atomic.AtomicBoolean,
        skipThinkingOverrides: Boolean = false,
        onUpdate: (String) -> Unit
    ): String {
        require(bitmap?.isRecycled != true) { "Image was recycled before analysis" }
        if (preparedImageFile != null) {
            require(preparedImageFile.exists() && preparedImageFile.isFile) {
                "Attached image file does not exist: ${preparedImageFile.absolutePath}"
            }
        }
        val rawBytes = audioBytes
        val hasAudioBytes = rawBytes?.isNotEmpty() == true
        val hasAudioInput = audioFile != null || hasAudioBytes
        require(!hasAudioInput || modelSupportsAudioInput) { "This model does not support audio input." }
        val conversation = liteRtConversation ?: throw IllegalStateException("Image model is not initialised.")
        val reusableImageFile = preparedImageFile
        val imageFile = reusableImageFile ?: bitmap?.writeToCacheFile()
        val effectiveAudioFile = audioFile
        var firstChunkRecorded = false
        val requestContext = ThinkingModeConfig.liteRtExtraContext(thinkingMode)
        Log.i(
            TAG,
            "LiteRT-LM vision request mode=${if (thinkingMode) "thinking" else "direct"} " +
                "conversationThinking=$liteRtConversationThinking contextKeys=${requestContext.keys}"
        )
        try {
            val audioContent: Content? = when {
                rawBytes != null && rawBytes.isNotEmpty() -> Content.AudioBytes(rawBytes)
                effectiveAudioFile != null -> Content.AudioFile(effectiveAudioFile.absolutePath)
                else -> null
            }
            val imageContents = buildList<Content> {
                imageFile?.let { add(Content.ImageFile(it.absolutePath)) }
                extraImageFiles
                    .distinctBy { it.absolutePath }
                    .take(2)
                    .forEach { fig ->
                        if (fig.isFile && fig.absolutePath != imageFile?.absolutePath) {
                            add(Content.ImageFile(fig.absolutePath))
                        }
                    }
            }
            val hasImageContent = imageContents.isNotEmpty()
            val effectivePromptText = if (prompt.isNotBlank()) prompt else if (hasImageContent) DEFAULT_IMAGE_PROMPT else ""
            val contents = buildList<Content> {
                addAll(imageContents)
                audioContent?.let { add(it) }
                if (effectivePromptText.isNotBlank()) {
                    add(Content.Text(effectivePromptText))
                }
            }.ifEmpty { listOf(Content.Text("")) }
            val message = Message.of(*contents.toTypedArray())

            val sendStartNanos = java.util.concurrent.atomic.AtomicLong(0L)
            val adapter = LiteRtStreamAdapter(
                requestId = requestId,
                attemptId = attemptId,
                thinkingMode = thinkingMode,
                reasoningChannelKeys = configuredCapabilities?.capabilities?.reasoningChannels.orEmpty(),
                onFirstToken = {
                    timing?.recordFirstToken()
                    sendStartNanos.get().takeIf { it != 0L }?.let { start ->
                        TtftLog.d("vision send->firstToken req=$requestId ms=${TtftLog.elapsedMs(start)}")
                    }
                    if (!firstChunkRecorded) {
                        firstChunkRecorded = true
                        onProgress?.invoke(RequestProgress.Generating)
                    }
                },
                onDelta = { delta ->
                    if (delta.isNotEmpty()) textSeen.set(true)
                    if (stopRequested) return@LiteRtStreamAdapter
                    if (delta.isNotEmpty()) onProgress?.invoke(RequestProgress.Generating)
                    if (!firstChunkRecorded && delta.isNotEmpty()) {
                        firstChunkRecorded = true
                        timing?.recordFirstToken()
                        onProgress?.invoke(RequestProgress.Generating)
                    }
                    timing?.recordChunk(delta)
                    try { onUpdate(delta) } catch (_: Throwable) {}
                },
                onSnapshot = { snap ->
                    if (snap.answerText.isNotEmpty() || snap.reasoningText.isNotEmpty()) textSeen.set(true)
                    responseController?.appendStructured(
                        answer = snap.answerText,
                        reasoning = snap.reasoningText,
                        isThinkingActive = snap.isThinkingActive,
                        reqId = requestId,
                        attemptId = attemptId,
                        replaceSnapshot = true
                    )
                    publisher?.notifyStructuredUpdate()
                }
            )
            activeLiteRtAdapter = adapter
            try {
                liteRtConversationUsed = true
                // KV tokens already in the conversation: 0 on a fresh one, the preface size if it was prefilled
                // during load, the whole history on later turns. kvAfter - kvBefore - callbacks ~= prefilled tokens.
                val kvBefore = runCatching { conversation.getTokenCount() }.getOrDefault(-1)
                TtftLog.d("vision send req=$requestId kvTokensBefore=$kvBefore promptChars=${effectivePromptText.length} " +
                    "image=$hasImageContent audio=${audioContent != null} tools=$conversationHasTools " +
                    "toolChars=$conversationToolChars thinking=$thinkingMode conversationThinking=$liteRtConversationThinking " +
                    "turn=${completedLiteRtTurns + 1} backend=${activeBackendDisplayName.replace(' ', '_')} threads=$runtimeThreads")
                sendStartNanos.set(TtftLog.now())
                if (skipThinkingOverrides) {
                    conversation.sendMessageAsync(message, adapter)
                } else {
                    try {
                        conversation.sendMessageAsync(
                            message,
                            adapter,
                            requestContext,
                            thinkingConfig = ThinkingConfig(enableThinking = thinkingMode)
                        )
                    } catch (failure: Exception) {
                        if (failure is CancellationException || stopRequested || isBeingClosed) throw failure
                        Log.w(TAG, "LiteRT-LM vision sendMessageAsync rejected thinking config/extraContext; retrying without thinking overrides", failure)
                        conversation.sendMessageAsync(message, adapter)
                    }
                }
                val finalSnapshot = adapter.awaitDone()
                lastLiteRtSnapshot = finalSnapshot
                val kvAfter = runCatching { conversation.getTokenCount() }.getOrDefault(-1)
                TtftLog.d("vision done req=$requestId totalMs=${TtftLog.elapsedMs(sendStartNanos.get())} " +
                    "kvTokensBefore=$kvBefore kvTokensAfter=$kvAfter callbacks=${adapter.callbackCount}")
                val answerText = finalSnapshot.answerText
                val rawTokens = if (adapter.callbackCount > 0) {
                    adapter.callbackCount
                } else {
                    val combinedText = answerText + finalSnapshot.reasoningText
                    maxOf(1, Math.round(combinedText.length / 3.8).toInt())
                }
                onTokensGenerated?.invoke(rawTokens)
                return answerText
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                adapter.cancel(conversation)
                lastLiteRtSnapshot = adapter.currentSnapshot()
                val partialText = adapter.currentSnapshot().answerText + adapter.currentSnapshot().reasoningText
                val rawTokens = if (adapter.tokenCount > 0) adapter.tokenCount else maxOf(1, Math.round(partialText.length / 3.8).toInt())
                onTokensGenerated?.invoke(rawTokens)
                throw cancelled
            } catch (t: Throwable) {
                lastLiteRtSnapshot = adapter.currentSnapshot()
                val partialText = adapter.currentSnapshot().answerText + adapter.currentSnapshot().reasoningText
                val rawTokens = if (adapter.tokenCount > 0) adapter.tokenCount else maxOf(1, Math.round(partialText.length / 3.8).toInt())
                onTokensGenerated?.invoke(rawTokens)
                throw t
            } finally {
                if (activeLiteRtAdapter === adapter) {
                    activeLiteRtAdapter = null
                }
            }
        } finally {
            if (reusableImageFile == null) {
                try { imageFile?.delete() } catch (_: Throwable) {}
            }
        }
    }

    private suspend fun streamMediaPipeVision(
        bitmap: Bitmap?,
        prompt: String,
        audioFile: File?,
        audioBytes: ByteArray?,
        temperatureOverride: Float? = null,
        seedSalt: Int = 0,
        timing: InferenceTiming? = null,
        onProgress: ((RequestProgress) -> Unit)? = null,
        onTokensGenerated: ((Int) -> Unit)? = null,
        responseSnapshot: () -> String,
        onUpdate: (String) -> Unit
    ): String {
        require(bitmap?.isRecycled != true) { "Image was recycled before analysis" }
        val hasAudioBytes = audioBytes?.isNotEmpty() == true
        val hasAudioInput = audioFile != null || hasAudioBytes
        require(!hasAudioInput || modelSupportsAudioInput) { "This model does not support audio input." }
        val inference = mediaPipeInference ?: throw IllegalStateException("Image model is not initialised.")
        val mpImage = try {
            bitmap?.let { BitmapImageBuilder(it).build() }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to build MPImage", t)
            throw IllegalArgumentException("Failed to process image", t)
        }
        val mediaPipeAudioBytes = try {
            if (hasAudioBytes) {
                audioBytes
            } else if (audioFile != null) {
                val maxAudioBytes = 50L * 1024L * 1024L
                require(audioFile.length() <= maxAudioBytes) { "Audio attachment is too large (max 50 MB)." }
                audioFile.readBytes()
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to read audio attachment", t)
            throw IllegalArgumentException(t.message ?: "Failed to read audio", t)
        }
        return try {
            val graphOptions = GraphOptions.builder()
                .setIncludeTokenCostCalculator(false)
                .setEnableVisionModality(mpImage != null)
                .setEnableAudioModality(mediaPipeAudioBytes != null)
                .build()
            val sampling = profileSampling()
            val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(sampling.topK.coerceIn(1, MEDIA_PIPE_MAX_TOP_K))
                .setTopP(sampling.topP)
                .setTemperature(temperatureOverride ?: sampling.temperature)
                .setRandomSeed(seedSalt)
                .setGraphOptions(graphOptions)
                .build()
            val session = try {
                var created: LlmInferenceSession? = null
                var attempts = 0
                while (created == null && attempts < 5) {
                    try {
                        created = LlmInferenceSession.createFromOptions(inference, sessionOptions)
                    } catch (t: Throwable) {
                        if (t.message?.contains("still processing", ignoreCase = true) == true && attempts < 4) {
                            attempts++
                            kotlinx.coroutines.delay(60)
                        } else {
                            throw t
                        }
                    }
                }
                created ?: throw IllegalStateException("Failed to create vision session")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to create vision session", t)
                throw IllegalStateException("Failed to create vision session", t)
            }
            activeMediaPipeSession = session
            try {
                if (stopRequested) {
                    try { session.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                    return "Stopped."
                }
                if (mpImage != null) {
                    session.addImage(mpImage)
                    if (stopRequested) {
                        try { session.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                        return "Stopped."
                    }
                }
                if (mediaPipeAudioBytes != null) {
                    session.addAudio(mediaPipeAudioBytes)
                    if (stopRequested) {
                        try { session.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                        return "Stopped."
                    }
                }
                if (prompt.isNotBlank() || (mpImage == null && mediaPipeAudioBytes == null)) {
                    session.addQueryChunk(prompt)
                    if (stopRequested) {
                        try { session.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                        return "Stopped."
                    }
                }
                var firstChunkRecorded = false
                var mediaPipeTokenCount = 0
                val callbackDone = CountDownLatch(1)
                activeMediaPipeCallbackDone = callbackDone
                val future = session.generateResponseAsync(
                    ProgressListener<String> { partial, done ->
                        try {
                            if (stopRequested) return@ProgressListener
                            if (partial.isNullOrEmpty()) return@ProgressListener
                            mediaPipeTokenCount++
                            if (!firstChunkRecorded) {
                                firstChunkRecorded = true
                                timing?.recordFirstToken()
                                onProgress?.invoke(RequestProgress.Generating)
                            }

                            timing?.recordChunk(partial)
                            try { onUpdate(partial) } catch (_: Throwable) {}
                        } finally {
                            if (done) {
                                callbackDone.countDown()
                            }
                        }
                    }
                )
                activeMediaPipeFuture = future
                // If stop was already requested before we call future.get(), return early
                // so we don't block on a future that may never complete cleanly.
                if (stopRequested) {
                    try { session.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                    try { future.cancel(true) } catch (_: Throwable) {}
                    val rawTokens = if (mediaPipeTokenCount > 0) mediaPipeTokenCount else maxOf(1, Math.round(responseSnapshot().length / 3.8).toInt())
                    onTokensGenerated?.invoke(rawTokens)
                    return ModelOutputSanitizer.clean(responseSnapshot()).ifBlank { "Stopped." }
                }
                val finalResponse = try {
                    while (!future.isDone) {
                        if (stopRequested) {
                            try { session.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                            try { future.cancel(true) } catch (_: Throwable) {}
                            break
                        }
                        try {
                            future.get(50, TimeUnit.MILLISECONDS)
                            break
                        } catch (_: TimeoutException) {
                            // Check stopRequested on each tick
                        }
                    }
                    if (future.isDone && !future.isCancelled && !stopRequested) {
                        future.get()
                    } else {
                        null
                    }
                } catch (_: FutureCancellationException) {
                    Log.i(TAG, "Vision generation stopped (future cancelled)")
                    null
                } catch (_: java.util.concurrent.CancellationException) {
                    Log.i(TAG, "Vision generation stopped (cancelled)")
                    null
                } catch (_: InterruptedException) {
                    Log.i(TAG, "Vision generation interrupted")
                    Thread.currentThread().interrupt()
                    null
                } catch (t: Throwable) {
                    if (stopRequested) {
                        Log.i(TAG, "Vision stream error after stop", t)
                        null
                    } else {
                        throw t
                    }
                } finally {
                    activeMediaPipeFuture = null
                }
                val accumulatedText = responseSnapshot()
                val returnText = if (stopRequested) {
                    ModelOutputSanitizer.clean(accumulatedText).ifBlank { "Stopped." }
                } else if (finalResponse == null) {
                    ModelOutputSanitizer.clean(accumulatedText)
                } else if (finalResponse.isNotBlank() && finalResponse != accumulatedText) {
                    finalResponse
                } else {
                    accumulatedText.ifBlank { finalResponse }
                }
                val rawTokens = if (mediaPipeTokenCount > 0) {
                    mediaPipeTokenCount
                } else {
                    maxOf(1, Math.round(returnText.length / 3.8).toInt())
                }
                onTokensGenerated?.invoke(rawTokens)
                return returnText
            } finally {
                // Close only the session created by this invocation. If close()
                // already claimed it, or a future invocation owns a newer
                // session, this block leaves that object alone.
                if (activeMediaPipeSession === session) {
                    val callbackDone = activeMediaPipeCallbackDone
                    activeMediaPipeCallbackDone = null
                    activeMediaPipeSession = null
                    if (!isBeingClosed && !stopRequested) {
                        if (waitForCallbackToReturn(callbackDone)) {
                            runCatching { session.close() }.onFailure { t ->
                                Log.w(TAG, "Session close error (safe to ignore after stop)", t)
                            }
                        }
                    } else if (stopRequested) {
                        Log.i(TAG, "Leaving stopped MediaPipe vision session for native cleanup")
                    }
                }
            }
        } catch (t: Throwable) {
            // Catch-all for any native crash that propagates as an Error
            // (e.g. UnsatisfiedLinkError, InternalError from JNI).
            Log.e(TAG, "Vision stream unexpected error", t)
            throw t
        } finally {
            runCatching { mpImage?.close() }.onFailure { t ->
                Log.w(TAG, "MPImage close error (safe to ignore)", t)
            }
        }
    }

    private suspend fun streamLlamaCppVision(
        bitmap: Bitmap?,
        prompt: String,
        messages: List<Pair<String, String>> = emptyList(),
        multiTurnImageFiles: Map<Int, File> = emptyMap(),
        multiTurnAudioFiles: Map<Int, File> = emptyMap(),
        extraImageFiles: List<File> = emptyList(),
        thinkingMode: Boolean = false,
        requestId: String = "",
        audioFile: File? = null,
        audioBytes: ByteArray? = null,
        timing: InferenceTiming? = null,
        onProgress: ((RequestProgress) -> Unit)? = null,
        onTokensGenerated: ((Int) -> Unit)? = null,
        responseController: InferenceResponseController? = null,
        publisher: StreamingResponsePublisher? = null,
        responseSnapshot: () -> String,
        onUpdate: (String) -> Unit,
        onAttemptChanged: ((Int) -> Unit)? = null
    ): String {
        val engine = llamaCppEngine ?: throw IllegalStateException("LlamaCpp multimodal engine not initialized")
        val conversationMessages = if (messages.isNotEmpty()) messages else listOf("user" to prompt)
        val targetMessageIndex = conversationMessages.lastIndex.coerceAtLeast(0)
        val mediaInputs = mutableListOf<MultimodalMediaInput>()

        fun appendImageFile(file: File, msgIdx: Int) {
            if (!file.exists() || !file.isFile) return
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return
            var sample = 1
            val maxDim = 768
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull() ?: return
            val srcBitmap = if (decoded.width > maxDim || decoded.height > maxDim) {
                val scale = maxDim.toFloat() / maxOf(decoded.width, decoded.height)
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
            try {
                val width = srcBitmap.width
                val height = srcBitmap.height
                val pixels = IntArray(width * height)
                srcBitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                val rgb = ByteArray(width * height * 3)
                var outIdx = 0
                for (pixel in pixels) {
                    rgb[outIdx++] = ((pixel shr 16) and 0xFF).toByte()
                    rgb[outIdx++] = ((pixel shr 8) and 0xFF).toByte()
                    rgb[outIdx++] = (pixel and 0xFF).toByte()
                }
                mediaInputs.add(MultimodalMediaInput.Image(rgb, width, height, messageIndex = msgIdx))
            } finally {
                srcBitmap.recycle()
            }
        }

        val hasNewImage = bitmap != null || extraImageFiles.any { it.isFile }
        // Only re-encode at most the single most recent prior image from the immediately preceding turn
        // when this message is text-only; older images already live as text summaries in history,
        // and re-encoding every historical image wipes KV cache and causes timeouts on mobile CPUs.
        if (!hasNewImage) {
            multiTurnImageFiles.entries
                .filter { (msgIdx, file) ->
                    msgIdx < targetMessageIndex && msgIdx >= targetMessageIndex - 2 && file.isFile
                }
                .maxByOrNull { it.key }
                ?.let { (msgIdx, file) -> appendImageFile(file, msgIdx) }
        }

        if (bitmap != null) {
            val maxDim = 768
            val scaledPrimary = if (bitmap.width > maxDim || bitmap.height > maxDim) {
                val scale = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
                val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
                val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            } else {
                bitmap
            }
            try {
                val width = scaledPrimary.width
                val height = scaledPrimary.height
                val pixels = IntArray(width * height)
                scaledPrimary.getPixels(pixels, 0, width, 0, 0, width, height)
                val rgb = ByteArray(width * height * 3)
                var outIdx = 0
                for (pixel in pixels) {
                    rgb[outIdx++] = ((pixel shr 16) and 0xFF).toByte()
                    rgb[outIdx++] = ((pixel shr 8) and 0xFF).toByte()
                    rgb[outIdx++] = (pixel and 0xFF).toByte()
                }
                mediaInputs.add(MultimodalMediaInput.Image(rgb, width, height, messageIndex = targetMessageIndex))
            } finally {
                if (scaledPrimary !== bitmap) scaledPrimary.recycle()
            }
        }

        extraImageFiles
            .distinctBy { it.absolutePath }
            .take(2)
            .forEach { file -> appendImageFile(file, targetMessageIndex) }

        val targetSampleRate = engine.getMetadata()?.audioSampleRate?.takeIf { it > 0 } ?: AudioUtils.TARGET_SAMPLE_RATE

        val hasNewAudio = (audioBytes != null && audioBytes.isNotEmpty()) || (audioFile != null && audioFile.exists())
        if (!hasNewAudio) {
            multiTurnAudioFiles.entries
                .filter { (msgIdx, file) ->
                    msgIdx < targetMessageIndex && msgIdx >= targetMessageIndex - 2 && file.exists() && file.isFile
                }
                .maxByOrNull { it.key }
                ?.let { (msgIdx, file) ->
                    val floatPcm = AudioUtils.decodeAudioToFloatPcm(context, Uri.fromFile(file), targetSampleRate = targetSampleRate)
                    mediaInputs.add(MultimodalMediaInput.Audio(floatPcm, messageIndex = msgIdx))
                }
        }

        if (audioBytes != null && audioBytes.isNotEmpty()) {
            val floatPcm = AudioUtils.parseWavOrPcmToFloatPcm(audioBytes, targetSampleRate = targetSampleRate)
            mediaInputs.add(MultimodalMediaInput.Audio(floatPcm, messageIndex = targetMessageIndex))
        } else if (audioFile != null && audioFile.exists()) {
            val floatPcm = AudioUtils.decodeAudioToFloatPcm(context, Uri.fromFile(audioFile), targetSampleRate = targetSampleRate)
            mediaInputs.add(MultimodalMediaInput.Audio(floatPcm, messageIndex = targetMessageIndex))
        }

        // Sort media inputs strictly by messageIndex to match the sequential order of message markers
        mediaInputs.sortBy { it.messageIndex }

        var firstTokenRecorded = false
        var generatedTokens = 0
        val isVulkan = engine.activeBackend == LlamaBackend.VULKAN

        try {
            val result = engine.generateMultimodalStream(
                prompt = prompt,
                messages = conversationMessages,
                mediaInputs = mediaInputs,
                samplingParams = profileSampling(),
                enableThinking = thinkingMode,
                onMetrics = { metrics ->
                    generatedTokens = metrics.tokenCount
                },
                onFirstToken = {
                    timing?.recordFirstToken()
                    onProgress?.invoke(RequestProgress.Generating)
                },
                onStructuredToken = { answer, reasoning, isThinkingActive ->
                    if (answer.isNotEmpty() || reasoning.isNotEmpty() || isThinkingActive) {
                        responseController?.appendStructured(
                            answer = answer,
                            reasoning = reasoning,
                            isThinkingActive = isThinkingActive,
                            reqId = requestId,
                            attemptId = 1
                        )
                        publisher?.notifyStructuredUpdate()
                    }
                }
            ) { token ->
                if (stopRequested) return@generateMultimodalStream
                if (!firstTokenRecorded) {
                    firstTokenRecorded = true
                    onProgress?.invoke(RequestProgress.Generating)
                }
                timing?.recordChunk(token)
                onUpdate(token)
            }

            if (result == LlamaGenerationResult.Stopped || stopRequested) {
                throw kotlinx.coroutines.CancellationException("Generation stopped by user")
            }

            onTokensGenerated?.invoke(generatedTokens)
            return responseSnapshot()
        } catch (e: LlamaExecutionException) {
            val isRecoverable = isVulkan && (
                e.category == LlamaFailureCategory.NumericalInstability ||
                e.category == LlamaFailureCategory.BackendExecution ||
                e.category == LlamaFailureCategory.GenerationDecodeFailed ||
                e.category == LlamaFailureCategory.PromptDecodeFailed
            )

            if (isRecoverable && !stopRequested && (currentGgufModelPath.isNotBlank() || currentGgufBundle != null)) {
                Log.w(TAG, "Recoverable Vulkan error (${e.category}: ${e.message}). Releasing GPU context and retrying on CPU...")
                onProgress?.invoke(RequestProgress.RecoveringOnCpu)
                engine.close()

                // Clear failed partial response
                onAttemptChanged?.invoke(2)
                responseController?.beginAttempt(2)
                publisher?.beginAttempt(2) ?: onUpdate("")

                val cpuEngine = LlamaCppEngine(context)
                try {
                    initializeGgufEngine(cpuEngine) {
                        val bundleToUse = currentGgufBundle
                        if (bundleToUse != null) {
                            val actualSha = GgufGpuValidator.resolveArtifactFingerprint(context, bundleToUse)
                            check(actualSha == currentGgufVerifiedSha) { "Selected model changed during generation; reload it" }
                            cpuEngine.initializeBundle(
                                context = context,
                                bundle = bundleToUse,
                                threads = currentGgufThreads,
                                prefillThreads = currentGgufPrefillThreads,
                                contextWindow = currentGgufContext,
                                nBatch = currentGgufBatch,
                                nUbatch = currentGgufUbatch,
                                backend = LlamaBackend.CPU,
                                nGpuLayers = 0,
                                expectedFileSizeBytes = currentGgufExpectedBytes
                            )
                        } else {
                            val actualSha = GgufGpuValidator.resolveModelSha256(currentGgufModelPath, context = context)
                            check(actualSha == currentGgufVerifiedSha) { "Selected model changed during generation; reload it" }
                            cpuEngine.initialize(
                                modelPath = currentGgufModelPath,
                                threads = currentGgufThreads,
                                prefillThreads = currentGgufPrefillThreads,
                                contextWindow = currentGgufContext,
                                nBatch = currentGgufBatch,
                                nUbatch = currentGgufUbatch,
                                backend = LlamaBackend.CPU,
                                nGpuLayers = 0,
                                expectedFileSizeBytes = currentGgufExpectedBytes
                            )
                        }
                    }
                } catch (failure: Throwable) {
                    cpuEngine.close()
                    llamaCppEngine = null
                    runtime = RuntimeKind.None
                    throw failure
                }
                llamaCppEngine = cpuEngine
                activeBackendDisplayName = "GGUF CPU (Vulkan recovery fallback: ${e.category})"

                // Retry generation once on CPU
                var retryFirstTokenRecorded = false
                var retryGeneratedTokens = 0
                val retryResult = cpuEngine.generateMultimodalStream(
                    prompt = prompt,
                    messages = conversationMessages,
                    mediaInputs = mediaInputs,
                    samplingParams = profileSampling(),
                    enableThinking = thinkingMode,
                    onMetrics = { metrics ->
                        retryGeneratedTokens = metrics.tokenCount
                    },
                    onFirstToken = {
                        timing?.recordFirstToken()
                        onProgress?.invoke(RequestProgress.Generating)
                    },
                    onStructuredToken = { answer, reasoning, isThinkingActive ->
                        if (answer.isNotEmpty() || reasoning.isNotEmpty() || isThinkingActive) {
                            responseController?.appendStructured(
                                answer = answer,
                                reasoning = reasoning,
                                isThinkingActive = isThinkingActive,
                                reqId = requestId,
                                attemptId = 2
                            )
                            publisher?.notifyStructuredUpdate()
                        }
                    }
                ) { token ->
                    if (stopRequested) return@generateMultimodalStream
                    if (!retryFirstTokenRecorded) {
                        retryFirstTokenRecorded = true
                        onProgress?.invoke(RequestProgress.Generating)
                    }
                    timing?.recordChunk(token)
                    onUpdate(token)
                }

                if (retryResult == LlamaGenerationResult.Stopped || stopRequested) {
                    throw kotlinx.coroutines.CancellationException("Generation stopped by user")
                }

                onTokensGenerated?.invoke(retryGeneratedTokens)
                return responseSnapshot()
            }
            throw e
        }
    }

    private fun waitForCallbackToReturn(callbackDone: CountDownLatch?): Boolean {
        if (callbackDone == null || callbackDone.count == 0L) return true
        if (stopRequested) return false
        val completed = runCatching {
            callbackDone.await(150, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (!completed) {
            Log.w(TAG, "Timed out waiting for MediaPipe vision callback; leaving session for native cleanup")
        }
        return completed
    }

    private fun File.containsAudioModelAssets(): Boolean {
        val audioMarkers = listOf("AUDIO_ENCODER", "AUDIO_ADAPTER", "AUDIO_EMBEDDER", "AUDIO")
        return when {
            isDirectory -> walkTopDown()
                .take(80)
                .any { file -> audioMarkers.any { marker -> file.name.contains(marker, ignoreCase = true) } }
            else -> runCatching {
                java.util.zip.ZipFile(this).use { zip ->
                    zip.entries().asSequence().any { entry ->
                        audioMarkers.any { marker -> entry.name.contains(marker, ignoreCase = true) }
                    }
                }
            }.getOrElse {
                containsAnyAsciiMarker(audioMarkers)
            }
        }
    }

    private fun File.containsAnyAsciiMarker(markers: List<String>, scanBytes: Int = 256 * 1024): Boolean {
        if (!isFile || length() <= 0L) return false
        val markerBytes = markers.map { it.uppercase(java.util.Locale.US).toByteArray(Charsets.US_ASCII) }
        return runCatching {
            inputStream().use { input ->
                val buffer = ByteArray(minOf(length(), scanBytes.toLong()).toInt())
                val read = input.read(buffer)
                read > 0 && markerBytes.any { marker -> buffer.indexOf(marker, read) >= 0 }
            }
        }.getOrDefault(false)
    }

    private fun ByteArray.indexOf(needle: ByteArray, length: Int): Int {
        if (needle.isEmpty() || length < needle.size) return -1
        val maxStart = length - needle.size
        for (start in 0..maxStart) {
            var matches = true
            for (index in needle.indices) {
                val candidate = this[start + index].toInt().let { byte ->
                    if (byte in 97..122) byte - 32 else byte
                }.toByte()
                if (candidate != needle[index]) {
                    matches = false
                    break
                }
            }
            if (matches) return start
        }
        return -1
    }

    private fun Bitmap.writeToCacheFile(): File {
        val dir = File(context.cacheDir, "vision_questions").apply { mkdirs() }
        pruneVisionQuestionCache(dir)
        val file = File(dir, "vision-question-${System.currentTimeMillis()}.jpg")
        val maxDimension = 1024
        val scaledBitmap = try {
            if (width > maxDimension || height > maxDimension) {
                val scale = maxDimension.toFloat() / maxOf(width, height)
                val destW = (width * scale).toInt().coerceAtLeast(1)
                val destH = (height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(this, destW, destH, true)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        val target = scaledBitmap ?: this
        try {
            FileOutputStream(file).use { output ->
                target.compress(Bitmap.CompressFormat.JPEG, 90, output)
            }
        } finally {
            if (scaledBitmap != null && scaledBitmap != this) {
                try { scaledBitmap.recycle() } catch (_: Throwable) {}
            }
        }
        return file
    }

    private fun pruneVisionQuestionCache(dir: File) {
        val now = System.currentTimeMillis()
        val files = dir.listFiles()?.filter { it.isFile && it.name.startsWith("vision-question-") } ?: return
        files
            .filter { now - it.lastModified() > 6L * 60L * 60L * 1000L }
            .forEach { try { it.delete() } catch (_: Throwable) {} }
        files
            .sortedByDescending { it.lastModified() }
            .drop(8)
            .forEach { try { it.delete() } catch (_: Throwable) {} }
    }

    private enum class RuntimeKind {
        PortableMedia,
        None,
        MediaPipeVision,
        LiteRtLm,
        LlamaCpp
    }
}
