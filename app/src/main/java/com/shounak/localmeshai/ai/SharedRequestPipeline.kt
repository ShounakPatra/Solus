package com.shounak.localmeshai.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.shounak.localmeshai.models.ModelCatalog
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelTask
import com.shounak.localmeshai.models.ModelType
import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import com.shounak.localmeshai.rag.embedding.SemanticEmbeddingEngine
import com.shounak.localmeshai.rag.embedding.UniversalSemanticEmbeddingEngine
import com.shounak.localmeshai.utils.ActiveInputFiles
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import com.shounak.localmeshai.utils.ModelRuntimeOwner
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException

/**
 * Progress states representing inference lifecycle steps separately from assistant text.
 */
sealed interface RequestProgress {
    object PreparingInput : RequestProgress
    object LoadingModel : RequestProgress
    object ValidatingBackend : RequestProgress
    object RecoveringOnCpu : RequestProgress
    object ProcessingPrompt : RequestProgress
    object UsingTools : RequestProgress
    object RetryingWithoutTools : RequestProgress
    object StoppingAfterTimeout : RequestProgress
    object Generating : RequestProgress
}

/**
 * Terminal result status for completed, stopped, or failed requests.
 */
enum class RequestTerminalStatus {
    Completed,
    Stopped,
    Failed
}

/**
 * Encapsulates an attachment with durable file references, extracted text or prepared media,
 * and explicit resource ownership. Shared between retrieval, inference, and history persistence.
 */
data class PreparedAttachment(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val mimeType: String = "",
    val fileUri: Uri? = null,
    val durableFile: File? = null,
    val extractedText: String? = null,
    val bitmap: Bitmap? = null,
    val audioFile: File? = null,
    val audioBytes: ByteArray? = null,
    val audioDurationMs: Long = 0L,
    val audioSampleRate: Int = 16_000,
    val ownsResources: Boolean = false,
    val temporaryFiles: List<File> = emptyList(),
    val resourceLease: AutoCloseable? = null,
    val extractionError: String? = null
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        resourceLease?.close()
        if (ownsResources) {
            try {
                if (bitmap != null && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
            } catch (_: Throwable) {}
            deleteTempFilesQuietly()
        }
    }

    fun releaseTemporaryInputs() {
        resourceLease?.close()
        deleteTempFilesQuietly()
    }

    private fun deleteTempFilesQuietly() {
        temporaryFiles.forEach { file ->
            try { ActiveInputFiles.deleteIfUnreferenced(file) } catch (_: Throwable) {}
        }
    }

    /** Transfer the already extracted input into durable history storage without extracting again. */
    fun persistInto(
        attachmentStore: com.shounak.localmeshai.data.ChatAttachmentStore,
        chatKind: com.shounak.localmeshai.data.ChatKind,
        sessionId: String
    ): PreparedAttachment {
        val source = durableFile ?: temporaryFiles.firstOrNull() ?: return this
        if (durableFile != null && attachmentStore.isOwnedAttachment(durableFile, chatKind, sessionId)) return this
        val target = attachmentStore.storeAttachmentFromFile(
            chatKind = chatKind,
            sessionId = sessionId,
            attachmentId = id,
            sourceFile = source,
            targetFileName = name
        )
        // Separate durable preparation from temporary release: keep temporary files and lease until committed
        return copy(
            fileUri = runCatching { Uri.fromFile(target) }.getOrNull() ?: fileUri,
            durableFile = target
        )
    }

    /** Transfer the already extracted input into durable history storage without extracting again. */
    fun persistInto(directory: File): PreparedAttachment {
        val source = durableFile ?: temporaryFiles.firstOrNull() ?: return this
        if (durableFile != null) return this
        check(directory.mkdirs() || directory.isDirectory) { "Cannot create attachment storage" }
        val safeName = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").takeLast(160).ifBlank { "document" }
        val target = directory.resolve("${id}_$safeName")
        if (!source.renameTo(target)) source.copyTo(target, overwrite = false)
        return copy(
            fileUri = runCatching { Uri.fromFile(target) }.getOrNull() ?: fileUri,
            durableFile = target
        )
    }
}

