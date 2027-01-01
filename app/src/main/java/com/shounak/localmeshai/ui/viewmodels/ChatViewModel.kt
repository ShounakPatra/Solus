package com.shounak.localmeshai.ui.viewmodels

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shounak.localmeshai.ai.ChatInferenceManager
import com.shounak.localmeshai.utils.CrashReportManager
import com.shounak.localmeshai.utils.InitCrashGuard
import com.shounak.localmeshai.utils.ModelOutputSanitizer
import com.shounak.localmeshai.utils.ModelResponseQuality
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import com.shounak.localmeshai.utils.RegistrationToken
import com.shounak.localmeshai.utils.ModelRuntimeOwner
import com.shounak.localmeshai.utils.ModelSourceResolver
import com.shounak.localmeshai.utils.ThinkingTextUtils
import com.shounak.localmeshai.utils.AppCacheCleaner
import com.shounak.localmeshai.ai.ModelLoadController
import com.shounak.localmeshai.ai.ModelLoadIdentity
import com.shounak.localmeshai.ai.ModelLoadState
import com.shounak.localmeshai.ai.ModelLoadStage
import com.shounak.localmeshai.models.ModelBundle
import com.shounak.localmeshai.ai.ModelActualConfiguration
import com.shounak.localmeshai.ai.GgufExecutionProfile
import com.shounak.localmeshai.models.state.InferenceSessionState
import com.shounak.localmeshai.utils.DeviceUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.net.Uri
import com.shounak.localmeshai.rag.RagIngestionResult
import com.shounak.localmeshai.rag.RagManager
import com.shounak.localmeshai.rag.store.RagDocumentSummary
import com.shounak.localmeshai.utils.InferenceTiming
import com.shounak.localmeshai.utils.ChatRuntimePolicy
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AttachmentViewerUtils
import com.shounak.localmeshai.ai.EmptyResponseReason
import com.shounak.localmeshai.ai.RequestProgress
import com.shounak.localmeshai.ai.RequestTerminalStatus
import com.shounak.localmeshai.ai.InferenceMetrics
import com.shounak.localmeshai.ai.InferenceExecutionResult
import com.shounak.localmeshai.ai.PreparedAttachment
import com.shounak.localmeshai.ai.DocumentPreparation
import com.shounak.localmeshai.data.ChatSessionRepository
import com.shounak.localmeshai.utils.AttachedDocumentContext
import kotlinx.coroutines.NonCancellable
import com.shounak.localmeshai.memory.MemoryCategory
import com.shounak.localmeshai.memory.MemoryEntry
import com.shounak.localmeshai.memory.PersistentMemoryManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

@Immutable
data class ChatMessage(
    val text: String,
    val isUser: Boolean,
    val id: String = UUID.randomUUID().toString(),
    val ragSources: List<String> = emptyList(),
    val ragChunkCount: Int = 0,
    val ragTopMatchPct: Int = 0,
    val documentName: String? = null,
    val documentPath: String? = null,
    val progress: RequestProgress? = null,
    val terminalStatus: RequestTerminalStatus? = null,
    val metrics: InferenceMetrics? = null,
    val errorMessage: String? = null,
    val requestId: String? = null,
    val attemptId: Int = 1,
    val reasoningText: String? = null,
    val isThinkingActive: Boolean = false,
    val userMessageId: String? = null,
    val emptyReason: EmptyResponseReason? = null,
    val revision: Int = 0,
    val responseFormatVersion: Int = 0,
    val toolUses: List<com.shounak.localmeshai.ai.tools.ToolUse> = emptyList(),
    val ragPassages: List<com.shounak.localmeshai.features.RagPassage> = emptyList(),
    val ragDocumentId: String? = null,
    val imagePath: String? = null,
    val imageSeed: Long? = null,
    val imageGenerationTimeMs: Long? = null,
    val imageModelName: String? = null,
    val imageStageTimings: String? = null,
    val modelName: String? = null
)

