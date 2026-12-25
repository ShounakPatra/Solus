package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons
import androidx.compose.foundation.layout.systemBarsPadding

import com.shounak.localmeshai.ai.RequestProgress
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.material3.OutlinedButton
import com.shounak.localmeshai.ai.RequestTerminalStatus
import com.shounak.localmeshai.utils.CrashReportManager
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.glassmorphic
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.GlassDropdownMenu
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.ModelOutputSanitizer
import com.shounak.localmeshai.utils.ModelAnswerFormatter
import com.shounak.localmeshai.utils.ModelAnswerSegment
import com.shounak.localmeshai.utils.ThinkingTextUtils
import com.shounak.localmeshai.ui.models.rememberMessagePresentation
import com.shounak.localmeshai.ui.components.ModelMathCard
import com.shounak.localmeshai.ui.components.InlineMathListItem
import com.shounak.localmeshai.utils.fluidReveal
import dev.chrisbanes.haze.HazeState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import com.shounak.localmeshai.utils.liquidGlassTap
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.shounak.localmeshai.utils.ChatDateFormatter
import com.shounak.localmeshai.ui.components.AudioMessagePlayer
import com.shounak.localmeshai.utils.AttachmentViewerUtils
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.graphics.BitmapFactory
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import java.io.File
import java.util.Locale
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelType
import androidx.compose.ui.text.font.FontFamily
import com.shounak.localmeshai.ui.viewmodels.MainViewModel
import com.shounak.localmeshai.ui.viewmodels.VisionChatMessage
import com.shounak.localmeshai.ui.viewmodels.VisionChatSession
import com.shounak.localmeshai.ui.viewmodels.VisionViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageGenScreen(
    visionViewModel: VisionViewModel = viewModel(),
    mainViewModel: MainViewModel = viewModel(),
    hazeState: HazeState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isKeyboardOpen = WindowInsets.isImeVisible
    var question by remember { mutableStateOf("") }
    var selectedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var selectedFileUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileName by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var fullscreenMessageIndex by remember { mutableStateOf<Int?>(null) }
    var localImageError by remember { mutableStateOf<String?>(null) }
    val answer by visionViewModel.answer.collectAsState()
    val currentSessionId by visionViewModel.currentSessionId.collectAsState()
    val isInitializing by visionViewModel.isInitializing.collectAsState()
    val isAnalyzing by visionViewModel.isAnalyzing.collectAsState()
    val isDeletingHistory by visionViewModel.isDeletingHistory.collectAsState()
    val isStopping by visionViewModel.isStopping.collectAsState()
    val isModelReady by visionViewModel.isModelReady.collectAsState()
    val visionError by visionViewModel.error.collectAsState()
    val activeVisionReqId by visionViewModel.activeRequestIdState.collectAsState()
    val selectedVisionModelPath by mainViewModel.selectedVisionModelPath.collectAsState()
    val selectedVisionModel = selectedVisionModelPath?.let { path ->
        mainViewModel.availableModels.firstOrNull { it.localPath == path }
    }
    val selectedUnsafeOverride = selectedVisionModel?.id?.let { modelId ->
        mainViewModel.unsafeInitOverrideIds.contains(modelId)
    } == true
    val downloadedVisionModels = mainViewModel.availableModels.filter {
        it.type == ModelType.Vision &&
            (it.status == ModelStatus.Available ||
                (it.status == ModelStatus.Blocked && mainViewModel.unsafeInitOverrideIds.contains(it.id))) &&
            it.localPath != null
    }
    val messages = visionViewModel.messages
    val isBusy = isInitializing || isAnalyzing || isStopping
    val isInputLocked = isAnalyzing || isStopping || isDeletingHistory

    LaunchedEffect(Unit) {
        pruneCameraInputCache(context)
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            try {
                val bmp = loadBitmap(context, uri)
                withContext(Dispatchers.Main) {
                    selectedBitmap = bmp
                    localImageError = null
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    localImageError = "Failed to load image: ${e.message ?: "corrupted or unsupported format"}"
                }
            }
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        selectedFileUri = uri
        selectedFileName = getFileName(context, uri)
    }
    var cameraTempFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val filePath = cameraTempFilePath
        val targetFile = filePath?.let { java.io.File(it) }
        if (success && targetFile != null && targetFile.exists()) {
            scope.launch(Dispatchers.IO) {
                try {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${com.shounak.localmeshai.BuildConfig.APPLICATION_ID}.fileprovider",
                        targetFile
                    )
                    val bmp = loadBitmap(context, uri)
                    withContext(Dispatchers.Main) {
                        selectedBitmap = bmp
                        localImageError = null
                    }
                } catch (e: Throwable) {
                    withContext(Dispatchers.Main) {
                        localImageError = "Failed to load photo: ${e.message ?: "corrupted image"}"
                    }
                } finally {
                    com.shounak.localmeshai.utils.ActiveInputFiles.release(targetFile)
                    targetFile.delete()
                    withContext(Dispatchers.Main) {
                        cameraTempFilePath = null
                    }
                }
            }
        } else {
            if (targetFile != null) {
                scope.launch(Dispatchers.IO) {
                    com.shounak.localmeshai.utils.ActiveInputFiles.release(targetFile)
                    targetFile.delete()
                    withContext(Dispatchers.Main) {
                        cameraTempFilePath = null
                    }
                }
            } else {
                cameraTempFilePath = null
            }
        }
    }

    if (showHistory) {
        ImageChatHistoryDialog(
            sessions = visionViewModel.imageChatSessions,
            currentSessionId = currentSessionId,
            onSelect = { sessionId ->
                val session = visionViewModel.selectChatSession(sessionId)
                if (session != null) {
                    question = ""
                    selectedBitmap = null
                    selectedFileUri = null
                    selectedFileName = null
                }
                showHistory = false
            },
            onNewChat = {
                visionViewModel.startNewChat()
                question = ""
                selectedBitmap = null
                selectedFileUri = null
                selectedFileName = null
                showHistory = false
            },
            onDelete = visionViewModel::deleteChatSession,
            onClearAll = {
                visionViewModel.clearHistory()
                question = ""
                selectedBitmap = null
                selectedFileUri = null
                selectedFileName = null
                showHistory = false
            },
            onDismiss = { showHistory = false },
            hazeState = hazeState
        )
    }

    LaunchedEffect(selectedVisionModelPath, selectedVisionModel?.id, selectedUnsafeOverride) {
        if (selectedVisionModelPath == null) {
            visionViewModel.uninitializeModel()
        } else {
            selectedVisionModelPath?.let { path ->
                visionViewModel.initModel(
                    path = path,
                    modelId = selectedVisionModel?.id ?: "",
                    modelName = selectedVisionModel?.name ?: "",
                    modelSize = selectedVisionModel?.size ?: "",
                    contextWindowTokens = selectedVisionModel?.effectiveContextWindowTokens,
                    supportsAudioInput = selectedVisionModel?.supportsAudioInput == true,
                    allowUnsafeOverride = selectedUnsafeOverride,
                    bundle = selectedVisionModel?.bundle
                )
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Top
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp)
        ) {
            VisionControlRow(
                models = downloadedVisionModels,
                selectedPath = selectedVisionModelPath,
                hasHistory = answer.isNotBlank() || visionViewModel.imageChatSessions.isNotEmpty(),
                onSelectModel = mainViewModel::selectVisionModel,
                onNewChat = {
                    visionViewModel.startNewChat()
                    question = ""
                    selectedBitmap = null
                    selectedFileUri = null
                    selectedFileName = null
                },
                onHistory = { showHistory = true },
                hazeState = hazeState
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                selectedVisionModelPath?.let { path ->
                    ImageMetricRow(modelName = path.substringAfterLast("/"))
                }

                (localImageError ?: visionError)?.let { ImageErrorCard(it) }



                // Middle area: large Answer area covering full upper part, matching Chats tab
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        selectedVisionModelPath == null -> {
                            EmptyImageState(
                                title = "No vision model selected",
                                subtitle = if (downloadedVisionModels.isEmpty()) {
                                    "Open Models and download a phone-ready vision model."
                                } else {
                                    "Choose an image model above to begin."
                                },
                                hazeState = hazeState
                            )
                        }
                        !isModelReady -> {
                            EmptyImageState(
                                title = if (isInitializing) "Initialising image model" else "Image model is not ready",
                                subtitle = if (isInitializing) "This usually takes a moment." else "Choose the model again or select another downloaded model.",
                                hazeState = hazeState
                            )
                        }
                        messages.isEmpty() -> {
                            EmptyImageState(
                                title = "No conversation yet",
                                subtitle = "Add an image or file below and ask a question.",
                                hazeState = hazeState
                            )
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(
                                    messages,
                                    key = { _, message -> message.id },
                                    contentType = { _, message ->
                                        if (message.isUser) "vision_user" else "vision_assistant"
                                    }
                                ) { index, message ->
                                    val isStreaming = !message.isUser && activeVisionReqId != null && message.requestId == activeVisionReqId && message.terminalStatus == null
                                    VisionChatBubble(
                                        text = message.text,
                                        isUser = message.isUser,
                                        bitmap = message.bitmap,
                                        hazeState = hazeState,
                                        isStreaming = isStreaming,
                                        messageId = message.id,
                                        requestId = message.requestId.orEmpty(),
                                        attemptId = message.attemptId.toLong(),
                                        revision = message.revision,
                                        reasoningText = message.reasoningText,
                                        toolUses = message.toolUses,
                                        isThinkingActive = message.isThinkingActive,
                                        responseFormatVersion = message.responseFormatVersion,
                                        terminalStatus = message.terminalStatus,
                                        entryDelayMs = if (index == messages.lastIndex) 25 else 0,
                                        audioPath = message.audioPath,
                                        audioName = message.audioName,
                                        audioDurationMs = message.audioDurationMs,
                                        documentName = message.documentName,
                                        errorMessage = message.errorMessage,
                                        onRetry = if (!message.isUser && index == messages.lastIndex && (message.errorMessage != null || message.terminalStatus == RequestTerminalStatus.Failed || message.text.startsWith("⚠️ Error:"))) {
                                            val userMsgId = message.userMessageId ?: messages.take(index).lastOrNull { it.isUser }?.id
                                            {
                                                val currentSessId = visionViewModel.currentSessionId.value
                                                if (currentSessId != null && userMsgId != null) {
                                                    visionViewModel.retryMessage(currentSessId, userMsgId)
                                                } else {
                                                    visionViewModel.retryLastFailedMessage()
                                                }
                                            }
                                        } else null,
                                        onFullscreenClick = { fullscreenMessageIndex = index }
                                    )
                                }
                            }
                        }
                    }

                }

                // Bottom input group: glassmorphic composer matching ChatScreen
                val composerCorner = if (isKeyboardOpen) 18.dp else 20.dp
                val composerTint = MaterialTheme.colorScheme.surfaceContainerHigh
                GlassDispersionCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .padding(bottom = if (isKeyboardOpen) 0.dp else 2.dp),
                    hazeState = hazeState,
                    cornerRadius = composerCorner,
                    blurRadius = 34.dp,
                    refractionStrength = 0.16f,
                    dispersionAmount = 0.030f,
                    tintColor = composerTint,
                    borderAlpha = 0.48f,
                    contentPadding = PaddingValues(10.dp),
                    animatedCaustics = false
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Compact image preview inside chat box
                        if (selectedBitmap != null && !selectedBitmap!!.isRecycled) {
                            var previewTilted by remember(selectedBitmap) { mutableStateOf(false) }
                            LaunchedEffect(selectedBitmap) {
                                previewTilted = true
                            }
                            val previewTilt by animateFloatAsState(
                                targetValue = if (previewTilted) -1.5f else 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                label = "vision_preview_tilt"
                            )
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .size(72.dp)
                                    .fluidReveal(initialScale = 0.72f, initialYOffset = 8.dp)
                                    .graphicsLayer { rotationZ = previewTilt }
                            ) {
                                Image(
                                    bitmap = selectedBitmap!!.asImageBitmap(),
                                    contentDescription = "Selected image preview",
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(8.dp)),
                                    contentScale = ContentScale.Crop
                                )
                                IconButton(
                                    onClick = { selectedBitmap = null },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 6.dp, y = (-6).dp)
                                        .size(20.dp)
                                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                ) {
                                    Icon(
                                        AppIcons.Close,
                                        contentDescription = "Remove image",
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        // Compact file preview inside chat box
                        if (selectedFileUri != null) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .fluidReveal(initialScale = 0.94f, initialYOffset = 6.dp)
                                    .background(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(end = 24.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.File,
                                        contentDescription = "Attached file",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = selectedFileName ?: "Attached file",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        selectedFileUri = null
                                        selectedFileName = null
                                    },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 8.dp, y = (-8).dp)
                                        .size(20.dp)
                                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                ) {
                                    Icon(
                                        AppIcons.Close,
                                        contentDescription = "Remove file",
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        VisionComposerActions(
                            canSend = selectedVisionModelPath != null && !isInputLocked && isModelReady && ((selectedBitmap != null && !selectedBitmap!!.isRecycled) || selectedFileUri != null),
                            isAnalyzing = isAnalyzing,
                            hasAttachment = (selectedBitmap != null && !selectedBitmap!!.isRecycled) || selectedFileUri != null,
                            isFileReadingSupported = selectedVisionModelPath?.let { path ->
                                path.endsWith(".task", ignoreCase = true) || path.endsWith(".litertlm", ignoreCase = true)
                            } ?: true,
                            hazeState = hazeState,
                            onCameraSelect = {
                                try {
                                    val request = createCameraCaptureRequest(context)
                                    cameraTempFilePath = request.file.absolutePath
                                    cameraLauncher.launch(request.uri)
                                } catch (t: Throwable) {
                                    cameraTempFilePath = null
                                    android.widget.Toast.makeText(context, "Could not open camera: ${t.message ?: "unavailable"}", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            onPhotosSelect = { imagePicker.launch("image/*") },
                            onFilesSelect = { filePicker.launch(arrayOf("*/*")) },
                            onSend = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                visionViewModel.ask(
                                    bitmap = selectedBitmap,
                                    question = question,
                                    fileUri = selectedFileUri,
                                    fileName = selectedFileName,
                                    thinkingMode = true
                                )
                                question = ""
                                selectedBitmap = null
                                selectedFileUri = null
                                selectedFileName = null
                            },
                            onStop = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                visionViewModel.stopAnalyzing()
                            }
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = question,
                            onValueChange = { question = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                Text(
                                    text = "Ask something about the image/file…",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            enabled = !isInputLocked,
                            minLines = 2,
                            maxLines = 5,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                                unfocusedContainerColor = Color.Transparent,
                                focusedContainerColor = Color.Transparent,
                                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                            )
                        )
                    }
                }
            }

            if (fullscreenMessageIndex != null) {
                val index = fullscreenMessageIndex!!
                VisionFullscreenAnswerPanel(
                    messageProvider = {
                        val ids = com.shounak.localmeshai.rag.ChatDocumentScope.ids(messages.take(index).map { it.isUser to it.ragDocumentId })
                        messages.getOrNull(index)?.let { message ->
                            val passages = message.ragPassages.filter { it.documentId in ids }
                            message.copy(ragPassages = passages, ragSources = passages.map { it.documentName }.distinct())
                        }
                    },
                    onClose = { fullscreenMessageIndex = null },
                    hazeState = hazeState
                )
            }
        }
    }
}