/**
 * Monotonic timing and token metrics for a single request attempt.
 * Does not contain prompt or response text.
 */
data class InferenceMetrics(
    val requestId: String,
    val sessionId: String,
    val attempt: Int = 1,
    val ackLatencyMs: Long = 0L,
    val preparationTimeMs: Long = 0L,
    val queueTimeMs: Long = 0L,
    val loadingValidationTimeMs: Long = 0L,
    val firstTokenLatencyMs: Long? = null,
    val firstVisibleTextLatencyMs: Long? = null,
    val prefillDurationMs: Long? = null,
    val decodeDurationMs: Long? = null,
    val generatedTokens: Int? = null,
    val isTokenCountEstimated: Boolean = false,
    val decodeThroughputTokPerSec: Double? = null,
    val promptTokens: Int? = null,
    val reusedTokens: Int? = null,
    val evaluatedTokens: Int? = null
)

/**
 * Structured snapshot for in-flight and terminal response state.
 */
data class StructuredResponseSnapshot(
    val requestId: String = "",
    val attemptId: Int = 1,
    val revision: Int = 0,
    val answerText: String = "",
    val reasoningText: String = "",
    val isThinkingActive: Boolean = false,
    val channels: Map<String, String> = emptyMap()
)

/**
 * Categorised reasons when an inference attempt completes without visible answer text.
 */
sealed class EmptyResponseReason {
    object NoVisibleAnswer : EmptyResponseReason()
    object ReasoningOnly : EmptyResponseReason()
    object AttachmentUnavailable : EmptyResponseReason()

    override fun toString(): String = when (this) {
        is NoVisibleAnswer -> "NoVisibleAnswer"
        is ReasoningOnly -> "ReasoningOnly"
        is AttachmentUnavailable -> "AttachmentUnavailable"
    }
}

/**
 * Typed inference result returned across manager boundaries.
 */
data class InferenceExecutionResult(
    val text: String,
    val status: RequestTerminalStatus,
    val error: String? = null,
    val metrics: InferenceMetrics? = null,
    val reasoningText: String? = null,
    val emptyReason: EmptyResponseReason? = null,
    val requestId: String = "",
    val attemptId: Int = 1,
    val isRecoverableError: Boolean = false
)

data class LocalModelDescriptor(
    val id: String,
    val name: String,
    val ownedBy: String = "solus-local",
    val localPath: String? = null,
    val isLoaded: Boolean = false
)

data class ApiChatMessage(
    val role: String,
    val content: String
)

data class ApiChatCompletionRequest(
    val model: String?,
    val messages: List<ApiChatMessage>,
    val stream: Boolean = false,
    val temperature: Float? = null,
    val maxTokens: Int? = null
)

data class ApiChatCompletionResult(
    val modelId: String,
    val content: String,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val finishReason: String = "stop",
    val error: String? = null,
    val errorStatusCode: Int = 400
)

data class ApiEmbeddingResult(
    val modelId: String,
    val vectors: List<FloatArray> = emptyList(),
    val promptTokens: Int = 0,
    val error: String? = null,
    val errorStatusCode: Int = 400
)

interface LocalApiInferenceDelegate {
    fun listModels(context: Context? = null): List<LocalModelDescriptor>
    suspend fun completeChat(
        request: ApiChatCompletionRequest,
        onDelta: (String) -> Unit
    ): ApiChatCompletionResult
    suspend fun createEmbeddings(
        inputs: List<String>,
        requestedModel: String? = null
    ): ApiEmbeddingResult
}

/**
 * Coordinates serialized on-device inference across interactive UI chats and the Local API Server.
 * Both callers acquire [inferenceMutex] + [ModelRuntimeCoordinator] so native engines never overlap.
 */
object SharedRequestCoordinator : LocalApiInferenceDelegate {
    val inferenceMutex = Mutex()
    private val embeddingMutex = Mutex()