@Immutable
data class ChatSession(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>,
    val updatedAt: Long,
    val documentId: String? = null,
    val backendPreference: String? = null,
    val attachedWorkspaceIds: List<String> = emptyList(),
    val sourceSessionId: String? = null
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val conversationPrivacy = com.shounak.localmeshai.features.ConversationPrivacy()
    private val _temporaryChat = conversationPrivacy.temporary
    val temporaryChat = conversationPrivacy.temporary
    private val temporaryAttachments by lazy {
        com.shounak.localmeshai.data.ChatAttachmentStore(getApplication<Application>().cacheDir.resolve("temporary_chats/text"))
    }
    private val attachmentStoreForChat get() = if (_temporaryChat.value) temporaryAttachments else sessionRepository.attachmentStore
    /** Knowledge-base document chosen for the next message; shown as a removable composer chip. */
    private val _pendingLibraryDocument = MutableStateFlow<com.shounak.localmeshai.rag.LibraryDocumentSelection?>(null)
    val pendingLibraryDocument = _pendingLibraryDocument.asStateFlow()
    private var pendingRagDocumentId: String?
        get() = _pendingLibraryDocument.value?.id
        set(value) {
            _pendingLibraryDocument.value = value?.let { id ->
                com.shounak.localmeshai.rag.LibraryDocumentSelection(id,
                    ragManager.indexedDocuments.firstOrNull { it.documentId == id }?.documentName ?: "Library document")
            }
        }
    fun clearPendingLibraryDocument() { pendingRagDocumentId = null }
    fun setTemporaryChat(enabled: Boolean): Boolean = conversationPrivacy.setForNewChat(
        enabled, isNewChat = messages.isEmpty() && _currentSessionId.value == null && _pendingSessionId.value == null,
        busy = generationJob?.isActive == true || _isGenerating.value || _isStopping.value || _isInitializing.value || _isDeletingHistory.value
    ).also { changed -> if (changed) pendingRagDocumentId = null }
    fun refreshHistory() { viewModelScope.launch { loadSessionsAsync() } }
    fun editAndRegenerate(userMessageId: String, replacement: String? = null) {
        if (generationJob?.isActive == true || _isInitializing.value) return
        if (_isGenerating.value || _isStopping.value || _isDeletingHistory.value) return
        val sessionId = _currentSessionId.value ?: _pendingSessionId.value ?: return
        val index = messages.indexOfFirst { it.isUser && it.id == userMessageId }
        if (index < 0 || replacement != null && replacement.isBlank()) return
        val original = messages[index]
        if (listOf(original.documentPath).filterNotNull().any { it.isNotBlank() && !File(it).isFile }) {
            _error.value = "A required attachment is missing. The conversation was preserved."
            return
        }
        val modelPath = currentModelPath
        if (replacement == null && modelPath == null) {
            _error.value = "Choose a model before regenerating this conversation."
            return
        }
        val attachmentName = original.documentName.orEmpty()
        val needsMedia = listOf(".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".mp3", ".wav", ".m4a", ".aac", ".ogg").any { attachmentName.endsWith(it, true) }
        if (modelPath != null && needsMedia && !ChatRuntimePolicy.supportsAttachments(modelPath, inferenceManager.runtimeCapabilities?.capabilities ?: currentBundle?.capabilities)) {
            _error.value = "Choose a model that supports this attachment before editing."; return
        }
        val revised = try { com.shounak.localmeshai.features.ConversationEdits.text(messages.toList(), userMessageId, replacement) }
        catch (error: IllegalArgumentException) { _error.value = error.message; return }
        messages.clear(); messages.addAll(revised)
        currentSessionDocumentId = null
        pendingRagDocumentId = null
        val position = chatSessions.indexOfFirst { it.id == sessionId }
        if (position >= 0) chatSessions[position] = chatSessions[position].copy(messages = revised, documentId = null, updatedAt = System.currentTimeMillis())
        resetRuntimeConversationBeforeNextSend = true
        persistSessions()
        if (modelPath == null) {
            _error.value = "Prompt updated. Choose a model to generate a new response."
            return
        }
        retryMessage(sessionId, userMessageId)
    }

    private val inferenceManager = ChatInferenceManager(application)
    val sessionRepository = ChatSessionRepository.getInstance(application)
    val messages = mutableStateListOf<ChatMessage>()
    val chatSessions = mutableStateListOf<ChatSession>()

    private val _lastInferenceTime = MutableStateFlow(0L)
    val lastInferenceTime = _lastInferenceTime.asStateFlow()

    private val _isInitializing = MutableStateFlow(false)
    val isInitializing = _isInitializing.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating = _isGenerating.asStateFlow()

    private val _isStopping = MutableStateFlow(false)
    val isStopping = _isStopping.asStateFlow()

    private val _isModelReady = MutableStateFlow(false)
    val isModelReady = _isModelReady.asStateFlow()

    private val _sessionState = MutableStateFlow<InferenceSessionState>(InferenceSessionState.Idle())
    val sessionState: StateFlow<InferenceSessionState> = _sessionState.asStateFlow()
    val toolTurnState: StateFlow<com.shounak.localmeshai.models.state.ToolTurnState> = inferenceManager.toolTurnState

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private val _tokensPerSecond = MutableStateFlow(0f)
    val tokensPerSecond = _tokensPerSecond.asStateFlow()

    private val _thinkingMode = MutableStateFlow(false)
    val thinkingMode = _thinkingMode.asStateFlow()

    val ragManager: RagManager = RagManager.getInstance(application)
    val workspaceManager: com.shounak.localmeshai.rag.workspace.PersistentWorkspaceManager =
        com.shounak.localmeshai.rag.workspace.PersistentWorkspaceManager.getInstance(application)
    private val _attachedWorkspaceIds = MutableStateFlow<List<String>>(emptyList())
    val attachedWorkspaceIds = _attachedWorkspaceIds.asStateFlow()
    private val _workspaceWarning = MutableStateFlow<String?>(null)
    val workspaceWarning = _workspaceWarning.asStateFlow()

    fun dismissWorkspaceWarning() { _workspaceWarning.value = null }

    fun toggleWorkspaceAttachment(workspaceId: String) {
        val cleanId = workspaceId.trim()
        if (cleanId.isEmpty()) return
        val current = _attachedWorkspaceIds.value
        val next = if (cleanId in current) current - cleanId else (current + cleanId).distinct()
        _attachedWorkspaceIds.value = next
        syncAttachedWorkspacesIntoActiveSession(next)
    }

    fun detachWorkspace(workspaceId: String) {
        val next = _attachedWorkspaceIds.value - workspaceId
        _attachedWorkspaceIds.value = next
        syncAttachedWorkspacesIntoActiveSession(next)
    }

    private fun syncAttachedWorkspacesIntoActiveSession(ids: List<String>) {
        if (_temporaryChat.value) return
        val sessionId = _currentSessionId.value ?: return
        val idx = chatSessions.indexOfFirst { it.id == sessionId }
        if (idx >= 0) {
            val prev = chatSessions[idx]
            if (prev.attachedWorkspaceIds != ids) {
                chatSessions[idx] = prev.copy(attachedWorkspaceIds = ids)
                persistSessions()
            }
        }
    }

    private val appSettings = AppSettings.getInstance(application)

    private val _isRagActive = MutableStateFlow(appSettings.settings.value.enableRag)
    val isRagActive = _isRagActive.asStateFlow()

    private val _indexedRagDocuments = MutableStateFlow<List<com.shounak.localmeshai.rag.store.RagDocumentSummary>>(emptyList())
    val indexedRagDocuments = _indexedRagDocuments.asStateFlow()

    private val _ragIngestionStatus = MutableStateFlow<String?>(null)
    val ragIngestionStatus = _ragIngestionStatus.asStateFlow()

    val memoryManager: PersistentMemoryManager = PersistentMemoryManager.getInstance(application)

    private val _isPersistentMemoryActive = MutableStateFlow(appSettings.settings.value.enablePersistentMemory)
    val isPersistentMemoryActive = _isPersistentMemoryActive.asStateFlow()

    private val _memories = MutableStateFlow<List<com.shounak.localmeshai.memory.MemoryEntry>>(emptyList())
    val memories = _memories.asStateFlow()

    private val _memoryFeedbackEvent = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val memoryFeedbackEvent = _memoryFeedbackEvent.asSharedFlow()

    private val _activeRequestIdState = MutableStateFlow<String?>(null)
    val activeRequestIdState = _activeRequestIdState.asStateFlow()

    @Volatile private var activeRequestIdInternal: String? = null
    var activeRequestId: String?
        get() = activeRequestIdInternal
        private set(value) {
            activeRequestIdInternal = value
            _activeRequestIdState.value = value
        }

    @Volatile private var externalTemporaryDraftMode = false
    @Volatile private var pendingLaunchDraftTarget: String? = null

    private val draftCoordinator = com.shounak.localmeshai.data.ChatDraftCoordinator(
        com.shounak.localmeshai.data.ChatDraftStore.get(application)
    ) { _temporaryChat.value || externalTemporaryDraftMode }
    private var draftSaveJob: Job? = null

    private val _draftText = MutableStateFlow("")
    val draftText = _draftText.asStateFlow()

    private val _sessionIdsWithDrafts = MutableStateFlow<Set<String>>(emptySet())
    /** Saved chats with an unsent draft, shown as a pencil in the chat history. */
    val sessionIdsWithDrafts = _sessionIdsWithDrafts.asStateFlow()

    private fun refreshDraftIndicators() {
        _sessionIdsWithDrafts.value = draftCoordinator.sessionIdsWithDrafts()
    }

    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId = _currentSessionId.asStateFlow()

    /** Session selected while no model is ready; promoted when [isModelReady] becomes true. */
    private val _pendingSessionId = MutableStateFlow<String?>(null)
    val pendingSessionId = _pendingSessionId.asStateFlow()

    private val _activeBackend = MutableStateFlow<String?>(null)
    val activeBackend = _activeBackend.asStateFlow()

    private var currentModelPath: String? = null
    /** The model this chat is set to use, loaded or not. */
    val selectedModelPath: String? get() = currentModelPath
    private var currentBundle: ModelBundle? = null
    private var currentModelId: String = ""
    private val _currentModelNameFlow = MutableStateFlow("")
    private var currentModelName: String
        get() = _currentModelNameFlow.value
        set(value) {
            _currentModelNameFlow.value = value
        }
    private var currentModelSize: String = ""
    private var currentContextWindowTokens: Int? = null
    private var currentAllowUnsafeOverride: Boolean = false
    private var lastLoadedBackendPreference: String? = null
    private var currentRequestedIdentity: ModelLoadIdentity? = null
    private var currentLoadedIdentity: ModelLoadIdentity? = null
    private val _runtimeCapabilities = MutableStateFlow<com.shounak.localmeshai.models.ModelCapabilitySnapshot?>(null)
    val runtimeCapabilities = _runtimeCapabilities.asStateFlow()
    @Volatile private var currentModelEpoch: Long = 0L
    private var initGeneration: Int = 0
    private var initJob: Job? = null
    private var generationJob: Job? = null
    private var imageGenJob: Job? = null
    private val _activeImageRequestIdState = MutableStateFlow<String?>(null)
    val activeImageRequestIdState = _activeImageRequestIdState.asStateFlow()
    @Volatile private var activeImageRequestIdInternal: String? = null
    private var activeImageRequestId: String?
        get() = activeImageRequestIdInternal
        set(value) {
            activeImageRequestIdInternal = value
            _activeImageRequestIdState.value = value
        }
    @Volatile private var activeImageSessionId: String? = null
    @Volatile private var activeImageAssistantIdx: Int = -1
    private val cancelledImageRequestIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val _imageGenerationState = MutableStateFlow<com.shounak.localmeshai.models.state.ImageGenerationState>(
        com.shounak.localmeshai.models.state.ImageGenerationState.Idle
    )
    val imageGenerationState = _imageGenerationState.asStateFlow()
    private val _isDeletingHistory = MutableStateFlow(false)
    val isDeletingHistory = _isDeletingHistory.asStateFlow()
    private var autoUnloadJob: Job? = null
    private var chatDefaultsReloadJob: Job? = null
    private var imageGenWakeLock: android.os.PowerManager.WakeLock? = null

    private fun setImageGenWakeLockHeld(held: Boolean) {
        try {
            if (held) {
                val lock = imageGenWakeLock ?: run {
                    val pm = getApplication<Application>().getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
                    pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "Solus::ActiveInferenceWakeLock")
                        ?.apply { setReferenceCounted(false) }
                        ?.also { imageGenWakeLock = it }
                }
                if (lock != null && !lock.isHeld) {
                    lock.acquire(3L * 60L * 60L * 1000L)
                }
            } else {
                imageGenWakeLock?.let { lock ->
                    if (lock.isHeld) lock.release()
                }
            }
        } catch (_: Throwable) {}
    }
    @Volatile private var resetRuntimeConversationBeforeNextSend = false
    @Volatile private var lastRuntimeThinkingMode: Boolean? = null
    private var coordinatorToken: RegistrationToken? = null
    private var lastShutdownResult: com.shounak.localmeshai.ai.ShutdownResult? = null
    @Volatile var voiceStreamingObserver: com.shounak.localmeshai.ai.voice.VoiceStreamingObserver? = null
    val currentActiveRequestId: String? get() = activeRequestId

    fun retryMessage(sessionId: String, userMessageId: String) {
        if (_isDeletingHistory.value) return
        if (_isGenerating.value || generationJob?.isActive == true) return
        val session = chatSessions.firstOrNull { it.id == sessionId }
            ?: if (_temporaryChat.value && _currentSessionId.value == sessionId) ChatSession(sessionId, "Temporary chat", messages.toList(), 0L) else return
        val userMsg = session.messages.firstOrNull { it.isUser && it.id == userMessageId } ?: return

        if (_currentSessionId.value != sessionId) {
            selectChatSession(sessionId)
        }
        if (_pendingSessionId.value == sessionId) {
            _currentSessionId.value = sessionId
            _pendingSessionId.value = null
        }
        if (_currentSessionId.value != sessionId) return

        // Only the message that attached a file replays it. A follow-up that an older build stamped with the
        // same path is retried as the follow-up it was, so it reads the upload only if the question asks for it.
        val turnHistory = session.messages.map { it.toTurnDocumentEntry() }
        val docPath = userMsg.documentPath
            ?.takeIf { com.shounak.localmeshai.rag.TurnDocumentPlanner.isOriginalUpload(turnHistory, userMsg.id) }
        val retryLibraryDocumentId = if (docPath.isNullOrBlank())
            com.shounak.localmeshai.rag.TurnDocumentPlanner.libraryDocumentId(turnHistory, userMsg.id) else null
        val retryUploadId = if (docPath.isNullOrBlank()) null else userMsg.ragDocumentId
            ?: if (_temporaryChat.value) null else com.shounak.localmeshai.rag.LegacyDocumentLink.repairId(docPath, null,
                attachmentStoreForChat, com.shounak.localmeshai.data.ChatKind.Text, sessionId)
        if (!docPath.isNullOrBlank()) {
            val file = File(docPath)
            if (!file.exists()) {
                _error.value = "Referenced document file is missing or unavailable for retry: ${file.name}"
                return
            }
        }

        val path = currentModelPath
        if (path == null) {
            _error.value = "Choose and initialise a chat model first."
            return
        }
        if (!docPath.isNullOrBlank()) {
            val fileName = userMsg.documentName ?: "document"
            val isImageOrAudio = listOf(".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".mp3", ".wav", ".m4a", ".aac", ".ogg")
                .any { fileName.endsWith(it, ignoreCase = true) }
            val isMultimodal = ChatRuntimePolicy.supportsAttachments(path, inferenceManager.runtimeCapabilities?.capabilities ?: currentBundle?.capabilities)
            if (isImageOrAudio && !isMultimodal) {
                _error.value = "The selected model is a text-only model. Image or audio input requires a multimodal model from the Models tab."
                return
            }
        }

        if (com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isSingleGraphT2iPath(path, currentBundle, currentModelId)) {
            val resolvedT2i = resolveInstalledT2iOrReportError(path, currentBundle) ?: return
            generateImage(prompt = userMsg.text, t2iModel = resolvedT2i, userDisplayPrompt = userMsg.text)
            return
        }
        if (com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiSelection(path, currentBundle, currentModelId)) {
            val resolvedBonsai = resolveInstalledBonsaiOrReportError(path) ?: return
            generateBonsaiImage(prompt = userMsg.text, bonsaiModel = resolvedBonsai, userDisplayPrompt = userMsg.text)
            return
        }
        if (isSdGgufBundle(currentBundle)) {
            _error.value = SD_NOT_A_CHAT_MODEL
            return
        }

        autoUnloadJob?.cancel()

        val userIdx = messages.indexOfFirst { it.isUser && it.id == userMessageId }
        if (userIdx < 0) return

        val assistantIndex = messages.indexOfFirst { !it.isUser && (it.userMessageId == userMessageId || it.id == userMsg.id) }
        val nextAttempt = if (assistantIndex >= 0) {
            messages[assistantIndex].attemptId + 1
        } else {
            1
        }
        val newRequestId = UUID.randomUUID().toString()

        val initialProgress = if (!_isModelReady.value) RequestProgress.LoadingModel else RequestProgress.PreparingInput
        val initialPlaceholder = if (!_isModelReady.value) "Loading model…" else "Preparing input…"
        val placeholderAssistant = ChatMessage(
            id = if (assistantIndex >= 0 && assistantIndex < messages.size) messages[assistantIndex].id else UUID.randomUUID().toString(),
            text = initialPlaceholder,
            isUser = false,
            userMessageId = userMsg.id,
            attemptId = nextAttempt,
            requestId = newRequestId,
            progress = initialProgress,
            terminalStatus = null,
            errorMessage = null,
            modelName = currentModelName.takeIf { it.isNotBlank() }
        )

        val actualAssistantIndex = if (assistantIndex >= 0 && assistantIndex < messages.size) {
            messages[assistantIndex] = placeholderAssistant
            assistantIndex
        } else {
            messages.add(userIdx + 1, placeholderAssistant)
            userIdx + 1
        }

        val sIdx = chatSessions.indexOfFirst { it.id == sessionId }
        if (sIdx >= 0) {
            val sessionList = session.messages.toMutableList()
            val sessAssistantIdx = sessionList.indexOfFirst { !it.isUser && (it.userMessageId == userMessageId || it.id == userMsg.id) }
            if (sessAssistantIdx >= 0) {
                sessionList[sessAssistantIdx] = placeholderAssistant
            } else {
                val sessionUserIdx = sessionList.indexOfFirst { it.isUser && it.id == userMessageId }
                if (sessionUserIdx >= 0) {
                    sessionList.add(sessionUserIdx + 1, placeholderAssistant)
                } else {
                    sessionList.add(placeholderAssistant)
                }
            }
            chatSessions[sIdx] = session.copy(messages = sessionList)
        }

        saveCurrentSession()

        startChatGeneration(
            userText = userMsg.text,
            userMsgId = userMsg.id,
            documentUri = docPath?.let { Uri.fromFile(File(it)) },
            documentName = if (docPath != null) userMsg.documentName else null,
            documentPath = docPath,
            requestId = newRequestId,
            attemptId = nextAttempt,
            assistantIndex = actualAssistantIndex,
            targetSessionId = sessionId,
            isRetry = true,
            ownUploadId = retryUploadId,
            libraryDocumentId = retryLibraryDocumentId
        )
    }

    fun retryLastFailedMessage() {
        val sId = _currentSessionId.value ?: _pendingSessionId.value ?: return
        val failedAssistant = messages.lastOrNull { !it.isUser && (it.terminalStatus == RequestTerminalStatus.Failed || it.errorMessage != null) } ?: return
        val userMsgId = failedAssistant.userMessageId ?: messages.takeWhile { it.id != failedAssistant.id }.lastOrNull { it.isUser }?.id ?: return
        retryMessage(sId, userMsgId)
    }
    val composerAttachments = com.shounak.localmeshai.ui.models.ComposerAttachments()
    val automaticModelSelection = com.shounak.localmeshai.ui.models.AutomaticModelSelection()
    private val ioMutex = com.shounak.localmeshai.ai.SharedRequestCoordinator.inferenceMutex
    private var releaseJob: Job? = null
    private var pendingClearSelection = false
    private val documentPreparation = DocumentPreparation(application, viewModelScope)

    val modelLoadController = ModelLoadController()
    val modelLoadState: StateFlow<ModelLoadState> = modelLoadController.loadState

    private val sessionPersistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionPersistenceChannel = Channel<List<ChatSession>>(Channel.CONFLATED)

    fun cancelModelInitialization() {
        val opId = modelLoadController.activeOperationId
        viewModelScope.launch {
            if (opId != null) {
                modelLoadController.cancelActiveOperation(targetOperationId = opId, reason = "Cancelled by user")
            }
            inferenceManager.cancelGeneration()
        }
    }

    fun stageDocumentAttachment(uri: Uri, name: String) = documentPreparation.stage(uri, name)
    fun cancelStagedDocument() = documentPreparation.cancel()


    private fun isModelWorking(): Boolean =
        _isGenerating.value ||
            _isInitializing.value ||
            _isStopping.value ||
            _imageGenerationState.value.isActive ||
            generationJob?.isActive == true ||
            imageGenJob?.isActive == true ||
            initJob?.isActive == true ||
            ModelRuntimeCoordinator.isRuntimeBusy.value

    fun resetAutoUnloadTimer() {
        autoUnloadJob?.cancel()
        autoUnloadJob = null

        val timeoutMinutes = appSettings.settings.value.autoUnloadMinutes
        if (timeoutMinutes <= 0) return
        if (!_isModelReady.value || isModelWorking()) return

        autoUnloadJob = viewModelScope.launch {
            delay(timeoutMinutes * 60 * 1000L)
            if (_isModelReady.value && !isModelWorking()) {
                Log.i("ChatViewModel", "Auto-unloading idle chat model after $timeoutMinutes minute(s) of inactivity")
                releaseModel(clearCoordinator = true, clearSelection = false)
            }
        }
    }

    init {
        // Unsent text is restored before any model is initialized, so drafts survive launch.
        val launchTarget = draftCoordinator.peekLastRestorableTarget()
        if (launchTarget != null && launchTarget != com.shounak.localmeshai.data.ChatDraftStore.NEW_CHAT_DRAFT_KEY) {
            pendingLaunchDraftTarget = launchTarget
            _draftText.value = draftCoordinator.loadFor(launchTarget)
        } else {
            _draftText.value = draftCoordinator.loadFor(_currentSessionId.value)
        }
        refreshDraftIndicators()
        viewModelScope.launch {
            sessionRepository.externalChanges.collect { loadSessionsAsync() }
        }
        viewModelScope.launch {
            com.shounak.localmeshai.features.WorkspacePreferences.get(getApplication()).profileChanges.collect { ids ->
                if (currentModelId in ids) {
                    val path = currentModelPath
                    releaseModel(clearCoordinator = true, clearSelection = false)
                    if (path != null) initModel(path, modelId = currentModelId, modelName = currentModelName,
                        modelSize = currentModelSize, contextWindowTokens = defaultProfileContext,
                        allowUnsafeOverride = currentAllowUnsafeOverride, forceReload = true, bundle = currentBundle)
                }
            }
        }

        sessionPersistenceScope.launch {
            for (snapshot in sessionPersistenceChannel) {
                writeSessionsToStorage(snapshot)
            }
        }
        viewModelScope.launch {
            modelLoadController.loadState.collect { state ->
                when (state) {
                    is ModelLoadState.Ready -> {
                        publishRuntimeCapabilities()
                        _isInitializing.value = false
                        val isT2iReady = (currentLoadedIdentity?.runtimeKind == "ONNX T2I" &&
                            com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(getApplication()).isSessionLoaded.value) ||
                            currentLoadedIdentity?.runtimeKind == "SD GGUF" ||
                            currentLoadedIdentity?.runtimeKind == "Bonsai LiteRT"
                        _isModelReady.value = inferenceManager.isReady || isT2iReady
                        _sessionState.value = InferenceSessionState.Ready(
                            modelId = currentModelId,
                            backendDisplayName = _activeBackend.value ?: "",
                            configuration = state.actualConfiguration
                        )
                    }
                    is ModelLoadState.Loading -> {
                        _isInitializing.value = true
                        _runtimeCapabilities.value = null
                        _isModelReady.value = false
                        _sessionState.value = InferenceSessionState.Preparing(
                            modelId = currentModelId,
                            stage = state.stage,
                            progressFraction = state.progressFraction,
                            elapsedMs = state.elapsedMs
                        )
                    }
                    is ModelLoadState.Stopping -> {
                        _isInitializing.value = true
                        _runtimeCapabilities.value = null
                        _isModelReady.value = false
                        _sessionState.value = InferenceSessionState.Stopping(
                            modelId = currentModelId,
                            requestId = activeRequestId ?: "",
                            targetState = "unloaded"
                        )
                    }
                    is ModelLoadState.Failed -> {
                        _isInitializing.value = false
                        _runtimeCapabilities.value = null
                        _isModelReady.value = false
                        _error.value = state.typedError
                        _sessionState.value = InferenceSessionState.Failed(
                            modelId = currentModelId,
                            reason = state.reason,
                            canRetry = true
                        )
                    }
                    is ModelLoadState.ShutdownStalled -> {
                        _isInitializing.value = false
                        _runtimeCapabilities.value = null
                        _isModelReady.value = false
                        _error.value = "Native runtime shutdown stalled. Please restart the app."
                        _sessionState.value = InferenceSessionState.Failed(
                            modelId = currentModelId,
                            reason = com.shounak.localmeshai.ai.ModelLoadFailureReason.StalledShutdown(30_000L),
                            canRetry = false
                        )
                    }
                    is ModelLoadState.Unloaded -> {
                        _isInitializing.value = false
                        _runtimeCapabilities.value = null
                        _isModelReady.value = false
                        _sessionState.value = InferenceSessionState.Idle()
                    }
                }
            }
        }
        coordinatorToken = ModelRuntimeCoordinator.register(
            owner = ModelRuntimeOwner.Chat,
            loadedModelIdentity = { currentLoadedIdentity?.modelPath ?: currentModelPath ?: currentModelId },
            stableModelIdProvider = { currentModelId },
            modelPathProvider = { currentModelPath ?: currentLoadedIdentity?.modelPath.orEmpty() },
            loadOperationIdProvider = { modelLoadController.activeOperationId.orEmpty() },
            isInitializingProvider = { _isInitializing.value },
            requestStop = {
                initGeneration++
                inferenceManager.cancelInitialization()
                initJob?.cancel()
                generationJob?.cancel()
                inferenceManager.cancelGeneration()
                val opId = modelLoadController.activeOperationId
                if (opId != null) {
                    viewModelScope.launch {
                        modelLoadController.cancelActiveOperation(targetOperationId = opId, reason = "Runtime coordinator displacement")
                    }
                }
                if (_isInitializing.value) {
                    _isInitializing.value = false
                    _isModelReady.value = false
                    _sessionState.value = InferenceSessionState.Idle()
                }
            }
        ) {
            withContext(Dispatchers.Main.immediate) { releaseModel(clearCoordinator = false) }
            val joinOk = ModelRuntimeCoordinator.awaitReleaseJob(releaseJob, timeoutMs = 20_000L)
            if (!joinOk) {
                com.shounak.localmeshai.ai.ShutdownResult.TimedOut
            } else {
                lastShutdownResult ?: if (inferenceManager.isReady) {
                    com.shounak.localmeshai.ai.ShutdownResult.Failed(IllegalStateException("Chat inference manager still ready after release"))
                } else {
                    com.shounak.localmeshai.ai.ShutdownResult.Success
                }
            }
        }
        com.shounak.localmeshai.ai.SharedRequestCoordinator.attachChatRuntime(
            context = application,
            manager = inferenceManager,
            activeModelIdProvider = { currentModelId },
            markUiConversationDirty = { resetRuntimeConversationBeforeNextSend = true }
        )
        viewModelScope.launch(Dispatchers.IO) {
            loadSessionsAsync()
            memoryManager.loadAsync()
            ragManager.loadAsync()
            workspaceManager.refreshWorkspaces()
            _memories.value = memoryManager.getAllMemories()
            _indexedRagDocuments.value = ragManager.indexedDocuments
            com.shounak.localmeshai.data.StartupCoordinator.getInstance(application).awaitCrashGuardChecked()
            val crashMsg = InitCrashGuard.consumeLastCrashMessage(application)
            if (crashMsg != null) {
                withContext(Dispatchers.Main.immediate) {
                    messages.add(ChatMessage("⚠️ $crashMsg\n\nTry a MediaPipe (.task) model instead.", false))
                }
            }
        }
        // Promote any deferred history selection once a model finishes initialising.
        viewModelScope.launch {
            isModelReady.collect { ready ->
                if (ready) {
                    com.shounak.localmeshai.utils.ModelUsageStore.get(getApplication()).recordUsed(currentModelId)
                    commitPendingSession()
                }
            }
        }
        // Auto-unload idle model timer (suppressed whenever any text or image job is active)
        viewModelScope.launch {
            combine(
                isModelReady,
                isGenerating,
                isInitializing,
                _isStopping,
                _imageGenerationState,
                ModelRuntimeCoordinator.isRuntimeBusy
            ) { values ->
                val ready = values[0] as Boolean
                val generating = values[1] as Boolean
                val initializing = values[2] as Boolean
                val stopping = values[3] as Boolean
                val imgState = values[4] as com.shounak.localmeshai.models.state.ImageGenerationState
                val runtimeBusy = values[5] as Boolean
                ready && !generating && !initializing && !stopping && !imgState.isActive && !runtimeBusy
            }.distinctUntilChanged().collect { shouldArm ->
                if (shouldArm && !isModelWorking()) {
                    resetAutoUnloadTimer()
                } else {
                    autoUnloadJob?.cancel()
                    autoUnloadJob = null
                }
            }
        }
        // Keep model loading, preparing, and generation alive in background when opted in.
        com.shounak.localmeshai.services.ModelExecutionController.setChatStopHandler {
            viewModelScope.launch {
                try {
                    if (_imageGenerationState.value.isActive || imageGenJob?.isActive == true) {
                        cancelImageGeneration()
                    }
                    if (_isInitializing.value || modelLoadState.value is com.shounak.localmeshai.ai.ModelLoadState.Loading) {
                        cancelModelInitialization()
                    }
                    if (_isGenerating.value || generationJob?.isActive == true) {
                        stopGenerating()
                    }
                } catch (_: Throwable) {
                }
            }
        }
        viewModelScope.launch {
            combine<Any?, Pair<Boolean, com.shounak.localmeshai.services.ModelExecutionNotificationState>>(
                appSettings.settings.map { it.runModelsInBackground }.distinctUntilChanged(),
                _currentModelNameFlow,
                isInitializing,
                isGenerating,
                _isStopping,
                ModelRuntimeCoordinator.isRuntimeBusy,
                ModelRuntimeCoordinator.activeOwnerFlow,
                modelLoadState,
                _imageGenerationState,
                _sessionState
            ) { values ->
                val enabled = values[0] as Boolean
                val modelName = values[1] as String
                val initializing = values[2] as Boolean
                val generating = values[3] as Boolean
                val stopping = values[4] as Boolean
                val runtimeBusy = values[5] as Boolean
                val activeOwner = values[6] as com.shounak.localmeshai.utils.ModelRuntimeOwner?
                val loadState = values[7] as com.shounak.localmeshai.ai.ModelLoadState
                val imgState = values[8] as com.shounak.localmeshai.models.state.ImageGenerationState
                val sessionState = values[9] as InferenceSessionState
                val chatRuntimeBusy = runtimeBusy && activeOwner == com.shounak.localmeshai.utils.ModelRuntimeOwner.Chat
                val preparingPrompt = generating && sessionState is InferenceSessionState.Preparing
                enabled to com.shounak.localmeshai.services.resolveModelExecutionNotificationState(
                    enabled = enabled,
                    modelName = modelName,
                    isInitializing = initializing,
                    isGenerating = generating,
                    isStopping = stopping,
                    isRuntimeBusy = chatRuntimeBusy,
                    modelLoadState = loadState,
                    imageState = imgState,
                    isPreparingPrompt = preparingPrompt
                )
            }.distinctUntilChanged().collect { (enabled, state) ->
                com.shounak.localmeshai.services.ModelExecutionController.updateChat(
                    context = getApplication(),
                    enabled = enabled,
                    state = state
                )
            }
        }
        viewModelScope.launch {
            combine(
                isInitializing,
                isGenerating,
                _isStopping,
                ModelRuntimeCoordinator.isRuntimeBusy,
                ModelRuntimeCoordinator.activeOwnerFlow,
                modelLoadState,
                _imageGenerationState
            ) { values ->
                val initializing = values[0] as Boolean
                val generating = values[1] as Boolean
                val stopping = values[2] as Boolean
                val runtimeBusy = values[3] as Boolean
                val activeOwner = values[4] as com.shounak.localmeshai.utils.ModelRuntimeOwner?
                val loadState = values[5] as com.shounak.localmeshai.ai.ModelLoadState
                val imgState = values[6] as com.shounak.localmeshai.models.state.ImageGenerationState
                val chatRuntimeBusy = runtimeBusy && activeOwner == com.shounak.localmeshai.utils.ModelRuntimeOwner.Chat
                initializing || generating || stopping || chatRuntimeBusy ||
                    loadState is com.shounak.localmeshai.ai.ModelLoadState.Loading ||
                    imgState.isActive
            }.distinctUntilChanged().collect { active ->
                setImageGenWakeLockHeld(active)
            }
        }
        viewModelScope.launch {
            appSettings.settings
                .map { it.autoUnloadMinutes }
                .distinctUntilChanged()
                .collect {
                    resetAutoUnloadTimer()
                }
        }
        // Reinitialize active model if user changes backend preference in settings
        viewModelScope.launch {
            appSettings.settings
                .map { it.llamaBackendPreference }
                .distinctUntilChanged()
                .drop(1)
                .collect { newPref ->
                    val sid = _currentSessionId.value
                    if (sid != null && !_temporaryChat.value) {
                        val sIdx = chatSessions.indexOfFirst { it.id == sid }
                        if (sIdx >= 0 && chatSessions[sIdx].backendPreference != newPref) {
                            chatSessions[sIdx] = chatSessions[sIdx].copy(backendPreference = newPref)
                            persistSessions()
                        }
                    }
                    val path = currentModelPath
                    if (path != null && (_isModelReady.value || _isInitializing.value)) {
                        Log.i("ChatViewModel", "Backend preference changed to $newPref, reloading active model: $path")
                        initModel(
                            path = path,
                            modelId = currentModelId,
                            modelName = currentModelName,
                            modelSize = currentModelSize,
                            contextWindowTokens = defaultProfileContext,
                            allowUnsafeOverride = currentAllowUnsafeOverride,
                            forceReload = true,
                            bundle = currentBundle
                        )
                    }
                }
        }
        // Apply CPU decode/batch thread changes immediately to active GGUF model (llama_set_n_threads)
        viewModelScope.launch {
            appSettings.settings
                .map { it.cpuThreadsOverride to it.cpuBatchThreadsOverride }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    val path = currentModelPath
                    if (path != null && _isModelReady.value) {
                        val effectiveThreads = com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolve(getApplication(), currentModelId).cpuThreads
                        val effectiveBatch = com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolveBatchThreads(getApplication(), effectiveThreads)
                        val appliedLive = inferenceManager.updateCpuThreads(effectiveThreads, effectiveBatch)
                        Log.i("ChatViewModel", "CPU threads updated to $effectiveThreads/$effectiveBatch (appliedLive=$appliedLive) for $path")
                    }
                }
        }
        // Reinitialize active model if user modifies chat defaults (Temperature, Top P, Top K, Max length) in settings
        viewModelScope.launch {
            appSettings.settings
                .map {
                    "${it.defaultTemperature}_${it.defaultTopP}_${it.defaultTopK}_${it.defaultMaxLength}"
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    chatDefaultsReloadJob?.cancel()
                    chatDefaultsReloadJob = viewModelScope.launch {
                        delay(350L)
                        val path = currentModelPath
                        if (path != null && _isModelReady.value) {
                            Log.i("ChatViewModel", "Chat defaults changed, reinitializing active model: $path")
                            initModel(
                                path = path,
                                modelId = currentModelId,
                                modelName = currentModelName,
                                modelSize = currentModelSize,
                                contextWindowTokens = defaultProfileContext,
                                allowUnsafeOverride = currentAllowUnsafeOverride,
                                forceReload = true,
                                bundle = currentBundle
                            )
                        }
                    }
                }
        }
        viewModelScope.launch {
            appSettings.settings
                .map { it.enableRag }
                .distinctUntilChanged()
                .collect { enabled ->
                    _isRagActive.value = enabled
                }
        }
        viewModelScope.launch {
            appSettings.settings
                .map { it.enablePersistentMemory }
                .distinctUntilChanged()
                .collect { enabled ->
                    _isPersistentMemoryActive.value = enabled
                }
        }
    }

    suspend fun useKnowledgeBaseDocument(id: String, attachmentPending: Boolean = false): com.shounak.localmeshai.rag.LibrarySelectionResult {
        // A temporary chat is never saved, so it must not leave a permanent "retained" library record behind.
        if (_temporaryChat.value) return com.shounak.localmeshai.rag.LibrarySelectionResult.TemporaryChat
        if (_isGenerating.value || _isStopping.value || _isDeletingHistory.value || generationJob?.isActive == true)
            return com.shounak.localmeshai.rag.LibrarySelectionResult.Busy
        if (attachmentPending) return com.shounak.localmeshai.rag.LibrarySelectionResult.AttachmentPending
        if (ragManager.indexedDocuments.none { it.documentId == id }) return com.shounak.localmeshai.rag.LibrarySelectionResult.Unavailable
        if (!ragManager.retainForLibrary(id)) return com.shounak.localmeshai.rag.LibrarySelectionResult.Unavailable
        pendingRagDocumentId = id
        currentSessionDocumentId = id
        setRagActive(true)
        return com.shounak.localmeshai.rag.LibrarySelectionResult.Selected
    }
    var currentSessionDocumentId: String? = null
        private set

    fun setRagActive(enabled: Boolean) {
        _isRagActive.value = enabled
        appSettings.updateSettings { it.copy(enableRag = enabled) }
    }

    fun refreshRagDocuments() {
        _indexedRagDocuments.value = ragManager.indexedDocuments
    }

    suspend fun ingestDocumentForRag(uri: Uri, fileName: String, mimeType: String = ""): RagIngestionResult {
        if (_temporaryChat.value) return RagIngestionResult(false, "", fileName, 0, 0, "Temporary chats do not add documents to the knowledge base.")
        val result = ragManager.ingestDocument(uri, fileName, mimeType)
        if (result.success) {
            appSettings.updateSettings { it.copy(enableRag = true) }
            pendingRagDocumentId = result.documentId
            currentSessionDocumentId = result.documentId
            val activeSessionId = _currentSessionId.value ?: UUID.randomUUID().toString().also {
                _currentSessionId.value = it
            }
            try {
                val sessionDir = getApplication<Application>().filesDir.resolve("chat_attachments").resolve(activeSessionId).apply { mkdirs() }
                val safeFileName = File(fileName).name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "document.bin" }
                val targetFile = sessionDir.resolve(safeFileName)
                val tempFile = sessionDir.resolve("$safeFileName.tmp")
                try {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (targetFile.exists()) targetFile.delete()
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }
                } catch (t: Throwable) {
                    tempFile.delete()
                    throw t
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Failed to copy ingested document to session attachments", e)
            }
        }
        refreshRagDocuments()
        _ragIngestionStatus.value = result.message
        return result
    }

    suspend fun ingestTextForRag(name: String, content: String): RagIngestionResult {
        if (_temporaryChat.value) return RagIngestionResult(false, "", name, 0, 0, "Temporary chats do not add documents to the knowledge base.")
        val result = ragManager.ingestText(name, content)
        if (result.success) {
            pendingRagDocumentId = result.documentId
            currentSessionDocumentId = result.documentId
        }
        refreshRagDocuments()
        _ragIngestionStatus.value = result.message
        return result
    }

    fun clearRagKnowledgeBase() {
        ragManager.clearKnowledgeBase()
        pendingRagDocumentId = null
        currentSessionDocumentId = null
        refreshRagDocuments()
    }

    fun removeRagDocument(documentId: String) {
        ragManager.removeDocument(documentId)
        if (currentSessionDocumentId == documentId) currentSessionDocumentId = null
        if (pendingRagDocumentId == documentId) pendingRagDocumentId = null
        refreshRagDocuments()
    }

    fun setPersistentMemoryActive(enabled: Boolean) {
        _isPersistentMemoryActive.value = enabled
        appSettings.updateSettings { it.copy(enablePersistentMemory = enabled) }
    }

    fun refreshMemories() {
        _memories.value = memoryManager.getAllMemories()
    }

    fun addMemory(content: String, category: MemoryCategory = MemoryCategory.GENERAL): Boolean {
        val entry = memoryManager.addMemory(content, category)
        if (entry != null) {
            refreshMemories()
            return true
        }
        return false
    }

    fun updateMemory(entry: MemoryEntry): Boolean {
        val updated = memoryManager.updateMemory(entry)
        if (updated) refreshMemories()
        return updated
    }

    fun toggleMemory(id: String, enabled: Boolean) {
        memoryManager.toggleMemory(id, enabled)
        refreshMemories()
    }

    fun deleteMemory(id: String) {
        memoryManager.deleteMemory(id)
        refreshMemories()
    }

    fun clearAllMemories() {
        memoryManager.clearAllMemories()
        refreshMemories()
    }

    fun setThinkingMode(enabled: Boolean) {
        _thinkingMode.value = enabled
    }

    fun compactCurrentChat(onComplete: ((Boolean, String) -> Unit)? = null) {
        if (_isGenerating.value || _isStopping.value || _isInitializing.value) {
            onComplete?.invoke(false, "Cannot compact while generating.")
            return
        }
        val currentMessages = messages.toList()
        if (currentMessages.size < 2) {
            onComplete?.invoke(false, "Chat is too short to compact.")
            return
        }

        viewModelScope.launch {
            try {
                val keepCount = if (currentMessages.size > 2) 2 else 1
                val olderMessages = currentMessages.dropLast(keepCount)
                val recentMessages = currentMessages.takeLast(keepCount)

                val summaryLines = mutableListOf<String>()
                for (msg in olderMessages) {
                    val role = if (msg.isUser) "User" else "Assistant"
                    val clean = msg.text.trim().take(180).replace("\n", " ")
                    if (clean.isNotBlank()) {
                        summaryLines.add("• $role: $clean")
                    }
                }

                val summaryContent = if (summaryLines.isNotEmpty()) {
                    "📋 **Compacted Conversation Summary:**\n" + summaryLines.joinToString("\n")
                } else {
                    "📋 **Compacted Conversation Summary:** Previous conversation context summarized to save memory."
                }

                val summaryMessage = ChatMessage(
                    id = java.util.UUID.randomUUID().toString(),
                    text = summaryContent,
                    isUser = false
                )

                withContext(Dispatchers.Main.immediate) {
                    messages.clear()
                    messages.add(summaryMessage)
                    messages.addAll(recentMessages)
                    saveCurrentSession()
                }
                onComplete?.invoke(true, "Chat compacted successfully.")
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                onComplete?.invoke(false, "Failed to compact chat: ${e.message}")
            }
        }
    }

    fun setDraftText(text: String) {
        _draftText.value = text
        if (text.isBlank()) {
            // Manually emptying the box drops the stored draft immediately.
            draftSaveJob?.cancel()
            draftSaveJob = null
            draftCoordinator.persist("")
            refreshDraftIndicators()
        } else {
            scheduleDraftSave()
        }
        resetAutoUnloadTimer()
    }

    /** Debounces typing so shared-preferences writes stay off the keystroke path. */
    private fun scheduleDraftSave() {
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(DRAFT_SAVE_DEBOUNCE_MS)
            draftCoordinator.persist(_draftText.value)
            refreshDraftIndicators()
        }
    }

    /** Writes the pending draft immediately; called before chat switches and on ON_PAUSE/ON_STOP. */
    fun flushDraft() {
        draftSaveJob?.cancel()
        draftSaveJob = null
        draftCoordinator.persist(_draftText.value)
        refreshDraftIndicators()
    }

    /** Returns the persisted last-drafted saved session key once at cold start, clearing it after consumption. */
    fun takePendingLaunchDraftTarget(): String? {
        val target = pendingLaunchDraftTarget ?: return null
        pendingLaunchDraftTarget = null
        return target
    }

    /** Synchronizes non-text temporary chat state (e.g., active Vision temporary mode) into draft persistence. */
    fun setExternalTemporaryDraftMode(enabled: Boolean) {
        externalTemporaryDraftMode = enabled
    }

    /** Clears a stored draft key without mutating the currently active composer text. */
    fun clearSessionDraft(draftKey: String) {
        draftCoordinator.clearSession(draftKey)
        refreshDraftIndicators()
    }

    /** Discards the active draft and switches to New Chat if [draftKey] is currently active. */
    fun clearDraftContextIfActive(draftKey: String) {
        if (draftCoordinator.activeKey == com.shounak.localmeshai.data.ChatDraftStore.keyFor(draftKey)) {
            draftSaveJob?.cancel()
            draftSaveJob = null
            pendingLaunchDraftTarget = null
            draftCoordinator.clearActive()
            _draftText.value = draftCoordinator.loadFor(null)
            refreshDraftIndicators()
        }
    }

    /** Flushes any active draft and switches the composer draft context to [draftKey] (or New Chat if null). */
    fun selectDraftContext(draftKey: String?) {
        pendingLaunchDraftTarget = null
        flushDraft()
        _draftText.value = draftCoordinator.loadFor(draftKey)
    }

    /** Moves the active draft key to [draftKey] without modifying its stored text. */
    fun rekeyDraftContext(draftKey: String?) {
        draftCoordinator.rekey(draftKey)
        refreshDraftIndicators()
    }

    fun clearDraftText() {
        pendingLaunchDraftTarget = null
        draftSaveJob?.cancel()
        draftSaveJob = null
        _draftText.value = ""
        draftCoordinator.clearActive()
        refreshDraftIndicators()
    }

    private var defaultProfileContext: Int? = null

    fun initModel(
        path: String,
        modelId: String = "",
        modelName: String = "",
        modelSize: String = "",
        contextWindowTokens: Int? = null,
        allowUnsafeOverride: Boolean = false,
        forceReload: Boolean = false,
        bundle: ModelBundle? = null,
        deferLoad: Boolean = false
    ) {
        if (com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isSingleGraphT2iPath(path, bundle, modelId)) {
            initT2iModel(
                path = path,
                modelId = modelId,
                modelName = modelName,
                modelSize = modelSize,
                bundle = bundle,
                forceReload = forceReload
            )
            return
        }
        if (com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiSelection(path, bundle, modelId)) {
            initDeferredImageModel(
                path = path,
                modelId = modelId,
                modelName = modelName,
                modelSize = modelSize,
                bundle = bundle,
                forceReload = forceReload,
                runtimeKind = "Bonsai LiteRT",
                backendLabel = "LiteRT CPU",
                threads = com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.DEFAULT_THREADS,
                contextWindow = com.shounak.localmeshai.ai.image.bonsai.QwenTokenizer.SEQ_LEN,
                failureMessage = "Could not prepare the Bonsai image model.",
                precheck = { requireBonsaiFiles(path) }
            )
            return
        }
        if (isSdGgufBundle(bundle)) {
            initDeferredImageModel(
                path = path,
                modelId = modelId,
                modelName = modelName,
                modelSize = modelSize,
                bundle = bundle,
                forceReload = forceReload,
                runtimeKind = "SD GGUF",
                backendLabel = com.shounak.localmeshai.ai.image.StableDiffusionCatalog.SD_BACKEND_LABEL,
                threads = com.shounak.localmeshai.ai.image.StableDiffusionEngine.recommendedThreads(),
                contextWindow = 77,
                failureMessage = "Could not prepare Stable Diffusion GGUF model."
            )
            return
        }
        defaultProfileContext = contextWindowTokens
        val effectiveProfileId = modelId.ifBlank { bundle?.id ?: File(path).nameWithoutExtension }
        val modelProfile = com.shounak.localmeshai.features.WorkspacePreferences.get(getApplication()).profile(effectiveProfileId)
        val configuredProfileContext = modelProfile.contextTokens ?: contextWindowTokens

        val currentBackendPref = modelProfile.backendPreference?.takeIf { it.isNotBlank() }
            ?: appSettings.settings.value.llamaBackendPreference
        val file = File(path)
        val isGguf = bundle?.isGguf ?: ChatRuntimePolicy.isGgufModel(file.name)
        val identity = if (bundle != null) {
            ModelLoadIdentity.fromBundle(
                bundle = bundle,
                runtimeKind = if (bundle.isGguf) "LlamaCpp" else "MediaPipe/LiteRT",
                backendPreference = currentBackendPref,
                threads = DeviceUtils.recommendedThreadCount(getApplication()),
                contextWindow = configuredProfileContext ?: 2048
            )
        } else if (isGguf) {
            val profile = GgufExecutionProfile.resolve(
                modelId = modelId,
                context = getApplication(),
                modelNameOrId = modelName.ifBlank { modelId.ifBlank { file.nameWithoutExtension } },
                modelSize = modelSize,
                customContextTokens = configuredProfileContext,
                backendPreference = currentBackendPref
            )
            profile.toIdentity(file, "LlamaCpp", currentBackendPref)
        } else {
            ModelLoadIdentity.fromFile(
                file = file,
                runtimeKind = "MediaPipe/LiteRT",
                backendPreference = currentBackendPref,
                threads = DeviceUtils.recommendedThreadCount(getApplication()),
                contextWindow = configuredProfileContext ?: 2048
            )
        }

        if (!forceReload) {
            if (_isModelReady.value && inferenceManager.isReady && currentLoadedIdentity == identity && ModelRuntimeCoordinator.isActive(ModelRuntimeOwner.Chat)) {
                publishRuntimeCapabilities()
                currentAllowUnsafeOverride = allowUnsafeOverride
                currentContextWindowTokens = configuredProfileContext
                return
            }
            val activeLoadState = modelLoadController.loadState.value
            if (activeLoadState is ModelLoadState.Loading && (modelLoadController.currentIdentity == identity || currentRequestedIdentity == identity) && initJob?.isActive == true && !_isStopping.value) {
                currentAllowUnsafeOverride = allowUnsafeOverride
                currentContextWindowTokens = configuredProfileContext
                return
            }
        }

        currentModelPath = path
        currentBundle = bundle
        pendingClearSelection = false
        currentModelId = modelId
        currentModelName = modelName
        currentModelSize = modelSize
        currentContextWindowTokens = configuredProfileContext
        currentAllowUnsafeOverride = allowUnsafeOverride
        currentRequestedIdentity = identity

        if (_isGenerating.value) stopGenerating()
        currentModelEpoch++
        activeRequestId = null
        val myGen = ++initGeneration

        initJob?.cancel()
        generationJob?.cancel()
        inferenceManager.cancelGeneration()
        _isInitializing.value = true
        _isGenerating.value = false
        _isStopping.value = false
        _runtimeCapabilities.value = null
        _isModelReady.value = false
        _error.value = null

        if (deferLoad && !modelLoadController.isInitializing) {
            // The other chat already holds this model: keep the selection and let the first send load it on
            // demand, which hands the runtime over through the coordinator instead of reloading on every hop.
            _isInitializing.value = false
            return
        }
        _sessionState.value = InferenceSessionState.Preparing(modelId = currentModelId)

        initJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                modelLoadController.loadOrAttachWithRecovery(
                    identity = identity,
                    scope = viewModelScope,
                    cancellationAction = {
                        inferenceManager.cancelGeneration()
                    },
                    onBeforeRecoveryRetry = { _, _, _ ->
                        AppCacheCleaner.clearAppCache(getApplication())
                    }
                ) { effectiveIdentity, operationId, operationControlId, updateProgress ->
                    val shutdownOk = ModelRuntimeCoordinator.awaitReleaseJob(releaseJob)
                    if (!shutdownOk) {
                        throw IllegalStateException("Previous model runtime shutdown timed out")
                    }
                    updateProgress(ModelLoadStage.WaitingForRuntime, null, null)
                    ModelRuntimeCoordinator.withRuntime(ModelRuntimeOwner.Chat) {
                        ioMutex.withLock {
                            if (myGen != initGeneration) {
                                throw CancellationException("Superseded by newer model configuration")
                            }
                            com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(getApplication()).unload()
                            com.shounak.localmeshai.utils.CacheCleanupCoordinator.getInstance(getApplication())
                                .requestCleanup(com.shounak.localmeshai.utils.CleanupReason.DeferredReaderCompletion)
                            inferenceManager.initialize(
                                modelPath = path,
                                modelId = modelId,
                                modelName = modelName,
                                modelSize = modelSize,
                                initialThinkingPreference = _thinkingMode.value,
                                allowUnsafeOverride = allowUnsafeOverride,
                                contextWindowTokens = effectiveIdentity.contextWindow,
                                backendPreferenceOverride = effectiveIdentity.backendPreference,
                                threadCountOverride = effectiveIdentity.threads,
                                operationControlId = operationControlId,
                                onModelProgress = updateProgress,
                                bundle = bundle
                            )
                            if (myGen != initGeneration || !kotlinx.coroutines.currentCoroutineContext().isActive) {
                                inferenceManager.close()
                                throw CancellationException("Model initialization cancelled")
                            }
                            if (!inferenceManager.isReady) {
                                inferenceManager.close()
                                throw IllegalStateException("Model initialization cancelled or manager unavailable")
                            }
                            currentModelPath = path
                            lastLoadedBackendPreference = effectiveIdentity.backendPreference
                            currentLoadedIdentity = effectiveIdentity
                            publishRuntimeCapabilities()

                            resetRuntimeConversationBeforeNextSend = false
                            lastRuntimeThinkingMode = null
                            withContext(Dispatchers.Main.immediate) {
                                _activeBackend.value = inferenceManager.activeBackendDisplayName
                                _isModelReady.value = inferenceManager.isReady
                            }
                            ModelActualConfiguration(
                                backend = inferenceManager.activeBackendDisplayName,
                                threads = effectiveIdentity.threads,
                                prefillThreads = effectiveIdentity.prefillThreads,
                                contextWindow = inferenceManager.runtimeCapabilities?.initializedContextTokens ?: effectiveIdentity.contextWindow,
                                batchSize = effectiveIdentity.batchSize,
                                ubatchSize = effectiveIdentity.ubatchSize,
                                gpuLayers = effectiveIdentity.gpuLayers,
                                contextLength = inferenceManager.runtimeCapabilities?.initializedContextTokens ?: effectiveIdentity.contextWindow
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (myGen != initGeneration) return@launch
                val msg = t.message ?: "Unknown error during model load"
                Log.e("ChatViewModel", "Model init failed", t)
                withContext(Dispatchers.Main.immediate) {
                    _error.value = msg
                    lastLoadedBackendPreference = null
                    currentLoadedIdentity = null
                    currentRequestedIdentity = null
                    _activeBackend.value = null
                    _runtimeCapabilities.value = null
                    _isModelReady.value = false
                }
            } finally {
                if (myGen == initGeneration) {
                    _isInitializing.value = modelLoadController.isInitializing
                    initJob = null
                }
            }
        }
    }

    private fun publishRuntimeCapabilities() {
        val initialized = inferenceManager.runtimeCapabilities
        _runtimeCapabilities.value = initialized
    }

    private fun resolveInstalledT2iOrReportError(
        path: String,
        bundle: ModelBundle?
    ): com.shounak.localmeshai.ai.image.InstalledOnnxT2iModel? {
        val resolved = com.shounak.localmeshai.ai.image.OnnxT2iCatalog.resolveInstalledFromPath(
            path = path,
            id = currentModelId,
            name = currentModelName,
            bundle = bundle
        )
        if (resolved == null) {
            _error.value = "Single-graph ONNX image model files (minit2i.onnx + minit2i.onnx.data + vocab.json) are incomplete."
        }
        return resolved
    }

    private fun isSdGgufBundle(bundle: ModelBundle?): Boolean =
        bundle?.capabilities?.task == com.shounak.localmeshai.models.ModelTask.ImageGeneration &&
            bundle.format == com.shounak.localmeshai.models.ModelFormat.GGUF

    /** Throws when the 256×256 working set (or any other complete graph set) is not installed at [path]. */
    private fun requireBonsaiFiles(path: String) {
        val catalog = com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog
        val resolved = catalog.resolveInstalledFromPath(path)
        if (resolved != null && resolved.readySizes.isNotEmpty()) return
        val file = File(path)
        val dir = if (file.isDirectory) file else file.parentFile
        val missing = dir?.let { catalog.missing256Files(it) } ?: catalog.REQUIRED_256_FILES
        throw IllegalStateException("Bonsai Image model files are incomplete. Missing 256×256 files: ${missing.joinToString()}")
    }

    private fun resolveInstalledBonsaiOrReportError(
        path: String
    ): com.shounak.localmeshai.ai.image.bonsai.InstalledBonsaiModel? {
        val resolved = com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.resolveInstalledFromPath(
            path = path,
            id = currentModelId.ifBlank { null },
            name = currentModelName
        )
        if (resolved == null) {
            _error.value = "Bonsai Image model files are incomplete. Download them again in Model Manager."
        }
        return resolved
    }

    suspend fun ensureModelReady(
        onProgress: ((RequestProgress) -> Unit)? = null
    ): Boolean {
        if (_isModelReady.value && inferenceManager.isReady) { publishRuntimeCapabilities(); return true }
        val path = currentModelPath ?: return false
        val bundle = currentBundle
        if (com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isSingleGraphT2iPath(path, bundle, currentModelId)) {
            val resolvedT2i = resolveInstalledT2iOrReportError(path, bundle) ?: return false
            val generator = com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(getApplication())
            return try {
                val ep = generator.prepareModel(resolvedT2i)
                withContext(Dispatchers.Main.immediate) {
                    _activeBackend.value = ep
                    _isModelReady.value = true
                }
                true
            } catch (t: Throwable) {
                _error.value = t.message ?: "Failed to load offline image model."
                false
            }
        }
        if (bundle?.capabilities?.task == com.shounak.localmeshai.models.ModelTask.ImageGeneration ||
            com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiSelection(path, bundle, currentModelId)
        ) {
            return _isModelReady.value
        }
        val file = File(path)
        val effectiveProfileId = currentModelId.ifBlank { bundle?.id ?: file.nameWithoutExtension }
        val currentBackendPref = com.shounak.localmeshai.features.WorkspacePreferences.get(getApplication())
            .profile(effectiveProfileId).backendPreference?.takeIf { it.isNotBlank() }
            ?: appSettings.settings.value.llamaBackendPreference
        val isGguf = bundle?.isGguf ?: ChatRuntimePolicy.isGgufModel(file.name)
        val identity = if (bundle != null) {
            ModelLoadIdentity.fromBundle(
                bundle = bundle,
                runtimeKind = if (bundle.isGguf) "LlamaCpp" else "MediaPipe/LiteRT",
                backendPreference = currentBackendPref,
                threads = DeviceUtils.recommendedThreadCount(getApplication()),
                contextWindow = currentContextWindowTokens ?: 2048
            )
        } else if (isGguf) {
            val profile = GgufExecutionProfile.resolve(
                modelId = currentModelId,
                context = getApplication(),
                modelNameOrId = currentModelName.ifBlank { currentModelId.ifBlank { file.nameWithoutExtension } },
                modelSize = currentModelSize,
                customContextTokens = currentContextWindowTokens,
                backendPreference = currentBackendPref
            )
            profile.toIdentity(file, "LlamaCpp", currentBackendPref)
        } else {
            ModelLoadIdentity.fromFile(
                file = file,
                runtimeKind = "MediaPipe/LiteRT",
                backendPreference = currentBackendPref,
                threads = DeviceUtils.recommendedThreadCount(getApplication()),
                contextWindow = currentContextWindowTokens ?: 2048
            )
        }
        val expectedGeneration = initGeneration
        onProgress?.invoke(RequestProgress.LoadingModel)
        return try {
            modelLoadController.loadOrAttachWithRecovery(
                identity = identity,
                scope = viewModelScope,
                cancellationAction = { inferenceManager.cancelGeneration() },
                onBeforeRecoveryRetry = { _, _, _ ->
                    AppCacheCleaner.clearAppCache(getApplication())
                }
            ) { effectiveIdentity, operationId, operationControlId, updateProgress ->
                releaseJob?.join()
                updateProgress(ModelLoadStage.WaitingForRuntime, null, null)
                ModelRuntimeCoordinator.withRuntime(ModelRuntimeOwner.Chat) {
                    ioMutex.withLock {
                        if (expectedGeneration != initGeneration || currentModelPath != path) throw CancellationException("Superseded on-demand load")
                        inferenceManager.initialize(
                            modelPath = path,
                            modelId = currentModelId,
                            modelName = currentModelName,
                            modelSize = currentModelSize,
                            initialThinkingPreference = _thinkingMode.value,
                            allowUnsafeOverride = currentAllowUnsafeOverride,
                            contextWindowTokens = effectiveIdentity.contextWindow,
                            backendPreferenceOverride = effectiveIdentity.backendPreference,
                            threadCountOverride = effectiveIdentity.threads,
                            operationControlId = operationControlId,
                            onModelProgress = updateProgress,
                            onProgress = onProgress,
                            bundle = bundle
                        )
                        if (expectedGeneration != initGeneration || currentModelPath != path) {
                            inferenceManager.close()
                            throw CancellationException("Superseded on-demand load")
                        }
                        if (!inferenceManager.isReady) {
                            inferenceManager.close()
                            throw IllegalStateException("Manager unavailable after on-demand load")
                        }
                        publishRuntimeCapabilities()
                        lastLoadedBackendPreference = effectiveIdentity.backendPreference
                        resetRuntimeConversationBeforeNextSend = false
                        lastRuntimeThinkingMode = null
                        withContext(Dispatchers.Main.immediate) {
                            _activeBackend.value = inferenceManager.activeBackendDisplayName
                            _isModelReady.value = inferenceManager.isReady
                        }
                        ModelActualConfiguration(
                            backend = inferenceManager.activeBackendDisplayName,
                            threads = effectiveIdentity.threads,
                            prefillThreads = effectiveIdentity.prefillThreads,
                            contextWindow = inferenceManager.runtimeCapabilities?.initializedContextTokens ?: effectiveIdentity.contextWindow,
                            batchSize = effectiveIdentity.batchSize,
                            ubatchSize = effectiveIdentity.ubatchSize,
                            gpuLayers = effectiveIdentity.gpuLayers,
                            contextLength = inferenceManager.runtimeCapabilities?.initializedContextTokens ?: effectiveIdentity.contextWindow
                        )
                    }
                }
            }
            if (expectedGeneration != initGeneration || currentModelPath != path) throw CancellationException("Superseded on-demand load")
            publishRuntimeCapabilities()
            _isModelReady.value = inferenceManager.isReady
            Log.i("ChatViewModel", "Model ready on-demand on ${inferenceManager.activeBackendDisplayName}: $path")
            _isModelReady.value
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val msg = t.message ?: "Unknown error during model load"
            Log.e("ChatViewModel", "Model on-demand load failed", t)
            _error.value = msg
            false
        }
    }

    private fun initT2iModel(
        path: String,
        modelId: String,
        modelName: String,
        modelSize: String,
        bundle: ModelBundle?,
        forceReload: Boolean
    ) {
        val resolvedT2i = com.shounak.localmeshai.ai.image.OnnxT2iCatalog.resolveInstalledFromPath(
            path = path,
            id = modelId,
            name = modelName,
            bundle = bundle
        )
        val file = File(path)
        val identity = ModelLoadIdentity.fromFile(
            file = file,
            runtimeKind = "ONNX T2I",
            backendPreference = appSettings.settings.value.llamaBackendPreference,
            threads = 4,
            contextWindow = resolvedT2i?.graphSpec?.sequenceLength ?: 256
        )
        val generator = com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(getApplication())
        if (!forceReload) {
            if (_isModelReady.value && currentLoadedIdentity == identity && generator.isSessionLoaded.value) {
                return
            }
            val activeLoadState = modelLoadController.loadState.value
            if (activeLoadState is ModelLoadState.Loading &&
                (modelLoadController.currentIdentity == identity || currentRequestedIdentity == identity) &&
                initJob?.isActive == true &&
                !_isStopping.value
            ) {
                return
            }
        }

        currentModelPath = path
        currentBundle = bundle
        pendingClearSelection = false
        currentModelId = modelId
        currentModelName = modelName
        currentModelSize = modelSize
        currentContextWindowTokens = resolvedT2i?.graphSpec?.sequenceLength ?: 256
        currentAllowUnsafeOverride = false
        currentRequestedIdentity = identity

        if (_isGenerating.value) stopGenerating()
        currentModelEpoch++
        activeRequestId = null
        val myGen = ++initGeneration
        initJob?.cancel()
        generationJob?.cancel()
        inferenceManager.cancelGeneration()
        _isInitializing.value = true
        _isGenerating.value = false
        _isStopping.value = false
        _runtimeCapabilities.value = null
        _isModelReady.value = false
        _error.value = null

        initJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (resolvedT2i == null) {
                    throw IllegalStateException("Single-graph ONNX image model files (onnx + vocab.json/tokenizer.json) are incomplete.")
                }
                val app = getApplication<Application>()
                val eligibility = com.shounak.localmeshai.models.state.T2iRamGate.evaluate(
                    totalRamGiB = DeviceUtils.getTotalRamGB(app),
                    availableRamMb = DeviceUtils.getAvailableRamMb(app)
                )
                if (!eligibility.isSupported) {
                    throw IllegalStateException(eligibility.warningMessage ?: "Local image generation requires at least 8 GB RAM.")
                }

                modelLoadController.loadOrAttachWithRecovery(
                    identity = identity,
                    scope = viewModelScope,
                    cancellationAction = { generator.cancelActive() }
                ) { effectiveIdentity, _, _, updateProgress ->
                    val shutdownOk = ModelRuntimeCoordinator.awaitReleaseJob(releaseJob)
                    if (!shutdownOk) {
                        throw IllegalStateException("Previous model runtime shutdown timed out")
                    }
                    updateProgress(ModelLoadStage.WaitingForRuntime, null, null)
                    // Close any previously loaded LLM directly under ioMutex rather than calling releaseModel(),
                    // which bumps initGeneration and cancels initJob.
                    if (inferenceManager.isReady || ModelRuntimeCoordinator.getActiveToken(ModelRuntimeOwner.Chat) != null) {
                        ioMutex.withLock {
                            inferenceManager.close()
                            com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(getApplication()).unload()
                            AppCacheCleaner.clearAppCache(getApplication())
                        }
                        ModelRuntimeCoordinator.clear(ModelRuntimeOwner.Chat)
                    } else {
                        com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(getApplication()).unload()
                    }
                    if (myGen != initGeneration) throw CancellationException("Superseded by newer model configuration")
                    currentModelPath = path
                    currentBundle = bundle
                    currentModelId = modelId
                    currentModelName = modelName
                    currentModelSize = modelSize
                    updateProgress(ModelLoadStage.ContextPreparation("ONNX"), null, null)
                    val ep = generator.prepareModel(resolvedT2i)
                    if (myGen != initGeneration) throw CancellationException("Superseded by newer model configuration")
                    currentLoadedIdentity = effectiveIdentity
                    lastLoadedBackendPreference = effectiveIdentity.backendPreference
                    withContext(Dispatchers.Main.immediate) {
                        _activeBackend.value = ep
                        _isModelReady.value = true
                    }
                    ModelActualConfiguration(
                        backend = ep,
                        threads = 4,
                        prefillThreads = 4,
                        contextWindow = resolvedT2i.graphSpec.sequenceLength,
                        batchSize = 1,
                        ubatchSize = 1,
                        gpuLayers = 0,
                        contextLength = resolvedT2i.graphSpec.sequenceLength
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (myGen != initGeneration) return@launch
                withContext(Dispatchers.Main.immediate) {
                    _error.value = t.message ?: "Could not load offline image model."
                    _activeBackend.value = null
                    _isModelReady.value = false
                    currentLoadedIdentity = null
                }
            } finally {
                if (myGen == initGeneration) {
                    _isInitializing.value = modelLoadController.isInitializing
                    initJob = null
                }
            }
        }
    }

    fun cancelImageGeneration() {
        com.shounak.localmeshai.ai.tools.PendingImageQueue.cancelAll()
        val reqId = activeImageRequestId
        val sessId = activeImageSessionId
        val idx = activeImageAssistantIdx
        if (reqId != null) {
            cancelledImageRequestIds.add(reqId)
        }
        com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(getApplication()).cancelActive()
        com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator.getInstance(getApplication()).cancelActive()
        com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(getApplication()).cancelGeneration()
        imageGenJob?.cancel()
        imageGenJob = null
        activeImageRequestId = null
        if (sessId != null && _currentSessionId.value == sessId && idx in messages.indices && messages[idx].terminalStatus == null) {
            messages[idx] = messages[idx].copy(
                text = "",
                progress = null,
                terminalStatus = RequestTerminalStatus.Stopped
            )
            saveCurrentSession()
        }
        if (_imageGenerationState.value.isActive) {
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Cancelled
        }
        _isInitializing.value = false
        _isGenerating.value = false
        _isStopping.value = false
    }

    /**
     * Generates an offline image using LiteRT CompiledModel Bonsai Image Ternary 4B.
     * Unloads all active LLM / vision / ONNX engines before opening graph files to stay
     * safely within 8 GB+ device memory budgets.
     */
    fun generateBonsaiImage(
        prompt: String,
        bonsaiModel: com.shounak.localmeshai.ai.image.bonsai.InstalledBonsaiModel,
        size: Int = 256,
        steps: Int = 4,
        threads: Int = com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.DEFAULT_THREADS,
        seed: Long? = null,
        userDisplayPrompt: String = prompt
    ): Boolean {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) {
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed("Enter a prompt first.")
            return false
        }
        if (_isDeletingHistory.value || _isGenerating.value || generationJob?.isActive == true || imageGenJob?.isActive == true) {
            return false
        }

        val app = getApplication<Application>()
        val eligibility = com.shounak.localmeshai.models.state.T2iRamGate.evaluate(
            totalRamGiB = DeviceUtils.getTotalRamGB(app),
            availableRamMb = DeviceUtils.getAvailableRamMb(app)
        )
        if (!eligibility.isSupported) {
            val warning = eligibility.warningMessage ?: "Bonsai Image 4B requires at least 8 GB device RAM."
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed(warning)
            _error.value = warning
            return false
        }

        val missing = if (size >= 512) {
            com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.missing512Files(bonsaiModel.modelsDir)
        } else {
            com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.missing256Files(bonsaiModel.modelsDir)
        }
        if (missing.isNotEmpty()) {
            val err = "Missing Bonsai ${size}×${size} files: ${missing.joinToString()}"
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed(err)
            _error.value = err
            return false
        }

        val cachedTok = com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator.getInstance(app).tryGetCachedTokenizer()
        if (cachedTok != null) {
            val problem = com.shounak.localmeshai.ai.image.bonsai.PromptRules.refusal(cleanPrompt, cachedTok)
            if (problem != null) {
                _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed(problem)
                _error.value = problem
                return false
            }
        }

        autoUnloadJob?.cancel()
        ensureCurrentSession(userDisplayPrompt.trim().ifBlank { cleanPrompt }, null)

        val userMsgId = UUID.randomUUID().toString()
        val requestId = UUID.randomUUID().toString()
        messages.add(
            ChatMessage(
                text = userDisplayPrompt.trim().ifBlank { cleanPrompt },
                isUser = true,
                id = userMsgId
            )
        )

        val effectiveSeed = seed ?: com.shounak.localmeshai.ai.image.OnnxImageGenerator.nextRandomSeed()
        val assistantIndex = messages.size
        val assistantMsgId = UUID.randomUUID().toString()
        messages.add(
            ChatMessage(
                text = "Unloading active engines for Bonsai…",
                isUser = false,
                id = assistantMsgId,
                userMessageId = userMsgId,
                progress = RequestProgress.LoadingModel,
                requestId = requestId,
                attemptId = 1,
                imageModelName = "${bonsaiModel.name} (${size}×${size})"
            )
        )
        saveCurrentSession()

        val targetSessionId = _currentSessionId.value
        activeImageRequestId = requestId
        activeImageSessionId = targetSessionId
        activeImageAssistantIdx = assistantIndex
        _isGenerating.value = true
        _isInitializing.value = true
        _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.UnloadingChatModel(size, size)

        imageGenJob = viewModelScope.launch {
            var tickerJob: Job? = null
            var tempGenFile: java.io.File? = null
            try {
                releaseJob?.join()
                ioMutex.withLock {
                    inferenceManager.close()
                    com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(app).unload()
                    com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(app).unload()
                    AppCacheCleaner.clearAppCache(app)
                }
                ModelRuntimeCoordinator.clear(ModelRuntimeOwner.Chat)
                ModelRuntimeCoordinator.releaseAll(excludingOwner = ModelRuntimeOwner.Chat)
                withContext(Dispatchers.Main.immediate) {
                    _isModelReady.value = false
                }
                if (requestId in cancelledImageRequestIds) throw CancellationException("Cancelled")

                val (bonsaiRamOk, bonsaiRamMsg) = DeviceUtils.checkBonsaiAvailableRam(app, size)
                if (!bonsaiRamOk) {
                    throw IllegalStateException(bonsaiRamMsg)
                }

                val generator = com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator.getInstance(app)
                val tokenizer = generator.getOrLoadTokenizer()
                val tokenCount = com.shounak.localmeshai.ai.image.bonsai.PromptRules.count(cleanPrompt, tokenizer).tokens
                val validationProblem = com.shounak.localmeshai.ai.image.bonsai.PromptRules.refusal(cleanPrompt, tokenizer)
                if (validationProblem != null) {
                    throw IllegalArgumentException(validationProblem)
                }

                val genStartedAt = System.currentTimeMillis()
                _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Generating(
                    prompt = cleanPrompt,
                    seed = effectiveSeed,
                    width = size,
                    height = size,
                    elapsedMs = 0L,
                    modelName = "${bonsaiModel.name} (${size}×${size})",
                    stageLabel = "Loading Text Encoder…",
                    totalSteps = steps,
                    progressFraction = 0.05f
                )
                tickerJob = viewModelScope.launch {
                    while (true) {
                        kotlinx.coroutines.delay(250L)
                        val cur = _imageGenerationState.value
                        if (cur is com.shounak.localmeshai.models.state.ImageGenerationState.Generating && requestId !in cancelledImageRequestIds) {
                            _imageGenerationState.value = cur.copy(
                                elapsedMs = System.currentTimeMillis() - genStartedAt
                            )
                        } else break
                    }
                }

                val outputDir = app.cacheDir.resolve("bonsai_out").apply { mkdirs() }
                val genResult = generator.generate(
                    model = bonsaiModel,
                    prompt = cleanPrompt,
                    seed = effectiveSeed,
                    size = size,
                    steps = steps,
                    threads = threads,
                    outputDir = outputDir,
                    onStageProgress = { stage ->
                        viewModelScope.launch(Dispatchers.Main.immediate) {
                            if (requestId in cancelledImageRequestIds) return@launch
                            val cur = _imageGenerationState.value
                            val prevElapsed = System.currentTimeMillis() - genStartedAt
                            val (label, detail, stepIdx, frac) = when (stage) {
                                is com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.Progress.TextEncoder ->
                                    Quad("Encoding prompt ($tokenCount tokens)…", "textenc_int4", 0, 0.12f)
                                is com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.Progress.TextEncoderDone ->
                                    Quad("Loading DiT diffusion graph…", String.format(java.util.Locale.US, "TE %.1fs", (stage.loadMs + stage.runMs) / 1000.0), 0, 0.25f)
                                is com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.Progress.DitLoaded ->
                                    Quad("Denoising Step 1/$steps…", String.format(java.util.Locale.US, "DiT load %.1fs", stage.loadMs / 1000.0), 1, 0.30f)
                                is com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.Progress.Step ->
                                    Quad("Denoising Step ${stage.k}/${stage.steps}…", null, stage.k, 0.30f + 0.50f * (stage.k - 1).toFloat() / stage.steps.coerceAtLeast(1))
                                is com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.Progress.StepDone ->
                                    Quad("Denoising Step ${stage.k}/${stage.steps} done", String.format(java.util.Locale.US, "%.1fs", stage.ms / 1000.0), stage.k, 0.30f + 0.50f * stage.k.toFloat() / stage.steps.coerceAtLeast(1))
                                is com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.Progress.Decode ->
                                    Quad("Decoding image with VAE…", "vae_dec", steps, 0.88f)
                                is com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.Progress.DecodeDone ->
                                    Quad("Finalizing PNG…", String.format(java.util.Locale.US, "VAE %.1fs", (stage.loadMs + stage.runMs) / 1000.0), steps, 0.98f)
                            }
                            if (cur is com.shounak.localmeshai.models.state.ImageGenerationState.Generating) {
                                _isInitializing.value = false
                                _imageGenerationState.value = cur.copy(
                                    elapsedMs = prevElapsed,
                                    stageLabel = label,
                                    detailLabel = detail,
                                    stepIndex = stepIdx,
                                    totalSteps = steps,
                                    progressFraction = frac
                                )
                            }
                            if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                                messages[assistantIndex] = messages[assistantIndex].copy(
                                    text = label,
                                    progress = RequestProgress.Generating
                                )
                            }
                        }
                    }
                )
                tempGenFile = genResult.imageFile
                tickerJob.cancel()
                if (requestId in cancelledImageRequestIds) throw CancellationException("Cancelled")

                val savedPath = withContext(Dispatchers.IO) {
                    val sessId = targetSessionId
                    if (!_temporaryChat.value && !sessId.isNullOrBlank()) {
                        genResult.imageFile.inputStream().use { stream ->
                            attachmentStoreForChat.storeAttachmentFromStream(
                                context = app,
                                chatKind = com.shounak.localmeshai.data.ChatKind.Text,
                                sessionId = sessId,
                                attachmentId = UUID.randomUUID().toString(),
                                sourceUri = null,
                                fallbackStream = stream,
                                targetFileName = genResult.imageFile.name
                            ).absolutePath
                        }.also { try { genResult.imageFile.delete() } catch (_: Throwable) {} }
                    } else {
                        genResult.imageFile.absolutePath
                    }
                }

                withContext(Dispatchers.Main.immediate) {
                    if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                        messages[assistantIndex] = messages[assistantIndex].copy(
                            text = cleanPrompt,
                            progress = null,
                            terminalStatus = RequestTerminalStatus.Completed,
                            imagePath = savedPath,
                            imageSeed = genResult.seed,
                            imageGenerationTimeMs = genResult.elapsedMs,
                            imageModelName = genResult.modelName,
                            imageStageTimings = genResult.stageTimingsSummary
                        )
                        saveCurrentSession()
                    }
                    _activeBackend.value = "LiteRT CPU"
                    _isModelReady.value = currentModelId == bonsaiModel.id || currentModelPath == bonsaiModel.primaryFile.absolutePath
                    com.shounak.localmeshai.ai.image.ImageModelSelection.rememberLastUsed(app, bonsaiModel.id)
                    _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Completed(
                        imagePath = savedPath,
                        seed = genResult.seed,
                        elapsedMs = genResult.elapsedMs,
                        modelName = genResult.modelName,
                        stageTimingsSummary = genResult.stageTimingsSummary
                    )
                }
            } catch (cancelled: CancellationException) {
                tickerJob?.cancel()
                tempGenFile?.let { try { it.delete() } catch (_: Throwable) {} }
                markImageTurnStopped(targetSessionId, assistantIndex)
            } catch (t: Throwable) {
                tickerJob?.cancel()
                tempGenFile?.let { try { it.delete() } catch (_: Throwable) {} }
                handleImageTurnFailure(
                    t = t,
                    requestId = requestId,
                    targetSessionId = targetSessionId,
                    assistantIndex = assistantIndex,
                    modelId = bonsaiModel.id,
                    modelName = "${bonsaiModel.name} (${size}×${size})",
                    actionTag = "bonsai_t2i_$size",
                    fallbackMessage = "Bonsai offline image generation failed."
                )
            } finally {
                tickerJob?.cancel()
                if (activeImageRequestId == requestId) {
                    activeImageRequestId = null
                    imageGenJob = null
                }
                _isInitializing.value = false
                _isGenerating.value = false
                _isStopping.value = false
            }
        }
        return true
    }


    /**
     * Generates the images that generate_image queued during the reply that just ended. The chat model is released
     * the same way the composer image path releases it, so the image engine has room on 8 GB devices. The chat model
     * reloads lazily on the next user turn.
     */
    private fun drainQueuedImages(
        pending: List<com.shounak.localmeshai.ai.tools.PendingImageRequest>,
        assistantMessageId: String,
        sessionId: String?
    ) {
        if (pending.isEmpty()) return
        imageGenJob = viewModelScope.launch {
            for (request in pending) runQueuedImage(request, assistantMessageId, sessionId)
        }
    }

    private suspend fun runQueuedImage(
        request: com.shounak.localmeshai.ai.tools.PendingImageRequest,
        assistantMessageId: String,
        sessionId: String?
    ) {
        val app = getApplication<Application>()
        val requestId = UUID.randomUUID().toString()
        val assistantIndex = messages.indexOfFirst { it.id == assistantMessageId }
        val model = com.shounak.localmeshai.ai.image.ImageModelSelection
            .installed(com.shounak.localmeshai.ai.SharedRequestCoordinator.imageModelCandidates())
            .firstOrNull { it.id == request.modelId }
        if (model == null) {
            markQueuedImageFailed(assistantMessageId, "The image model is no longer installed.")
            return
        }
        val runRequest = com.shounak.localmeshai.ai.tools.ImageRequest(
            prompt = request.prompt,
            negativePrompt = request.negativePrompt,
            width = request.width,
            height = request.height,
            steps = request.steps
        )
        val genStartedAt = System.currentTimeMillis()
        activeImageRequestId = requestId
        activeImageSessionId = sessionId
        activeImageAssistantIdx = assistantIndex
        // The reply's message shows the image progress card while it runs (ChatScreen matches on requestId).
        if (assistantIndex >= 0) {
            messages[assistantIndex] = messages[assistantIndex].copy(requestId = requestId, terminalStatus = null, progress = RequestProgress.LoadingModel)
        }
        _isGenerating.value = true
        _isInitializing.value = true
        _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.UnloadingChatModel(request.width, request.height)
        try {
            releaseJob?.join()
            ioMutex.withLock {
                inferenceManager.close()
                com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(app).unload()
                com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(app).unload()
                AppCacheCleaner.clearAppCache(app)
            }
            ModelRuntimeCoordinator.clear(ModelRuntimeOwner.Chat)
            ModelRuntimeCoordinator.releaseAll(excludingOwner = ModelRuntimeOwner.Chat)
            _isModelReady.value = false
            if (requestId in cancelledImageRequestIds) throw CancellationException("Cancelled")

            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.LoadingEngine(model.name, request.width, request.height)
            val result = com.shounak.localmeshai.ai.tools.ImageEngineRunner.run(app, model, runRequest) { stage, step, total ->
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    if (requestId in cancelledImageRequestIds) return@launch
                    _isInitializing.value = false
                    _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Generating(
                        prompt = request.prompt,
                        seed = -1L,
                        width = request.width,
                        height = request.height,
                        elapsedMs = System.currentTimeMillis() - genStartedAt,
                        modelName = model.name,
                        stageLabel = if (total > 0) "Denoising step $step/$total…" else "$stage…",
                        totalSteps = total,
                        stepIndex = step,
                        progressFraction = if (total > 0) step.toFloat() / total else null
                    )
                }
            }
            if (requestId in cancelledImageRequestIds) throw CancellationException("Cancelled")
            attachImageToMessage(assistantMessageId, result.imagePath, result.seed, result.elapsedMs, result.modelName, sessionId)
            withContext(Dispatchers.Main.immediate) {
                _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Completed(
                    imagePath = result.imagePath,
                    seed = result.seed,
                    elapsedMs = result.elapsedMs,
                    modelName = result.modelName
                )
            }
        } catch (cancelled: CancellationException) {
            markQueuedImageStopped(assistantMessageId)
            throw cancelled
        } catch (t: Throwable) {
            if (requestId in cancelledImageRequestIds) {
                markQueuedImageStopped(assistantMessageId)
            } else {
                markQueuedImageFailed(assistantMessageId, t.message ?: "Image generation failed.")
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (activeImageRequestId == requestId) activeImageRequestId = null
                _isGenerating.value = false
                _isInitializing.value = false
                _isStopping.value = false
            }
        }
    }

    private suspend fun markQueuedImageFailed(assistantMessageId: String, message: String) {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            val index = messages.indexOfFirst { it.id == assistantMessageId }
            if (index >= 0) {
                messages[index] = messages[index].copy(
                    errorMessage = message,
                    progress = null,
                    terminalStatus = RequestTerminalStatus.Failed
                )
                saveCurrentSession()
            }
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed(message)
        }
    }

    private suspend fun markQueuedImageStopped(assistantMessageId: String) {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            val index = messages.indexOfFirst { it.id == assistantMessageId }
            if (index >= 0) {
                messages[index] = messages[index].copy(progress = null, terminalStatus = RequestTerminalStatus.Stopped)
                saveCurrentSession()
            }
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Cancelled
        }
    }

    /**
     * Shows a generated image inside the assistant message it belongs to. The PNG is copied into the chat's attachment
     * store, because the app cache is cleared on model switches.
     */
    private suspend fun attachImageToMessage(
        assistantMessageId: String,
        source: String,
        seed: Long,
        elapsedMs: Long,
        modelName: String,
        sessionId: String?
    ) {
        val app = getApplication<Application>()
        val savedPath = withContext(Dispatchers.IO) {
            runCatching {
                if (!_temporaryChat.value && !sessionId.isNullOrBlank()) {
                    File(source).inputStream().use { stream ->
                        attachmentStoreForChat.storeAttachmentFromStream(
                            context = app,
                            chatKind = com.shounak.localmeshai.data.ChatKind.Text,
                            sessionId = sessionId,
                            attachmentId = UUID.randomUUID().toString(),
                            sourceUri = null,
                            fallbackStream = stream,
                            targetFileName = File(source).name
                        ).absolutePath
                    }
                } else source
            }.getOrDefault(source)
        }
        withContext(Dispatchers.Main.immediate) {
            val index = messages.indexOfFirst { it.id == assistantMessageId }
            if (index >= 0) {
                messages[index] = messages[index].copy(
                    imagePath = savedPath,
                    imageSeed = seed,
                    imageGenerationTimeMs = elapsedMs,
                    imageModelName = modelName,
                    progress = null,
                    terminalStatus = RequestTerminalStatus.Completed
                )
                saveCurrentSession()
            }
        }
    }

    private suspend fun markImageTurnStopped(targetSessionId: String?, assistantIndex: Int) {
        withContext(Dispatchers.Main.immediate) {
            if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                messages[assistantIndex] = messages[assistantIndex].copy(
                    text = "",
                    progress = null,
                    terminalStatus = RequestTerminalStatus.Stopped
                )
                saveCurrentSession()
            }
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Cancelled
        }
    }

    private suspend fun handleImageTurnFailure(
        t: Throwable,
        requestId: String,
        targetSessionId: String?,
        assistantIndex: Int,
        modelId: String,
        modelName: String,
        actionTag: String,
        fallbackMessage: String
    ) {
        val isCancellation = requestId in cancelledImageRequestIds ||
            t is kotlinx.coroutines.CancellationException ||
            t is java.util.concurrent.CancellationException ||
            t is InterruptedException
        if (isCancellation) {
            if (requestId !in cancelledImageRequestIds) {
                markImageTurnStopped(targetSessionId, assistantIndex)
            }
            return
        }
        // An unsupported model is an expected outcome, shown to the user but never filed as a crash.
        val isRecoverable = com.shounak.localmeshai.utils.ErrorClassifier.isRecoverableInlineError(t, t.message) ||
            com.shounak.localmeshai.ai.image.ImageGenerationDiagnostics.isExpected(t)
        if (!isRecoverable) {
            try {
                CrashReportManager.recordModelCrash(
                    context = getApplication(),
                    modelId = modelId,
                    modelName = modelName,
                    errorMessage = t.message?.takeIf { it.isNotBlank() } ?: "${t.javaClass.simpleName}: $fallbackMessage",
                    throwable = t,
                    runtimeInfo = "Action: $actionTag | Chat Session: $targetSessionId"
                )
            } catch (_: Throwable) {}
        }
        val msg = t.message?.takeIf { it.isNotBlank() } ?: "${t.javaClass.simpleName}: $fallbackMessage"
        withContext(Dispatchers.Main.immediate) {
            if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                messages[assistantIndex] = messages[assistantIndex].copy(
                    text = "",
                    progress = null,
                    terminalStatus = RequestTerminalStatus.Failed,
                    errorMessage = msg
                )
                saveCurrentSession()
            }
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed(msg)
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    fun generateImage(
        prompt: String,
        t2iModel: com.shounak.localmeshai.ai.image.InstalledOnnxT2iModel,
        seed: Long? = null,
        userDisplayPrompt: String = prompt
    ): Boolean {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) return false
        if (_isDeletingHistory.value || _isGenerating.value || generationJob?.isActive == true || imageGenJob?.isActive == true) {
            return false
        }

        val app = getApplication<Application>()
        val eligibility = com.shounak.localmeshai.models.state.T2iRamGate.evaluate(
            totalRamGiB = DeviceUtils.getTotalRamGB(app),
            availableRamMb = DeviceUtils.getAvailableRamMb(app)
        )
        if (!eligibility.isSupported) {
            val warning = eligibility.warningMessage ?: "Local image generation requires at least 8 GB device RAM."
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed(warning)
            _error.value = warning
            return false
        }

        autoUnloadJob?.cancel()
        ensureCurrentSession(userDisplayPrompt.trim().ifBlank { cleanPrompt }, null)

        val userMsgId = UUID.randomUUID().toString()
        val requestId = UUID.randomUUID().toString()
        messages.add(
            ChatMessage(
                text = userDisplayPrompt.trim().ifBlank { cleanPrompt },
                isUser = true,
                id = userMsgId
            )
        )

        val effectiveSeed = seed ?: com.shounak.localmeshai.ai.image.OnnxImageGenerator.nextRandomSeed()
        val targetW = t2iModel.graphSpec.imageWidth
        val targetH = t2iModel.graphSpec.imageHeight
        val assistantIndex = messages.size
        val assistantMsgId = UUID.randomUUID().toString()
        val generator = com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(app)
        val needsChatUnload = eligibility.requiresChatUnload && (
            inferenceManager.isReady ||
                ModelRuntimeCoordinator.getActiveToken(ModelRuntimeOwner.Chat) != null
            )

        messages.add(
            ChatMessage(
                text = if (needsChatUnload) "Unloading chat model…" else if (!generator.isSessionLoaded.value) "Loading ${t2iModel.name}…" else "Preparing ${t2iModel.name}…",
                isUser = false,
                id = assistantMsgId,
                userMessageId = userMsgId,
                progress = if (needsChatUnload || !generator.isSessionLoaded.value) RequestProgress.LoadingModel else RequestProgress.PreparingInput,
                requestId = requestId,
                attemptId = 1,
                imageModelName = t2iModel.name
            )
        )
        saveCurrentSession()

        val targetSessionId = _currentSessionId.value
        activeImageRequestId = requestId
        activeImageSessionId = targetSessionId
        activeImageAssistantIdx = assistantIndex
        _isGenerating.value = true
        _isInitializing.value = needsChatUnload || !generator.isSessionLoaded.value
        _imageGenerationState.value = if (needsChatUnload) {
            com.shounak.localmeshai.models.state.ImageGenerationState.UnloadingChatModel(targetW, targetH)
        } else {
            com.shounak.localmeshai.models.state.ImageGenerationState.LoadingEngine(t2iModel.name, targetW, targetH)
        }

        imageGenJob = viewModelScope.launch {
            var tickerJob: Job? = null
            try {
                if (needsChatUnload) {
                    _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.UnloadingChatModel(targetW, targetH)
                    releaseJob?.join()
                    ioMutex.withLock {
                        inferenceManager.close()
                        AppCacheCleaner.clearAppCache(app)
                    }
                    ModelRuntimeCoordinator.clear(ModelRuntimeOwner.Chat)
                }
                if (requestId in cancelledImageRequestIds) throw CancellationException("Cancelled")

                _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.LoadingEngine(t2iModel.name, targetW, targetH)
                if (!generator.isSessionLoaded.value) {
                    _isInitializing.value = true
                }
                if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size && requestId !in cancelledImageRequestIds) {
                    messages[assistantIndex] = messages[assistantIndex].copy(
                        text = "Loading ${t2iModel.name}…",
                        progress = RequestProgress.LoadingModel
                    )
                }

                val genStartedAt = System.currentTimeMillis()
                val result = generator.generate(
                    model = t2iModel,
                    prompt = cleanPrompt,
                    seed = effectiveSeed,
                    releaseAfterGeneration = false,
                    onStageChanged = { stage ->
                        viewModelScope.launch(Dispatchers.Main.immediate) {
                            if (requestId in cancelledImageRequestIds) return@launch
                            if (stage.startsWith("Generating")) {
                                _isInitializing.value = false
                                _isModelReady.value = true
                                _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Generating(
                                    prompt = cleanPrompt,
                                    seed = effectiveSeed,
                                    width = targetW,
                                    height = targetH,
                                    elapsedMs = System.currentTimeMillis() - genStartedAt,
                                    modelName = t2iModel.name
                                )
                                tickerJob?.cancel()
                                tickerJob = viewModelScope.launch {
                                    while (true) {
                                        kotlinx.coroutines.delay(250L)
                                        val cur = _imageGenerationState.value
                                        if (cur is com.shounak.localmeshai.models.state.ImageGenerationState.Generating && requestId !in cancelledImageRequestIds) {
                                            _imageGenerationState.value = cur.copy(
                                                elapsedMs = System.currentTimeMillis() - genStartedAt
                                            )
                                        } else {
                                            break
                                        }
                                    }
                                }
                                if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                                    messages[assistantIndex] = messages[assistantIndex].copy(
                                        text = "Generating ${targetW}×${targetH} image…",
                                        progress = RequestProgress.Generating
                                    )
                                }
                            }
                        }
                    },
                    savePng = { pngBytes, usedSeed ->
                        withContext(Dispatchers.IO) {
                            val sessId = targetSessionId
                            if (!_temporaryChat.value && !sessId.isNullOrBlank()) {
                                val attachmentId = UUID.randomUUID().toString()
                                val savedFile = attachmentStoreForChat.storeAttachmentFromStream(
                                    context = app,
                                    chatKind = com.shounak.localmeshai.data.ChatKind.Text,
                                    sessionId = sessId,
                                    attachmentId = attachmentId,
                                    sourceUri = null,
                                    fallbackStream = java.io.ByteArrayInputStream(pngBytes),
                                    targetFileName = "generated_${usedSeed}.png"
                                )
                                savedFile.absolutePath
                            } else {
                                val dir = app.cacheDir.resolve("image_previews").apply { mkdirs() }
                                val outFile = java.io.File(dir, "generated_${usedSeed}_${System.currentTimeMillis()}.png")
                                outFile.writeBytes(pngBytes)
                                outFile.absolutePath
                            }
                        }
                    }
                )

                tickerJob?.cancel()
                if (requestId in cancelledImageRequestIds) throw CancellationException("Cancelled")
                withContext(Dispatchers.Main.immediate) {
                    if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                        messages[assistantIndex] = messages[assistantIndex].copy(
                            text = cleanPrompt,
                            progress = null,
                            terminalStatus = RequestTerminalStatus.Completed,
                            imagePath = result.imagePath,
                            imageSeed = result.seed,
                            imageGenerationTimeMs = result.elapsedMs,
                            imageModelName = result.modelName
                        )
                        saveCurrentSession()
                    }
                    _activeBackend.value = result.executionProvider
                    com.shounak.localmeshai.ai.image.ImageModelSelection.rememberLastUsed(app, t2iModel.id)
                    _isModelReady.value = currentModelPath == t2iModel.onnxFile.absolutePath || currentModelId == t2iModel.id
                    _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Completed(
                        imagePath = result.imagePath,
                        seed = result.seed,
                        elapsedMs = result.elapsedMs,
                        modelName = result.modelName
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                tickerJob?.cancel()
                markImageTurnStopped(targetSessionId, assistantIndex)
            } catch (t: Throwable) {
                tickerJob?.cancel()
                handleImageTurnFailure(
                    t = t,
                    requestId = requestId,
                    targetSessionId = targetSessionId,
                    assistantIndex = assistantIndex,
                    modelId = t2iModel.id,
                    modelName = t2iModel.name,
                    actionTag = "onnx_t2i",
                    fallbackMessage = "Offline image generation failed."
                )
            } finally {
                tickerJob?.cancel()
                if (activeImageRequestId == requestId) {
                    activeImageRequestId = null
                    imageGenJob = null
                    _isGenerating.value = false
                    _isInitializing.value = false
                }
                resetAutoUnloadTimer()
            }
        }
        return true
    }

    private fun initDeferredImageModel(
        path: String,
        modelId: String,
        modelName: String,
        modelSize: String,
        bundle: ModelBundle?,
        forceReload: Boolean,
        runtimeKind: String,
        backendLabel: String,
        threads: Int,
        contextWindow: Int,
        failureMessage: String,
        precheck: () -> Unit = {}
    ) {
        val file = File(path)
        val identity = ModelLoadIdentity.fromFile(
            file = file,
            runtimeKind = runtimeKind,
            backendPreference = backendLabel,
            threads = threads,
            contextWindow = contextWindow
        )
        if (!forceReload && _isModelReady.value && currentLoadedIdentity == identity) {
            return
        }
        currentModelPath = path
        currentBundle = bundle
        pendingClearSelection = false
        currentModelId = modelId
        currentModelName = modelName
        currentModelSize = modelSize
        currentContextWindowTokens = contextWindow
        currentAllowUnsafeOverride = false
        currentRequestedIdentity = identity

        if (_isGenerating.value) stopGenerating()
        currentModelEpoch++
        activeRequestId = null
        val myGen = ++initGeneration
        initJob?.cancel()
        generationJob?.cancel()
        inferenceManager.cancelGeneration()
        _isInitializing.value = true
        _isGenerating.value = false
        _isStopping.value = false
        _runtimeCapabilities.value = null
        _isModelReady.value = false
        _error.value = null

        initJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                precheck()
                modelLoadController.loadOrAttachWithRecovery(
                    identity = identity,
                    scope = viewModelScope
                ) { effectiveIdentity, _, _, updateProgress ->
                    val shutdownOk = ModelRuntimeCoordinator.awaitReleaseJob(releaseJob)
                    if (!shutdownOk) {
                        throw IllegalStateException("Previous model runtime shutdown timed out")
                    }
                    updateProgress(ModelLoadStage.WaitingForRuntime, null, null)
                    ioMutex.withLock {
                        if (inferenceManager.isReady || ModelRuntimeCoordinator.getActiveToken(ModelRuntimeOwner.Chat) != null) {
                            inferenceManager.close()
                        }
                        com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(getApplication()).unload()
                        com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator.getInstance(getApplication()).cancelActive()
                        if (runtimeKind != "SD GGUF") {
                            com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(getApplication()).unload()
                        }
                        AppCacheCleaner.clearAppCache(getApplication())
                    }
                    ModelRuntimeCoordinator.clear(ModelRuntimeOwner.Chat)
                    if (myGen != initGeneration) throw CancellationException("Superseded by newer model configuration")
                    currentModelPath = path
                    currentBundle = bundle
                    currentModelId = modelId
                    currentModelName = modelName
                    currentModelSize = modelSize
                    currentLoadedIdentity = effectiveIdentity
                    lastLoadedBackendPreference = effectiveIdentity.backendPreference
                    withContext(Dispatchers.Main.immediate) {
                        _activeBackend.value = backendLabel
                        _isModelReady.value = true
                    }
                    ModelActualConfiguration(
                        backend = backendLabel,
                        threads = effectiveIdentity.threads,
                        prefillThreads = effectiveIdentity.threads,
                        contextWindow = contextWindow,
                        batchSize = 1,
                        ubatchSize = 1,
                        gpuLayers = 0,
                        contextLength = contextWindow
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (myGen != initGeneration) return@launch
                withContext(Dispatchers.Main.immediate) {
                    _error.value = t.message ?: failureMessage
                    _activeBackend.value = null
                    _isModelReady.value = false
                    currentLoadedIdentity = null
                }
            } finally {
                if (myGen == initGeneration) {
                    _isInitializing.value = modelLoadController.isInitializing
                    initJob = null
                }
            }
        }
    }

    fun generateStableDiffusionImage(
        prompt: String,
        sdModel: com.shounak.localmeshai.ai.image.InstalledSdGgufModel,
        bundle: ModelBundle? = null,
        width: Int = sdModel.defaults.width,
        height: Int = sdModel.defaults.height,
        steps: Int = sdModel.defaults.steps,
        cfgScale: Float = sdModel.defaults.cfgScale,
        sampler: com.shounak.localmeshai.ai.image.SdSampleMethod = sdModel.defaults.sampler,
        seed: Long? = null,
        negativePrompt: String = "",
        userDisplayPrompt: String = prompt
    ): Boolean {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) return false
        if (_isDeletingHistory.value || _isGenerating.value || generationJob?.isActive == true || imageGenJob?.isActive == true) {
            return false
        }

        val app = getApplication<Application>()
        val eligibility = com.shounak.localmeshai.models.state.T2iRamGate.evaluate(
            totalRamGiB = DeviceUtils.getTotalRamGB(app),
            availableRamMb = DeviceUtils.getAvailableRamMb(app)
        )
        if (!eligibility.isSupported) {
            val warning = eligibility.warningMessage ?: "Local image generation requires at least 8 GB device RAM."
            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Failed(warning)
            _error.value = warning
            return false
        }

        autoUnloadJob?.cancel()
        ensureCurrentSession(userDisplayPrompt.trim().ifBlank { cleanPrompt }, null)

        val userMsgId = UUID.randomUUID().toString()
        val requestId = UUID.randomUUID().toString()
        messages.add(
            ChatMessage(
                text = userDisplayPrompt.trim().ifBlank { cleanPrompt },
                isUser = true,
                id = userMsgId
            )
        )

        val effectiveSeed = seed ?: com.shounak.localmeshai.ai.image.StableDiffusionEngine.nextRandomSeed()
        val targetW = com.shounak.localmeshai.ai.image.StableDiffusionEngine.alignDim(width)
        val targetH = com.shounak.localmeshai.ai.image.StableDiffusionEngine.alignDim(height)
        val assistantIndex = messages.size
        val assistantMsgId = UUID.randomUUID().toString()
        val engine = com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(app)
        val needsChatUnload = eligibility.requiresChatUnload && (
            inferenceManager.isReady ||
                ModelRuntimeCoordinator.getActiveToken(ModelRuntimeOwner.Chat) != null
            )

        messages.add(
            ChatMessage(
                text = if (needsChatUnload) "Unloading active LLM…" else "Loading ${sdModel.name}…",
                isUser = false,
                id = assistantMsgId,
                userMessageId = userMsgId,
                progress = RequestProgress.LoadingModel,
                requestId = requestId,
                attemptId = 1,
                imageModelName = "${sdModel.name} (${sampler.displayName}, $steps steps)"
            )
        )
        saveCurrentSession()

        val targetSessionId = _currentSessionId.value
        activeImageRequestId = requestId
        activeImageSessionId = targetSessionId
        activeImageAssistantIdx = assistantIndex
        _isGenerating.value = true
        _isInitializing.value = true
        _imageGenerationState.value = if (needsChatUnload) {
            com.shounak.localmeshai.models.state.ImageGenerationState.UnloadingChatModel(targetW, targetH)
        } else {
            com.shounak.localmeshai.models.state.ImageGenerationState.LoadingEngine(sdModel.name, targetW, targetH)
        }

        imageGenJob = viewModelScope.launch {
            var tickerJob: Job? = null
            var resolvedLease: ModelSourceResolver.Lease? = null
            try {
                val resolvedPath = if (bundle != null) {
                    resolvedLease = ModelSourceResolver.resolve(app, bundle)
                    resolvedLease.paths.firstOrNull() ?: sdModel.modelFile.absolutePath
                } else {
                    sdModel.modelFile.absolutePath
                }

                val genStartedAt = System.currentTimeMillis()
                var decodeStartedAtMs = 0L
                val result = engine.generate(
                    modelId = sdModel.id,
                    modelName = sdModel.name,
                    modelPath = resolvedPath,
                    prompt = cleanPrompt,
                    negativePrompt = negativePrompt,
                    width = targetW,
                    height = targetH,
                    steps = steps,
                    cfgScale = cfgScale,
                    sampleMethod = sampler,
                    seed = effectiveSeed,
                    vaeTiling = true,
                    beforeNativeInit = {
                        releaseJob?.join()
                        ioMutex.withLock {
                            inferenceManager.close()
                            com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(app).unload()
                            com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator.getInstance(app).cancelActive()
                            AppCacheCleaner.clearAppCache(app)
                        }
                        ModelRuntimeCoordinator.releaseAll(excludingOwner = ModelRuntimeOwner.Chat)
                        withContext(Dispatchers.Main.immediate) {
                            if (requestId in cancelledImageRequestIds) return@withContext
                            _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.LoadingEngine(sdModel.name, targetW, targetH)
                        }
                    },
                    onStageChanged = { stage ->
                        viewModelScope.launch(Dispatchers.Main.immediate) {
                            if (requestId in cancelledImageRequestIds) return@launch
                            if (stage.startsWith("Generating")) {
                                _isInitializing.value = false
                                _isModelReady.value = true
                                _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Generating(
                                    prompt = cleanPrompt,
                                    seed = effectiveSeed,
                                    width = targetW,
                                    height = targetH,
                                    elapsedMs = System.currentTimeMillis() - genStartedAt,
                                    modelName = sdModel.name,
                                    stageLabel = "Preparing pipeline…",
                                    detailLabel = "${sampler.displayName} • CFG ${String.format(java.util.Locale.US, "%.1f", cfgScale)}",
                                    stepIndex = 0,
                                    totalSteps = steps,
                                    progressFraction = 0.04f
                                )
                                tickerJob?.cancel()
                                tickerJob = viewModelScope.launch {
                                    while (true) {
                                        kotlinx.coroutines.delay(250L)
                                        val cur = _imageGenerationState.value
                                        if (cur is com.shounak.localmeshai.models.state.ImageGenerationState.Generating && requestId !in cancelledImageRequestIds) {
                                            val now = System.currentTimeMillis()
                                            val updatedFrac = if (cur.stageLabel == "Decoding image…" && decodeStartedAtMs > 0L) {
                                                val decodeSec = ((now - decodeStartedAtMs).coerceAtLeast(0L)) / 1000.0
                                                val smoothFrac = (0.79 + 0.16 * (1.0 - kotlin.math.exp(-decodeSec / 40.0))).toFloat()
                                                maxOf(cur.progressFraction ?: 0.79f, smoothFrac).coerceIn(0.79f, 0.95f)
                                            } else {
                                                cur.progressFraction
                                            }
                                            _imageGenerationState.value = cur.copy(
                                                elapsedMs = now - genStartedAt,
                                                progressFraction = updatedFrac
                                            )
                                        } else {
                                            break
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onStepProgress = { stage, step, totalSteps, _ ->
                        viewModelScope.launch(Dispatchers.Main.immediate) {
                            if (requestId in cancelledImageRequestIds) return@launch
                            _isInitializing.value = false
                            val cur = _imageGenerationState.value
                            val elapsed = System.currentTimeMillis() - genStartedAt
                            val prevFrac = (cur as? com.shounak.localmeshai.models.state.ImageGenerationState.Generating)?.progressFraction ?: 0.04f
                            val stageLabel: String
                            val stepIdxForUi: Int
                            val totalForUi: Int
                            val rawFrac: Float
                            when (stage) {
                                "loading" -> {
                                    val denom = totalSteps.coerceAtLeast(1)
                                    val ratio = (step.coerceIn(0, denom).toFloat() / denom.toFloat())
                                    stageLabel = "Loading weights…"
                                    stepIdxForUi = 0
                                    totalForUi = steps
                                    rawFrac = 0.04f + 0.10f * ratio
                                }
                                "encoding" -> {
                                    stageLabel = "Encoding prompt…"
                                    stepIdxForUi = 0
                                    totalForUi = steps
                                    rawFrac = 0.16f
                                }
                                "vae_loading" -> {
                                    val denom = totalSteps.coerceAtLeast(1)
                                    val ratio = (step.coerceIn(0, denom).toFloat() / denom.toFloat())
                                    stageLabel = "Loading VAE decoder…"
                                    stepIdxForUi = 0
                                    totalForUi = steps
                                    rawFrac = 0.73f + 0.05f * ratio
                                }
                                "decoding" -> {
                                    if (decodeStartedAtMs == 0L) decodeStartedAtMs = System.currentTimeMillis()
                                    val denom = totalSteps.coerceAtLeast(0)
                                    if (denom > 1 && step > 0) {
                                        val clampedTile = step.coerceIn(1, denom)
                                        val ratio = clampedTile.toFloat() / denom.toFloat()
                                        stageLabel = "Decoding tile $clampedTile/$denom…"
                                        rawFrac = 0.78f + 0.19f * ratio
                                    } else {
                                        stageLabel = "Decoding image…"
                                        rawFrac = 0.79f
                                    }
                                    stepIdxForUi = 0
                                    totalForUi = steps
                                }
                                else -> {
                                    val denom = totalSteps.coerceAtLeast(1)
                                    val clampedStep = step.coerceIn(0, denom)
                                    stageLabel = if (clampedStep > 0) "Step $clampedStep/$denom" else "Starting sampler…"
                                    stepIdxForUi = clampedStep
                                    totalForUi = denom
                                    rawFrac = 0.18f + 0.54f * (clampedStep.toFloat() / denom.toFloat())
                                }
                            }
                            val frac = maxOf(prevFrac, rawFrac).coerceIn(0.04f, 0.97f)
                            _imageGenerationState.value = if (cur is com.shounak.localmeshai.models.state.ImageGenerationState.Generating) {
                                cur.copy(
                                    elapsedMs = elapsed,
                                    stageLabel = stageLabel,
                                    stepIndex = stepIdxForUi,
                                    totalSteps = totalForUi,
                                    progressFraction = frac
                                )
                            } else {
                                com.shounak.localmeshai.models.state.ImageGenerationState.Generating(
                                    prompt = cleanPrompt,
                                    seed = effectiveSeed,
                                    width = targetW,
                                    height = targetH,
                                    elapsedMs = elapsed,
                                    modelName = sdModel.name,
                                    stageLabel = stageLabel,
                                    detailLabel = "${sampler.displayName} • CFG ${String.format(java.util.Locale.US, "%.1f", cfgScale)}",
                                    stepIndex = stepIdxForUi,
                                    totalSteps = totalForUi,
                                    progressFraction = frac
                                )
                            }
                            if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                                messages[assistantIndex] = messages[assistantIndex].copy(
                                    text = stageLabel,
                                    progress = RequestProgress.Generating
                                )
                            }
                        }
                    },
                    savePng = { pngBytes, usedSeed ->
                        withContext(Dispatchers.IO) {
                            val sessId = targetSessionId
                            if (!_temporaryChat.value && !sessId.isNullOrBlank()) {
                                val attachmentId = UUID.randomUUID().toString()
                                val savedFile = attachmentStoreForChat.storeAttachmentFromStream(
                                    context = app,
                                    chatKind = com.shounak.localmeshai.data.ChatKind.Text,
                                    sessionId = sessId,
                                    attachmentId = attachmentId,
                                    sourceUri = null,
                                    fallbackStream = java.io.ByteArrayInputStream(pngBytes),
                                    targetFileName = "generated_${usedSeed}.png"
                                )
                                savedFile.absolutePath
                            } else {
                                val dir = app.cacheDir.resolve("image_previews").apply { mkdirs() }
                                val outFile = java.io.File(dir, "generated_${usedSeed}_${System.currentTimeMillis()}.png")
                                outFile.writeBytes(pngBytes)
                                outFile.absolutePath
                            }
                        }
                    }
                )

                tickerJob?.cancel()
                if (requestId in cancelledImageRequestIds) throw CancellationException("Cancelled")
                withContext(Dispatchers.Main.immediate) {
                    if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                        messages[assistantIndex] = messages[assistantIndex].copy(
                            text = cleanPrompt,
                            progress = null,
                            terminalStatus = RequestTerminalStatus.Completed,
                            imagePath = result.imagePath,
                            imageSeed = result.seed,
                            imageGenerationTimeMs = result.elapsedMs,
                            imageModelName = "${result.modelName} (${result.sampler.displayName}, ${result.steps} steps)"
                        )
                        saveCurrentSession()
                    }
                    _activeBackend.value = result.backend
                    com.shounak.localmeshai.ai.image.ImageModelSelection.rememberLastUsed(app, sdModel.id)
                    _isModelReady.value = currentModelId == sdModel.id || currentModelPath == sdModel.modelFile.absolutePath
                    _imageGenerationState.value = com.shounak.localmeshai.models.state.ImageGenerationState.Completed(
                        imagePath = result.imagePath,
                        seed = result.seed,
                        elapsedMs = result.elapsedMs,
                        modelName = result.modelName
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                tickerJob?.cancel()
                markImageTurnStopped(targetSessionId, assistantIndex)
            } catch (t: Throwable) {
                tickerJob?.cancel()
                handleImageTurnFailure(
                    t = t,
                    requestId = requestId,
                    targetSessionId = targetSessionId,
                    assistantIndex = assistantIndex,
                    modelId = sdModel.id,
                    modelName = sdModel.name,
                    actionTag = "sd_gguf",
                    fallbackMessage = "Offline Stable Diffusion generation failed."
                )
            } finally {
                tickerJob?.cancel()
                try { resolvedLease?.close() } catch (_: Throwable) {}
                if (activeImageRequestId == requestId) {
                    activeImageRequestId = null
                    imageGenJob = null
                    _isGenerating.value = false
                    _isInitializing.value = false
                }
                resetAutoUnloadTimer()
            }
        }
        return true
    }

    fun sendMessage(
        text: String,
        documentUri: Uri? = null,
        documentName: String? = null,
        documentPath: String? = null
    ): Boolean {
        if (_isDeletingHistory.value || _isGenerating.value || generationJob?.isActive == true) return false
        if (text.isBlank() && documentName.isNullOrBlank() && documentUri == null) return false
        val path = currentModelPath
        if (path == null) {
            _error.value = "Choose and initialise a chat model first."
            return false
        }
        if (com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isSingleGraphT2iPath(path, currentBundle, currentModelId)) {
            val resolvedT2i = resolveInstalledT2iOrReportError(path, currentBundle) ?: return false
            return generateImage(prompt = text.trim(), t2iModel = resolvedT2i, userDisplayPrompt = text.trim())
        }
        if (com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiSelection(path, currentBundle, currentModelId)) {
            val resolvedBonsai = resolveInstalledBonsaiOrReportError(path) ?: return false
            return generateBonsaiImage(prompt = text.trim(), bonsaiModel = resolvedBonsai, userDisplayPrompt = text.trim())
        }
        if (isSdGgufBundle(currentBundle)) {
            _error.value = SD_NOT_A_CHAT_MODEL
            return false
        }
        if (documentUri != null || !documentPath.isNullOrBlank()) {
            val fileName = documentName ?: "document"
            val isImageOrAudio = listOf(".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".mp3", ".wav", ".m4a", ".aac", ".ogg")
                .any { fileName.endsWith(it, ignoreCase = true) }
            val isMultimodal = ChatRuntimePolicy.supportsAttachments(path, inferenceManager.runtimeCapabilities?.capabilities ?: currentBundle?.capabilities)
            if (isImageOrAudio && !isMultimodal) {
                _error.value = "The selected model is a text-only model. Image or audio input requires a multimodal model from the Models tab."
                return false
            }
        }
        autoUnloadJob?.cancel()
        val userText = text.trim()
        ensureCurrentSession(userText, documentName)

        val userMsgId = UUID.randomUUID().toString()
        // A newly attached file wins over a pending library pick; the pick is consumed by this send either way.
        val libraryDocument = _pendingLibraryDocument.value.takeIf { documentUri == null }
        pendingRagDocumentId = null
        val ownUploadId = if (documentUri != null) UUID.randomUUID().toString() else null
        val selectedDocumentName = documentName ?: libraryDocument?.name
        val userMessage = ChatMessage(userText, true, id = userMsgId, documentName = selectedDocumentName, documentPath = documentPath,
            ragDocumentId = ownUploadId ?: libraryDocument?.id)
        messages.add(userMessage)

        val assistantIndex = messages.size
        val assistantMsgId = UUID.randomUUID().toString()
        val initialProgress = if (!_isModelReady.value) RequestProgress.LoadingModel else RequestProgress.PreparingInput
        val initialPlaceholder = if (!_isModelReady.value) "Loading model…" else "Preparing input…"
        val requestId = UUID.randomUUID().toString()
        val assistantMessage = ChatMessage(
            text = initialPlaceholder,
            isUser = false,
            id = assistantMsgId,
            userMessageId = userMsgId,
            progress = initialProgress,
            requestId = requestId,
            attemptId = 1,
            modelName = currentModelName.takeIf { it.isNotBlank() }
        )
        messages.add(assistantMessage)
        saveCurrentSession()

        val targetSessionId = _currentSessionId.value
        startChatGeneration(
            userText = userText,
            userMsgId = userMsgId,
            documentUri = documentUri,
            documentName = documentName,
            documentPath = documentPath,
            requestId = requestId,
            attemptId = 1,
            assistantIndex = assistantIndex,
            targetSessionId = targetSessionId,
            ownUploadId = ownUploadId,
            libraryDocumentId = libraryDocument?.id
        )
        return true
    }


    private fun startChatGeneration(
        userText: String,
        userMsgId: String,
        documentUri: Uri? = null,
        documentName: String? = null,
        documentPath: String? = null,
        requestId: String,
        attemptId: Int,
        assistantIndex: Int,
        targetSessionId: String?,
        isRetry: Boolean = false,
        ownUploadId: String? = null,
        libraryDocumentId: String? = null
    ) {
        val timing = InferenceTiming()
        _isGenerating.value = true
        _sessionState.value = InferenceSessionState.Preparing(
            modelId = currentModelId,
            stage = if (!_isModelReady.value) ModelLoadStage.General else ModelLoadStage.ContextPreparation(_activeBackend.value.orEmpty())
        )
        autoUnloadJob?.cancel()
        val canRepair = !_temporaryChat.value && appSettings.settings.value.enableRag
        val documentPlan = com.shounak.localmeshai.rag.TurnDocumentPlanner.plan(
            history = messages.map { it.toTurnDocumentEntry() },
            turnMessageId = userMsgId,
            hasOwnAttachment = documentUri != null || !documentPath.isNullOrBlank(),
            ownUploadId = ownUploadId,
            libraryDocumentId = libraryDocumentId,
            isDocumentQuestion = { com.shounak.localmeshai.rag.ChatDocumentScope.isDocumentQuestion(userText, listOfNotNull(it.name)) },
            repair = { upload ->
                if (!canRepair) null else com.shounak.localmeshai.rag.LegacyDocumentLink.repairId(upload.path, upload.ragDocumentId,
                    attachmentStoreForChat, com.shounak.localmeshai.data.ChatKind.Text, targetSessionId,
                    isIndexed = { id -> ragManager.indexedDocuments.any { it.documentId == id } })
            }
        )
        val savedDocument = documentPlan.savedUpload
        val indexTargetId = documentPlan.indexTargetId
        val indexOwnerMessageId = documentPlan.indexOwnerMessageId
        val inputUri = documentUri ?: documentPath?.let { Uri.fromFile(File(it)) } ?: savedDocument?.path?.let { Uri.fromFile(File(it)) }
        val inputName = documentName ?: savedDocument?.name ?: "document"
        val preparation = inputUri?.let { documentPreparation.take(it, inputName) }

        timing.recordAcknowledged()
        val thinkingModeForRequest = _thinkingMode.value
        activeRequestId = requestId
        val reqModelEpoch = currentModelEpoch
        val assistantMessageId = messages[assistantIndex].id
        fun isCurrentRequest(): Boolean = activeRequestId == requestId && currentModelEpoch == reqModelEpoch &&
            _currentSessionId.value == targetSessionId &&
            assistantIndex < messages.size && messages[assistantIndex].id == assistantMessageId
        fun syncSessionStateForProgress(progress: RequestProgress) {
            if (_sessionState.value is InferenceSessionState.Stopping) return
            when (progress) {
                RequestProgress.LoadingModel,
                RequestProgress.ValidatingBackend,
                RequestProgress.RecoveringOnCpu -> {
                    val cur = _sessionState.value
                    if (cur !is InferenceSessionState.Preparing || cur.stage is ModelLoadStage.ContextPreparation) {
                        _sessionState.value = InferenceSessionState.Preparing(modelId = currentModelId, stage = ModelLoadStage.General)
                    }
                }
                RequestProgress.PreparingInput,
                RequestProgress.ProcessingPrompt -> {
                    _sessionState.value = InferenceSessionState.Preparing(
                        modelId = currentModelId,
                        stage = ModelLoadStage.ContextPreparation(_activeBackend.value.orEmpty())
                    )
                }
                RequestProgress.Generating,
                RequestProgress.UsingTools,
                RequestProgress.RetryingWithoutTools -> {
                    if (_sessionState.value !is InferenceSessionState.Generating) {
                        _sessionState.value = InferenceSessionState.Generating(
                            modelId = currentModelId,
                            requestId = requestId,
                            tokensPerSecond = _tokensPerSecond.value,
                            isThinking = thinkingModeForRequest
                        )
                    }
                }
                RequestProgress.StoppingAfterTimeout -> {
                    _sessionState.value = InferenceSessionState.Stopping(
                        modelId = currentModelId,
                        requestId = requestId,
                        targetState = "ready"
                    )
                }
            }
        }

        generationJob = viewModelScope.launch {
            com.shounak.localmeshai.ai.tools.PendingImageQueue.open(targetSessionId.orEmpty())
            _isGenerating.value = true
            _error.value = null
            var preparedInput: PreparedAttachment? = null
            var documentForIndex: PreparedAttachment? = null
            val latestResponse = java.util.concurrent.atomic.AtomicReference("")
            val latestStructuredSnapshot = java.util.concurrent.atomic.AtomicReference<com.shounak.localmeshai.ai.StructuredResponseSnapshot?>(null)
            val liveUpdates = Channel<com.shounak.localmeshai.ai.StructuredResponseSnapshot>(Channel.CONFLATED)
            val liveUpdateJob = launch(Dispatchers.Main.immediate) {
                if (!isCurrentRequest()) return@launch
                liveUpdates.receiveAsFlow().collect { snap ->
                    if (activeRequestId == requestId && currentModelEpoch == reqModelEpoch && _currentSessionId.value == targetSessionId && assistantIndex < messages.size && messages[assistantIndex].terminalStatus == null) {
                        val hasVisibleText = snap.answerText.isNotBlank() || snap.reasoningText.isNotBlank()
                        if (hasVisibleText) {
                            timing.recordFirstVisibleText()
                            syncSessionStateForProgress(RequestProgress.Generating)
                        }
                        if (snap.answerText.isNotBlank()) {
                            voiceStreamingObserver?.onStreamingAnswerSnapshot(requestId, snap.answerText)
                        }
                        val displayText = snap.answerText.ifBlank {
                            if (messages[assistantIndex].progress == RequestProgress.RecoveringOnCpu) "GPU failed; retrying on CPU…" else "Generating…"
                        }
                        messages[assistantIndex] = messages[assistantIndex].copy(
                            text = displayText,
                            reasoningText = snap.reasoningText,
                            isThinkingActive = snap.isThinkingActive,
                            revision = messages[assistantIndex].revision + 1,
                            responseFormatVersion = 1,
                            progress = if (!hasVisibleText) messages[assistantIndex].progress else RequestProgress.Generating
                        )
                    }
                }
            }

            // A reply that stops making progress must end with an error and release the stop button.
            val watchdog = com.shounak.localmeshai.ai.GenerationWatchdog(clock = android.os.SystemClock::elapsedRealtime)
            val watchdogJob = launch(Dispatchers.Default) {
                while (isActive) {
                    delay(3_000L)
                    if (watchdog.tripIfStalled()) {
                        withContext(NonCancellable + Dispatchers.Main.immediate) {
                            failStalledGeneration(requestId, reqModelEpoch, targetSessionId, assistantIndex, attemptId, userMsgId, latestStructuredSnapshot.get())
                        }
                        break
                    }
                }
            }
            var capturedMetrics: InferenceMetrics? = null
            try {
                timing.startPreparation()
                var resolvedDocName = documentName
                var resolvedDocPath = documentPath
                var attachedContext = ""
                if (preparation != null) {
                    val prepared = withTimeoutOrNull(60_000L) { preparation.await() }
                        ?: throw IllegalStateException("Reading the attached document timed out. Retry or attach a smaller document.")
                    preparedInput = prepared
                    val durable = withContext(Dispatchers.IO) {
                        prepared.persistInto(
                            attachmentStore = attachmentStoreForChat,
                            chatKind = com.shounak.localmeshai.data.ChatKind.Text,
                            sessionId = targetSessionId ?: requestId
                        )
                    }
                    documentPreparation.remember(durable)
                    documentForIndex = if (indexTargetId != null) durable else null
                    resolvedDocPath = durable.durableFile?.absolutePath
                    resolvedDocName = durable.name
                    // Only a turn that attached this file is labelled with it; a follow-up that reads an
                    // earlier upload keeps its own (empty) attachment fields.
                    if (documentUri != null) withContext(Dispatchers.Main.immediate) {
                        if (!isCurrentRequest()) return@withContext
                        if (activeRequestId == requestId && _currentSessionId.value == targetSessionId) {
                            val userIdx = assistantIndex - 1
                            if (userIdx in messages.indices && messages[userIdx].isUser) {
                                messages[userIdx] = messages[userIdx].copy(
                                    documentName = resolvedDocName,
                                    documentPath = resolvedDocPath
                                )
                            }
                        }
                    }
                    require(prepared.extractionError == null && !prepared.extractedText.isNullOrBlank()) {
                        prepared.extractedText?.take(240) ?: "Could not extract the attached document"
                    }
                    attachedContext = withContext(Dispatchers.Default) {
                        if (documentUri != null || !documentPath.isNullOrBlank() || com.shounak.localmeshai.rag.ChatDocumentScope.shouldIncludeText(userText, durable.name, durable.extractedText.orEmpty()))
                            AttachedDocumentContext.select(durable.extractedText.orEmpty(), userText, 12_000) else ""
                    }
                }
                if (activeRequestId != requestId || currentModelEpoch != reqModelEpoch) {
                    throw CancellationException("Request configuration changed")
                }

                if (currentModelId.isNotBlank() && (com.shounak.localmeshai.utils.ModelRemovalCoordinator.isReserved(currentModelId) || com.shounak.localmeshai.utils.ModelRemovalCoordinator.isModelDeletionPendingOrCompleted(currentModelId))) {
                    throw IllegalStateException("Model is pending deletion or has been removed.")
                }

                if (!_isModelReady.value) {
                    timing.startLoading()
                    withContext(Dispatchers.Main.immediate) {
                        if (!isCurrentRequest()) return@withContext
                        if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                            messages[assistantIndex] = messages[assistantIndex].copy(
                                text = "Loading model…",
                                progress = RequestProgress.LoadingModel
                            )
                        }
                    }
                    releaseJob?.join()
                    val loaded = ensureModelReady { progress ->
                        launch(Dispatchers.Main.immediate) {
                            if (!isCurrentRequest()) return@launch
                            if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                                messages[assistantIndex] = messages[assistantIndex].copy(
                                    text = "Loading model…",
                                    progress = progress
                                )
                            }
                        }
                    }
                    timing.endLoading()
                    if (!loaded || !_isModelReady.value) {
                        throw IllegalStateException(_error.value ?: "Failed to load model")
                    }
                }

                var effectivePromptText = if (attachedContext.isNotBlank()) {
                    "$userText\n\n--- ATTACHED DOCUMENT: $resolvedDocName ---\n$attachedContext\n--- END ATTACHED DOCUMENT ---"
                } else userText
                var ragPassages: List<com.shounak.localmeshai.features.RagPassage> = emptyList()
                var ragSources: List<String> = emptyList()
                var ragChunkCount = 0
                var ragTopMatchPct = 0

                val chatDocumentIds = if (libraryDocumentId != null) documentPlan.ragScope
                    else com.shounak.localmeshai.rag.ChatDocumentScope.ids(messages.map { it.isUser to it.ragDocumentId })
                val targetDocId = (libraryDocumentId ?: currentSessionDocumentId)?.takeIf { it in chatDocumentIds }
                var retrievedRagMatches: List<com.shounak.localmeshai.rag.store.RagSearchResult> = emptyList()
                var retrievedWsCitations: List<com.shounak.localmeshai.models.state.WorkspaceCitation> = emptyList()
                val shouldQueryRag = _isRagActive.value && attachedContext.isBlank() && chatDocumentIds.isNotEmpty()
                if (shouldQueryRag) {
                    val ragSettings = appSettings.settings.value
                    val retrieval = ragManager.retrieveForChat(
                        query = userText,
                        topK = ragSettings.ragTopK,
                        minScore = ragSettings.ragMinSimilarity,
                        preferredDocumentId = targetDocId,
                        allowGlobalSearch = false,
                        allowedDocumentIds = chatDocumentIds
                    )
                    effectivePromptText = ragManager.buildAugmentedPrompt(userText, retrieval)
                    if (retrieval.hasContext) {
                        retrievedRagMatches = retrieval.matches
                        ragPassages = retrieval.matches.map {
                            com.shounak.localmeshai.features.RagPassage(
                                documentId = it.chunk.documentId,
                                documentName = it.chunk.documentName,
                                chunkIndex = it.chunk.chunkIndex,
                                text = it.chunk.text,
                                sectionHeading = it.chunk.sectionHeading,
                                blockType = it.chunk.blockType,
                                pageIdx = it.chunk.pageIdx,
                                mediaPath = it.chunk.mediaPath
                            )
                        }
                        ragSources = retrieval.sourceNames
                        ragChunkCount = retrieval.matches.size
                        ragTopMatchPct = (retrieval.topMatchScore * 100f).toInt()

                        val matchedDocId = retrieval.matches.firstOrNull()?.chunk?.documentId
                        if (matchedDocId != null) {
                            currentSessionDocumentId = matchedDocId
                        }
                    }
                }
                val attachedWsIds = _attachedWorkspaceIds.value
                if (attachedContext.isBlank() && attachedWsIds.isNotEmpty()) {
                    val ragSettings = appSettings.settings.value
                    val wsResult = workspaceManager.queryWorkspaces(
                        workspaceIds = attachedWsIds,
                        query = userText,
                        topK = ragSettings.ragTopK.coerceAtLeast(3),
                        minScore = ragSettings.ragMinSimilarity
                    )
                    if (wsResult.warnings.isNotEmpty()) {
                        _workspaceWarning.value = wsResult.warnings.joinToString("\n")
                    }
                    if (wsResult.citations.isNotEmpty()) {
                        retrievedWsCitations = wsResult.citations
                        effectivePromptText = if (wsResult.contextBlock.isNotBlank()) {
                            "${wsResult.contextBlock}\n\nUser Question: $effectivePromptText"
                        } else effectivePromptText
                        ragPassages = (ragPassages + wsResult.passages).distinctBy { "${it.documentId}:${it.chunkIndex}" }
                        ragSources = (ragSources + wsResult.citations.map { "${it.workspaceName}: ${it.documentName}" }).distinct()
                        ragChunkCount += wsResult.citations.size
                        ragTopMatchPct = maxOf(ragTopMatchPct, wsResult.citations.maxOf { it.scorePercent })
                    }
                }
                if (retrievedRagMatches.isNotEmpty() || retrievedWsCitations.isNotEmpty()) {
                    // Text-only chat runtime never decodes images; VlmRagQueryRouter keeps caption + surrounding text cleanly.
                    val textOnlyRouted = com.shounak.localmeshai.rag.VlmRagQueryRouter.route(
                        prompt = effectivePromptText,
                        ragMatches = retrievedRagMatches,
                        workspaceCitations = retrievedWsCitations,
                        modelSupportsVision = inferenceManager.runtimeCapabilities?.capabilities?.supportsVision == true,
                        enableVlmEnhancedRag = appSettings.settings.value.enableVlmEnhancedRag
                    )
                    effectivePromptText = textOnlyRouted.effectivePrompt
                }

                val memoryContext = (if (!_temporaryChat.value && _isPersistentMemoryActive.value) {
                    withContext(Dispatchers.Default) { memoryManager.formatMemoryContextSemantic(query = effectivePromptText) }
                } else {
                    ""
                }).let { memory ->
                    val system = com.shounak.localmeshai.features.WorkspacePreferences.get(getApplication()).profile(currentModelId).systemPrompt
                    timing.recordPromptBlocks(systemChars = system.length, memoryChars = memory.length,
                        ragChars = if (ragPassages.isEmpty()) 0 else (effectivePromptText.length - userText.length).coerceAtLeast(0))
                    listOf(system, memory)
                        .filter { it.isNotBlank() }.joinToString("\n\n")
                }
                val modeChangedInStatefulThinkingRuntime = inferenceManager.needsResetForThinkingMode(thinkingModeForRequest)
                val shouldResetRuntimeConversation =
                    resetRuntimeConversationBeforeNextSend ||
                        inferenceManager.needsToolSettingsRefresh ||
                        modeChangedInStatefulThinkingRuntime ||
                        isRetry

                val isWarmLiteRt = inferenceManager.usesStatefulHistory &&
                    !shouldResetRuntimeConversation &&
                    inferenceManager.hasActiveStatefulConversation

                val historySnapshot = if (isWarmLiteRt) {
                    emptyList()
                } else if (isRetry && assistantIndex in messages.indices) {
                    messages.take(assistantIndex)
                } else {
                    messages.toList()
                }
                val (prompt, structuredMessages) = withContext(Dispatchers.Default) {
                    if (inferenceManager.usesStructuredHistory) {
                        "" to buildStructuredHistory(effectivePromptText, memoryContext,
                            thinkingMode = thinkingModeForRequest, history = historySnapshot)
                    } else if (isWarmLiteRt) {
                        effectivePromptText to null
                    } else {
                        buildPrompt(effectivePromptText, memoryContext, thinkingMode = thinkingModeForRequest, history = historySnapshot) to null
                    }
                }

                timing.endPreparation()
                timing.startInference()

                launch(Dispatchers.Main.immediate) {
                        if (!isCurrentRequest()) return@launch
                    if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                        syncSessionStateForProgress(RequestProgress.ProcessingPrompt)
                        messages[assistantIndex] = messages[assistantIndex].copy(
                            text = "Processing prompt…",
                            progress = RequestProgress.ProcessingPrompt
                        )
                    }
                }

                releaseJob?.join()
                timing.startQueue()
                val execResult = ModelRuntimeCoordinator.withRuntime(ModelRuntimeOwner.Chat) {
                  ioMutex.withLock {
                    timing.endQueue()
                    if (activeRequestId != requestId || currentModelEpoch != reqModelEpoch) {
                        throw CancellationException("Request configuration changed")
                    }
                    val resetForRequest = shouldResetRuntimeConversation || inferenceManager.needsToolSettingsRefresh
                    var lockedPrompt = prompt
                    var lockedMessages = structuredMessages
                    if (resetForRequest && !shouldResetRuntimeConversation) {
                        val history = if (isRetry) messages.take(assistantIndex) else messages.toList()
                        val rebuilt = withContext(Dispatchers.Default) {
                            if (inferenceManager.usesStructuredHistory) "" to buildStructuredHistory(effectivePromptText, memoryContext, thinkingModeForRequest, history)
                            else buildPrompt(effectivePromptText, memoryContext, thinkingModeForRequest, history) to null
                        }
                        lockedPrompt = rebuilt.first
                        lockedMessages = rebuilt.second
                    }
                    if (resetForRequest) {
                        inferenceManager.resetConversation(thinkingMode = thinkingModeForRequest)
                        resetRuntimeConversationBeforeNextSend = false
                    }
                    inferenceManager.generateResponseStreaming(
                        prompt = lockedPrompt,
                        rawUserText = effectivePromptText,
                        memoryContext = memoryContext,
                        structuredMessages = lockedMessages,
                        documentSearchDocumentIds = if (ragPassages.isNotEmpty() || attachedContext.isNotBlank() ||
                            com.shounak.localmeshai.rag.ChatDocumentScope.isDocumentQuestion(userText, messages.filter { it.isUser }.mapNotNull { it.documentName })) chatDocumentIds else emptySet(),
                        restoreStatefulHistory = resetForRequest,
                        thinkingMode = thinkingModeForRequest,
                        requestId = requestId,
                        sessionId = targetSessionId ?: "",
                        timing = timing,
                        isRetry = isRetry,
                        onProgress = { progress ->
                            watchdog.touch()
                            if (activeRequestId == requestId && currentModelEpoch == reqModelEpoch) {
                                launch(Dispatchers.Main.immediate) {
                        if (!isCurrentRequest()) return@launch
                                    if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                                        syncSessionStateForProgress(progress)
                                        messages[assistantIndex] = messages[assistantIndex].copy(progress = progress)
                                    }
                                }
                            }
                        },
                        onSnapshot = { snap ->
                            watchdog.touch(isOutput = snap.answerText.isNotEmpty() || snap.reasoningText.isNotEmpty())
                            if (activeRequestId == requestId && currentModelEpoch == reqModelEpoch) {
                                latestStructuredSnapshot.set(snap)
                                liveUpdates.trySend(snap)
                            }
                        }
                    ) { partial ->
                        watchdog.touch(isOutput = partial.isNotEmpty())
                        if (activeRequestId == requestId && currentModelEpoch == reqModelEpoch) {
                            latestResponse.set(partial)
                        }
                    }
                }
                }
                if (execResult.status != RequestTerminalStatus.Completed) resetRuntimeConversationBeforeNextSend = true
                capturedMetrics = execResult.metrics
                liveUpdates.close()
                liveUpdateJob.join()
                if (execResult.status == RequestTerminalStatus.Completed && !_temporaryChat.value && appSettings.settings.value.enableRag) {
                    documentForIndex?.let { document ->
                        // Index only into the id this turn owns (its new upload or a repair of an owned upload),
                        // never into whatever id the message happens to carry.
                        val uploadId = indexTargetId
                        viewModelScope.launch(Dispatchers.Default) {
                            if (uploadId == null) return@launch
                            val indexed = try {
                                ragManager.ingestText(document.name, document.extractedText.orEmpty(), targetDocumentId = uploadId)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (failure: Exception) {
                                android.util.Log.w("ChatViewModel", "Could not index the attached document", failure)
                                return@launch
                            }
                            if (indexed.success) document.durableFile?.let { original ->
                                try { ragManager.retainOriginalDocument(indexed.documentId, document.name, original) }
                                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                catch (failure: Exception) { android.util.Log.w("RagPreview", "Could not retain original upload", failure) }
                            }
                            if (indexed.success) withContext(Dispatchers.Main.immediate) {
                                if (indexOwnerMessageId != null) stampUploadDocumentId(targetSessionId, indexOwnerMessageId, indexed.documentId)
                                if (activeRequestId == requestId && _currentSessionId.value == targetSessionId) {
                                    currentSessionDocumentId = indexed.documentId
                                    refreshRagDocuments()
                                }
                            }
                        }
                    }
                }
                lastRuntimeThinkingMode = thinkingModeForRequest
                _activeBackend.value = inferenceManager.activeBackendDisplayName

                if (activeRequestId == requestId && currentModelEpoch == reqModelEpoch) {
                    withContext(Dispatchers.Main.immediate) {
                        if (!isCurrentRequest()) return@withContext
                        if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                            val current = messages[assistantIndex].text
                            val snap = latestStructuredSnapshot.get()
                            val isErrorResponse = execResult.status == RequestTerminalStatus.Failed ||
                                !execResult.error.isNullOrBlank() ||
                                execResult.error == GENERATION_FAILURE_TEXT

                            val finalResponse = when (execResult.status) {
                                RequestTerminalStatus.Stopped -> {
                                    execResult.text.ifBlank {
                                        snap?.answerText?.trim()?.takeUnless { it in PLACEHOLDER_TEXTS }.orEmpty()
                                    }
                                }
                                RequestTerminalStatus.Failed -> {
                                    execResult.text.ifBlank {
                                        snap?.answerText?.trim()?.takeUnless { it in PLACEHOLDER_TEXTS }.orEmpty()
                                    }
                                }
                                RequestTerminalStatus.Completed -> {
                                    resolveFinalAssistantText(
                                        response = execResult.text,
                                        current = current,
                                        thinkingMode = thinkingModeForRequest,
                                        userText = userText,
                                        responseFormatVersion = 1
                                    )
                                }
                            }
                            val finalReasoningText = execResult.reasoningText
                                ?: snap?.reasoningText?.trim()?.takeIf { it.isNotBlank() }

                            val errorMessageToDisplay = if (isErrorResponse) {
                                execResult.error ?: "Generation failed."
                            } else null

                            val currentMessage = messages[assistantIndex]
                            messages[assistantIndex] = currentMessage.copy(
                                text = finalResponse,
                                toolUses = inferenceManager.toolsUsedForRequest(requestId),
                                errorMessage = errorMessageToDisplay,
                                ragSources = if (isErrorResponse) emptyList() else ragSources,
                                ragPassages = if (isErrorResponse) emptyList() else ragPassages,
                                ragChunkCount = if (isErrorResponse) 0 else ragChunkCount,
                                ragTopMatchPct = if (isErrorResponse) 0 else ragTopMatchPct,
                                progress = null,
                                terminalStatus = execResult.status,
                                isThinkingActive = false,
                                metrics = execResult.metrics?.copy(firstVisibleTextLatencyMs = timing.buildMetrics(requestId, targetSessionId ?: "").firstVisibleTextLatencyMs),
                                requestId = requestId,
                                attemptId = attemptId,
                                reasoningText = finalReasoningText,
                                userMessageId = userMsgId,
                                emptyReason = execResult.emptyReason,
                                responseFormatVersion = 1,
                                modelName = currentMessage.modelName ?: currentModelName.takeIf { it.isNotBlank() }
                            )
                            saveCurrentSession()
                            voiceStreamingObserver?.onLlmTurnFinished(
                                requestId = requestId,
                                status = execResult.status,
                                finalAnswerText = finalResponse,
                                errorMessage = errorMessageToDisplay
                            )
                            com.shounak.localmeshai.services.ResponseReadyNotifier.onTurnFinished(
                                context = getApplication(),
                                sessionId = targetSessionId,
                                status = execResult.status,
                                reply = finalResponse,
                                error = errorMessageToDisplay,
                                isTemporaryChat = _temporaryChat.value
                            )

                            if (execResult.status == RequestTerminalStatus.Completed && !isErrorResponse && finalResponse.isNotBlank()) {
                                if (!_temporaryChat.value && _isPersistentMemoryActive.value && appSettings.settings.value.autoExtractMemories) {
                                    val candidate = withContext(Dispatchers.Default) { memoryManager.extractMemoryCandidate(userText) }
                                    if (candidate != null) {
                                        val added = withContext(Dispatchers.IO) { memoryManager.addMemorySemantic(candidate.first, candidate.second) }
                                        if (added != null) {
                                            refreshMemories()
                                            _memoryFeedbackEvent.tryEmit("Remembered: ${candidate.first}")
                                            // The fact is already in this turn; keep native history warm.
                                            // New conversations seed all saved memories.
                                        }
                                    }
                                }
                            }
                        }
                    }
                    _lastInferenceTime.value = execResult.metrics?.decodeDurationMs ?: 0L
                    _tokensPerSecond.value = execResult.metrics?.decodeThroughputTokPerSec?.toFloat() ?: 0f
                }
            } catch (exception: CancellationException) {
                Log.i("ChatViewModel", "Inference stopped", exception)
                resetRuntimeConversationBeforeNextSend = true
                if (watchdog.hasTripped) {
                    // failStalledGeneration already marked this reply as failed; keep that outcome.
                } else if (activeRequestId == requestId && currentModelEpoch == reqModelEpoch && _currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        if (!isCurrentRequest()) return@withContext
                        val snap = latestStructuredSnapshot.get()
                        val currentText = messages[assistantIndex].text.takeUnless { it in PLACEHOLDER_TEXTS }.orEmpty()
                        val finalAnswer = snap?.answerText?.trim()?.takeUnless { it in PLACEHOLDER_TEXTS }
                            ?: currentText
                        val finalReasoning = snap?.reasoningText?.trim()?.takeIf { it.isNotBlank() }
                            ?: messages[assistantIndex].reasoningText?.trim()?.takeIf { it.isNotBlank() }
                        messages[assistantIndex] = messages[assistantIndex].copy(
                            text = finalAnswer,
                            toolUses = inferenceManager.toolsUsedForRequest(requestId),
                            reasoningText = finalReasoning,
                            isThinkingActive = false,
                            progress = null,
                            terminalStatus = RequestTerminalStatus.Stopped,
                            requestId = requestId,
                            attemptId = attemptId,
                            userMessageId = userMsgId,
                            responseFormatVersion = 1,
                            modelName = messages[assistantIndex].modelName ?: currentModelName.takeIf { it.isNotBlank() }
                        )
                        saveCurrentSession()
                        voiceStreamingObserver?.onLlmTurnFinished(
                            requestId = requestId,
                            status = RequestTerminalStatus.Stopped,
                            finalAnswerText = finalAnswer,
                            errorMessage = null
                        )
                    }
                }
            } catch (t: Throwable) {
                if (_isStopping.value) {
                    Log.i("ChatViewModel", "Inference error ignored because stop was requested", t)
                    resetRuntimeConversationBeforeNextSend = true
                    voiceStreamingObserver?.onLlmTurnFinished(
                        requestId = requestId,
                        status = RequestTerminalStatus.Stopped,
                        finalAnswerText = "",
                        errorMessage = null
                    )
                } else {
                    Log.e("ChatViewModel", "Inference error", t)
                    resetRuntimeConversationBeforeNextSend = true
                    if (!inferenceManager.isReady) {
                        _isModelReady.value = false
                        modelLoadController.clearReadiness(t.message ?: "Runtime conversation unavailable")
                    }
                    val mId = currentModelId.ifBlank { "unknown_model" }
                    val mName = currentModelName.ifBlank { "Unknown Model" }
                    val backendPref = appSettings.settings.value.llamaBackendPreference
                    val isRecoverable = com.shounak.localmeshai.utils.ErrorClassifier.isRecoverableInlineError(t, t.message)
                    if (!isRecoverable) {
                        try {
                            CrashReportManager.recordModelCrash(
                                context = getApplication(),
                                modelId = mId,
                                modelName = mName,
                                errorMessage = t.message ?: "Model inference failure",
                                throwable = t,
                                runtimeInfo = "Chat Session: $targetSessionId | Backend: $backendPref"
                            )
                        } catch (_: Throwable) {}
                    }
                    if (_currentSessionId.value == targetSessionId && assistantIndex < messages.size) {
                        launch(Dispatchers.Main.immediate) {
                            if (!isCurrentRequest()) return@launch
                            val snap = latestStructuredSnapshot.get()
                            val currentText = messages[assistantIndex].text.takeUnless { it in PLACEHOLDER_TEXTS }.orEmpty()
                            val partialAnswer = snap?.answerText?.trim()?.takeUnless { it in PLACEHOLDER_TEXTS }
                                ?: currentText
                            val partialReasoning = snap?.reasoningText?.trim()?.takeIf { it.isNotBlank() }
                                ?: messages[assistantIndex].reasoningText?.trim()?.takeIf { it.isNotBlank() }
                            messages[assistantIndex] = messages[assistantIndex].copy(
                                text = partialAnswer,
                                toolUses = inferenceManager.toolsUsedForRequest(requestId),
                                reasoningText = partialReasoning,
                                isThinkingActive = false,
                                errorMessage = t.message ?: "Model inference failure",
                                progress = null,
                                terminalStatus = RequestTerminalStatus.Failed,
                                requestId = requestId,
                                attemptId = attemptId,
                                userMessageId = userMsgId,
                                responseFormatVersion = 1,
                                modelName = messages[assistantIndex].modelName ?: currentModelName.takeIf { it.isNotBlank() }
                            )
                            saveCurrentSession()
                            voiceStreamingObserver?.onLlmTurnFinished(
                                requestId = requestId,
                                status = RequestTerminalStatus.Failed,
                                finalAnswerText = partialAnswer,
                                errorMessage = t.message ?: "Model inference failure"
                            )
                            com.shounak.localmeshai.services.ResponseReadyNotifier.onTurnFinished(
                                context = getApplication(),
                                sessionId = targetSessionId,
                                status = RequestTerminalStatus.Failed,
                                reply = partialAnswer,
                                error = t.message ?: "Model inference failure",
                                isTemporaryChat = _temporaryChat.value
                            )
                        }
                    }
                }
            } finally {
                val finalMetricsStr = capturedMetrics?.let { m ->
                    timing.formatMetricsSummary(m)
                } ?: timing.detailedSummary(requestId, targetSessionId ?: "")
                Log.i("ChatLatency", "backend=${inferenceManager.activeBackendDisplayName} $finalMetricsStr")
                com.shounak.localmeshai.ai.TtftLog.d("chat request backend=${inferenceManager.activeBackendDisplayName.replace(' ', '_')} $finalMetricsStr")
                // Images queued by generate_image run after the reply. A user stop has already cleared the queue.
                val queuedImages = com.shounak.localmeshai.ai.tools.PendingImageQueue.close(targetSessionId.orEmpty())
                messages.getOrNull(assistantIndex)?.id?.let { drainQueuedImages(queuedImages, it, targetSessionId) }
                liveUpdates.close()
                liveUpdateJob.cancel()
                watchdogJob.cancel()
                preparedInput?.close()
                documentPreparation.release(preparation)
                if (activeRequestId == requestId) {
                    generationJob = null
                    _isGenerating.value = false
                    _isStopping.value = false
                    _sessionState.value = if (_isModelReady.value) {
                        InferenceSessionState.Ready(modelId = currentModelId, backendDisplayName = _activeBackend.value ?: "")
                    } else {
                        InferenceSessionState.Idle()
                    }
                    resetAutoUnloadTimer()
                }
            }
        }
    }

    fun stopGenerating() {
        com.shounak.localmeshai.ai.tools.PendingImageQueue.cancelAll()
        if (imageGenJob?.isActive == true || _imageGenerationState.value.isActive) {
            cancelImageGeneration()
            return
        }
        val wasGenerating = _isGenerating.value
        val wasInitializing = _isInitializing.value
        if (!wasGenerating && !wasInitializing) return
        resetRuntimeConversationBeforeNextSend = true
        inferenceManager.cancelGeneration()
        if (wasInitializing) {
            val opId = modelLoadController.activeOperationId
            if (opId != null) {
                viewModelScope.launch {
                    modelLoadController.cancelActiveOperation(targetOperationId = opId, reason = "Stopped by user")
                }
            }
            if (!wasGenerating) {
                initGeneration++
                initJob?.cancel()
                initJob = null
                _isInitializing.value = false
                _isStopping.value = false
                return
            }
        }
        if (!wasGenerating) return
        _isStopping.value = true
        _sessionState.value = InferenceSessionState.Stopping(
            modelId = currentModelId,
            requestId = activeRequestId ?: ""
        )
        val jobToCancel = generationJob
        val stoppingRequestId = activeRequestId
        generationJob = null
        jobToCancel?.cancel()
        // If the runtime never acknowledges the stop, don't leave the stop button spinning forever.
        viewModelScope.launch {
            delay(STOP_ACK_TIMEOUT_MS)
            if (_isStopping.value && activeRequestId == stoppingRequestId) {
                Log.w("ChatViewModel", "Runtime did not acknowledge stop; resetting generation state")
                _isGenerating.value = false
                _isStopping.value = false
                activeRequestId = null
                _sessionState.value = if (_isModelReady.value) {
                    InferenceSessionState.Ready(modelId = currentModelId, backendDisplayName = _activeBackend.value ?: "")
                } else {
                    InferenceSessionState.Idle()
                }
                resetAutoUnloadTimer()
            }
        }

        // Immediately update UI state on the main thread
        val assistantIndex = messages.indexOfLast { !it.isUser }
        if (assistantIndex >= 0 && assistantIndex < messages.size) {
            val targetMsg = messages[assistantIndex]
            if (activeRequestId == null || targetMsg.requestId == activeRequestId) {
                val current = targetMsg.text
                val finalText = if (current in PLACEHOLDER_TEXTS || current.isBlank()) {
                    ""
                } else {
                    ModelOutputSanitizer.clean(current)
                }
                messages[assistantIndex] = targetMsg.copy(
                    text = finalText,
                    progress = null,
                    isThinkingActive = false,
                    terminalStatus = RequestTerminalStatus.Stopped
                )
                saveCurrentSession()
            }
        }
    }

    /**
     * Ends a reply that stopped making progress: keeps the partial text, shows an error, releases the
     * stop button and asks the runtime to abandon the turn. Expected to run on the main thread.
     */
    private fun failStalledGeneration(
        requestId: String,
        modelEpoch: Long,
        sessionId: String?,
        assistantIndex: Int,
        attemptId: Int,
        userMsgId: String?,
        snapshot: com.shounak.localmeshai.ai.StructuredResponseSnapshot?
    ) {
        if (activeRequestId != requestId || currentModelEpoch != modelEpoch) return
        Log.w("ChatViewModel", "Generation stalled; ending request $requestId")
        resetRuntimeConversationBeforeNextSend = true
        val message = com.shounak.localmeshai.ai.GenerationWatchdog.STALL_MESSAGE
        val index = assistantIndex.takeIf { it in messages.indices }
        if (index != null && _currentSessionId.value == sessionId) {
            val partial = snapshot?.answerText?.trim()?.takeUnless { it in PLACEHOLDER_TEXTS }
                ?: messages[index].text.takeUnless { it in PLACEHOLDER_TEXTS }.orEmpty()
            messages[index] = messages[index].copy(
                text = partial,
                toolUses = inferenceManager.toolsUsedForRequest(requestId),
                isThinkingActive = false,
                errorMessage = message,
                progress = null,
                terminalStatus = RequestTerminalStatus.Failed,
                requestId = requestId,
                attemptId = attemptId,
                userMessageId = userMsgId,
                responseFormatVersion = 1
            )
            saveCurrentSession()
        }
        voiceStreamingObserver?.onLlmTurnFinished(
            requestId = requestId,
            status = RequestTerminalStatus.Failed,
            finalAnswerText = "",
            errorMessage = message
        )
        com.shounak.localmeshai.services.ResponseReadyNotifier.onTurnFinished(
            context = getApplication(),
            sessionId = sessionId,
            status = RequestTerminalStatus.Failed,
            reply = "",
            error = message,
            isTemporaryChat = _temporaryChat.value
        )
        inferenceManager.cancelGeneration()
        val job = generationJob
        generationJob = null
        _isGenerating.value = false
        _isStopping.value = false
        activeRequestId = null
        _sessionState.value = if (_isModelReady.value) {
            InferenceSessionState.Ready(modelId = currentModelId, backendDisplayName = _activeBackend.value ?: "")
        } else {
            InferenceSessionState.Idle()
        }
        job?.cancel()
        resetAutoUnloadTimer()
    }

    fun uninitializeModel() {
        releaseModel(clearCoordinator = true, clearSelection = true)
    }

    /** Records the index id on the message that attached the upload, once indexing under that id succeeded. */
    private fun stampUploadDocumentId(sessionId: String?, messageId: String, documentId: String) {
        if (sessionId == null) return
        fun List<ChatMessage>.stamped() = map { if (it.id == messageId && it.ragDocumentId == null) it.copy(ragDocumentId = documentId) else it }
        if (_currentSessionId.value == sessionId || _pendingSessionId.value == sessionId) {
            val index = messages.indexOfFirst { it.id == messageId }
            if (index >= 0 && messages[index].ragDocumentId == null) messages[index] = messages[index].copy(ragDocumentId = documentId)
        }
        val position = chatSessions.indexOfFirst { it.id == sessionId }
        if (position >= 0) {
            val updated = chatSessions[position].messages.stamped()
            if (updated != chatSessions[position].messages) {
                chatSessions[position] = chatSessions[position].copy(messages = updated)
                persistSessions()
            }
        }
    }

    fun startNewChat() {
        com.shounak.localmeshai.ai.tts.TinyVocaManager.stopIfInitialized("chat_new")
        pendingLaunchDraftTarget = null
        if (_temporaryChat.value) {
            val oldId = _currentSessionId.value
            val running = generationJob
            viewModelScope.launch(Dispatchers.IO) {
                running?.join()
                oldId?.let { com.shounak.localmeshai.features.TemporaryChatFiles.discard(temporaryAttachments.getSessionAttachmentsDir(com.shounak.localmeshai.data.ChatKind.Text, it)) }
            }
        }

        if (_isGenerating.value) {
            stopGenerating()
        }
        saveCurrentSession()
        flushDraft()
        messages.clear()
        _currentSessionId.value = null
        _pendingSessionId.value = null
        pendingRagDocumentId = null
        currentSessionDocumentId = null
        _attachedWorkspaceIds.value = emptyList()
        _workspaceWarning.value = null
        resetRuntimeConversationBeforeNextSend = true
        lastRuntimeThinkingMode = null
        _lastInferenceTime.value = 0L
        _tokensPerSecond.value = 0f
        _error.value = null
        if (appSettings.settings.value.llamaBackendPreference != "AUTO") {
            appSettings.updateSettings { it.copy(llamaBackendPreference = "AUTO") }
        }
        _draftText.value = draftCoordinator.loadFor(null)
    }

    fun selectChatSession(sessionId: String): Boolean {
        val session = chatSessions.firstOrNull { it.id == sessionId } ?: return false
        if (!conversationPrivacy.openSavedChat(
                busy = generationJob?.isActive == true || _isGenerating.value || _isStopping.value,
                discardTemporary = ::startNewChat)) {
            _error.value = "Stop the current temporary request before switching chats."
            return false
        }
        pendingLaunchDraftTarget = null
        if (sessionId == _currentSessionId.value) return true
        com.shounak.localmeshai.ai.tts.TinyVocaManager.stopIfInitialized("chat_selected")
        if (_isGenerating.value) {
            stopGenerating()
        }
        saveCurrentSession()
        flushDraft()
        val restoredBackendPref = session.backendPreference
            ?.takeIf { it in setOf("AUTO", "NPU", "VULKAN", "CPU") }
            ?: "AUTO"
        if (appSettings.settings.value.llamaBackendPreference != restoredBackendPref) {
            appSettings.updateSettings { it.copy(llamaBackendPreference = restoredBackendPref) }
        }
        // A library pick belongs to the chat it was made in.
        pendingRagDocumentId = null
        messages.clear()
        messages.addAll(session.messages.map { msg ->
            val resolvedDocPath = if (!msg.documentPath.isNullOrBlank() && File(msg.documentPath).exists()) {
                msg.documentPath
            } else {
                null
            }
            if (resolvedDocPath != msg.documentPath) {
                msg.copy(documentPath = resolvedDocPath)
            } else {
                msg
            }
        })
        currentSessionDocumentId = session.documentId
            ?: session.messages.firstNotNullOfOrNull { it.documentName }?.let { docName ->
                ragManager.indexedDocuments.firstOrNull { it.documentName.equals(docName, ignoreCase = true) }?.documentId
            }
        _attachedWorkspaceIds.value = session.attachedWorkspaceIds
        _workspaceWarning.value = null
        resetRuntimeConversationBeforeNextSend = true
        lastRuntimeThinkingMode = null
        _lastInferenceTime.value = 0L
        _tokensPerSecond.value = 0f
        _error.value = null
        if (_isModelReady.value) {
            // Model ready: open the session immediately (unchanged behaviour).
            _currentSessionId.value = session.id
            _pendingSessionId.value = null
        } else {
            // No model yet: load messages into memory so Share/hasMessages work,
            // but keep currentSessionId null and queue the session for later.
            // Rapid re-selects: last sessionId wins on _pendingSessionId.
            _pendingSessionId.value = session.id
            _currentSessionId.value = null
        }
        // Restored regardless of whether a model is loaded, loaded, or absent.
        _draftText.value = draftCoordinator.loadFor(session.id)
        return true
    }

    /**
     * Promotes a deferred history selection once a model is ready.
     * Messages are already loaded; this only commits [currentSessionId].
     */
    fun commitPendingSession() {
        val pending = _pendingSessionId.value ?: return
        val pendingSession = chatSessions.firstOrNull { it.id == pending }
        if (pendingSession == null) {
            _pendingSessionId.value = null
            return
        }
        val restoredBackendPref = pendingSession.backendPreference
            ?.takeIf { it in setOf("AUTO", "NPU", "VULKAN", "CPU") }
            ?: "AUTO"
        if (appSettings.settings.value.llamaBackendPreference != restoredBackendPref) {
            appSettings.updateSettings { it.copy(llamaBackendPreference = restoredBackendPref) }
        }
        messages.clear()
        messages.addAll(pendingSession.messages.map { msg ->
            val resolvedDocPath = if (!msg.documentPath.isNullOrBlank() && File(msg.documentPath).exists()) {
                msg.documentPath
            } else {
                null
            }
            if (resolvedDocPath != msg.documentPath) {
                msg.copy(documentPath = resolvedDocPath)
            } else {
                msg
            }
        })
        currentSessionDocumentId = pendingSession.documentId
            ?: pendingSession.messages.firstNotNullOfOrNull { it.documentName }?.let { docName ->
                ragManager.indexedDocuments.firstOrNull { it.documentName.equals(docName, ignoreCase = true) }?.documentId
            }
        _attachedWorkspaceIds.value = pendingSession.attachedWorkspaceIds
        _workspaceWarning.value = null
        _currentSessionId.value = pending
        _pendingSessionId.value = null
        draftCoordinator.rekey(pending)
    }

    fun deleteChatSession(sessionId: String) {
        deleteSessions(listOf(sessionId))
    }

    fun deleteChatSessions(sessionIds: List<String>) {
        if (sessionIds.isEmpty()) return
        deleteSessions(sessionIds.distinct())
    }

    /**
     * Imports a decoded shared chat as a saved local session (tagging [ChatSession.sourceSessionId]
     * with `payload.sid` to avoid duplicate imports if the same link is tapped again) and opens it.
     */
    fun importSharedChat(payload: com.shounak.localmeshai.data.SharedChatPayload): String {
        chatSessions.firstOrNull { it.id == payload.sid || it.sourceSessionId == payload.sid }?.let { existing ->
            selectChatSession(existing.id)
            return existing.id
        }
        val newSessionId = UUID.randomUUID().toString()
        val importedMessages = mutableListOf<ChatMessage>()
        var lastUserId: String? = null
        for (item in payload.messages) {
            val msgId = UUID.randomUUID().toString()
            if (item.isUser) {
                lastUserId = msgId
                importedMessages.add(
                    ChatMessage(
                        text = item.text,
                        isUser = true,
                        id = msgId
                    )
                )
            } else {
                importedMessages.add(
                    ChatMessage(
                        text = item.text,
                        isUser = false,
                        id = msgId,
                        userMessageId = lastUserId,
                        terminalStatus = RequestTerminalStatus.Completed,
                        responseFormatVersion = 1
                    )
                )
            }
        }
        val now = System.currentTimeMillis()
        val importedSession = ChatSession(
            id = newSessionId,
            title = payload.title.ifBlank { "Shared Solus Chat" },
            messages = importedMessages,
            updatedAt = now,
            sourceSessionId = payload.sid
        )
        chatSessions.add(0, importedSession)
        persistSessions()
        if (_temporaryChat.value) {
            setTemporaryChat(false)
        }
        pendingLaunchDraftTarget = null
        flushDraft()
        messages.clear()
        messages.addAll(importedMessages)
        _currentSessionId.value = newSessionId
        _pendingSessionId.value = null
        pendingRagDocumentId = null
        currentSessionDocumentId = null
        _attachedWorkspaceIds.value = emptyList()
        _workspaceWarning.value = null
        resetRuntimeConversationBeforeNextSend = true
        lastRuntimeThinkingMode = null
        _error.value = null
        _draftText.value = draftCoordinator.loadFor(newSessionId)
        return newSessionId
    }

    fun clearHistory() {
        deleteSessions(chatSessions.map { it.id })
    }

    private val pendingHistoryDeletions = linkedSetOf<String>()

    private fun deleteSessions(requestedIds: List<String>) {
        pendingHistoryDeletions.addAll(requestedIds)
        if (_isDeletingHistory.value) return
        val sessionIds = pendingHistoryDeletions.toList()
        pendingHistoryDeletions.clear()
        if (sessionIds.isEmpty()) return
        _isDeletingHistory.value = true
        val running = generationJob.takeIf { _currentSessionId.value in sessionIds }
        if (running != null) stopGenerating()
        if (_currentSessionId.value in sessionIds) {
            com.shounak.localmeshai.ai.tts.TinyVocaManager.stopIfInitialized("active_chat_deleted")
        }
        viewModelScope.launch {
            try {
                running?.join()
                com.shounak.localmeshai.data.HistoryDeletionCoordinator(sessionRepository).deleteSessions(
                    kind = com.shounak.localmeshai.data.ChatKind.Text,
                    sessionIds = sessionIds,
                    onFailure = { _error.value = "Couldn't delete chat: $it" },
                    onCommitted = { sessionId, cleanupPending ->
                        // RAG documents belong to the shared knowledge base, not to this chat.
                        chatSessions.removeAll { it.id == sessionId }
                        draftCoordinator.clearSession(sessionId)
                        refreshDraftIndicators()
                        val removingPending = _pendingSessionId.value == sessionId
                        if (removingPending) _pendingSessionId.value = null
                        if (_currentSessionId.value == sessionId || (removingPending && _currentSessionId.value == null)) {
                            messages.clear()
                            _currentSessionId.value = null
                            currentSessionDocumentId = null
                            resetRuntimeConversationBeforeNextSend = true
                            lastRuntimeThinkingMode = null
                            _lastInferenceTime.value = 0L
                            _tokensPerSecond.value = 0f
                            _draftText.value = draftCoordinator.loadFor(null)
                        }
                        if (cleanupPending) {
                            _error.value = "Chat deleted. File cleanup is pending and will be retried."
                        }
                    }
                )
                persistSessions()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _error.value = "Couldn't finish deleting history: ${error.message}"
            } finally {
                _isDeletingHistory.value = false
                if (pendingHistoryDeletions.isNotEmpty()) deleteSessions(emptyList())
            }
        }
    }

    private fun ensureCurrentSession(firstUserText: String, documentName: String? = null) {
        _pendingSessionId.value?.let { pending ->
            if (_currentSessionId.value == null && chatSessions.any { it.id == pending }) {
                _currentSessionId.value = pending
                _pendingSessionId.value = null
            }
        }
        if (_temporaryChat.value) {
            if (_currentSessionId.value == null) _currentSessionId.value = UUID.randomUUID().toString()
            com.shounak.localmeshai.features.TemporaryChatFiles.retain(temporaryAttachments.getSessionAttachmentsDir(com.shounak.localmeshai.data.ChatKind.Text, _currentSessionId.value!!))
            return
        }

        val currentId = _currentSessionId.value
        val now = System.currentTimeMillis()
        if (currentId != null) {
            val index = chatSessions.indexOfFirst { it.id == currentId }
            if (index != -1) {
                val previous = chatSessions[index]
                val sessionDocId = previous.documentId
                    ?: currentSessionDocumentId
                    ?: previous.messages.firstNotNullOfOrNull { it.documentName }?.let { docName ->
                        ragManager.indexedDocuments.firstOrNull { it.documentName.equals(docName, ignoreCase = true) }?.documentId
                    }
                val resolvedEnginePref = com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolveSessionEnginePreference(
                    activeBackendLabel = _activeBackend.value,
                    configuredPreference = appSettings.settings.value.llamaBackendPreference,
                    previousPreference = previous.backendPreference
                )
                val updated = previous.copy(
                    updatedAt = now,
                    documentId = sessionDocId,
                    backendPreference = resolvedEnginePref,
                    attachedWorkspaceIds = _attachedWorkspaceIds.value
                )
                if (currentSessionDocumentId == null && sessionDocId != null) {
                    currentSessionDocumentId = sessionDocId
                }
                chatSessions.removeAt(index)
                chatSessions.add(0, updated)
                return
            }
        }
        val title = if (firstUserText.isNotBlank()) {
            firstUserText.toChatTitle()
        } else {
            documentName?.let { "Document: $it" } ?: "Chat"
        }
        val session = ChatSession(
            id = currentId ?: UUID.randomUUID().toString(),
            title = title,
            messages = emptyList(),
            updatedAt = now,
            documentId = currentSessionDocumentId,
            backendPreference = com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolveSessionEnginePreference(
                activeBackendLabel = _activeBackend.value,
                configuredPreference = appSettings.settings.value.llamaBackendPreference
            ),
            attachedWorkspaceIds = _attachedWorkspaceIds.value
        )
        _currentSessionId.value = session.id
        if (draftCoordinator.activeKey == com.shounak.localmeshai.data.ChatDraftStore.NEW_CHAT_DRAFT_KEY) {
            draftCoordinator.clearActive()
        }
        draftCoordinator.rekey(session.id)
        chatSessions.add(0, session)
    }

    private fun saveCurrentSession() {
        if (_temporaryChat.value) return

        val sessionId = _currentSessionId.value ?: return
        val index = chatSessions.indexOfFirst { it.id == sessionId }
        if (index == -1) return
        val currentMessages = messages.toList()
        if (currentMessages.isEmpty()) {
            chatSessions.removeAt(index)
            _currentSessionId.value = null
            persistSessions()
            return
        }

        val previous = chatSessions[index]
        val messagesChanged = previous.messages != currentMessages
        val resolvedEnginePref = com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolveSessionEnginePreference(
            activeBackendLabel = _activeBackend.value,
            configuredPreference = appSettings.settings.value.llamaBackendPreference,
            previousPreference = previous.backendPreference
        )
        val backendPrefChanged = resolvedEnginePref != previous.backendPreference
        val currentWorkspaces = _attachedWorkspaceIds.value
        val workspacesChanged = currentWorkspaces != previous.attachedWorkspaceIds
        if (!messagesChanged && !backendPrefChanged && !workspacesChanged && previous.updatedAt > 0L) {
            return
        }

        val firstUserMsg = currentMessages.firstOrNull { it.isUser }
        val titleText = if (!previous.sourceSessionId.isNullOrBlank() && previous.title.isNotBlank()) {
            previous.title
        } else {
            firstUserMsg?.text?.takeIf { it.isNotBlank() }?.toChatTitle()
                ?: firstUserMsg?.documentName?.let { "Document: $it" }
                ?: previous.title
        }
        val now = System.currentTimeMillis()
        val sessionDocId = previous.documentId
            ?: currentSessionDocumentId
            ?: currentMessages.firstNotNullOfOrNull { it.documentName }?.let { docName ->
                ragManager.indexedDocuments.firstOrNull { it.documentName.equals(docName, ignoreCase = true) }?.documentId
            }
        val updated = previous.copy(
            title = titleText,
            messages = currentMessages,
            updatedAt = if (messagesChanged || previous.updatedAt <= 0L) now else previous.updatedAt,
            documentId = sessionDocId,
            backendPreference = resolvedEnginePref,
            attachedWorkspaceIds = currentWorkspaces
        )
        if (currentSessionDocumentId == null && sessionDocId != null) {
            currentSessionDocumentId = sessionDocId
        }
        chatSessions.removeAt(index)
        chatSessions.add(0, updated)
        persistSessions()
    }

    private suspend fun loadSessionsAsync() {
        val coordinator = com.shounak.localmeshai.data.StartupCoordinator.getInstance(getApplication())
        when (val res = sessionRepository.loadChatSessionsAsync()) {
            is com.shounak.localmeshai.utils.AtomicReadResult.Success -> {
                withContext(Dispatchers.Main.immediate) {
                    val sorted = com.shounak.localmeshai.data.mergeSessionSnapshots(
                        res.data, chatSessions.toList(), { it.id }, { it.updatedAt },
                        { sessionRepository.isTombstoned(com.shounak.localmeshai.data.ChatKind.Text, it) }
                    )
                    chatSessions.clear()
                    chatSessions.addAll(sorted)
                }
                coordinator.updateChatStoreState(com.shounak.localmeshai.data.StoreLoadState.Ready)
            }
            is com.shounak.localmeshai.utils.AtomicReadResult.UnsupportedVersion -> {
                coordinator.updateChatStoreState(
                    com.shounak.localmeshai.data.StoreLoadState.RecoveryRequired(
                        "Chat history uses a newer schema version (${res.foundVersion} > ${res.maxSupportedVersion}). Update the app to view these sessions without data loss.",
                        res.file
                    )
                )
            }
            is com.shounak.localmeshai.utils.AtomicReadResult.Corrupt -> {
                coordinator.updateChatStoreState(
                    com.shounak.localmeshai.data.StoreLoadState.RecoveryRequired(
                        "Chat history file is corrupt: ${res.cause.message}. Preserved at ${res.backupFile?.name ?: "backup"}.",
                        res.file
                    )
                )
            }
            is com.shounak.localmeshai.utils.AtomicReadResult.Missing -> {
                coordinator.updateChatStoreState(com.shounak.localmeshai.data.StoreLoadState.Ready)
            }
        }
    }

    private fun loadSessions() {
        val loaded = sessionRepository.loadChatSessions()
        chatSessions.clear()
        chatSessions.addAll(loaded.sortedByDescending { it.updatedAt })
    }

    private fun persistSessions() {
        val state = com.shounak.localmeshai.data.StartupCoordinator.getInstance(getApplication()).chatStoreState.value
        if (state !is com.shounak.localmeshai.data.StoreLoadState.Ready) {
            return
        }
        sessionPersistenceChannel.trySend(chatSessions.toList())
    }

    private fun writeSessionsToStorage(sessions: List<ChatSession>) {
        if (!runCatching { sessionRepository.saveChatSessions(sessions) }.getOrDefault(false)) {
            _error.value = "Couldn't save chat history. Your conversation is still open; check available storage before closing the app."
        }
    }

    private fun buildStructuredHistory(
        latestUserText: String,
        memoryContext: String,
        thinkingMode: Boolean = true,
        history: List<ChatMessage> = messages.toList()
    ): List<Pair<String, String>> {
        val turns = mutableListOf<Pair<String, String>>()
        if (memoryContext.isNotBlank()) {
            turns.add("system" to memoryContext)
        }
        val priorHistory = if (history.size >= 2 && !history.last().isUser) {
            history.dropLast(2)
        } else if (history.isNotEmpty() && history.last().isUser) {
            history.dropLast(1)
        } else {
            history
        }

        val validTurns = priorHistory.filter { message ->
            if (message.isUser) {
                true
            } else {
                message.terminalStatus != RequestTerminalStatus.Failed &&
                message.errorMessage == null &&
                message.text.isNotBlank() &&
                message.text !in PLACEHOLDER_TEXTS
            }
        }.takeLast(12)

        val mergedTurns = mutableListOf<Pair<String, String>>()
        fun appendTurn(role: String, text: String) {
            if (text.isBlank()) return
            if (mergedTurns.isNotEmpty() && mergedTurns.last().first == role && role != "system") {
                val prev = mergedTurns.removeAt(mergedTurns.lastIndex)
                mergedTurns.add(role to "${prev.second}\n\n$text")
            } else {
                mergedTurns.add(role to text)
            }
        }
        validTurns.forEach { message ->
            val cleanText = message.text.toPromptText(message.isUser, thinkingMode)
            if (cleanText.isNotBlank()) {
                val role = if (message.isUser) "user" else "assistant"
                appendTurn(role, cleanText)
            }
        }
        appendTurn("user", latestUserText.trim().ifBlank { latestUserText })
        turns.addAll(mergedTurns)
        return turns
    }

    private fun buildPrompt(
        latestUserText: String,
        memoryContext: String,
        thinkingMode: Boolean = true,
        history: List<ChatMessage> = messages.toList()
    ): String {
        val memoryPrefix = if (memoryContext.isNotBlank()) "$memoryContext\n\n" else ""
        val priorHistory = if (history.size >= 2 && !history.last().isUser) {
            history.dropLast(2)
        } else if (history.isNotEmpty() && history.last().isUser) {
            history.dropLast(1)
        } else {
            history
        }

        val validTurns = priorHistory.filter { message ->
            if (message.isUser) {
                true
            } else {
                message.terminalStatus != RequestTerminalStatus.Failed &&
                message.errorMessage == null &&
                message.text.isNotBlank() &&
                message.text !in PLACEHOLDER_TEXTS
            }
        }.takeLast(12)

        val previousTurns = validTurns
            .mapNotNull { message ->
                val cleanText = message.text.toPromptText(message.isUser, thinkingMode)
                if (cleanText.isBlank()) {
                    null
                } else {
                    val speaker = if (message.isUser) "User" else "Assistant"
                    "$speaker: $cleanText"
                }
            }
            .joinToString(separator = "\n")
        return if (previousTurns.isBlank()) {
            "$memoryPrefix$latestUserText"
        } else {
            "$memoryPrefix$previousTurns\nUser: $latestUserText\nAssistant:"
        }
    }

    private fun String.toPromptText(isUser: Boolean, thinkingMode: Boolean = false): String {
        val visibleText = if (isUser) {
            trim()
        } else if (thinkingMode) {
            ThinkingTextUtils.normalizeFinalOutput(this).trim()
        } else {
            ThinkingTextUtils.parse(this, allowActiveThinking = false)
                .finalResponseText
                .trim()
        }
        val cleanText = if (isUser) visibleText else ModelOutputSanitizer.clean(visibleText)
        return cleanText
            .takeUnless { it in PLACEHOLDER_TEXTS }
            ?.takeUnless { !isUser && ModelResponseQuality.isGenericNonAnswer(it) }
            .orEmpty()
    }

    private fun estimateTokenCount(text: String): Int {
        return (text.length / 4).coerceAtLeast(1)
    }

    private fun String.toChatTitle(): String {
        return lineSequence()
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
            .trim()
            .take(48)
            .ifBlank { "New chat" }
    }

    override fun onCleared() {
        setImageGenWakeLockHeld(false)
        com.shounak.localmeshai.services.ModelExecutionController.clearChat(getApplication())
        documentPreparation.cancel()
        saveCurrentSession()
        releaseModel(clearCoordinator = false, clearSelection = true)
        val temporaryId = _currentSessionId.value.takeIf { _temporaryChat.value }
        val token = coordinatorToken
        ModelRuntimeCoordinator.shutdownScope.launch {
            var canUnregister = false
            try {
                val joinOk = ModelRuntimeCoordinator.awaitReleaseJob(releaseJob, timeoutMs = 30_000L)
                canUnregister = joinOk && lastShutdownResult?.isSuccess != false
                if (joinOk && lastShutdownResult?.isSuccess == true && temporaryId != null) {
                    com.shounak.localmeshai.features.TemporaryChatFiles.discard(temporaryAttachments.getSessionAttachmentsDir(com.shounak.localmeshai.data.ChatKind.Text, temporaryId))
                }
            } finally {
                if (canUnregister && token != null) {
                    ModelRuntimeCoordinator.unregister(ModelRuntimeOwner.Chat, token)
                }
                coordinatorToken = null
            }
        }
        sessionPersistenceChannel.close()
        super.onCleared()
    }

    private fun releaseModel(clearCoordinator: Boolean, clearSelection: Boolean = false) {
        lastShutdownResult = null
        pendingClearSelection = pendingClearSelection || clearSelection
        autoUnloadJob?.cancel()
        autoUnloadJob = null
        val jobToCancel = generationJob
        if (_isGenerating.value) stopGenerating()
        generationJob = null
        jobToCancel?.cancel()
        inferenceManager.cancelGeneration()
        modelLoadController.clearReadiness(null)
        initGeneration++
        val releaseGeneration = initGeneration
        val releasedOperationId = modelLoadController.activeOperationId
        initJob?.cancel()
        initJob = null
        if (jobToCancel != null && jobToCancel.isActive) {
            _isStopping.value = true
        }

        val priorReleaseJob = releaseJob
        releaseJob = ModelRuntimeCoordinator.shutdownScope.launch {
            priorReleaseJob?.join()
            if (jobToCancel != null && jobToCancel.isActive) {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                    jobToCancel.join()
                }
            }
            currentModelEpoch++
            withContext(Dispatchers.Main.immediate) {
                activeRequestId = null
            }
            val closeResult = try {
                ioMutex.withLock {
                    val res = inferenceManager.close()
                    com.shounak.localmeshai.ai.image.OnnxImageGenerator.getInstance(getApplication()).unload()
                    com.shounak.localmeshai.ai.image.StableDiffusionEngine.getInstance(getApplication()).unload()
                    AppCacheCleaner.clearAppCache(getApplication())
                    res
                }
            } catch (t: Throwable) {
                com.shounak.localmeshai.ai.ShutdownResult.Failed(t)
            }
            lastShutdownResult = closeResult
            if (clearCoordinator) {
                ModelRuntimeCoordinator.clear(ModelRuntimeOwner.Chat)
            }
            withContext(Dispatchers.Main.immediate) {
                currentRequestedIdentity = null
                currentLoadedIdentity = null
                if (pendingClearSelection) {
                    pendingClearSelection = false
                    currentModelPath = null
                    currentBundle = null
                    currentModelId = ""
                    currentModelName = ""
                    currentModelSize = ""
                    currentAllowUnsafeOverride = false
                }
                _isGenerating.value = false
                _isStopping.value = false
                _runtimeCapabilities.value = null
                _isModelReady.value = false
                modelLoadController.clearReadiness(null)
                releasedOperationId?.let { modelLoadController.resetToUnloaded(targetOperationId = it) }
            }
        }
        lastLoadedBackendPreference = null
        _activeBackend.value = null
        resetRuntimeConversationBeforeNextSend = false
        lastRuntimeThinkingMode = null
    }

    private fun resolveFinalAssistantText(
        response: String,
        current: String,
        thinkingMode: Boolean,
        userText: String,
        responseFormatVersion: Int = 0
    ): String {
        if (responseFormatVersion >= 1) {
            val clean = ModelOutputSanitizer.clean(response).trim()
            return clean.ifBlank { current.takeUnless { it in PLACEHOLDER_TEXTS } ?: GENERATION_FAILURE_TEXT }
        }
        val clean = ThinkingTextUtils.extractFinalAnswerOnly(ModelOutputSanitizer.clean(response))
        return clean.ifBlank { current.takeUnless { it in PLACEHOLDER_TEXTS } ?: GENERATION_FAILURE_TEXT }
    }

    private fun String.isUsableAssistantText(): Boolean {
        val normalized = trim()
        return normalized.isNotBlank() &&
            normalized !in PLACEHOLDER_TEXTS
    }

    private companion object {
        /** Typing debounce before the composer draft is written to disk. */
        const val DRAFT_SAVE_DEBOUNCE_MS = 300L
        /** How long the runtime gets to acknowledge a stop before the UI state is reset anyway. */
        const val STOP_ACK_TIMEOUT_MS = 8_000L
        const val KEY_SESSIONS = "sessions_json"
        const val SD_NOT_A_CHAT_MODEL =
            "This is an image model. Describe an image in the composer to generate it, or choose a chat model."
        const val GENERATION_FAILURE_TEXT =
            "I could not generate a response. Try asking again with a little more detail."
        /** UI/status text that must never be fed back into a future model prompt. */
        val PLACEHOLDER_TEXTS = setOf(
            "Generating…",
            "Generating...",
            "…",
            "Stopped.",
            "Reading input…",
            "Reading input...",
            "Loading model…",
            "Loading model...",
            "Preparing input…",
            "Preparing input...",
            "Validating backend…",
            "Validating backend...",
            "Processing prompt…",
            "Processing prompt...",
            GENERATION_FAILURE_TEXT
        )
    }
}

private fun ChatMessage.toTurnDocumentEntry() =
    com.shounak.localmeshai.rag.TurnDocumentPlanner.Entry(id, isUser, documentName, documentPath, ragDocumentId)