@Composable
fun VisionFullscreenAnswerPanel(
    messageProvider: () -> VisionChatMessage?,
    onClose: () -> Unit,
    hazeState: HazeState
) {
    val message = messageProvider() ?: return
    val context = LocalContext.current
    val title = if (message.isUser) "Your question" else "Model response"
    val presentation = rememberMessagePresentation(
        messageId = message.id,
        text = message.text,
        reasoningText = message.reasoningText,
        revision = message.revision,
        isUser = message.isUser,
        isStreaming = false,
        responseFormatVersion = message.responseFormatVersion
    )
    val parsedContent = presentation.parsedContent
    var panelVisible by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) {
        panelVisible = true
    }
    val panelOffsetY by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (panelVisible) 0.dp else 80.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "vision_fullscreen_answer_offset"
    )
    val panelAlpha by animateFloatAsState(
        targetValue = if (panelVisible) 1f else 0f,
        animationSpec = tween(200),
        label = "vision_fullscreen_answer_alpha"
    )

    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
        GlassDispersionCard(
            hazeState = hazeState,
            modifier = Modifier
                .fillMaxSize()
                .offset(y = panelOffsetY)
                .graphicsLayer { alpha = panelAlpha }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            cornerRadius = 20.dp,
            blurRadius = 38.dp,
            refractionStrength = 0.17f,
            dispersionAmount = 0.032f,
            tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderAlpha = 0.56f,
            contentPadding = PaddingValues(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    LiquidGlassButton(
                        onClick = onClose,
                        hazeState = hazeState,
                        modifier = Modifier.size(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            AppIcons.Close,
                            contentDescription = "Close fullscreen",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (message.isUser && (message.bitmap != null || !message.imagePath.isNullOrBlank())) {
                            val imageBmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(
                                initialValue = message.bitmap?.takeUnless { it.isRecycled },
                                key1 = message.bitmap,
                                key2 = message.imagePath
                            ) {
                                val existing = message.bitmap?.takeUnless { it.isRecycled }
                                if (existing != null) {
                                    value = existing
                                } else {
                                    val path = message.imagePath
                                    value = if (!path.isNullOrBlank()) {
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            com.shounak.localmeshai.utils.ImagePreviewDecoder.decode(File(path))
                                        }
                                    } else null
                                }
                            }
                            val currentBmp = imageBmp
                            if (currentBmp != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                ) {
                                    Image(
                                        bitmap = currentBmp.asImageBitmap(),
                                        contentDescription = "Query image",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 300.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color.Black.copy(alpha = 0.60f),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(8.dp)
                                            .clickable {
                                                AttachmentViewerUtils.openImageInExternalViewer(context, imageBmp, message.imagePath)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.OpenExternal,
                                                contentDescription = "Open in external viewer",
                                                tint = Color.White,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = "Open",
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }

                        if (message.isUser && !message.audioPath.isNullOrBlank()) {
                            AudioMessagePlayer(
                                audioPath = message.audioPath,
                                audioName = message.audioName,
                                initialDurationMs = message.audioDurationMs,
                                isUser = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        if (message.isUser && !message.documentName.isNullOrBlank()) {
                            DocumentAttachmentCard(
                                documentName = message.documentName,
                                documentPath = message.documentPath,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        if (!message.isUser && presentation.showThinking) {
                            ThinkingProcessCard(
                                thinkingText = presentation.reasoningText.orEmpty(),
                                isThinkingActive = presentation.parsedThinking.isThinkingActive,
                                messageId = message.id
                            )
                        }
                        if (!message.isUser && message.terminalStatus == RequestTerminalStatus.Stopped && presentation.displayText.isBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Stop,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Stopped before an answer was generated",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        val rawFilteredText = if (message.isUser && (!message.audioPath.isNullOrBlank() || !message.documentName.isNullOrBlank())) {
                            presentation.displayText.lines().filterNot { line ->
                                (!message.audioPath.isNullOrBlank() && line.trim().startsWith("🎧 Attached Audio:")) ||
                                (!message.documentName.isNullOrBlank() && line.trim().startsWith("📎 Attached File:"))
                            }.joinToString("\n").trim()
                        } else {
                            presentation.displayText
                        }
                        val visibleText = rawFilteredText.ifBlank { if (message.isUser) "" else "Answers will appear here." }
                        val answerSegments = if (message.isUser || rawFilteredText.isBlank()) {
                            listOf(ModelAnswerSegment.Text(visibleText))
                        } else {
                            presentation.segments
                        }
                        answerSegments.forEach { segment ->
                            when (segment) {
                                is ModelAnswerSegment.Text -> Text(
                                    text = segment.text.toAsteriskEmphasisText(),
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                is ModelAnswerSegment.Code -> CodeBlock(
                                    code = segment.code,
                                    language = segment.language,
                                    context = context,
                                    hazeState = hazeState
                                )
                                is ModelAnswerSegment.DisplayMath ->
                                    ModelMathCard(latex = segment.latex, hazeState = hazeState)
                                is ModelAnswerSegment.InlineMathListItem ->
                                    InlineMathListItem(
                                        parts = segment.parts,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                            }
                        }

                        if (!message.isUser && message.ragSources.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "📚 Sourced from ${message.ragSources.joinToString(", ")} (${message.ragChunkCount} chunks, ${message.ragTopMatchPct}% match)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

fun loadBitmap(context: android.content.Context, uri: Uri, maxDimension: Int = 2048): Bitmap {
    val mimeType = context.contentResolver.getType(uri).orEmpty().lowercase(java.util.Locale.US)
    val name = getFileName(context, uri).lowercase(java.util.Locale.US)
    val ext = name.substringAfterLast('.', "")
    if (mimeType.isNotBlank() && !mimeType.startsWith("image/")) {
        throw IllegalArgumentException("Unsupported file type ($mimeType). Please select an image.")
    }
    if (ext.isNotBlank() && !com.shounak.localmeshai.utils.ImageValidationUtils.isSupportedImageExtension(ext)) {
        throw IllegalArgumentException("Unsupported image format (.$ext). Supported: JPG, PNG, WEBP, BMP, HEIC.")
    }

    val reportedSize = runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
    }.getOrNull()
    if (reportedSize != null && reportedSize > com.shounak.localmeshai.utils.ImageValidationUtils.MAX_IMAGE_FILE_BYTES) {
        throw IllegalArgumentException("Image file exceeds 25 MB limit.")
    }

    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val srcW = info.size.width
                val srcH = info.size.height
                if (srcW <= 0 || srcH <= 0) {
                    throw IllegalArgumentException("Corrupt image: invalid dimensions.")
                }
                val (targetW, targetH) = com.shounak.localmeshai.utils.ImageValidationUtils.calculateDownscaledDimensions(srcW, srcH, maxDimension)
                if (targetW != srcW || targetH != srcH) {
                    decoder.setTargetSize(targetW, targetH)
                }
            }
        } catch (e: Throwable) {
            throw IllegalArgumentException("Failed to decode image: ${e.message ?: "corrupted image file or out of memory"}", e)
        }
    } else {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open image stream.")
        inputStream.use { inStream ->
            BitmapFactory.decodeStream(inStream, null, options)
        }
        val srcW = options.outWidth
        val srcH = options.outHeight
        if (srcW <= 0 || srcH <= 0) {
            throw IllegalArgumentException("Corrupt image: invalid dimensions.")
        }
        val (targetW, targetH) = com.shounak.localmeshai.utils.ImageValidationUtils.calculateDownscaledDimensions(srcW, srcH, maxDimension)
        val maxEdge = maxOf(srcW, srcH)
        var sampleSize = 1
        while (maxEdge / (sampleSize * 2) >= maxDimension) {
            sampleSize *= 2
        }
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = try {
            context.contentResolver.openInputStream(uri)?.use { inStream ->
                BitmapFactory.decodeStream(inStream, null, decodeOptions)
            } ?: throw IllegalStateException("Could not open bitmap stream.")
        } catch (e: Throwable) {
            throw IllegalArgumentException("Failed to decode image: ${e.message ?: "corrupted image file or out of memory"}", e)
        }

        if (decoded.width != targetW || decoded.height != targetH) {
            val scaled = try {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            } catch (_: Throwable) {
                null
            }
            if (scaled != null && scaled != decoded) {
                decoded.recycle()
                scaled
            } else {
                decoded
            }
        } else {
            decoded
        }
    }
    return if (bitmap.config != Bitmap.Config.ARGB_8888) {
        val copy = try {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Throwable) {
            null
        }
        if (copy != null && copy != bitmap) {
            bitmap.recycle()
            copy
        } else {
            bitmap
        }
    } else {
        bitmap
    }
}

@Composable
private fun VisionControlRow(
    models: List<ModelInfo>,
    selectedPath: String?,
    hasHistory: Boolean,
    onSelectModel: (String) -> Unit,
    onNewChat: () -> Unit,
    onHistory: () -> Unit,
    hazeState: HazeState
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        VisionModelPicker(
            models = models,
            selectedPath = selectedPath,
            onSelect = onSelectModel,
            modifier = Modifier.weight(1f),
            hazeState = hazeState
        )
        LiquidGlassButton(
            onClick = onNewChat,
            hazeState = hazeState,
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(26.dp),
            contentPadding = PaddingValues(0.dp)
        ) {
            com.shounak.localmeshai.ui.components.AppIcons.NewChat(tint = MaterialTheme.colorScheme.onSurface)
        }
        LiquidGlassButton(
            onClick = onHistory,
            hazeState = hazeState,
            enabled = hasHistory,
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(26.dp),
            contentPadding = PaddingValues(0.dp)
        ) {
            Icon(AppIcons.History, contentDescription = "Image chat history", modifier = Modifier.size(25.dp))
        }
    }
}

@Composable
private fun VisionModelPicker(
    models: List<ModelInfo>,
    selectedPath: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState
) {
    val menuToggle = com.shounak.localmeshai.utils.rememberDropdownToggle()
    val expanded = menuToggle.expanded
    val selectedName = models.firstOrNull { it.localPath == selectedPath }?.name ?: "Choose image model"
    val pickerTint = MaterialTheme.colorScheme.surfaceContainerHigh
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "vision_model_picker_arrow_rotation"
    )

    Box(modifier = modifier) {
        LiquidGlassButton(
            onClick = { menuToggle.toggle() },
            hazeState = hazeState,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .dropdownTriggerBounce(expanded),
            enabled = models.isNotEmpty(),
            shape = RoundedCornerShape(12.dp),
            tintColor = pickerTint,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)
        ) {
            Text(
                selectedName,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                AppIcons.Dropdown,
                contentDescription = null,
                modifier = Modifier.rotate(arrowRotation)
            )
        }
        GlassDropdownMenu(expanded = expanded, onDismissRequest = { menuToggle.dismiss() }, hazeState = hazeState) {
            models.forEach { model ->
                DropdownMenuItem(
                    text = {
                        Text(
                            model.cleanDisplayName,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    onClick = {
                        menuToggle.close()
                        model.localPath?.let(onSelect)
                    }
                )
            }
        }
    }
}

@Composable
fun ImageChatHistoryDialog(
    sessions: List<VisionChatSession>,
    currentSessionId: String?,
    onSelect: (String) -> Unit,
    onNewChat: () -> Unit,
    onDelete: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
    hazeState: HazeState
) {
    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassDispersionCard(
            hazeState = hazeState,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 460.dp)
                .wrapContentHeight(),
            cornerRadius = 20.dp,
            blurRadius = 34.dp,
            refractionStrength = 0.16f,
            dispersionAmount = 0.030f,
            tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderAlpha = 0.52f,
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Image chat history", style = MaterialTheme.typography.titleMedium)
                    LiquidGlassButton(
                        onClick = onDismiss,
                        hazeState = hazeState,
                        modifier = Modifier.size(38.dp),
                        shape = RoundedCornerShape(19.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(AppIcons.Close, contentDescription = "Close history", modifier = Modifier.size(18.dp))
                    }
                }

                val deletedSessionIds = remember { mutableStateListOf<String>() }
                val sessionCount = sessions.size
                val activeSessions = remember(sessions, sessionCount, deletedSessionIds.size) {
                    sessions.filter { it.id !in deletedSessionIds }
                }
                val sortedSessions = remember(activeSessions) {
                    activeSessions.sortedWith(
                        compareByDescending<VisionChatSession> { it.updatedAt }
                            .thenBy { it.title }
                    )
                }

                if (sortedSessions.isEmpty()) {
                    Text("No image questions yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(sortedSessions, key = { _, session -> session.id }) { index, session ->
                            val selected = session.id == currentSessionId
                            Box(
                                modifier = Modifier
                                    .animateItem()
                                    .fillMaxWidth()
                                    .fluidReveal(
                                        delayMillis = (index * 35).coerceAtMost(280),
                                        initialScale = 0.90f,
                                        initialYOffset = 14.dp,
                                        initialXOffset = if (index % 2 == 0) (-22).dp else 22.dp,
                                        initialRotationZ = if (index % 2 == 0) -1.2f else 1.2f
                                    )
                                    .clickable { onSelect(session.id) }
                                    .glassEffect(
                                        hazeState = hazeState,
                                        shape = RoundedCornerShape(20.dp),
                                        blurRadius = 18.dp,
                                        tintColor = if (selected) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainer
                                        },
                                        borderAlpha = if (selected) 0.48f else 0.26f
                                    )
                                    .padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            session.title.ifBlank { "Untitled session" },
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.Schedule,
                                                contentDescription = null,
                                                modifier = Modifier.size(11.dp),
                                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                            )
                                            Text(
                                                text = ChatDateFormatter.formatChatDate(session.updatedAt),
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontWeight = FontWeight.Medium,
                                                    fontSize = 11.sp
                                                ),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.90f),
                                                maxLines = 1
                                            )
                                            Text(
                                                text = "•",
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                            )
                                            val preview = if (selected) "Current" else session.answer.take(64)
                                            Text(
                                                text = preview,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                        }
                                    }
                                    LiquidGlassButton(
                                        onClick = {
                                            deletedSessionIds.add(session.id)
                                            onDelete(session.id)
                                        },
                                        hazeState = hazeState,
                                        shape = RoundedCornerShape(18.dp),
                                        tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    LiquidGlassButton(
                        onClick = onClearAll,
                        hazeState = hazeState,
                        enabled = activeSessions.isNotEmpty(),
                        shape = RoundedCornerShape(18.dp),
                        tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Icon(AppIcons.ClearAll, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear all", color = MaterialTheme.colorScheme.error)
                    }
                    LiquidGlassButton(
                        onClick = onNewChat,
                        hazeState = hazeState,
                        shape = RoundedCornerShape(18.dp),
                        tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text("New chat")
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageMetricRow(modelName: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AssistChip(onClick = {}, label = { Text(modelName) })
    }
}

@Composable
private fun EmptyImageState(title: String, subtitle: String, hazeState: HazeState) {
    val cardTint = MaterialTheme.colorScheme.surfaceContainer
    GlassDispersionCard(
        hazeState = hazeState,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        cornerRadius = 20.dp,
        tintColor = cardTint
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.QuestionAnswer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ImageErrorCard(message: String) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        shape = RoundedCornerShape(16.dp)
    ) {
        Text(
            message,
            modifier = Modifier.padding(12.dp),
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun UniquePlusIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            val strokeWidth = 3.5.dp.toPx()
            val barLength = width * 0.6f
            
            // Draw outer rotating dashed ring
            drawCircle(
                color = tint.copy(alpha = 0.15f),
                radius = width * 0.45f,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
                )
            )
            
            // Draw horizontal bar with gradient
            drawLine(
                brush = Brush.horizontalGradient(listOf(primaryColor, secondaryColor)),
                start = androidx.compose.ui.geometry.Offset((width - barLength) / 2f, height / 2f),
                end = androidx.compose.ui.geometry.Offset((width + barLength) / 2f, height / 2f),
                strokeWidth = strokeWidth,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            
            // Draw vertical bar with gradient
            drawLine(
                brush = Brush.verticalGradient(listOf(secondaryColor, tertiaryColor)),
                start = androidx.compose.ui.geometry.Offset(width / 2f, (height - barLength) / 2f),
                end = androidx.compose.ui.geometry.Offset(width / 2f, (height + barLength) / 2f),
                strokeWidth = strokeWidth,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            
            // Draw glowing center dot
            drawCircle(
                color = Color.White,
                radius = strokeWidth * 0.4f
            )
        }
    }
}



@Composable
private fun VisionComposerActions(
    canSend: Boolean,
    isAnalyzing: Boolean,
    hasAttachment: Boolean,
    isFileReadingSupported: Boolean,
    hazeState: HazeState,
    onCameraSelect: () -> Unit,
    onPhotosSelect: () -> Unit,
    onFilesSelect: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val menuToggle = com.shounak.localmeshai.utils.rememberDropdownToggle()
    val expanded = menuToggle.expanded
    val sendFlight = com.shounak.localmeshai.utils.rememberSendFlightState(
        resetImmediately = isAnalyzing || !canSend
    )
    val sendAnimationDensity = LocalDensity.current
    val addIconRotation by animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "vision_attachment_icon_rotation"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box {
            LiquidGlassButton(
                onClick = { menuToggle.toggle() },
                hazeState = hazeState,
                enabled = true,
                modifier = Modifier
                    .size(48.dp)
                    .dropdownTriggerBounce(expanded),
                shape = RoundedCornerShape(24.dp),
                tintColor = if (hasAttachment || expanded) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                contentPadding = PaddingValues(0.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = if (expanded) "Close media options" else "Add image or file",
                    modifier = Modifier
                        .size(28.dp)
                        .rotate(addIconRotation),
                    tint = if (hasAttachment || expanded) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            GlassDropdownMenu(
                expanded = expanded,
                onDismissRequest = { menuToggle.dismiss() },
                hazeState = hazeState
            ) {
                listOf(
                    VisionAttachmentMenuSpec(
                        title = "Camera",
                        icon = AppIcons.Camera,
                        enabled = true,
                        onClick = onCameraSelect
                    ),
                    VisionAttachmentMenuSpec(
                        title = "Photos",
                        icon = AppIcons.PhotoLibrary,
                        enabled = true,
                        onClick = onPhotosSelect
                    ),
                    VisionAttachmentMenuSpec(
                        title = "Files",
                        icon = AppIcons.File,
                        enabled = isFileReadingSupported,
                        showUnsupported = !isFileReadingSupported,
                        onClick = onFilesSelect
                    )
                ).forEachIndexed { index, item ->
                    DropdownMenuItem(
                        modifier = Modifier.fluidReveal(
                            delayMillis = index * 55,
                            initialScale = 0.88f,
                            initialYOffset = 10.dp
                        ),
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(item.title)
                                if (item.showUnsupported) {
                                    Text(
                                        text = "(Unsupported)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        },
                        leadingIcon = {
                            Icon(item.icon, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = item.enabled,
                        onClick = {
                            menuToggle.close()
                            item.onClick()
                        }
                    )
                }
            }
        }
        LiquidGlassButton(
            onClick = {
                when {
                    isAnalyzing -> onStop()
                    canSend -> {
                        sendFlight.launch()
                        onSend()
                    }
                }
            },
            hazeState = hazeState,
            enabled = isAnalyzing || canSend,
            modifier = Modifier
                .size(48.dp)
                .graphicsLayer {
                    val flight = sendFlight.progress.value
                    val pulse = kotlin.math.sin(flight * Math.PI).toFloat()
                    val s = 1f + pulse * 0.06f
                    scaleX = s
                    scaleY = s
                },
            shape = RoundedCornerShape(24.dp),
            tintColor = MaterialTheme.colorScheme.primary.copy(alpha = if (isAnalyzing || canSend) 0.34f else 0.10f),
            contentPadding = PaddingValues(0.dp)
        ) {
            androidx.compose.animation.Crossfade(
                targetState = isAnalyzing,
                animationSpec = tween(180),
                label = "vision_send_stop_icon"
            ) { analyzing ->
                if (analyzing) {
                    Icon(AppIcons.Stop, contentDescription = "Stop analyzing", modifier = Modifier.size(20.dp))
                } else {
                    Icon(
                        AppIcons.Send,
                        contentDescription = "Send question",
                        modifier = Modifier
                            .size(21.dp)
                            .graphicsLayer {
                                val flight = sendFlight.progress.value
                                translationX = with(sendAnimationDensity) { (flight * 3.5f).dp.toPx() }
                                translationY = with(sendAnimationDensity) { (-flight * 3.5f).dp.toPx() }
                                val iconScale = 1f - flight * 0.12f
                                scaleX = iconScale
                                scaleY = iconScale
                            }
                    )
                }
            }
        }
    }
}

private data class VisionAttachmentMenuSpec(
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val enabled: Boolean,
    val showUnsupported: Boolean = false,
    val onClick: () -> Unit
)

private fun String.toAsteriskEmphasisText() = buildAnnotatedString {
    val source = this@toAsteriskEmphasisText
    var index = 0
    while (index < source.length) {
        val asteriskIndex = source.indexOf('*', startIndex = index)
        val codeIndex = source.indexOf('`', startIndex = index)
        val markerIndex = when {
            asteriskIndex < 0 -> codeIndex
            codeIndex < 0 -> asteriskIndex
            else -> minOf(asteriskIndex, codeIndex)
        }
        if (markerIndex == -1) {
            append(source.substring(index))
            break
        }

        if (source[markerIndex] == '`') {
            val end = source.indexOf('`', startIndex = markerIndex + 1)
            if (end == -1) {
                append(source.substring(index))
                break
            }
            append(source.substring(index, markerIndex))
            val code = source.substring(markerIndex + 1, end)
            if (code.isBlank()) append("``") else withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
            ) {
                append(code)
            }
            index = end + 1
            continue
        }

        val marker = when {
            source.startsWith("***", markerIndex) -> "***"
            source.startsWith("**", markerIndex) -> "**"
            else -> "*"
        }
        val contentStart = markerIndex + marker.length
        val end = source.indexOf(marker, startIndex = contentStart)
        if (end == -1) {
            append(source.substring(index))
            break
        }

        val emphasized = source.substring(contentStart, end)
        if (emphasized.isBlank()) {
            append(source.substring(index, markerIndex))
        } else {
            append(source.substring(index, markerIndex))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(emphasized)
            }
        }
        index = end + marker.length
    }
}

private fun String.normalizeModelAnswerText(): String {
    // Preserve LaTeX command prefixes (for example \times and \neq) until the
    // answer formatter processes them.
    var normalized = ModelOutputSanitizer.clean(this)
    normalized = ModelAnswerFormatter.normalizeEscapedModelText(normalized)

    normalized = normalized.replace(Regex("""(?m)^[ \t]*(?:[*-][ \t]+)+\*\*(.+?)\*\*""")) { match ->
        "**${match.groupValues[1]}**"
    }
    normalized = normalized.replace(Regex("""(?m)^[ \t]*(?:[*-][ \t]+)+\*(.+?:)""")) { match ->
        "**${match.groupValues[1]}**"
    }
    normalized = normalized.replace(Regex("""(?m)^[ \t]*\*[ \t]+\*(?=\S)"""), "")
    return normalized.trimStart('\n', '\r')
}

@Composable
private fun Modifier.dropdownTriggerBounce(expanded: Boolean): Modifier {
    val scaleX by animateFloatAsState(
        targetValue = if (expanded) 1.055f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "dropdown_trigger_scale_x"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (expanded) 0.965f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "dropdown_trigger_scale_y"
    )
    val rotation by animateFloatAsState(
        targetValue = if (expanded) -2.4f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "dropdown_trigger_rotation"
    )
    val lift by animateFloatAsState(
        targetValue = if (expanded) -2.2f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "dropdown_trigger_lift"
    )

    return graphicsLayer {
        this.scaleX = scaleX
        this.scaleY = scaleY
        rotationZ = rotation
        translationY = lift * density
    }
}

@Composable
private fun CodeBlock(
    code: String,
    language: String,
    context: android.content.Context,
    hazeState: HazeState
) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1_500)
            copied = false
        }
    }

    val codeTint = MaterialTheme.colorScheme.surfaceContainerLowest
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fluidReveal(initialScale = 0.96f, initialYOffset = 8.dp)
            .glassEffect(hazeState = hazeState, shape = RoundedCornerShape(12.dp), blurRadius = 10.dp, tintColor = codeTint)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = language.ifBlank { "code" }.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                LiquidGlassButton(
                    onClick = {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("code", code))
                        copied = true
                    },
                    hazeState = hazeState,
                    modifier = Modifier.height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    if (copied) {
                        Text(
                            "Copied!",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            AppIcons.Copy,
                            contentDescription = "Copy code",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                val findHighlight = com.shounak.localmeshai.ui.components.LocalFindInChatHighlight.current
                val currentMessageId = com.shounak.localmeshai.ui.components.LocalCurrentBubbleMessageId.current
                val isFocusedMatch = findHighlight.query.isNotBlank() &&
                    currentMessageId.isNotEmpty() &&
                    findHighlight.focusedMessageId == currentMessageId
                Text(
                    text = com.shounak.localmeshai.ui.components.applyFindInChatHighlights(
                        text = code,
                        query = findHighlight.query,
                        isFocusedMessage = isFocusedMatch
                    ),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = androidx.compose.ui.unit.TextUnit(
                            11.5f, androidx.compose.ui.unit.TextUnitType.Sp
                        ),
                        lineHeight = androidx.compose.ui.unit.TextUnit(
                            18f, androidx.compose.ui.unit.TextUnitType.Sp
                        )
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun ThinkingProcessCard(
    thinkingText: String,
    isThinkingActive: Boolean,
    messageId: String = ""
) {
    var isExpanded by rememberSaveable(messageId) { mutableStateOf(isThinkingActive) }
    LaunchedEffect(isThinkingActive) {
        if (isThinkingActive) {
            isExpanded = true
        }
    }
    
    val cardColor = MaterialTheme.colorScheme.surfaceContainerHighest
    
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(cardColor, RoundedCornerShape(12.dp))
            .border(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp)
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { isExpanded = !isExpanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Psychology,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (isThinkingActive) "Thinking process…" else "Thinking process",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = AppIcons.ExpandMore,
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (isExpanded) 180f else 0f)
            )
        }
        
        if (isExpanded) {
            val findHighlight = com.shounak.localmeshai.ui.components.LocalFindInChatHighlight.current
            val isFocusedMatch = findHighlight.query.isNotBlank() &&
                messageId.isNotEmpty() &&
                findHighlight.focusedMessageId == messageId
            Text(
                text = com.shounak.localmeshai.ui.components.applyFindInChatHighlights(
                    text = thinkingText,
                    query = findHighlight.query,
                    isFocusedMessage = isFocusedMatch
                ),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
            )
        }
    }
}

@Composable
private fun MessageToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    hazeState: HazeState,
    tintColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    LiquidGlassButton(
        onClick = onClick,
        enabled = enabled,
        hazeState = hazeState,
        modifier = Modifier.size(34.dp),
        shape = RoundedCornerShape(17.dp),
        tintColor = if (enabled) tintColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.08f),
        contentPadding = PaddingValues(0.dp)
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(16.dp),
            tint = if (enabled) tintColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
        )
    }
}

private fun String.isStreamingPlaceholderText(): Boolean {
    return trim() in setOf(
        "Generating…", "Generating...", "…", "Reading input…", "Reading input...",
        "Loading model…", "Loading model...", "Preparing input…", "Preparing input...",
        "Validating backend…", "Validating backend...", "Processing prompt…", "Processing prompt..."
    )
}

@Composable
private fun StreamingDotsIndicator(
    color: Color,
    modifier: Modifier = Modifier
) {
    val dots = remember { List(3) { Animatable(0.35f) } }
    LaunchedEffect(Unit) {
        dots.forEachIndexed { index, dot ->
            launch {
                kotlinx.coroutines.delay(index * 90L)
                while (true) {
                    dot.animateTo(1f, tween(durationMillis = 220))
                    dot.animateTo(0.35f, tween(durationMillis = 260))
                    kotlinx.coroutines.delay(80L)
                }
            }
        }
    }

    Row(
        modifier = modifier.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        dots.forEach { dot ->
            val value = dot.value
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .graphicsLayer {
                        alpha = value
                        translationY = (1f - value) * 7f
                        scaleX = 0.82f + value * 0.18f
                        scaleY = 0.82f + value * 0.18f
                    }
                    .background(color.copy(alpha = 0.86f), RoundedCornerShape(50))
            )
        }
    }
}

@Composable
fun DocumentAttachmentCard(
    documentName: String,
    documentPath: String? = null,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ext = documentName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        .takeIf { it.isNotBlank() && it.length <= 6 } ?: "FILE"
    val badgeColor = when (ext) {
        "PDF" -> Color(0xFFE53935)
        "DOC", "DOCX" -> Color(0xFF1E88E5)
        "XLS", "XLSX", "CSV" -> Color(0xFF43A047)
        "PPT", "PPTX" -> Color(0xFFFB8C00)
        "ZIP", "RAR", "7Z", "TAR", "GZ" -> Color(0xFFFFB300)
        "TXT", "MD", "LOG" -> Color(0xFF8E24AA)
        "JSON", "XML", "HTML", "YAML", "YML" -> Color(0xFF00ACC1)
        "KT", "JAVA", "PY", "CPP", "C", "JS", "TS", "CLASS" -> Color(0xFF3949AB)
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.60f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable {
                if (onOpen != null) {
                    onOpen()
                } else {
                    AttachmentViewerUtils.openDocumentInExternalViewer(context, documentName, documentPath)
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = badgeColor.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
            ) {
                Text(
                    text = ext,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        letterSpacing = 0.6.sp
                    ),
                    color = badgeColor,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
            Text(
                text = documentName,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )

            IconButton(
                onClick = {
                    if (onOpen != null) {
                        onOpen()
                    } else {
                        AttachmentViewerUtils.openDocumentInExternalViewer(context, documentName, documentPath)
                    }
                },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = AppIcons.OpenExternal,
                    contentDescription = "Open file in default viewer",
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun ImagePreviewModal(
    bitmap: Bitmap,
    imagePath: String? = null,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val originalPreview = androidx.compose.runtime.produceState(bitmap, imagePath) {
        val source = imagePath?.let(::File)?.takeIf { it.isFile }
        if (source != null) {
            value = withContext(Dispatchers.IO) {
                val pixelBudget = (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(64L * 1024L * 1024L)
                val dimension = kotlin.math.sqrt(pixelBudget / 4.0).toInt().coerceIn(1024, 4096)
                runCatching { loadBitmap(context, Uri.fromFile(source), dimension) }.getOrDefault(bitmap)
            }
        }
    }
    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.90f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = originalPreview.value.asImageBitmap(),
                contentDescription = "Full image preview",
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.85f)
                    .clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Fit
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 16.dp, start = 16.dp, end = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Image Preview",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val openBtnInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .liquidGlassTap(
                                interactionSource = openBtnInteraction,
                                shape = CircleShape,
                                pressedScale = 0.88f,
                                sheenAlpha = 0.22f
                            )
                            .background(Color.White.copy(alpha = 0.20f))
                            .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                            .clickable(
                                interactionSource = openBtnInteraction,
                                indication = null,
                                onClick = {
                                    AttachmentViewerUtils.openImageInExternalViewer(context, bitmap, imagePath)
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.OpenExternal,
                            contentDescription = "Open in default viewer",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    val closeBtnInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .liquidGlassTap(
                                interactionSource = closeBtnInteraction,
                                shape = CircleShape,
                                pressedScale = 0.88f,
                                sheenAlpha = 0.22f
                            )
                            .background(Color.White.copy(alpha = 0.20f))
                            .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                            .clickable(
                                interactionSource = closeBtnInteraction,
                                indication = null,
                                onClick = onDismiss
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = "Close preview",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VisionChatBubble(
    text: String,
    isUser: Boolean,
    bitmap: Bitmap? = null,
    imagePath: String? = null,
    audioPath: String? = null,
    audioName: String? = null,
    audioDurationMs: Long = 0L,
    documentName: String? = null,
    documentPath: String? = null,
    progress: RequestProgress? = null,
    hazeState: HazeState,
    isStreaming: Boolean = false,
    messageId: String = "",
    requestId: String = "",
    attemptId: Long = 0L,
    revision: Int = 0,
    reasoningText: String? = null,
    toolUses: List<com.shounak.localmeshai.ai.tools.ToolUse> = emptyList(),
    isThinkingActive: Boolean = false,
    responseFormatVersion: Int = 0,
    terminalStatus: RequestTerminalStatus? = null,
    entryDelayMs: Int = 0,
    ragPassages: List<com.shounak.localmeshai.features.RagPassage> = emptyList(),
    onEditPrompt: ((String) -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    ragSources: List<String> = emptyList(),
    ragChunkCount: Int = 0,
    ragTopMatchPct: Int = 0,
    errorMessage: String? = null,
    modelName: String? = null,
    onRetry: (() -> Unit)? = null,
    onFullscreenClick: () -> Unit
) {
    val context = LocalContext.current
    var showFullImagePreview by remember { mutableStateOf(false) }

    val previewBitmap = androidx.compose.runtime.produceState<Bitmap?>(
        initialValue = bitmap?.takeUnless { it.isRecycled }, bitmap, imagePath
    ) {
        value = bitmap?.takeUnless { it.isRecycled }
            ?: imagePath?.takeIf { it.isNotBlank() }?.let { path ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.shounak.localmeshai.utils.ImagePreviewDecoder.decode(File(path))
                }
            }
    }
    val resolvedBitmap = previewBitmap.value

    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val entryProgress = remember { Animatable(if (entryDelayMs > 0) 0f else 1f) }
    LaunchedEffect(entryDelayMs, reduceMotion) {
        if (reduceMotion || entryDelayMs <= 0) {
            entryProgress.snapTo(1f)
            return@LaunchedEffect
        }
        if (entryDelayMs > 0) kotlinx.coroutines.delay(entryDelayMs.toLong())
        entryProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = if (isUser) 0.62f else 0.70f,
                stiffness = if (isUser) 460f else 400f,
                visibilityThreshold = 0.001f
            )
        )
    }
    val presentation = rememberMessagePresentation(
        text = text,
        isUser = isUser,
        isStreaming = isStreaming,
        messageId = messageId,
        requestId = requestId,
        attemptId = attemptId,
        revision = revision,
        reasoningText = reasoningText,
        isThinkingActive = isThinkingActive,
        responseFormatVersion = responseFormatVersion
    )
    val parsedContent = presentation.parsedContent
    val rawText = presentation.displayText
    val displayText = remember(rawText, isUser, audioPath, documentName) {
        if (isUser && (!audioPath.isNullOrBlank() || !documentName.isNullOrBlank())) {
            rawText.lines().filterNot { line ->
                val trimmed = line.trim()
                trimmed.startsWith("🎧 Attached Audio:") ||
                trimmed.startsWith("📎 Attached File:") ||
                trimmed.startsWith("--- EXTRACTED ATTACHED FILE:")
            }.joinToString("\n").trim()
        } else {
            rawText
        }
    }
    val segments = if (isUser && (!audioPath.isNullOrBlank() || !documentName.isNullOrBlank())) {
        listOf(ModelAnswerSegment.Text(displayText))
    } else {
        presentation.segments
    }
    val showStreamingDots = presentation.showStreamingDots
    val hasTopImage = (resolvedBitmap != null && !resolvedBitmap.isRecycled) || !imagePath.isNullOrBlank()
    val hasTopAudio = isUser && !audioPath.isNullOrBlank()
    val hasTopDoc = isUser && !documentName.isNullOrBlank()
    val entryValue = entryProgress.value

    val ttsManager = remember { com.shounak.localmeshai.ai.tts.TinyVocaManager.getInstance(context) }
    val speechHighlightState by ttsManager.speechHighlightState.collectAsState()
    val appSettings = remember { com.shounak.localmeshai.utils.AppSettings.getInstance(context) }
    val appSettingsData by appSettings.settings.collectAsState()
    val activeSpeechHighlight = if (!isUser &&
        speechHighlightState?.messageId == messageId &&
        appSettingsData.enableVoiceLiveHighlight
    ) {
        speechHighlightState
    } else {
        null
    }
    val haptics = LocalHapticFeedback.current
    var showUserActions by remember(messageId) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .graphicsLayer {
                alpha = entryValue
                translationY = (1f - entryValue) * if (isUser) 24f else 16f
                translationX = (1f - entryValue) * if (isUser) 18f else -10f
                scaleX = 0.97f + entryValue * 0.03f
                scaleY = 0.97f + entryValue * 0.03f
                rotationZ = (1f - entryValue) * if (isUser) 0.85f else -0.6f
            },
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        val containerModifier = if (isUser) {
            val userShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
            val userColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
            Modifier
                .fillMaxWidth(0.85f)
                .glassEffect(
                    hazeState = hazeState,
                    shape = userShape,
                    blurRadius = 16.dp,
                    tintColor = userColor,
                    borderAlpha = 0.35f
                )
                .clip(userShape)
                .combinedClickable(
                    onClick = { showUserActions = !showUserActions },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        showUserActions = !showUserActions
                    }
                )
        } else {
            Modifier.fillMaxWidth()
        }
        val contentPaddingModifier = if (isUser) {
            Modifier.fillMaxWidth().padding(14.dp)
        } else {
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)
        }

        Box(modifier = containerModifier) {
            androidx.compose.runtime.CompositionLocalProvider(
                com.shounak.localmeshai.ui.components.LocalCurrentBubbleMessageId provides messageId
            ) {
            Column(
                modifier = contentPaddingModifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasTopImage) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.5f))
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { showFullImagePreview = true }
                    ) {
                        if (resolvedBitmap != null && !resolvedBitmap.isRecycled) Image(
                            bitmap = resolvedBitmap.asImageBitmap(),
                            contentDescription = if (isUser) "Query image. Tap to view full size" else "Generated image. Tap to view full size",
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 100.dp, max = 220.dp),
                            contentScale = ContentScale.Crop
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.60f),
                                modifier = Modifier.clickable {
                                    AttachmentViewerUtils.openImageInExternalViewer(context, resolvedBitmap, imagePath)
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.OpenExternal,
                                        contentDescription = "Open in external viewer",
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "Open",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = Color.White
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.60f),
                                modifier = Modifier.clickable { showFullImagePreview = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Fullscreen,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "Preview",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                    if (displayText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }

                if (isUser && !audioPath.isNullOrBlank()) {
                    AudioMessagePlayer(
                        audioPath = audioPath,
                        audioName = audioName,
                        initialDurationMs = audioDurationMs,
                        isUser = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (displayText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }

                if (isUser && !documentName.isNullOrBlank()) {
                    DocumentAttachmentCard(
                        documentName = documentName,
                        documentPath = documentPath,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (displayText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }

                if (!isUser && toolUses.isNotEmpty()) ToolUseChip(toolUses, messageId)
                if (!isUser && presentation.showThinking) {
                    ThinkingProcessCard(
                        thinkingText = presentation.reasoningText.orEmpty(),
                        isThinkingActive = presentation.parsedThinking.isThinkingActive,
                        messageId = messageId
                    )
                }

                if (!isUser && progress != null && displayText.isStreamingPlaceholderText()) {
                    com.shounak.localmeshai.ui.components.AnimatedInferenceStatusBanner(progress = progress)
                } else if (showStreamingDots) {
                    StreamingDotsIndicator(
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    val isStalePlaceholder = !isUser && !isStreaming && progress == null && displayText.isStreamingPlaceholderText()
                    if (!isUser && terminalStatus == RequestTerminalStatus.Stopped && (displayText.isBlank() || isStalePlaceholder)) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Stop,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Stopped before an answer was generated",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else if (!isStalePlaceholder) {
                        val segmentRanges = remember(displayText, segments) {
                            com.shounak.localmeshai.ui.components.computeSegmentRangesInDisplayText(displayText, segments)
                        }
                        val renderMessageContent: @Composable () -> Unit = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                segments.forEachIndexed { segIdx, segment ->
                                    when (segment) {
                                        is ModelAnswerSegment.Text -> {
                                            if (segment.text.isNotBlank() && (!segment.text.startsWith("⚠️ Error:") || errorMessage != null)) {
                                                com.shounak.localmeshai.ui.components.HighlightedMessageText(
                                                    text = segment.text.trim('\n'),
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    segmentRangeInDisplayText = segmentRanges.getOrElse(segIdx) { IntRange.EMPTY },
                                                    highlightState = activeSpeechHighlight
                                                )
                                            }
                                        }
                                        is ModelAnswerSegment.Code -> {
                                            CodeBlock(
                                                code = segment.code,
                                                language = segment.language,
                                                context = context,
                                                hazeState = hazeState
                                            )
                                        }
                                        is ModelAnswerSegment.DisplayMath -> {
                                            ModelMathCard(latex = segment.latex, hazeState = hazeState)
                                        }
                                        is ModelAnswerSegment.InlineMathListItem -> {
                                            InlineMathListItem(
                                                parts = segment.parts,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        SelectionContainer { renderMessageContent() }
                    }

                    if (!isUser) com.shounak.localmeshai.features.SourcePassagesButton(ragPassages, hazeState)
                    if (!isUser && ragSources.isNotEmpty() && ragPassages.isEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "📚 Sourced from ${ragSources.joinToString(", ")} ($ragChunkCount chunks, $ragTopMatchPct% match)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }

                    val hasError = !isUser && (errorMessage != null || displayText.startsWith("⚠️ Error:"))
                    if (hasError) {
                        val effectiveError = errorMessage ?: displayText
                        val isRecoverableNotice = com.shounak.localmeshai.utils.ErrorClassifier.isRecoverableInlineError(message = effectiveError)
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isRecoverableNotice) {
                                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                            },
                            border = BorderStroke(
                                0.8.dp,
                                if (isRecoverableNotice) {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = effectiveError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isRecoverableNotice) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    }
                                )
                                val showRepoReportAction = !isRecoverableNotice &&
                                    com.shounak.localmeshai.utils.ErrorClassifier.shouldAllowRepoReportForInlineError(effectiveError)
                                if (onRetry != null || showRepoReportAction) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (onRetry != null) {
                                            com.shounak.localmeshai.utils.SolusGlassFilledButton(
                                                onClick = onRetry,
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(30.dp)
                                            ) {
                                                Icon(
                                                    imageVector = AppIcons.Refresh,
                                                    contentDescription = "Retry",
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Retry", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        if (showRepoReportAction) {
                                            com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                                onClick = {
                                                    if (com.shounak.localmeshai.utils.ErrorClassifier.shouldAllowRepoReportForInlineError(effectiveError)) {
                                                        CrashReportManager.openNewIssue(
                                                            context = context,
                                                            title = "[Vision Model Inference Error] ${effectiveError.take(60)}",
                                                            body = "### Error Summary\n$effectiveError\n\n### Complete Device Specifications\n${DeviceUtils.formatFullDeviceDiagnostics(context)}"
                                                        )
                                                    }
                                                },
                                                accentColor = MaterialTheme.colorScheme.error,
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(30.dp)
                                            ) {
                                                Icon(AppIcons.Bug, contentDescription = null, modifier = Modifier.size(13.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Report Crash to Repo", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }


        }
        if (isUser) {
            com.shounak.localmeshai.features.UserMessageActionRow(
                text = text,
                visible = showUserActions,
                hazeState = hazeState,
                onEdit = onEditPrompt,
                onDismiss = { showUserActions = false },
                modifier = Modifier.fillMaxWidth(0.85f)
            )
        } else {
            val showAssistantActions = !isStreaming &&
                progress == null &&
                (terminalStatus == RequestTerminalStatus.Completed || terminalStatus == RequestTerminalStatus.Stopped)
            if (showAssistantActions) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.Start)
                ) {
                    com.shounak.localmeshai.features.MessageRevisionActions(text, onEditPrompt, onRegenerate, hazeState)
                    val ttsManager = remember { com.shounak.localmeshai.ai.tts.TinyVocaManager.getInstance(context) }
                    val isSpeaking by ttsManager.isSpeaking.collectAsState()
                    val isInitializingTts by ttsManager.isInitializing.collectAsState()
                    val initializingTargetId by ttsManager.initializingTargetId.collectAsState()
                    val ttsDownloaded by ttsManager.isModelDownloaded.collectAsState()
                    val ttsVoiceRevision by com.shounak.localmeshai.ai.voice.VoiceModelCatalog.revision.collectAsState()
                    val isModelDownloaded = remember(ttsDownloaded, ttsVoiceRevision) { ttsManager.isSpeechAvailableNow() }
                    val speakingId by ttsManager.currentSpeakingId.collectAsState()
                    val isThisSpeaking = isSpeaking && speakingId == messageId
                    val isThisLoadingTts = isInitializingTts && initializingTargetId == messageId
                    val appSettings = remember { com.shounak.localmeshai.utils.AppSettings.getInstance(context) }
                    val currentSettings by appSettings.settings.collectAsState()

                    if (isThisLoadingTts) {
                        LiquidGlassButton(
                            onClick = { ttsManager.stop() },
                            hazeState = hazeState,
                            modifier = Modifier.size(34.dp),
                            shape = RoundedCornerShape(17.dp),
                            tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        MessageToolButton(
                            icon = if (isThisSpeaking) AppIcons.Stop else AppIcons.Speak,
                            contentDescription = when {
                                isThisSpeaking -> "Stop reading"
                                !isModelDownloaded -> "Download a read-aloud voice in Voice settings"
                                else -> "Read aloud"
                            },
                            hazeState = hazeState,
                            enabled = isModelDownloaded || isThisSpeaking,
                            tintColor = if (isThisSpeaking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            onClick = {
                                if (isThisSpeaking) {
                                    ttsManager.stop()
                                } else if (isModelDownloaded) {
                                    ttsManager.speak(
                                        text = displayText.ifBlank { text },
                                        id = messageId,
                                        voice = currentSettings.ttsVoice,
                                        speed = currentSettings.ttsSpeed
                                    )
                                }
                            }
                        )
                    }
                    MessageToolButton(
                        icon = AppIcons.Fullscreen,
                        contentDescription = "Fullscreen message",
                        hazeState = hazeState,
                        tintColor = MaterialTheme.colorScheme.primary,
                        onClick = onFullscreenClick,
                    )
                    MessageToolButton(
                        icon = AppIcons.Copy,
                        contentDescription = "Copy message",
                        hazeState = hazeState,
                        tintColor = MaterialTheme.colorScheme.primary,
                        onClick = {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("message", ModelOutputSanitizer.clean(text)))
                        }
                    )
                    com.shounak.localmeshai.features.MessageModelInfoButton(
                        modelName = modelName,
                        hazeState = hazeState
                    )
                }
            }
        }
    }

    if (showFullImagePreview && resolvedBitmap != null) {
        ImagePreviewModal(
            bitmap = resolvedBitmap,
            imagePath = imagePath,
            onDismiss = { showFullImagePreview = false }
        )
    }
}

data class CameraCaptureRequest(
    val file: java.io.File,
    val uri: Uri,
    val lease: AutoCloseable
)

fun createCameraCaptureRequest(context: android.content.Context): CameraCaptureRequest {
    pruneCameraInputCache(context)
    val cacheDir = context.cacheDir.resolve("camera_inputs").apply { mkdirs() }
    val file = java.io.File.createTempFile("tmp_camera_", ".jpg", cacheDir)
    val lease = com.shounak.localmeshai.utils.ActiveInputFiles.protect(file)
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context,
        "${com.shounak.localmeshai.BuildConfig.APPLICATION_ID}.fileprovider",
        file
    )
    return CameraCaptureRequest(file, uri, lease)
}

fun getTempImageUri(context: android.content.Context): Uri {
    return createCameraCaptureRequest(context).uri
}

fun pruneCameraInputCache(context: android.content.Context, now: Long = System.currentTimeMillis()) {
    val dir = context.cacheDir.resolve("camera_inputs")
    if (!dir.exists()) return
    val expiry = 24L * 60L * 60L * 1000L
    dir.listFiles()?.filter { it.isFile }?.forEach { file ->
        if (now - file.lastModified() > expiry) {
            try {
                com.shounak.localmeshai.utils.ActiveInputFiles.deleteIfUnreferenced(file)
            } catch (_: Throwable) {
            }
        }
    }
}

fun getFileName(context: android.content.Context, uri: Uri): String {
    var result: String? = null
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        try {
            if (cursor != null && cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index != -1) {
                    result = cursor.getString(index)
                }
            }
        } finally {
            cursor?.close()
        }
    }
    if (result == null) {
        result = uri.path
        val cut = result?.lastIndexOf('/') ?: -1
        if (cut != -1) {
            result = result?.substring(cut + 1)
        }
    }
    return result ?: "document"
}