    private val availableModelsRef = AtomicReference<List<ModelInfo>>(emptyList())

    @Volatile private var appContext: Context? = null
    @Volatile private var attachedChatManager: ChatInferenceManager? = null
    @Volatile private var fallbackChatManager: ChatInferenceManager? = null
    @Volatile private var activeChatModelIdProvider: (() -> String)? = null
    @Volatile private var markUiDirtyCallback: (() -> Unit)? = null
    @Volatile private var loadedApiModelId: String = ""
    @Volatile private var loadedApiModelPath: String = ""
    @Volatile private var cachedEmbeddingEngine: SemanticEmbeddingEngine? = null

    private val imageGenerationModelIds = setOf(
        "onnx_t2i_sd_turbo",
        "bonsai_image_ternary_4b",
        com.shounak.localmeshai.ai.image.OnnxT2iCatalog.MINIT2I_MODEL_ID,
        com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.BONSAI_MODEL_ID,
        com.shounak.localmeshai.ai.image.StableDiffusionCatalog.DREAMSHAPER_LCM_Q4_MODEL_ID
    )

    private fun isImageGenerationModel(model: ModelInfo): Boolean {
        return model.id in imageGenerationModelIds ||
            model.bundle?.capabilities?.task == ModelTask.ImageGeneration ||
            model.downloadSpec?.capabilities?.task == ModelTask.ImageGeneration ||
            com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(model) ||
            com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(model) ||
            com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(model)
    }

    fun attachChatRuntime(
        context: Context,
        manager: ChatInferenceManager,
        activeModelIdProvider: () -> String,
        markUiConversationDirty: () -> Unit
    ) {
        appContext = context.applicationContext
        attachedChatManager = manager
        activeChatModelIdProvider = activeModelIdProvider
        markUiDirtyCallback = markUiConversationDirty
        val orphaned = synchronized(this) { fallbackChatManager }
        if (orphaned != null) {
            ModelRuntimeCoordinator.shutdownScope.launch {
                releaseFallbackChatRuntime()
            }
        }
    }

    private fun fallbackMatches(modelId: String?, candidatePaths: Collection<String>): Boolean {
        if (modelId.isNullOrBlank() && candidatePaths.isEmpty()) return true
        val apiId = loadedApiModelId
        val apiPath = loadedApiModelPath
        if (!modelId.isNullOrBlank() && (apiId == modelId || apiPath == modelId)) return true
        if (apiPath.isBlank()) return false
        return candidatePaths.any { candidate ->
            candidate.isNotBlank() && runCatching {
                val pA = java.io.File(apiPath).canonicalFile.toPath().normalize()
                val pB = java.io.File(candidate).canonicalFile.toPath().normalize()
                pA == pB || pA.startsWith(pB) || pB.startsWith(pA)
            }.getOrElse {
                val normA = apiPath.replace('\\', '/').trimEnd('/')
                val normB = candidate.replace('\\', '/').trimEnd('/')
                normA == normB || normA.startsWith("$normB/") || normB.startsWith("$normA/")
            }
        }
    }

    internal fun isFallbackModelOrPathActive(
        modelId: String?,
        candidatePaths: Collection<String> = emptyList()
    ): Boolean {
        val manager = synchronized(this) { fallbackChatManager } ?: return false
        if (!manager.isReady && loadedApiModelId.isBlank() && loadedApiModelPath.isBlank()) return false
        return fallbackMatches(modelId, candidatePaths)
    }

    internal suspend fun releaseFallbackChatRuntime(
        modelId: String? = null,
        candidatePaths: Collection<String> = emptyList()
    ): ShutdownResult {
        val existing = synchronized(this) { fallbackChatManager } ?: return ShutdownResult.Success
        if (!fallbackMatches(modelId, candidatePaths)) return ShutdownResult.Success
        existing.cancelGeneration()
        return inferenceMutex.withLock {
            val current = synchronized(this) { fallbackChatManager } ?: return@withLock ShutdownResult.Success
            if (!fallbackMatches(modelId, candidatePaths)) return@withLock ShutdownResult.Success
            val res = try {
                current.close()
            } catch (t: Throwable) {
                ShutdownResult.Failed(t)
            }
            if (res.isSuccess) {
                synchronized(this) {
                    if (fallbackChatManager === current) {
                        fallbackChatManager = null
                        loadedApiModelId = ""
                        loadedApiModelPath = ""
                    }
                }
            }
            res
        }
    }

    fun updateAvailableModels(models: List<ModelInfo>) {
        availableModelsRef.set(models.toList())
    }

    /** Installed models that the image engines can run; the chat image tool resolves its model from these. */
    fun imageModelCandidates(): List<ModelInfo> =
        availableModelsRef.get().filter { it.status == ModelStatus.Available && isImageGenerationModel(it) }

    fun initApplicationContext(context: Context) {
        appContext = context.applicationContext
    }

    private fun resolveChatModels(context: Context?): List<ModelInfo> {
        val snapshot = availableModelsRef.get()
        if (snapshot.isNotEmpty()) {
            return snapshot.filter { model ->
                !isImageGenerationModel(model) &&
                    model.bundle?.capabilities?.task != ModelTask.SpeechRecognition &&
                    model.status == ModelStatus.Available &&
                    (model.type == ModelType.Text || model.type == ModelType.Vision) &&
                    (!model.localPath.isNullOrBlank() || model.bundle != null)
            }
        }
        val ctx = context ?: appContext ?: return emptyList()
        val modelsDir = File(ctx.filesDir, "models")
        return ModelCatalog.defaultModels.filter { model ->
            !isImageGenerationModel(model) &&
                File(modelsDir, model.fileName).let { it.isFile && it.length() > 0L }
        }.map { model ->
            val diskFile = File(modelsDir, model.fileName)
            model.copy(status = ModelStatus.Available, localPath = diskFile.absolutePath)
        }
    }

    override fun listModels(context: Context?): List<LocalModelDescriptor> {
        val ctx = context ?: appContext
        val models = resolveChatModels(ctx)
        val activeId = activeChatModelIdProvider?.invoke().orEmpty().ifBlank { loadedApiModelId }
        val descriptors = models.map { model ->
            LocalModelDescriptor(
                id = model.id,
                name = model.name,
                localPath = model.localPath,
                isLoaded = activeId.isNotBlank() &&
                    (model.id.equals(activeId, ignoreCase = true) ||
                        model.localPath?.equals(activeId, ignoreCase = false) == true)
            )
        }.toMutableList()

        if (ctx != null) {
            EmbeddingModels.installed(ctx).forEach { spec ->
                descriptors.add(
                    LocalModelDescriptor(
                        id = spec.id,
                        name = spec.displayName,
                        ownedBy = "solus-embeddings"
                    )
                )
            }
        }
        return descriptors
    }

    override suspend fun completeChat(
        request: ApiChatCompletionRequest,
        onDelta: (String) -> Unit
    ): ApiChatCompletionResult {
        val ctx = appContext
            ?: return ApiChatCompletionResult(
                modelId = request.model.orEmpty(),
                content = "",
                error = "Solus runtime is not initialized yet.",
                errorStatusCode = 503
            )
        if (request.messages.isEmpty()) {
            return ApiChatCompletionResult(
                modelId = request.model.orEmpty(),
                content = "",
                error = "messages array must contain at least one message.",
                errorStatusCode = 400
            )
        }

        val chatModels = resolveChatModels(ctx)
        val requested = request.model?.trim().orEmpty()
        val loadedId = activeChatModelIdProvider?.invoke().orEmpty().ifBlank { loadedApiModelId }
        val targetModel: ModelInfo? = when {
            requested.isBlank() || requested.equals("default", ignoreCase = true) -> {
                chatModels.firstOrNull {
                    loadedId.isNotBlank() &&
                        (it.id.equals(loadedId, ignoreCase = true) || it.localPath == loadedId)
                } ?: chatModels.firstOrNull()
            }
            else -> {
                chatModels.firstOrNull {
                    it.id.equals(requested, ignoreCase = true) ||
                        it.name.equals(requested, ignoreCase = true) ||
                        it.fileName.equals(requested, ignoreCase = true)
                }
            }
        }

        if (targetModel == null) {
            val detail = if (chatModels.isEmpty()) {
                "No chat model is downloaded. Download a text model in Solus Model Manager first."
            } else {
                "Model '$requested' not found among downloaded models (${chatModels.joinToString { it.id }})."
            }
            return ApiChatCompletionResult(
                modelId = requested.ifBlank { "none" },
                content = "",
                error = detail,
                errorStatusCode = 404
            )
        }

        return ModelRuntimeCoordinator.withRuntime(ModelRuntimeOwner.Chat) {
            inferenceMutex.withLock {
                val manager = attachedChatManager ?: synchronized(this) {
                    fallbackChatManager ?: ChatInferenceManager(ctx).also { fallbackChatManager = it }
                }

                val currentlyLoaded = activeChatModelIdProvider?.invoke().orEmpty().ifBlank { loadedApiModelId }
                val matchesCurrent = manager.isReady &&
                    (currentlyLoaded.equals(targetModel.id, ignoreCase = true) ||
                        (!targetModel.localPath.isNullOrBlank() && currentlyLoaded == targetModel.localPath))

                if (!matchesCurrent) {
                    val path = targetModel.localPath
                        ?: targetModel.bundle?.mainArtifacts?.firstOrNull()?.source?.location.orEmpty()
                    if (path.isBlank() && targetModel.bundle == null) {
                        return@withLock ApiChatCompletionResult(
                            modelId = targetModel.id,
                            content = "",
                            error = "Model '${targetModel.name}' has no readable local path.",
                            errorStatusCode = 500
                        )
                    }
                    loadedApiModelId = targetModel.id
                    loadedApiModelPath = path
                    manager.initialize(
                        modelPath = path,
                        modelId = targetModel.id,
                        modelName = targetModel.name,
                        modelSize = targetModel.size,
                        expectedFileSizeBytes = targetModel.expectedFileSizeBytes,
                        contextWindowTokens = targetModel.contextWindowTokens,
                        bundle = targetModel.bundle,
                        initialThinkingPreference = false
                    )
                }

                // Isolate API turn from interactive UI conversation state.
                markUiDirtyCallback?.invoke()
                manager.resetConversation(thinkingMode = false)

                val structuredTurns = buildStructuredTurns(request.messages)
                val formattedPrompt = formatLegacyPrompt(request.messages)
                val latestUser = request.messages.lastOrNull { it.role.equals("user", ignoreCase = true) }
                    ?.content
                    ?.ifBlank { formattedPrompt }
                    ?: formattedPrompt

                var emittedLength = 0
                val result = try {
                    manager.generateResponseStreaming(
                        prompt = formattedPrompt,
                        rawUserText = latestUser,
                        structuredMessages = if (manager.usesStructuredHistory) structuredTurns else null,
                        restoreStatefulHistory = true,
                        thinkingMode = false,
                        requestId = "api-${UUID.randomUUID()}"
                    ) { accumulated ->
                        if (accumulated.length > emittedLength) {
                            val delta = accumulated.substring(emittedLength)
                            emittedLength = accumulated.length
                            if (delta.isNotEmpty()) {
                                onDelta(delta)
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    markUiDirtyCallback?.invoke()
                    throw cancelled
                }

                markUiDirtyCallback?.invoke()

                if (result.status == RequestTerminalStatus.Failed) {
                    return@withLock ApiChatCompletionResult(
                        modelId = targetModel.id,
                        content = "",
                        error = result.error ?: "On-device inference failed.",
                        errorStatusCode = 500
                    )
                }

                val finalText = result.text
                if (finalText.length > emittedLength) {
                    onDelta(finalText.substring(emittedLength))
                }
                val promptToks = result.metrics?.promptTokens
                    ?: ((formattedPrompt.length + 3) / 4).coerceAtLeast(1)
                val completionToks = result.metrics?.generatedTokens
                    ?: ((finalText.length + 3) / 4).coerceAtLeast(1)

                ApiChatCompletionResult(
                    modelId = targetModel.id,
                    content = finalText,
                    promptTokens = promptToks,
                    completionTokens = completionToks,
                    finishReason = if (result.status == RequestTerminalStatus.Stopped) "length" else "stop"
                )
            }
        }
    }

    override suspend fun createEmbeddings(
        inputs: List<String>,
        requestedModel: String?
    ): ApiEmbeddingResult {
        if (inputs.isEmpty()) {
            return ApiEmbeddingResult(
                modelId = requestedModel.orEmpty(),
                error = "input must be a non-empty string or array of strings.",
                errorStatusCode = 400
            )
        }
        val ctx = appContext
            ?: return ApiEmbeddingResult(
                modelId = requestedModel.orEmpty(),
                error = "Solus runtime is not initialized yet.",
                errorStatusCode = 503
            )

        return embeddingMutex.withLock {
            val useLexical = requestedModel?.equals(EmbeddingModels.LEXICAL_ID, ignoreCase = true) == true
            val engine: SemanticEmbeddingEngine = if (useLexical) {
                UniversalSemanticEmbeddingEngine()
            } else {
                // Requested model if it names an installed-or-known spec, otherwise the one selected in settings.
                val spec = requestedModel?.takeIf { it.isNotBlank() }?.let { EmbeddingModels.find(ctx, it) }
                    ?: EmbeddingModels.selectedOrDefault(ctx)
                if (!EmbeddingModels.isInstalled(ctx, spec)) {
                    return@withLock ApiEmbeddingResult(
                        modelId = spec.id,
                        error = "Local embedding model '${spec.id}' is not downloaded. Open Solus Model Manager -> Document Search Embedder to download it.",
                        errorStatusCode = 503
                    )
                }
                val existing = cachedEmbeddingEngine
                if (existing != null && existing.algorithmId == spec.id) {
                    existing
                } else {
                    existing?.release()
                    EmbeddingModels.createEngine(ctx, spec).also { cachedEmbeddingEngine = it }
                }
            }

            val vectors = engine.embedBatch(inputs)
            val promptTokens = inputs.sumOf { ((it.length + 3) / 4).coerceAtLeast(1) }
            ApiEmbeddingResult(
                modelId = engine.algorithmId,
                vectors = vectors,
                promptTokens = promptTokens
            )
        }
    }

    internal fun buildStructuredTurns(messages: List<ApiChatMessage>): List<Pair<String, String>> =
        messages.mapNotNull { msg ->
            val normalizedRole = when (msg.role.trim().lowercase()) {
                "system", "developer" -> "system"
                "assistant" -> "assistant"
                "user" -> "user"
                else -> "user"
            }
            val text = msg.content.trim()
            if (text.isEmpty()) null else normalizedRole to text
        }

    internal fun formatLegacyPrompt(messages: List<ApiChatMessage>): String {
        val systemParts = messages.filter {
            it.role.trim().lowercase() in setOf("system", "developer") && it.content.isNotBlank()
        }.joinToString("\n\n") { it.content.trim() }

        val nonSystem = messages.filter {
            it.role.trim().lowercase() !in setOf("system", "developer") && it.content.isNotBlank()
        }
        val body = if (nonSystem.size == 1 && nonSystem.first().role.equals("user", ignoreCase = true)) {
            nonSystem.first().content.trim()
        } else {
            nonSystem.joinToString("\n") { msg ->
                val label = if (msg.role.equals("assistant", ignoreCase = true)) "Assistant" else "User"
                "$label: ${msg.content.trim()}"
            } + "\nAssistant:"
        }
        return if (systemParts.isBlank()) body else "$systemParts\n\n$body"
    }
}

