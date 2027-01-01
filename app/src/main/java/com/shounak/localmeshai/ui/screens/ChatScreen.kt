package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons
import androidx.compose.foundation.layout.systemBarsPadding

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import com.shounak.localmeshai.ai.RequestProgress
import com.shounak.localmeshai.ai.ModelLoadState
import com.shounak.localmeshai.ai.ModelLoadStage
import com.shounak.localmeshai.ui.models.rememberMessagePresentation
import com.shounak.localmeshai.models.ModelValidationState
import com.shounak.localmeshai.models.ModelCapabilitySnapshot
import com.shounak.localmeshai.models.state.InferenceSessionState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.onSizeChanged
import com.shounak.localmeshai.models.ModelCapabilityPolicy
import com.shounak.localmeshai.utils.InitCrashGuard
import com.shounak.localmeshai.utils.ThinkingModeConfig

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.OutlinedButton
import com.shounak.localmeshai.ai.RequestTerminalStatus
import com.shounak.localmeshai.utils.CrashReportManager
import com.shounak.localmeshai.utils.glassmorphic
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.GlassDropdownMenu
import com.shounak.localmeshai.utils.liquidGlassTap
import com.shounak.localmeshai.utils.bouncyFocusPop
import androidx.lifecycle.repeatOnLifecycle
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.StatusBarProgressiveBlur
import com.shounak.localmeshai.utils.ModelOutputSanitizer
import com.shounak.localmeshai.utils.ModelAnswerFormatter
import com.shounak.localmeshai.utils.ModelAnswerSegment
import com.shounak.localmeshai.utils.ThinkingTextUtils
import com.shounak.localmeshai.ui.components.ModelMathCard
import com.shounak.localmeshai.ui.components.InlineMathListItem
import com.shounak.localmeshai.ui.components.InferenceTelemetryBar
import com.shounak.localmeshai.ui.components.InteractiveStarterPrompts
import com.shounak.localmeshai.ui.components.ModelInitializingInteractiveState
import com.shounak.localmeshai.ui.components.VisionInteractiveEmptyState
import com.shounak.localmeshai.ui.theme.ModelTheme
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.animatedGlassHalo
import com.shounak.localmeshai.utils.fluidReveal
import com.shounak.localmeshai.utils.jellyOnTouch
import com.shounak.localmeshai.utils.AudioUtils
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.shape.CircleShape
import kotlin.math.pow
import kotlin.math.roundToInt
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.lerp
import com.shounak.localmeshai.utils.ChatDateFormatter
import com.shounak.localmeshai.ui.components.AudioMessagePlayer
import com.shounak.localmeshai.utils.AttachmentViewerUtils
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelType
import androidx.compose.ui.text.font.FontFamily
import com.shounak.localmeshai.ui.viewmodels.ChatMessage
import com.shounak.localmeshai.ui.viewmodels.ChatSession
import com.shounak.localmeshai.ui.viewmodels.ChatViewModel
import com.shounak.localmeshai.ui.viewmodels.MainViewModel
import com.shounak.localmeshai.ui.viewmodels.VisionChatMessage
import com.shounak.localmeshai.ui.viewmodels.VisionChatSession
import com.shounak.localmeshai.ui.viewmodels.VisionViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class HistorySessionType {
    Text,
    Vision
}

@Composable
private fun String.toAsteriskEmphasisText(): androidx.compose.ui.text.AnnotatedString {
    val context = androidx.compose.ui.platform.LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    return remember(this, primary, onSurface) {
        com.shounak.localmeshai.ui.components.formatInlineMarkdown(
            raw = this,
            primaryColor = primary,
            defaultColor = onSurface,
            onOpenUrl = { url -> com.shounak.localmeshai.ui.components.openReleaseNotesUrl(context, url) }
        )
    }
}

private fun String.normalizeModelAnswerText(): String {
    // Do not globally decode literal \n/\r/\t sequences here: LaTeX commands
    // such as \times, \neq and \rho begin with those characters and were being
    // corrupted before the math formatter could see them.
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    chatViewModel: ChatViewModel = viewModel(),
    visionViewModel: VisionViewModel = viewModel(),
    mainViewModel: MainViewModel = viewModel(),
    hazeState: HazeState,
    bottomContentInset: androidx.compose.ui.unit.Dp = 0.dp,
    retainedScrollController: com.shounak.localmeshai.ui.models.ChatScrollController? = null,
    openHistoryNonce: Int = 0,
    onHistoryOpened: () -> Unit = {},
    onGoToModels: (() -> Unit)? = null
) {
    var selectedBitmap by chatViewModel.composerAttachments.bitmap
    var selectedFileUri by chatViewModel.composerAttachments.fileUri
    var selectedFileName by chatViewModel.composerAttachments.fileName
    var selectedAudioUri by chatViewModel.composerAttachments.audioUri
    var selectedAudioName by chatViewModel.composerAttachments.audioName
    var selectedAudioBytes by chatViewModel.composerAttachments.audioBytes
    var isRecordingAudio by remember { mutableStateOf(false) }
    var isRecordingPaused by remember { mutableStateOf(false) }
    var recordingJob by remember { mutableStateOf<Job?>(null) }
    var recordingController by remember { mutableStateOf<MicRecordingController?>(null) }
    var recordingLoudnessHistory by remember { mutableStateOf(List(32) { 0.08f }) }
    var isDecodingAudioFile by remember { mutableStateOf(false) }
    var recordingInputLevel by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var recordingSpeechActivity by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var recordingElapsedMs by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var cameraTempFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(openHistoryNonce) {
        if (openHistoryNonce > 0) {
            showHistory = true
            onHistoryOpened()
        }
    }

    val pendingWorkflowLaunch by mainViewModel.pendingWorkflowLaunch.collectAsState()
    val workflowContext = LocalContext.current
    LaunchedEffect(pendingWorkflowLaunch?.id) {
        val launch = pendingWorkflowLaunch ?: return@LaunchedEffect
        chatViewModel.setDraftText(launch.prompt)
        mainViewModel.consumePendingWorkflowLaunch(launch.id)
        android.widget.Toast.makeText(
            workflowContext,
            "Loaded \"${launch.title}\" — review & send",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    LaunchedEffect(showHistory) {
        if (showHistory) {
            keyboardController?.hide()
            focusManager.clearFocus()
        }
    }
    var showKnowledgeBase by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    val appSettingsData by mainViewModel.appSettingsData.collectAsState()
    var fullscreenMessageIndex by remember { mutableStateOf<Int?>(null) }
    var fullscreenVisionMessageIndex by remember { mutableStateOf<Int?>(null) }
    var fullscreenGeneratedImageMessage by remember { mutableStateOf<com.shounak.localmeshai.ui.viewmodels.ChatMessage?>(null) }
    val imageGenerationState by chatViewModel.imageGenerationState.collectAsState()
    ImageGenerationWakeEffect(isGeneratingImage = imageGenerationState.isActive)
    val modelsSnapshot = mainViewModel.availableModels.toList()
    val installedT2iModels by produceState(initialValue = emptyList<com.shounak.localmeshai.ai.image.InstalledOnnxT2iModel>(), keys = arrayOf(modelsSnapshot)) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shounak.localmeshai.ai.image.OnnxT2iCatalog.findInstalledModels(modelsSnapshot)
        }
    }
    val modelLoadState by chatViewModel.modelLoadState.collectAsState()
    val chatSessionState by chatViewModel.sessionState.collectAsState()
    val visionSessionState by visionViewModel.sessionState.collectAsState()
    val isInitializing by chatViewModel.isInitializing.collectAsState()
    val isGenerating by chatViewModel.isGenerating.collectAsState()
    val isDeletingTextHistory by chatViewModel.isDeletingHistory.collectAsState()
    val isDeletingVisionHistory by visionViewModel.isDeletingHistory.collectAsState()
    val isChatStopping by chatViewModel.isStopping.collectAsState()
    val isModelReady by chatViewModel.isModelReady.collectAsState()
    val thinkingMode by chatViewModel.thinkingMode.collectAsState()
    val temporaryText by chatViewModel.temporaryChat.collectAsState()
    val temporaryVision by visionViewModel.temporaryChat.collectAsState()
    val workspacePreferences = com.shounak.localmeshai.features.WorkspacePreferences.get(LocalContext.current)
    val workspaceRevision by workspacePreferences.revision.collectAsState()
    val textState by chatViewModel.draftText.collectAsState()
    val error by chatViewModel.error.collectAsState()
    val currentSessionId by chatViewModel.currentSessionId.collectAsState()
    val pendingSessionId by chatViewModel.pendingSessionId.collectAsState()
    val chatTokensPerSecond by chatViewModel.tokensPerSecond.collectAsState()
    val chatLastInferenceMs by chatViewModel.lastInferenceTime.collectAsState()
    val chatActiveBackend by chatViewModel.activeBackend.collectAsState()
    val visionTokensPerSecond by visionViewModel.tokensPerSecond.collectAsState()
    val visionLastInferenceMs by visionViewModel.lastInferenceTime.collectAsState()
    val visionActiveBackend by visionViewModel.activeBackend.collectAsState()
    val selectedTextModelPath by mainViewModel.selectedTextModelPath.collectAsState()
    val selectedVisionModelPath by mainViewModel.selectedVisionModelPath.collectAsState()
    val visionCurrentSessionId by visionViewModel.currentSessionId.collectAsState()
    val isVisionInitializing by visionViewModel.isInitializing.collectAsState()
    val isVisionAnalyzing by visionViewModel.isAnalyzing.collectAsState()
    val isVisionStopping by visionViewModel.isStopping.collectAsState()
    val isVisionModelReady by visionViewModel.isModelReady.collectAsState()
    val visionError by visionViewModel.error.collectAsState()
    var activeHistoryChatType by rememberSaveable { mutableStateOf<HistorySessionType?>(null) }
    val selectedModelPath = when (activeHistoryChatType) {
        HistorySessionType.Vision -> selectedVisionModelPath ?: selectedTextModelPath
        HistorySessionType.Text -> selectedTextModelPath ?: selectedVisionModelPath
        null -> selectedTextModelPath ?: selectedVisionModelPath
    }
    val listState = retainedScrollController?.listState ?: rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val bonsaiGenerator = remember(context) { com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator.getInstance(context) }
    val bonsaiHdRevision by bonsaiGenerator.hdRevision.collectAsState()
    val installedBonsaiModels by produceState(initialValue = emptyList<com.shounak.localmeshai.ai.image.bonsai.InstalledBonsaiModel>(), keys = arrayOf(modelsSnapshot, bonsaiHdRevision)) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.findInstalledModels(modelsSnapshot)
        }
    }
    val installedSdModels by produceState(initialValue = emptyList<com.shounak.localmeshai.ai.image.InstalledSdGgufModel>(), keys = arrayOf(modelsSnapshot)) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shounak.localmeshai.ai.image.StableDiffusionCatalog.findInstalledModels(modelsSnapshot)
        }
    }

    LaunchedEffect(Unit) {
        launch {
            chatViewModel.memoryFeedbackEvent.collect { feedback ->
                android.widget.Toast.makeText(context, "🧠 $feedback", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        launch {
            visionViewModel.memoryFeedbackEvent.collect { feedback ->
                android.widget.Toast.makeText(context, "🧠 $feedback", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    val isKeyboardOpen = WindowInsets.isImeVisible
    val isLocalCatalogReady by mainViewModel.isLocalCatalogReady.collectAsState()
    val validationStates by mainViewModel.modelValidationStates.collectAsState()
    val chatRuntimeCapabilities by chatViewModel.runtimeCapabilities.collectAsState()
    val visionRuntimeCapabilities by visionViewModel.runtimeCapabilities.collectAsState()
    val downloadedChatModels = mainViewModel.availableModels.filter {
        it.type in listOf(ModelType.Text, ModelType.Vision) &&
            (it.localPath != null || it.bundle != null) &&
            it.status in listOf(ModelStatus.Available, ModelStatus.Blocked, ModelStatus.Failed)
    }
    val selectedModel = selectedModelPath?.let { path ->
        mainViewModel.availableModels.firstOrNull { it.id == path || it.localPath == path }
    }
    val selectedT2iModel by produceState<com.shounak.localmeshai.ai.image.InstalledOnnxT2iModel?>(
        initialValue = null,
        keys = arrayOf(selectedModel, selectedModelPath, installedT2iModels)
    ) {
        val model = selectedModel
        if (model == null || !com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(model)) {
            value = null
            return@produceState
        }
        val cached = installedT2iModels.firstOrNull {
            it.id == model.id || (model.localPath != null && it.onnxFile.absolutePath == model.localPath)
        }
        if (cached != null) {
            value = cached
        } else {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.shounak.localmeshai.ai.image.OnnxT2iCatalog.resolveInstalled(model)
            }
        }
    }
    val selectedBonsaiModel by produceState<com.shounak.localmeshai.ai.image.bonsai.InstalledBonsaiModel?>(
        initialValue = null,
        keys = arrayOf(selectedModel, selectedModelPath, installedBonsaiModels, bonsaiHdRevision)
    ) {
        val model = selectedModel
        if (model == null || !com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(model)) {
            value = null
            return@produceState
        }
        val cached = installedBonsaiModels.firstOrNull { it.id == model.id }
        value = cached ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.resolveInstalled(model)
        }
    }
    val selectedSdModel by produceState<com.shounak.localmeshai.ai.image.InstalledSdGgufModel?>(
        initialValue = null,
        keys = arrayOf(selectedModel, selectedModelPath, installedSdModels)
    ) {
        val model = selectedModel
        if (model == null || !com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(model)) {
            value = null
            return@produceState
        }
        val cached = installedSdModels.firstOrNull { it.id == model.id }
        value = cached ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shounak.localmeshai.ai.image.StableDiffusionCatalog.resolveInstalled(model)
        }
    }
    val selectedUnsafeOverride = selectedModel?.id?.let { modelId ->
        mainViewModel.unsafeInitOverrideIds.contains(modelId) || InitCrashGuard.hasSuccessfulRetry(context, modelId)
    } == true
    val selectedRetryRevision = selectedModel?.id?.let { mainViewModel.modelRetryRevisions[it] } ?: 0
    val selectedSupportsAttachments = when (activeHistoryChatType) {
        HistorySessionType.Text -> false
        HistorySessionType.Vision -> true
        else -> selectedVisionModelPath != null || selectedModel?.isMultimodal == true
    }
    val selectedVisionModelSupportsFiles = selectedVisionModelPath?.let { path ->
        path.endsWith(".task", ignoreCase = true) || path.endsWith(".litertlm", ignoreCase = true) || path.endsWith(".gguf", ignoreCase = true)
    } ?: false
    val selectedRevision = selectedModel?.let { ModelCapabilitySnapshot.revision(it.bundle, selectedModelPath.orEmpty()) }
    val matchingVisionSnapshot = visionRuntimeCapabilities
        ?.takeIf { selectedModel != null && it.modelId == selectedModel.id && it.artifactRevision == selectedRevision }
    val matchingChatSnapshot = chatRuntimeCapabilities
        ?.takeIf { selectedModel != null && it.modelId == selectedModel.id && it.artifactRevision == selectedRevision }
    val runtimeSnapshot = if (selectedSupportsAttachments) {
        matchingVisionSnapshot ?: matchingChatSnapshot
    } else {
        matchingChatSnapshot ?: matchingVisionSnapshot
    }
    val selectedDeclaredVision = selectedModel?.supportsVision == true
    val selectedDeclaredAudio = selectedModel?.supportsAudio == true
    val selectedSupportsVision = runtimeSnapshot?.capabilities?.supportsVision == true
    val selectedSupportsAudio = runtimeSnapshot?.capabilities?.supportsAudio == true
    val isCurrentModelReady = if (selectedSupportsAttachments) isVisionModelReady else isModelReady
    val composerChatTemplate = if (isCurrentModelReady) runtimeSnapshot?.capabilities?.chatTemplate else selectedModel?.chatTemplate
    val selectedThinkingAvailable = ThinkingModeConfig.isToggleAvailableForTemplate(composerChatTemplate)
    val isCurrentModelResponding = if (selectedSupportsAttachments) {
        isVisionAnalyzing || isVisionStopping
    } else {
        isGenerating
    }
    val isCurrentModelBusy = if (selectedSupportsAttachments) {
        isVisionInitializing || isVisionAnalyzing || isVisionStopping
    } else {
        isInitializing || isGenerating || modelLoadState is ModelLoadState.Loading || modelLoadState is ModelLoadState.Stopping || modelLoadState is ModelLoadState.ShutdownStalled
    }
    val hasVisionAttachment = (selectedBitmap != null && selectedBitmap?.isRecycled == false) ||
        selectedFileUri != null ||
        selectedAudioUri != null ||
        selectedAudioBytes?.isNotEmpty() == true
    val canEditDraft = !isVisionStopping
    val textMessages = chatViewModel.messages
    val visionMessages = visionViewModel.messages
    val textSourceIds by remember(textMessages) { derivedStateOf {
        com.shounak.localmeshai.rag.ChatDocumentScope.ids(textMessages.map { it.isUser to it.ragDocumentId })
    } }
    val visionSourceIds by remember(visionMessages) { derivedStateOf {
        com.shounak.localmeshai.rag.ChatDocumentScope.ids(visionMessages.map { it.isUser to it.ragDocumentId })
    } }
    val effectiveSupportsAttachments = when {
        activeHistoryChatType == HistorySessionType.Vision -> true
        activeHistoryChatType == HistorySessionType.Text -> false
        selectedModel?.isMultimodal == true || selectedSupportsVision || selectedSupportsAudio -> true
        selectedModel != null && !selectedModel.isMultimodal -> false
        else -> visionMessages.isNotEmpty() && textMessages.isEmpty()
    }
    val hasTextHistory = textMessages.isNotEmpty() || chatViewModel.chatSessions.isNotEmpty()
    val hasVisionHistory = visionMessages.isNotEmpty() || visionViewModel.imageChatSessions.isNotEmpty()
    val activeMessageCount = if (effectiveSupportsAttachments) visionMessages.size else textMessages.size
    val activeError = if (effectiveSupportsAttachments) visionError else error
    val pendingTextLibraryDocument by chatViewModel.pendingLibraryDocument.collectAsState()
    val pendingVisionLibraryDocument by visionViewModel.pendingLibraryDocument.collectAsState()
    val pendingLibraryDocument = if (effectiveSupportsAttachments) pendingVisionLibraryDocument else pendingTextLibraryDocument
    val audioRecordLimitMs = 30_000L

    LaunchedEffect(temporaryVision, effectiveSupportsAttachments) {
        chatViewModel.setExternalTemporaryDraftMode(effectiveSupportsAttachments && temporaryVision)
    }

    DisposableEffect(context, visionViewModel) {
        val lifecycleOwner = context.findLifecycleOwner()
        if (lifecycleOwner == null) {
            onDispose {
                visionViewModel.flushVisibleConversation()
                chatViewModel.flushDraft()
            }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                    visionViewModel.flushVisibleConversation()
                    chatViewModel.flushDraft()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                visionViewModel.flushVisibleConversation()
                chatViewModel.flushDraft()
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            try {
                val bmp = loadBitmap(context, uri)
                withContext(Dispatchers.Main) {
                    selectedBitmap = bmp
                    selectedFileUri = null
                    selectedFileName = null
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    chatViewModel.setDraftText(textState.ifBlank { "Failed to load image: ${e.message ?: "corrupted or unsupported format"}" })
                }
            }
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        selectedFileUri = uri
        selectedFileName = getFileName(context, uri)
        selectedBitmap = null
    }
    val audioFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            isDecodingAudioFile = true
            try {
                val decoded = AudioUtils.decodeAudioToPcm16Wav(context, uri, maxDurationMs = audioRecordLimitMs, rejectLongInput = true)
                selectedAudioUri = decoded.cacheUri
                selectedAudioBytes = decoded.wavBytes
                selectedAudioName = decoded.label
                selectedBitmap = null
                selectedFileUri = null
                selectedFileName = null
            } catch (e: Throwable) {
                android.util.Log.e("ChatScreen", "Failed to decode audio file", e)
                Toast.makeText(context, "Could not process audio: ${e.localizedMessage ?: "unsupported format"}", Toast.LENGTH_LONG).show()
            } finally {
                isDecodingAudioFile = false
            }
        }
    }
    var isIngestingDocument by remember { mutableStateOf(false) }
    DisposableEffect(selectedAudioUri) {
        val file = selectedAudioUri?.takeIf { it.scheme == "file" }?.path?.let(::File)
        val lease = file?.let(com.shounak.localmeshai.utils.ActiveInputFiles::protect)
        onDispose { lease?.close() }
    }
    LaunchedEffect(selectedBitmap, selectedSupportsAttachments) {
        visionViewModel.stageImageAttachment(selectedBitmap.takeIf { selectedSupportsAttachments })
    }

    LaunchedEffect(selectedFileUri, selectedFileName, selectedSupportsAttachments) {
        val uri = selectedFileUri
        if (uri == null) {
            chatViewModel.cancelStagedDocument()
            visionViewModel.cancelStagedDocument()
        } else if (selectedSupportsAttachments) {
            chatViewModel.cancelStagedDocument()
            visionViewModel.stageDocumentAttachment(uri, selectedFileName ?: "document")
        } else {
            visionViewModel.cancelStagedDocument()
            chatViewModel.stageDocumentAttachment(uri, selectedFileName ?: "document")
        }
    }

    var attachmentMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var isFindInChatOpen by rememberSaveable { mutableStateOf(false) }
    var findInChatQuery by rememberSaveable { mutableStateOf("") }
    var activeFindMatchIdx by rememberSaveable { mutableStateOf(0) }
    var showDeleteCurrentChatConfirm by rememberSaveable { mutableStateOf(false) }
    var activeShareSnapshot by remember { mutableStateOf<com.shounak.localmeshai.features.ShareableChatSnapshot?>(null) }
    var pendingImportPayload by remember { mutableStateOf<com.shounak.localmeshai.data.SharedChatPayload?>(null) }
    val pendingSharedChat by mainViewModel.pendingSharedChat.collectAsState()

    fun openTextSessionFromUi(sessionId: String) {
        attachmentMenuExpanded = false
        isFindInChatOpen = false
        findInChatQuery = ""
        activeFindMatchIdx = 0
        chatViewModel.setExternalTemporaryDraftMode(false)
        if (!chatViewModel.selectChatSession(sessionId)) return
        com.shounak.localmeshai.ai.tts.TinyVocaManager.stopIfInitialized("text_chat_switched")
        activeHistoryChatType = HistorySessionType.Text
        selectedBitmap = null
        selectedFileUri = null
        selectedFileName = null
        selectedAudioUri = null
        selectedAudioName = null
        selectedAudioBytes = null
        if (selectedModel?.isMultimodal == true) {
            val preferredTextModel = downloadedChatModels.firstOrNull { !it.isMultimodal && it.status == ModelStatus.Available }
            preferredTextModel?.let { model ->
                mainViewModel.selectTextModel(model.localPath ?: model.id)
            }
        }
        showHistory = false
    }

    fun openVisionSessionFromUi(sessionId: String) {
        attachmentMenuExpanded = false
        isFindInChatOpen = false
        findInChatQuery = ""
        activeFindMatchIdx = 0
        if (visionViewModel.selectChatSession(sessionId) == null) return
        com.shounak.localmeshai.ai.tts.TinyVocaManager.stopIfInitialized("vision_chat_switched")
        chatViewModel.setExternalTemporaryDraftMode(visionViewModel.temporaryChat.value)
        activeHistoryChatType = HistorySessionType.Vision
        chatViewModel.selectDraftContext("vision:$sessionId")
        selectedBitmap = null
        selectedFileUri = null
        selectedFileName = null
        selectedAudioUri = null
        selectedAudioName = null
        selectedAudioBytes = null
        if (selectedModel?.isMultimodal != true) {
            val preferredVisionModel = downloadedChatModels.firstOrNull { it.isMultimodal && it.status == ModelStatus.Available }
            preferredVisionModel?.let { model ->
                mainViewModel.selectVisionModel(model.localPath ?: model.id)
            }
        }
        showHistory = false
    }

    val startupCoordinator = remember(context) { com.shounak.localmeshai.data.StartupCoordinator.getInstance(context) }
    val chatStoreState by startupCoordinator.chatStoreState.collectAsState()
    val visionStoreState by startupCoordinator.visionStoreState.collectAsState()
    var attemptedDraftRestore by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(chatStoreState, visionStoreState) {
        if (attemptedDraftRestore) return@LaunchedEffect
        if (chatStoreState is com.shounak.localmeshai.data.StoreLoadState.Loading ||
            visionStoreState is com.shounak.localmeshai.data.StoreLoadState.Loading) {
            return@LaunchedEffect
        }
        attemptedDraftRestore = true
        val target = chatViewModel.takePendingLaunchDraftTarget() ?: return@LaunchedEffect
        val alreadyInChat = pendingSharedChat != null ||
            activeHistoryChatType != null ||
            currentSessionId != null ||
            pendingSessionId != null ||
            visionCurrentSessionId != null ||
            textMessages.isNotEmpty() ||
            visionMessages.isNotEmpty()
        if (alreadyInChat) return@LaunchedEffect
        if (target.startsWith("vision:")) {
            val visionId = target.removePrefix("vision:")
            if (visionViewModel.imageChatSessions.any { it.id == visionId }) {
                openVisionSessionFromUi(visionId)
            } else {
                chatViewModel.clearDraftContextIfActive(target)
                chatViewModel.clearSessionDraft(target)
            }
        } else {
            if (chatViewModel.chatSessions.any { it.id == target }) {
                openTextSessionFromUi(target)
            } else {
                chatViewModel.clearDraftContextIfActive(target)
                chatViewModel.clearSessionDraft(target)
            }
        }
    }

    LaunchedEffect(pendingSharedChat) {
        val incoming = pendingSharedChat ?: return@LaunchedEffect
        when (val decision = com.shounak.localmeshai.data.ChatShareRouter.route(
            payload = incoming,
            textSessions = chatViewModel.chatSessions,
            visionSessions = visionViewModel.imageChatSessions
        )) {
            is com.shounak.localmeshai.data.ChatShareRouteDecision.OpenExisting -> {
                if (decision.kind == com.shounak.localmeshai.data.ChatKind.Text) {
                    openTextSessionFromUi(decision.sessionId)
                } else {
                    openVisionSessionFromUi(decision.sessionId)
                }
                Toast.makeText(context, "Opened existing local chat", Toast.LENGTH_SHORT).show()
            }
            is com.shounak.localmeshai.data.ChatShareRouteDecision.PromptImport -> {
                pendingImportPayload = decision.payload
            }
        }
        mainViewModel.consumePendingSharedChat()
    }
    val composerCoordsHolder = remember {
        object {
            var root: LayoutCoordinates? = null
            var card: LayoutCoordinates? = null
            var tray: LayoutCoordinates? = null
            var bounds: Rect = Rect.Zero
            var trayBounds: Rect = Rect.Zero
        }
    }

    fun updateComposerBounds() {
        val root = composerCoordsHolder.root
        val card = composerCoordsHolder.card
        if (root != null && card != null && root.isAttached && card.isAttached) {
            composerCoordsHolder.bounds = root.localBoundingBoxOf(card)
        }
        // The attachment tray floats above the card, so press/drag gestures that start inside it
        // must be treated as "inside the composer" and never dismiss the menu.
        val tray = composerCoordsHolder.tray
        composerCoordsHolder.trayBounds = if (root != null && tray != null && root.isAttached && tray.isAttached) {
            root.localBoundingBoxOf(tray)
        } else {
            Rect.Zero
        }
    }

    BackHandler(enabled = attachmentMenuExpanded) {
        attachmentMenuExpanded = false
    }
    fun resetRecordingMeters() {
        recordingInputLevel = 0f
        recordingSpeechActivity = 0f
        recordingElapsedMs = 0L
        recordingLoudnessHistory = List(32) { 0.08f }
        recordingController = null
    }

    fun cancelMicRecording() {
        recordingController?.cancel()
        recordingJob?.cancel()
        recordingJob = null
        isRecordingAudio = false
        isRecordingPaused = false
        resetRecordingMeters()
    }

    /** Starts an empty chat and discards the composer's unsent media, including temp recordings and photos. */
    fun startFreshChat() {
        cancelMicRecording()
        com.shounak.localmeshai.ai.tts.TinyVocaManager.stopIfInitialized("new_chat")
        attachmentMenuExpanded = false
        isFindInChatOpen = false
        findInChatQuery = ""
        activeFindMatchIdx = 0
        activeHistoryChatType = null
        visionViewModel.startNewChat()
        chatViewModel.startNewChat()
        selectedBitmap = null
        selectedFileUri = null
        selectedFileName = null
        selectedAudioUri?.path?.let { p ->
            val f = File(p)
            if (f.exists() && f.parentFile?.name == "multimodal_inputs") {
                try { f.delete() } catch (_: Throwable) {}
            }
        }
        selectedAudioUri = null
        selectedAudioName = null
        selectedAudioBytes = null
        cameraTempFilePath?.let { path ->
            val file = File(path)
            com.shounak.localmeshai.utils.ActiveInputFiles.release(file)
            file.delete()
            cameraTempFilePath = null
        }
    }

    val onSelectModelAction: (ModelInfo) -> Unit = { model ->
        attachmentMenuExpanded = false
        val isAlreadySelected = selectedModelPath != null &&
            (model.id == selectedModelPath || model.localPath == selectedModelPath)
        val isAlreadyInitializedOrBusy = isAlreadySelected &&
            (isCurrentModelReady || isCurrentModelBusy)
        if (isAlreadyInitializedOrBusy) {
            if (isCurrentModelResponding) {
                Toast.makeText(context, "Stop generating before uninitialising the model", Toast.LENGTH_SHORT).show()
            } else {
                mainViewModel.unloadModel(model.id)
                selectedBitmap = null
                selectedFileUri = null
                selectedFileName = null
                selectedAudioUri = null
                selectedAudioName = null
                selectedAudioBytes = null
            }
        } else {
            val isVisionTarget = model.isMultimodal
            activeHistoryChatType = null
            val target = model.localPath ?: model.id
            if (isVisionTarget) {
                mainViewModel.selectVisionModel(target)
                visionViewModel.automaticModelSelection.clear()
                // If the same model is already selected (e.g. after auto-unload or an error),
                // selectedVisionModelPath will not change so LaunchedEffect will not re-fire; init once directly.
                if (isAlreadySelected && !isVisionModelReady) {
                    mainViewModel.confirmOrRunInitWithRamCheck(model) {
                        val unsafeOverride = mainViewModel.unsafeInitOverrideIds.contains(model.id) || InitCrashGuard.hasSuccessfulRetry(context, model.id)
                        visionViewModel.initModel(
                            path = target,
                            modelId = model.id,
                            modelName = model.name,
                            modelSize = model.size,
                            contextWindowTokens = model.effectiveContextWindowTokens,
                            supportsAudioInput = model.supportsAudio,
                            allowUnsafeOverride = unsafeOverride,
                            forceReload = true,
                            bundle = model.bundle
                        )
                    }
                }
            } else {
                mainViewModel.selectTextModel(target)
                chatViewModel.automaticModelSelection.clear()
                // When switching to a new model (!isAlreadySelected), LaunchedEffect(visibleTextModelPath, ...)
                // fires once cleanly on the next frame; only init directly when re-tapping an unloaded selected model.
                if (isAlreadySelected && !isModelReady) {
                    mainViewModel.confirmOrRunInitWithRamCheck(model) {
                        val unsafeOverride = mainViewModel.unsafeInitOverrideIds.contains(model.id) || InitCrashGuard.hasSuccessfulRetry(context, model.id)
                        chatViewModel.initModel(
                            path = target,
                            modelId = model.id,
                            modelName = model.name,
                            modelSize = model.size,
                            contextWindowTokens = model.effectiveContextWindowTokens,
                            allowUnsafeOverride = unsafeOverride,
                            bundle = model.bundle,
                            deferLoad = false,
                            forceReload = true
                        )
                    }
                }
            }
            selectedBitmap = null
            selectedFileUri = null
            selectedFileName = null
            selectedAudioUri = null
            selectedAudioName = null
            selectedAudioBytes = null
        }
    }

    val onTryAnywayAction: (ModelInfo) -> Unit = { model ->
        attachmentMenuExpanded = false
        mainViewModel.tryModelAnyway(model.id)
    }

    fun stopAndSaveMicRecording() {
        recordingController?.stop()
        isRecordingPaused = false
    }

    fun togglePauseMicRecording() {
        val paused = recordingController?.togglePause() ?: false
        isRecordingPaused = paused
    }

    fun startMicRecording() {
        if (!selectedSupportsAudio || isRecordingAudio) return
        recordingJob?.cancel()
        val controller = MicRecordingController()
        recordingController = controller
        isRecordingPaused = false
        recordingJob = scope.launch {
            isRecordingAudio = true
            selectedAudioUri = null
            selectedAudioName = null
            selectedAudioBytes = null
            resetRecordingMeters()
            recordingController = controller
            try {
                val recording = recordPcm16Mono(
                    context = context,
                    controller = controller,
                    durationMs = audioRecordLimitMs,
                    onLevel = { inputLevel, speechActivity, elapsedMs ->
                        recordingInputLevel = inputLevel
                        recordingSpeechActivity = speechActivity
                        recordingElapsedMs = elapsedMs
                        recordingLoudnessHistory = (recordingLoudnessHistory.drop(1) + inputLevel)
                    }
                )
                selectedAudioBytes = recording.wavBytes
                selectedAudioUri = recording.cacheUri
                selectedAudioName = recording.label
            } catch (_: CancellationException) {
                selectedAudioUri = null
                selectedAudioBytes = null
                selectedAudioName = null
            } catch (throwable: Throwable) {
                selectedAudioUri = null
                selectedAudioBytes = null
                selectedAudioName = null
                chatViewModel.setDraftText(textState.ifBlank { "Audio recording failed: ${throwable.message ?: "microphone unavailable"}" })
            } finally {
                isRecordingAudio = false
                isRecordingPaused = false
                resetRecordingMeters()
                recordingJob = null
            }
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startMicRecording()
        } else {
            chatViewModel.setDraftText(textState.ifBlank { "Microphone permission is required to record audio." })
        }
    }
    val voiceAppSettings = remember { com.shounak.localmeshai.utils.AppSettings.getInstance(context) }
    val latestSelectedModel by rememberUpdatedState(selectedModel)
    val latestSelectedT2i by rememberUpdatedState(selectedT2iModel)
    val latestSelectedBonsai by rememberUpdatedState(selectedBonsaiModel)
    val latestSelectedSd by rememberUpdatedState(selectedSdModel)
    val latestEffectiveSupportsAttachments by rememberUpdatedState(effectiveSupportsAttachments)
    val latestIsCurrentModelReady by rememberUpdatedState(isCurrentModelReady)
    val voiceConversationController = remember(context, chatViewModel, visionViewModel) {
        lateinit var controllerRef: com.shounak.localmeshai.ai.voice.VoiceConversationController
        controllerRef = com.shounak.localmeshai.ai.voice.VoiceConversationController(
            appContext = context.applicationContext,
            hasChatModelReadyOrSelected = {
                latestSelectedModel != null && latestSelectedT2i == null && latestSelectedBonsai == null && latestSelectedSd == null
            },
            isLlmInitialized = {
                latestSelectedModel != null &&
                    latestSelectedT2i == null &&
                    latestSelectedBonsai == null &&
                    latestSelectedSd == null &&
                    latestIsCurrentModelReady
            },
            sendTranscriptToChat = { transcript ->
                if (latestEffectiveSupportsAttachments) {
                    chatViewModel.voiceStreamingObserver = null
                    visionViewModel.voiceStreamingObserver = controllerRef
                    val ok = visionViewModel.ask(bitmap = null, question = transcript)
                    if (ok) visionViewModel.currentActiveRequestId else null
                } else {
                    visionViewModel.voiceStreamingObserver = null
                    chatViewModel.voiceStreamingObserver = controllerRef
                    val ok = chatViewModel.sendMessage(transcript)
                    if (ok) chatViewModel.currentActiveRequestId else null
                }
            },
            abortActiveChatTurn = {
                if (latestEffectiveSupportsAttachments) {
                    visionViewModel.stopAnalyzing()
                } else {
                    chatViewModel.stopGenerating()
                }
            },
            ttsVoiceProvider = { voiceAppSettings.settings.value.ttsVoice },
            ttsSpeedProvider = { voiceAppSettings.settings.value.ttsSpeed },
            hfTokenProvider = { voiceAppSettings.settings.value.huggingFaceToken }
        )
        controllerRef
    }
    val voiceModeState by voiceConversationController.uiState.collectAsState()
    DisposableEffect(context, voiceConversationController) {
        val lifecycleOwner = context.findLifecycleOwner()
        val pauseAudioObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                if (isRecordingAudio || recordingJob?.isActive == true) {
                    recordingJob?.cancel()
                    recordingController?.stop()
                    isRecordingAudio = false
                    isRecordingPaused = false
                }
                if (voiceConversationController.uiState.value.isOpen && !voiceConversationController.uiState.value.isMuted) {
                    voiceConversationController.setMuted(true)
                }
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(pauseAudioObserver)
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(pauseAudioObserver)
            if (chatViewModel.voiceStreamingObserver === voiceConversationController) {
                chatViewModel.voiceStreamingObserver = null
            }
            if (visionViewModel.voiceStreamingObserver === voiceConversationController) {
                visionViewModel.voiceStreamingObserver = null
            }
            voiceConversationController.destroy()
        }
    }
    val voicePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            voiceConversationController.open()
        } else {
            Toast.makeText(context, "Microphone permission is required for Hands-Free Voice Mode.", Toast.LENGTH_SHORT).show()
        }
    }
    fun openHandsFreeVoiceMode() {
        keyboardController?.hide()
        focusManager.clearFocus()
        val readiness = voiceConversationController.refreshReadiness()
        if (!readiness.allReady) {
            voiceConversationController.open()
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            voiceConversationController.open()
        } else {
            voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val filePath = cameraTempFilePath
        val targetFile = filePath?.let { File(it) }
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
                        selectedFileUri = null
                        selectedFileName = null
                    }
                } catch (e: Throwable) {
                    withContext(Dispatchers.Main) {
                        chatViewModel.setDraftText(textState.ifBlank { "Failed to load photo: ${e.message ?: "corrupted image"}" })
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
    // Show scroll-to-bottom FAB when not at the bottom
    val showScrollFab by remember {
        derivedStateOf {
            listState.canScrollForward
        }
    }
    // Show scroll-to-top FAB when not at the top
    val showScrollTopFab by remember {
        derivedStateOf {
            listState.canScrollBackward
        }
    }

    val visibleTextModelPath = selectedModelPath.takeUnless { effectiveSupportsAttachments }
    val visibleVisionModelPath = selectedModelPath.takeIf { effectiveSupportsAttachments }
    // Hopping between a text and a vision chat with the same multimodal model keeps a single runtime owner:
    // the hidden chat keeps its loaded runtime, and a text chat opened while vision owns that model only selects
    // it, so the coordinator hands the runtime over on the first text send. Vision still loads eagerly because
    // its attachment buttons need the runtime's capabilities. Browsing history therefore never reloads the model.
    LaunchedEffect(visibleTextModelPath, selectedModelPath, selectedModel?.id, selectedUnsafeOverride, selectedRetryRevision) {
        val shouldLoad = chatViewModel.automaticModelSelection.shouldLoad(
            visibleTextModelPath, selectedModel?.id, selectedUnsafeOverride, selectedRetryRevision)
        if (visibleTextModelPath == null) {
            if (!com.shounak.localmeshai.ui.models.ChatModelHandoff.keepsHiddenRuntime(chatViewModel.selectedModelPath, selectedModelPath)) {
                chatViewModel.uninitializeModel()
            }
        } else if (shouldLoad) {
            visibleTextModelPath.let { path ->
                chatViewModel.initModel(
                    path = path,
                    modelId = selectedModel?.id ?: "",
                    modelName = selectedModel?.name ?: "",
                    modelSize = selectedModel?.size ?: "",
                    contextWindowTokens = selectedModel?.effectiveContextWindowTokens,
                    allowUnsafeOverride = selectedUnsafeOverride,
                    bundle = selectedModel?.bundle,
                    deferLoad = com.shounak.localmeshai.ui.models.ChatModelHandoff.defersLoad(path,
                        com.shounak.localmeshai.utils.ModelRuntimeCoordinator.getActiveModelPath(com.shounak.localmeshai.utils.ModelRuntimeOwner.Vision))
                )
            }
        }
    }

    LaunchedEffect(visibleVisionModelPath, selectedModelPath, selectedModel?.id, selectedUnsafeOverride, selectedRetryRevision) {
        val shouldLoad = visionViewModel.automaticModelSelection.shouldLoad(
            visibleVisionModelPath, selectedModel?.id, selectedUnsafeOverride, selectedRetryRevision)
        if (visibleVisionModelPath == null) {
            if (!com.shounak.localmeshai.ui.models.ChatModelHandoff.keepsHiddenRuntime(visionViewModel.selectedModelPath, selectedModelPath)) {
                visionViewModel.uninitializeModel()
            }
        } else if (shouldLoad) {
            visibleVisionModelPath.let { path ->
                visionViewModel.initModel(
                    path = path,
                    modelId = selectedModel?.id ?: "",
                    modelName = selectedModel?.name ?: "",
                    modelSize = selectedModel?.size ?: "",
                    contextWindowTokens = selectedModel?.effectiveContextWindowTokens,
                    supportsAudioInput = selectedDeclaredAudio,
                    allowUnsafeOverride = selectedUnsafeOverride,
                    bundle = selectedModel?.bundle
                )
            }
        }
    }


    val scrollController = retainedScrollController ?: com.shounak.localmeshai.ui.models.rememberChatScrollController(listState, scope)
    DisposableEffect(scrollController) {
        onDispose { scrollController.cancelPendingScroll() }
    }
    // A text chat opened before its model is ready is pending, not absent: it still gets its own scroll position.
    val effectiveSessionId = if (effectiveSupportsAttachments) visionCurrentSessionId else currentSessionId ?: pendingSessionId
    val currentModeKey = if (effectiveSupportsAttachments) "vision" else "text"

    LaunchedEffect(effectiveSessionId, currentModeKey) {
        scrollController.bindConversation(effectiveSessionId, currentModeKey)
    }

    LaunchedEffect(listState) {
        scrollController.observeUserInteractions()
    }

    LaunchedEffect(listState) {
        scrollController.observeScrollPosition()
    }

    // Only auto-scroll when a new message is added if auto-follow is active
    LaunchedEffect(activeMessageCount, effectiveSupportsAttachments, effectiveSessionId) {
        if (activeMessageCount > 0) {
            scrollController.onNewMessageAdded(activeMessageCount)
        }
    }

    val isAnyStreaming = if (effectiveSupportsAttachments) isVisionAnalyzing else (isGenerating || imageGenerationState.isActive)
    val activeChatReqId by chatViewModel.activeRequestIdState.collectAsState()
    val activeImgReqId by chatViewModel.activeImageRequestIdState.collectAsState()
    val activeVisionReqId by visionViewModel.activeRequestIdState.collectAsState()

    // Follow streaming content growth coalesced to at most once every 100ms
    LaunchedEffect(isAnyStreaming) {
        scrollController.followStreaming(isAnyStreaming) {
            if (effectiveSupportsAttachments) visionMessages.size else textMessages.size
        }
    }

    // Terminal layout adjustment: once generation ends, yield one frame for rich presentation layout then align
    LaunchedEffect(isAnyStreaming) {
        if (!isAnyStreaming) {
            scrollController.onStreamingEnded {
                if (effectiveSupportsAttachments) visionMessages.size else textMessages.size
            }
        }
    }

    if (showKnowledgeBase) {
        BackHandler(enabled = true) { showKnowledgeBase = false }
        val libraryScope = rememberCoroutineScope()
        val textAttachedWsIds by chatViewModel.attachedWorkspaceIds.collectAsState()
        val visionAttachedWsIds by visionViewModel.attachedWorkspaceIds.collectAsState()
        val activeAttachedWsIds = if (effectiveSupportsAttachments) visionAttachedWsIds else textAttachedWsIds
        RagKnowledgeBaseDialog(
            ragManager = remember(context) { com.shounak.localmeshai.rag.RagManager.getInstance(context) },
            onDismissRequest = { showKnowledgeBase = false },
            attachedWorkspaceIds = activeAttachedWsIds,
            onToggleWorkspaceAttachment = { id ->
                if (effectiveSupportsAttachments) visionViewModel.toggleWorkspaceAttachment(id)
                else chatViewModel.toggleWorkspaceAttachment(id)
            },
            onDocumentSelected = { id ->
                libraryScope.launch {
                    // A file already in the composer would replace the library pick, so the two are not combined.
                    val attachmentPending = selectedFileUri != null
                    val result = if (effectiveSupportsAttachments) visionViewModel.useKnowledgeBaseDocument(id, attachmentPending)
                        else chatViewModel.useKnowledgeBaseDocument(id, attachmentPending)
                    val message = when (result) {
                        com.shounak.localmeshai.rag.LibrarySelectionResult.Selected -> "Document selected for the next message in this chat"
                        com.shounak.localmeshai.rag.LibrarySelectionResult.Busy -> "Wait for the current reply to finish, then choose the document again."
                        com.shounak.localmeshai.rag.LibrarySelectionResult.TemporaryChat -> "Temporary chats can't use knowledge base documents."
                        com.shounak.localmeshai.rag.LibrarySelectionResult.AttachmentPending -> "Remove the attached file first, or send it on its own."
                        com.shounak.localmeshai.rag.LibrarySelectionResult.Unavailable -> "Document unavailable. Refresh the library and try again."
                    }
                    if (result == com.shounak.localmeshai.rag.LibrarySelectionResult.Selected) showKnowledgeBase = false
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    if (showClearConfirm) {
        com.shounak.localmeshai.features.GlassActionDialog(
            hazeState = hazeState, onDismiss = { showClearConfirm = false },
            title = "Clear all history?", confirmLabel = "Clear all", destructive = true,
            onConfirm = {
                chatViewModel.clearHistory()
                visionViewModel.clearHistory()
                showClearConfirm = false
                showHistory = false
            }
        ) { Text("This will permanently delete all chat sessions and their uploaded media. This cannot be undone.") }
    }

    val activeSessionKind = if (effectiveSupportsAttachments) "vision" else "text"
    val activeHistorySessionId = if (effectiveSupportsAttachments) visionCurrentSessionId else (currentSessionId ?: pendingSessionId)
    val isCurrentChatPinned = remember(workspaceRevision, activeSessionKind, activeHistorySessionId) {
        activeHistorySessionId?.let { workspacePreferences.pinned(activeSessionKind, it) } == true
    }

    val findMatchIndices = remember(findInChatQuery, effectiveSupportsAttachments, textMessages, visionMessages) {
        val q = findInChatQuery.trim()
        if (q.isBlank()) {
            emptyList()
        } else if (effectiveSupportsAttachments) {
            visionMessages.mapIndexedNotNull { idx, msg ->
                if (msg.text.contains(q, ignoreCase = true) || (!msg.reasoningText.isNullOrBlank() && msg.reasoningText.contains(q, ignoreCase = true))) idx else null
            }
        } else {
            textMessages.mapIndexedNotNull { idx, msg ->
                if (msg.text.contains(q, ignoreCase = true) || (!msg.reasoningText.isNullOrBlank() && msg.reasoningText.contains(q, ignoreCase = true))) idx else null
            }
        }
    }

    ChatFindAndDeleteController(
        isFindInChatOpen = isFindInChatOpen,
        findInChatQuery = findInChatQuery,
        activeFindMatchIdx = activeFindMatchIdx,
        findMatchIndices = findMatchIndices,
        listState = listState,
        onResetFind = {
            isFindInChatOpen = false
            findInChatQuery = ""
            activeFindMatchIdx = 0
        },
        onClampMatchIdx = { activeFindMatchIdx = it },
        showDeleteConfirm = showDeleteCurrentChatConfirm,
        hasSavedSession = activeHistorySessionId != null,
        hazeState = hazeState,
        onDismissDelete = { showDeleteCurrentChatConfirm = false },
        onConfirmDelete = {
            showDeleteCurrentChatConfirm = false
            isFindInChatOpen = false
            findInChatQuery = ""
            activeFindMatchIdx = 0
            val sid = activeHistorySessionId
            if (sid != null) {
                if (effectiveSupportsAttachments) {
                    chatViewModel.clearDraftContextIfActive("vision:$sid")
                    chatViewModel.clearSessionDraft("vision:$sid")
                    visionViewModel.deleteChatSession(sid)
                } else {
                    chatViewModel.deleteChatSession(sid)
                }
            }
            startFreshChat()
        }
    )

    val activeProfile = remember(workspaceRevision, selectedModel?.id) { workspacePreferences.profile(selectedModel?.id.orEmpty()) }
    val initializedSnapshot = if (effectiveSupportsAttachments) visionRuntimeCapabilities else chatRuntimeCapabilities
    val contextLimit = initializedSnapshot?.contextTokensFor(
        selectedModel?.id.orEmpty(),
        ModelCapabilitySnapshot.revision(selectedModel?.bundle, selectedModelPath.orEmpty()),
        ready = if (effectiveSupportsAttachments) isVisionModelReady && !isVisionInitializing && !isVisionStopping
            else isModelReady && !isInitializing && !isChatStopping
    )
    val contextTail = if (effectiveSupportsAttachments) visionMessages.lastOrNull()?.text.orEmpty() else textMessages.lastOrNull()?.text.orEmpty()
    val contextBudget = remember(effectiveSessionId, effectiveSupportsAttachments, activeProfile, contextLimit, activeMessageCount, contextTail.length / 128, textState) {
        com.shounak.localmeshai.features.ContextBudgets.summarize(
            if (effectiveSupportsAttachments) visionMessages.map { it.text } else textMessages.map { it.text },
            textState, activeProfile.systemPrompt, contextLimit ?: 512)
    }

    val showContextIndicator = contextLimit != null && selectedModel != null
    val isNewChat = activeMessageCount == 0 && effectiveSessionId == null &&
        (effectiveSupportsAttachments || pendingSessionId == null)

    val chatBackground = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.surfaceContainerLowest,
            MaterialTheme.colorScheme.surfaceContainerLow
        )
    )
    val topControlsDensity = LocalDensity.current
    var topControlsHeight by remember { mutableStateOf(84.dp) }
    var floatingDockHeight by remember { mutableStateOf(64.dp) }
    val floatingDockDensity = LocalDensity.current
    val floatingBottomInset = floatingDockHeight + 8.dp
    // Stable on purpose: the empty "No model selected" card must not move when the IME opens.
    val restingEmptyStateBottomInset = 68.dp + bottomContentInset
    val isTemporaryChat = if (effectiveSupportsAttachments) temporaryVision else temporaryText
    val activeSessionState = if (effectiveSupportsAttachments) visionSessionState else chatSessionState
    val isBusyWithInference = activeSessionState.isBusy || isDeletingTextHistory || isDeletingVisionHistory
    val hasMessagesInChat = activeMessageCount > 0
    val isChatStarted = hasMessagesInChat || (!isNewChat && effectiveSessionId != null)

    val canShowChatMessages = selectedModelPath != null || currentSessionId != null
    val isPendingChatHold = !effectiveSupportsAttachments &&
        pendingSessionId != null &&
        selectedModelPath == null &&
        textMessages.isEmpty()

    val showLiveAurora = !hasMessagesInChat && !isPendingChatHold
    var isComposerFocused by remember { mutableStateOf(false) }
    val customChatBgPath = appSettingsData.chatBackgroundPath
    val hasCustomChatBg = remember(appSettingsData.chatBackgroundMode, customChatBgPath) {
        appSettingsData.chatBackgroundMode != com.shounak.localmeshai.utils.AppSettings.CHAT_BG_AURORA &&
            customChatBgPath.isNotBlank() &&
            java.io.File(customChatBgPath).isFile
    }
    val pauseBackgroundAnimation = appSettingsData.pauseBackgroundWhenTypingOrBusy &&
        (isComposerFocused || isKeyboardOpen || isBusyWithInference)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                composerCoordsHolder.root = it
            }
            .pointerInput(attachmentMenuExpanded) {
                if (!attachmentMenuExpanded) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val isTouchDown = event.type == PointerEventType.Press ||
                            event.changes.any { it.pressed && !it.previousPressed }
                        if (isTouchDown) {
                            val change = event.changes.firstOrNull() ?: continue
                            updateComposerBounds()
                            val bounds = composerCoordsHolder.bounds
                            val trayBounds = composerCoordsHolder.trayBounds
                            val insideComposer = bounds != Rect.Zero && bounds.contains(change.position)
                            val insideTray = trayBounds != Rect.Zero && trayBounds.contains(change.position)
                            if (!insideComposer && !insideTray) {
                                attachmentMenuExpanded = false
                                change.consume()
                            }
                        }
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            // LAYER 1: Full-bleed haze source (canvas + live aurora + scrollable content)
            Box(
                modifier = Modifier
                    .fillMaxSize()
            ) {
                Box(Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                    // Chat owns an opaque, full-size background from its first frame.
                    // Placed inside hazeSource so floating Haze controls always blur real pixels.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(chatBackground)
                    )
                    if (hasCustomChatBg) {
                        com.shounak.localmeshai.ui.components.ChatBackgroundMediaLayer(
                            backgroundPath = customChatBgPath,
                            mode = appSettingsData.chatBackgroundMode,
                            dimAlpha = appSettingsData.chatBackgroundDim,
                            blurDp = appSettingsData.chatBackgroundBlurDp,
                            pauseAnimation = pauseBackgroundAnimation,
                            isDarkMode = appSettingsData.enableDarkMode,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showLiveAurora,
                            enter = fadeIn(tween(450)),
                            exit = fadeOut(tween(300)),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            com.shounak.localmeshai.ui.components.LiveAuroraBackground(
                                accentColor = if (selectedModelPath != null && appSettingsData.enableDynamicThemes) {
                                    ModelTheme.getAccentColor(selectedModel?.id)
                                } else null,
                                pauseAnimation = pauseBackgroundAnimation,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            // Deliberately IME-free: the empty "No model selected" card lives here and
                            // keeps identical bounds whether the keyboard is open or closed. Only the
                            // message lists opt into IME padding below.
                            .padding(horizontal = 16.dp)
                    ) {
                    when {
                        // 1. Prioritise showing messages if they exist (history with no model active).
                        (effectiveSupportsAttachments && visionMessages.isNotEmpty()) ||
                            (!effectiveSupportsAttachments && textMessages.isNotEmpty()) -> {
                            val focusedMatchMessageId = if (isFindInChatOpen && findMatchIndices.isNotEmpty()) {
                                val targetIdx = findMatchIndices[activeFindMatchIdx.coerceIn(0, findMatchIndices.lastIndex)]
                                if (effectiveSupportsAttachments) {
                                    visionMessages.getOrNull(targetIdx)?.id
                                } else {
                                    textMessages.getOrNull(targetIdx)?.id
                                }
                            } else {
                                null
                            }
                            androidx.compose.runtime.CompositionLocalProvider(
                                com.shounak.localmeshai.ui.components.LocalFindInChatHighlight provides com.shounak.localmeshai.ui.components.FindInChatHighlight(
                                    query = if (isFindInChatOpen) findInChatQuery.trim() else "",
                                    focusedMessageId = focusedMatchMessageId
                                ),
                                com.shounak.localmeshai.ui.components.LocalOnTextSelectionActive provides { active ->
                                    scrollController.onTextSelectionActive(active)
                                }
                            ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.ime)
                                    .pointerInput(scrollController) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                scrollController.onListTouchActive(event.changes.any { it.pressed })
                                            }
                                        }
                                    },
                                contentPadding = PaddingValues(
                                    top = topControlsHeight + 8.dp,
                                    bottom = floatingBottomInset + (if (isKeyboardOpen) 0.dp else bottomContentInset) + 20.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (effectiveSupportsAttachments) {
                                    itemsIndexed(
                                        visionMessages,
                                        key = { _, message -> message.id },
                                        contentType = { _, message ->
                                            if (message.isUser) "vision_user" else "vision_assistant"
                                        }
                                    ) { index, message ->
                                        val isStreaming = !message.isUser && activeVisionReqId != null && message.requestId == activeVisionReqId && message.terminalStatus == null
                                        val scopedPassages = message.ragPassages.filter { it.documentId in visionSourceIds || it.documentId.startsWith("ws:") }
                                        VisionChatBubble(
                                            text = message.text,
                                            isUser = message.isUser,
                                            bitmap = message.bitmap,
                                            imagePath = message.imagePath,
                                            audioPath = message.audioPath,
                                            audioName = message.audioName,
                                            audioDurationMs = message.audioDurationMs,
                                            documentName = message.documentName,
                                            documentPath = message.documentPath,
                                            progress = message.progress,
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
                                            entryDelayMs = if (index == visionMessages.lastIndex) 25 else 0,
                                            ragPassages = scopedPassages,
                                            onEditPrompt = if (message.isUser && !isGenerating && !isVisionAnalyzing && !isInitializing && !isVisionInitializing && !isChatStopping && !isVisionStopping) {
                                                { updated -> visionViewModel.editAndRegenerate(message.id, updated) }
                                            } else null,
                                            onRegenerate = if (!message.isUser && !isStreaming && message.errorMessage == null && !isGenerating && !isVisionAnalyzing && !isInitializing && !isVisionInitializing && !isChatStopping && !isVisionStopping) {
                                                val promptId = message.userMessageId ?: visionMessages.take(index).lastOrNull { it.isUser }?.id
                                                promptId?.let { id -> { visionViewModel.editAndRegenerate(id) } }
                                            } else null,
                                            ragSources = scopedPassages.map { it.documentName }.distinct(),
                                            ragChunkCount = message.ragChunkCount,
                                            ragTopMatchPct = message.ragTopMatchPct,
                                            errorMessage = message.errorMessage,
                                            modelName = message.modelName,
                                            onRetry = if (!message.isUser && index == visionMessages.lastIndex && (message.errorMessage != null || message.terminalStatus == RequestTerminalStatus.Failed || message.text.startsWith("⚠️ Error:"))) {
                                                val userMsgId = message.userMessageId ?: visionMessages.take(index).lastOrNull { it.isUser }?.id
                                                {
                                                    val currentSessId = visionViewModel.currentSessionId.value
                                                    if (currentSessId != null && userMsgId != null) {
                                                        visionViewModel.retryMessage(currentSessId, userMsgId)
                                                    } else {
                                                        visionViewModel.retryLastFailedMessage()
                                                    }
                                                }
                                            } else null,
                                            onFullscreenClick = { fullscreenVisionMessageIndex = index }
                                        )
                                    }
                                } else {
                                    itemsIndexed(
                                        textMessages,
                                        key = { _, message -> message.id },
                                        contentType = { _, message ->
                                            if (message.isUser) "text_user" else "text_assistant"
                                        }
                                    ) { index, message ->
                                        val isActiveImageGen = !message.isUser &&
                                            imageGenerationState.isActive &&
                                            activeImgReqId != null &&
                                            message.requestId == activeImgReqId &&
                                            message.terminalStatus == null
                                        val isStreaming = !message.isUser &&
                                            ((activeChatReqId != null && message.requestId == activeChatReqId) || isActiveImageGen) &&
                                            message.terminalStatus == null
                                        val isImageMsg = !message.isUser && (!message.imagePath.isNullOrBlank() || !message.imageModelName.isNullOrBlank())
                                        val canRegenImg = (installedT2iModels.isNotEmpty() || installedBonsaiModels.isNotEmpty() || installedSdModels.isNotEmpty()) && !isGenerating && !imageGenerationState.isActive && !isVisionAnalyzing
                                        val regenPromptText = run {
                                            val fallbackPrompt = textMessages.take(index).lastOrNull { it.isUser }?.text
                                                ?.removePrefix("/imagine")?.trim().orEmpty()
                                            message.text.takeIf { it.isNotBlank() } ?: fallbackPrompt
                                        }
                                        val imageRegenAction: (() -> Unit)? = if (isImageMsg && regenPromptText.isNotBlank()) {
                                            val useBonsai = (selectedBonsaiModel != null || message.imageModelName?.contains("Bonsai", ignoreCase = true) == true)
                                                .let { if (it) installedBonsaiModels.firstOrNull() else null }
                                            val activeBonsai = useBonsai ?: if (installedT2iModels.isEmpty() && installedSdModels.isEmpty()) installedBonsaiModels.firstOrNull() else null
                                            val activeSd = selectedSdModel ?: installedSdModels.firstOrNull { m ->
                                                message.imageModelName?.contains(m.name, ignoreCase = true) == true
                                            } ?: if (installedT2iModels.isEmpty() && activeBonsai == null) installedSdModels.firstOrNull() else null
                                            val activeOnnx = installedT2iModels.firstOrNull()
                                                ?.takeIf { canFallBackTo(selectedModel, com.shounak.localmeshai.ai.image.ImageBackendKind.OnnxMiniT2i) }
                                            when {
                                                activeSd != null -> {
                                                    val bundleForRegen = mainViewModel.availableModels.firstOrNull { it.id == activeSd.id }?.bundle
                                                    {
                                                        chatViewModel.generateStableDiffusionImage(
                                                            prompt = regenPromptText,
                                                            sdModel = activeSd,
                                                            bundle = bundleForRegen,
                                                            userDisplayPrompt = regenPromptText
                                                        )
                                                        scrollController.onUserMessageSent()
                                                    }
                                                }
                                                activeBonsai != null -> {
                                                    {
                                                        val useSize = if (message.imageModelName?.contains("512") == true && activeBonsai.is512Ready) 512 else 256
                                                        chatViewModel.generateBonsaiImage(
                                                            prompt = regenPromptText,
                                                            bonsaiModel = activeBonsai,
                                                            size = useSize,
                                                            userDisplayPrompt = regenPromptText
                                                        )
                                                        scrollController.onUserMessageSent()
                                                    }
                                                }
                                                activeOnnx != null -> {
                                                    {
                                                        chatViewModel.generateImage(
                                                            prompt = regenPromptText,
                                                            t2iModel = activeOnnx,
                                                            userDisplayPrompt = regenPromptText
                                                        )
                                                        scrollController.onUserMessageSent()
                                                    }
                                                }
                                                else -> null
                                            }
                                        } else null
                                        val scopedPassages = message.ragPassages.filter { it.documentId in textSourceIds || it.documentId.startsWith("ws:") }
                                        ChatBubble(
                                            text = message.text,
                                            isUser = message.isUser,
                                            hazeState = hazeState,
                                            progress = message.progress,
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
                                            entryDelayMs = if (index == textMessages.lastIndex) 25 else 0,
                                            ragPassages = scopedPassages,
                                            onEditPrompt = if (message.isUser && !isGenerating && !isVisionAnalyzing && !isInitializing && !isVisionInitializing && !isChatStopping && !isVisionStopping) {
                                                { updated -> chatViewModel.editAndRegenerate(message.id, updated) }
                                            } else null,
                                            onRegenerate = if (isImageMsg) {
                                                if (canRegenImg) imageRegenAction else null
                                            } else if (!message.isUser && !isStreaming && message.errorMessage == null && !isGenerating && !isVisionAnalyzing && !isInitializing && !isVisionInitializing && !isChatStopping && !isVisionStopping) {
                                                val promptId = message.userMessageId ?: textMessages.take(index).lastOrNull { it.isUser }?.id
                                                promptId?.let { id -> { chatViewModel.editAndRegenerate(id) } }
                                            } else null,
                                            ragSources = scopedPassages.map { it.documentName }.distinct(),
                                            ragChunkCount = message.ragChunkCount,
                                            ragTopMatchPct = message.ragTopMatchPct,
                                            documentName = message.documentName,
                                            documentPath = message.documentPath,
                                            imagePath = message.imagePath,
                                            imageSeed = message.imageSeed,
                                            imageGenerationTimeMs = message.imageGenerationTimeMs,
                                            imageModelName = message.imageModelName,
                                            modelName = message.modelName ?: message.imageModelName,
                                            imageStageTimings = message.imageStageTimings,
                                            canRegenerateImage = canRegenImg,
                                            onRegenerateImage = imageRegenAction,
                                            activeImageGenState = if (isActiveImageGen) imageGenerationState else null,
                                            onCancelImageGeneration = if (isActiveImageGen) {
                                                { chatViewModel.cancelImageGeneration() }
                                            } else null,
                                            onImageFullscreenClick = { fullscreenGeneratedImageMessage = message },
                                            errorMessage = message.errorMessage,
                                            onRetry = if (!message.isUser && index == textMessages.lastIndex && (message.errorMessage != null || message.terminalStatus == RequestTerminalStatus.Failed || message.text.startsWith("⚠️ Error:"))) {
                                                val userMsgId = message.userMessageId ?: textMessages.take(index).lastOrNull { it.isUser }?.id
                                                {
                                                    val currentSessId = chatViewModel.currentSessionId.value
                                                    if (currentSessId != null && userMsgId != null) {
                                                        chatViewModel.retryMessage(currentSessId, userMsgId)
                                                    } else {
                                                        chatViewModel.retryLastFailedMessage()
                                                    }
                                                }
                                            } else null,
                                            onFullscreenClick = { fullscreenMessageIndex = index }
                                        )
                                    }
                                }
                                item(key = "bottom_anchor_${effectiveSessionId}_$currentModeKey") {
                                    Spacer(modifier = Modifier.height(1.dp))
                                }
                            }
                            }
                        }
                        else -> {
                            ChatScreenEmptyFallback(
                                isPendingChatHold = isPendingChatHold,
                                selectedModelPath = selectedModelPath,
                                isLocalCatalogReady = isLocalCatalogReady,
                                hasAvailableChatModels = downloadedChatModels.any { it.status == ModelStatus.Available },
                                canShowChatMessages = canShowChatMessages,
                                isCurrentModelBusy = isCurrentModelBusy,
                                isAnyModelInitializingNow = activeSessionState is InferenceSessionState.Preparing ||
                                    isInitializing ||
                                    isVisionInitializing ||
                                    modelLoadState is ModelLoadState.Loading,
                                modelName = selectedModel?.cleanDisplayName,
                                effectiveSupportsAttachments = effectiveSupportsAttachments && visionMessages.isEmpty(),
                                supportsVision = selectedSupportsVision || (selectedDeclaredVision && !isCurrentModelReady),
                                supportsAudio = selectedSupportsAudio || (selectedDeclaredAudio && !isCurrentModelReady),
                                hazeState = hazeState,
                                topInset = topControlsHeight,
                                bottomInset = restingEmptyStateBottomInset,
                                onGoToModels = onGoToModels,
                                onCameraClick = {
                                    val request = createCameraCaptureRequest(context)
                                    cameraTempFilePath = request.file.absolutePath
                                    cameraLauncher.launch(request.uri)
                                },
                                onPhotosClick = { imagePicker.launch("image/*") },
                                onFilesClick = { filePicker.launch(arrayOf("*/*")) },
                                onAudioClick = { audioFilePicker.launch(arrayOf("audio/*", "application/ogg")) },
                                onOpenVoiceMode = { openHandsFreeVoiceMode() },
                                onPrefillPrompt = { sparkPrompt -> chatViewModel.setDraftText(sparkPrompt) },
                                onPromptSelected = { prompt ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val t2iDirect = selectedT2iModel ?: selectedModel
                                        ?.takeIf { com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(it) }
                                        ?.let { com.shounak.localmeshai.ai.image.OnnxT2iCatalog.resolveInstalled(it) }
                                    when {
                                        t2iDirect != null -> chatViewModel.generateImage(prompt = prompt, t2iModel = t2iDirect, userDisplayPrompt = prompt)
                                        selectedSdModel != null -> chatViewModel.generateStableDiffusionImage(prompt = prompt, sdModel = selectedSdModel!!, bundle = selectedModel?.bundle, userDisplayPrompt = prompt)
                                        selectedBonsaiModel != null -> chatViewModel.generateBonsaiImage(prompt = prompt, bonsaiModel = selectedBonsaiModel!!, userDisplayPrompt = prompt)
                                        else -> chatViewModel.sendMessage(prompt)
                                    }
                                }
                            )
                        }
                    }

                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets(bottom = bottomContentInset)))
                        .padding(horizontal = 16.dp)
                ) {
                    // ── Stacked scroll FABs (BottomEnd, BoxScope) ─────────────────
                    // Placed here — outside the when{} branches — so that .align()
                    // is called directly inside BoxScope where it is valid.
                    // Both buttons are only meaningful when the message list is shown.
                    val hasMessages = if (effectiveSupportsAttachments) {
                        visionMessages.isNotEmpty()
                    } else {
                        textMessages.isNotEmpty()
                    }
                    if (hasMessages) {
                        ScrollFabCluster(
                            showTop = showScrollTopFab,
                            showBottom = showScrollFab,
                            hazeState = hazeState,
                            onScrollTop = {
                                scrollController.scrollToTop()
                            },
                            onScrollBottom = {
                                val anchorIndex = if (effectiveSupportsAttachments) visionMessages.size else textMessages.size
                                scrollController.scrollToBottom(anchorIndex)
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = floatingBottomInset + 18.dp)
                        )
                    }

                    // ── Chat input box with integrated morphing action row ──
                    // Collapses to a single compact pill at rest and morphs smoothly into a 2-row
                    // composer (revealing Model Selector & Thinking) when focused or active.
                    var isModelMenuOpen by remember { mutableStateOf(false) }
                    var isComposerTextOverflowing by remember { mutableStateOf(false) }
                    var wasKeyboardOpen by remember { mutableStateOf(false) }
                    LaunchedEffect(isKeyboardOpen) {
                        if (wasKeyboardOpen && !isKeyboardOpen && isComposerFocused && !isModelMenuOpen && !attachmentMenuExpanded) {
                            focusManager.clearFocus()
                        }
                        wasKeyboardOpen = isKeyboardOpen
                    }
                    val isComposerExpanded = isKeyboardOpen ||
                        isComposerFocused ||
                        isModelMenuOpen ||
                        attachmentMenuExpanded ||
                        isRecordingAudio ||
                        hasVisionAttachment ||
                        pendingLibraryDocument != null ||
                        isIngestingDocument ||
                        isDecodingAudioFile ||
                        isComposerTextOverflowing ||
                        textState.contains('\n') ||
                        textState.length > 32
                    val composerReduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
                    val expandProgressState = animateFloatAsState(
                        targetValue = if (isComposerExpanded) 1f else 0f,
                        animationSpec = if (composerReduceMotion) {
                            androidx.compose.animation.core.snap()
                        } else {
                            spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = 320f,
                                visibilityThreshold = 0.0005f
                            )
                        },
                        label = "chat_composer_expand_progress"
                    )
                    val latestDockHeightHolder = remember { object { var value = floatingDockHeight } }
                    LaunchedEffect(expandProgressState) {
                        snapshotFlow { expandProgressState.value }
                            .collect { p ->
                                if (p <= 0.001f || p >= 0.999f) {
                                    floatingDockHeight = latestDockHeightHolder.value
                                }
                            }
                    }

                    // One transparent dock overlays the scrollable content. Only its individual
                    // controls and the rounded composer paint a surface.
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .onSizeChanged {
                            val measured = with(floatingDockDensity) { it.height.toDp() }
                            latestDockHeightHolder.value = measured
                            val p = expandProgressState.value
                            if (p <= 0.001f || p >= 0.999f) {
                                floatingDockHeight = measured
                            }
                        },
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {

                val pendingToolPermission by com.shounak.localmeshai.ai.tools.ToolPermissionBroker.pending.collectAsState()
                pendingToolPermission?.let { permissionRequest ->
                    com.shounak.localmeshai.ui.components.ToolPermissionCard(
                        request = permissionRequest,
                        hazeState = hazeState,
                        onDecision = { decision ->
                            com.shounak.localmeshai.ai.tools.ToolPermissionBroker.answer(permissionRequest.id, decision)
                        },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }

                val composerTint = MaterialTheme.colorScheme.surfaceContainerHigh
                // One stable shape for the whole focus/IME transition. Reading the expand progress
                // here rebuilt the clip on every animation frame, which made the Haze layer flash.
                val composerCornerRadius by animateDpAsState(
                    targetValue = if (isComposerExpanded) 24.dp else 28.dp,
                    animationSpec = if (composerReduceMotion) {
                        androidx.compose.animation.core.snap()
                    } else {
                        tween(durationMillis = 180)
                    },
                    label = "chat_composer_corner_radius"
                )
                val composerShape = remember(composerCornerRadius) {
                    RoundedCornerShape(composerCornerRadius)
                }
                // The `+` tray floats above the composer as its own Aurora Glass card, so its
                // expand/shrink animation never touches the composer card or its Haze layer.
                ComposerAttachmentTray(
                    visible = attachmentMenuExpanded,
                    hazeState = hazeState,
                    supportsVision = effectiveSupportsAttachments && (
                        selectedSupportsVision || (selectedDeclaredVision && !isCurrentModelReady)
                        ),
                    supportsAudio = effectiveSupportsAttachments && (
                        selectedSupportsAudio || (selectedDeclaredAudio && !isCurrentModelReady)
                        ),
                    visionDisabledReason = when {
                        selectedModel == null -> "Select a model"
                        !effectiveSupportsAttachments -> "Start a multimodal chat to use images or audio"
                        !isCurrentModelReady && selectedDeclaredVision -> null
                        !isCurrentModelReady -> "Initialize the model to use images"
                        !selectedSupportsVision ->
                            "Image input unavailable in this runtime"
                        else -> null
                    },
                    onCameraSelect = {
                        attachmentMenuExpanded = false
                        val request = createCameraCaptureRequest(context)
                        cameraTempFilePath = request.file.absolutePath
                        cameraLauncher.launch(request.uri)
                    },
                    onPhotosSelect = {
                        attachmentMenuExpanded = false
                        imagePicker.launch("image/*")
                    },
                    onAudioSelect = {
                        attachmentMenuExpanded = false
                        audioFilePicker.launch(arrayOf("audio/*", "application/ogg"))
                    },
                    onFilesSelect = {
                        attachmentMenuExpanded = false
                        filePicker.launch(arrayOf("*/*"))
                    },
                    onKnowledgeBaseSelect = {
                        attachmentMenuExpanded = false
                        showKnowledgeBase = true
                    },
                    onTrayPositioned = { composerCoordsHolder.tray = it }
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // The card never caps its own height: only the inner text viewport is
                        // capped, so the bottom action row stays fully visible and unclipped.
                        .wrapContentHeight()
                        .padding(bottom = 4.dp)
                        .clip(composerShape)
                        // Register the whole panel for hit testing so blank glass areas
                        // cannot activate prompt suggestions underneath. Children keep
                        // handling their own taps, text selection and scrolling.
                        .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                        .onGloballyPositioned {
                            composerCoordsHolder.card = it
                        }
                ) {
                    // Keep the backdrop separate from the text field and animated controls.
                    // Their graphics layers must not become part of the blur effect's bounds.
            Box(
                        Modifier.matchParentSize()
                            .clip(composerShape)
                            .hazeEffect(state = hazeState, style = HazeStyle(
                                backgroundColor = MaterialTheme.colorScheme.background,
                                blurRadius = 26.dp,
                                tint = HazeTint(composerTint.copy(alpha = 0.24f)),
                                noiseFactor = 0f
                            ))
                            .border(0.9.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.48f), composerShape)
                    )
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                        if (selectedBitmap != null && selectedBitmap?.isRecycled == false) {
                            ComposerImagePreviewChip(
                                bitmap = selectedBitmap!!,
                                hazeState = hazeState,
                                onRemove = {
                                    selectedBitmap = null
                                    cameraTempFilePath?.let { path ->
                                        val file = File(path)
                                        com.shounak.localmeshai.utils.ActiveInputFiles.release(file)
                                        file.delete()
                                        cameraTempFilePath = null
                                    }
                                }
                            )
                        }

                        if (selectedFileUri != null) {
                            ComposerFilePreviewChip(
                                fileName = selectedFileName ?: "Attached file",
                                hazeState = hazeState,
                                onRemove = {
                                    selectedFileUri = null
                                    selectedFileName = null
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        val textComposerAttachedWsIds by chatViewModel.attachedWorkspaceIds.collectAsState()
                        val visionComposerAttachedWsIds by visionViewModel.attachedWorkspaceIds.collectAsState()
                        val composerAttachedWsIds = if (effectiveSupportsAttachments) visionComposerAttachedWsIds else textComposerAttachedWsIds
                        val composerWsState by (if (effectiveSupportsAttachments) visionViewModel.workspaceManager else chatViewModel.workspaceManager).uiState.collectAsState()
                        val textComposerWsWarning by chatViewModel.workspaceWarning.collectAsState()
                        val visionComposerWsWarning by visionViewModel.workspaceWarning.collectAsState()
                        val composerWsWarning = if (effectiveSupportsAttachments) visionComposerWsWarning else textComposerWsWarning
                        if (composerAttachedWsIds.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                composerAttachedWsIds.forEach { wsId ->
                                    val wsName = composerWsState.workspaces.firstOrNull { it.id == wsId }?.name ?: "Workspace"
                                    Surface(
                                        onClick = {
                                            if (effectiveSupportsAttachments) visionViewModel.detachWorkspace(wsId)
                                            else chatViewModel.detachWorkspace(wsId)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Text(
                                                text = "KB: $wsName",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 2
                                            )
                                            Icon(
                                                imageVector = AppIcons.Close,
                                                contentDescription = "Detach workspace",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!composerWsWarning.isNullOrBlank()) {
                            Text(
                                text = composerWsWarning.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFFB300),
                                modifier = Modifier
                                    .padding(horizontal = 10.dp, vertical = 2.dp)
                                    .clickable {
                                        if (effectiveSupportsAttachments) visionViewModel.dismissWorkspaceWarning()
                                        else chatViewModel.dismissWorkspaceWarning()
                                    }
                            )
                        }

                        pendingLibraryDocument?.let { libraryDocument ->
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .fluidReveal(initialScale = 0.94f, initialYOffset = 6.dp)
                                    .glassEffect(
                                        hazeState = hazeState,
                                        shape = RoundedCornerShape(16.dp),
                                        blurRadius = 14.dp,
                                        tintColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        borderAlpha = 0.28f
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(end = 28.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.File,
                                        contentDescription = "Knowledge base document",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column {
                                        Text(
                                            text = libraryDocument.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "From knowledge base, for the next message",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                LiquidGlassButton(
                                    onClick = {
                                        if (effectiveSupportsAttachments) visionViewModel.clearPendingLibraryDocument()
                                        else chatViewModel.clearPendingLibraryDocument()
                                    },
                                    hazeState = hazeState,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 8.dp, y = (-8).dp)
                                        .size(24.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.18f),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(AppIcons.Close, contentDescription = "Remove knowledge base document", modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        if (isIngestingDocument) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Indexing document into RAG Knowledge Base...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        if (isDecodingAudioFile) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Converting audio file to 16kHz WAV...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        if ((selectedAudioUri != null || selectedAudioBytes?.isNotEmpty() == true) && !isRecordingAudio) {
                            val audioPreviewState = produceState<String?>(null, selectedAudioUri, selectedAudioBytes) {
                                val previewUri = selectedAudioUri
                                val previewBytes = selectedAudioBytes
                                var createdPreview: File? = null
                                try {
                                    value = try {
                                        withContext(Dispatchers.IO) {
                                            val uriPath = previewUri?.path
                                            if (!uriPath.isNullOrBlank() && File(uriPath).isFile) uriPath
                                            else if (previewBytes != null && previewBytes.isNotEmpty()) {
                                                val directory = File(context.cacheDir, "multimodal_inputs").apply { mkdirs() }
                                                File(directory, "preview_audio_${java.util.UUID.randomUUID()}.wav").also {
                                                    createdPreview = it
                                                    it.writeBytes(previewBytes)
                                                }.absolutePath
                                            } else null
                                        }
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) { null }
                                    kotlinx.coroutines.awaitCancellation()
                                } finally {
                                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                                        createdPreview?.let { runCatching { it.delete() } }
                                    }
                                }
                            }
                            val audioPreviewPath = audioPreviewState.value

                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .fillMaxWidth()
                            ) {
                                if (!audioPreviewPath.isNullOrBlank()) {
                                    AudioMessagePlayer(
                                        audioPath = audioPreviewPath,
                                        audioName = selectedAudioName ?: "Voice recording",
                                        initialDurationMs = 0L,
                                        isUser = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(end = 28.dp)
                                    )
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(end = 28.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Audiotrack,
                                            contentDescription = "Attached audio",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column {
                                            Text(
                                                text = selectedAudioName ?: "Attached audio",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "Offline Audio",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }

                                LiquidGlassButton(
                                    onClick = {
                                        selectedAudioUri?.path?.let { p ->
                                            val f = File(p)
                                            if (f.exists() && f.parentFile?.name == "multimodal_inputs") {
                                                try { f.delete() } catch (_: Throwable) {}
                                            }
                                        }
                                        selectedAudioUri = null
                                        selectedAudioName = null
                                        selectedAudioBytes = null
                                    },
                                    hazeState = hazeState,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 6.dp, y = (-6).dp)
                                        .size(24.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.18f),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(AppIcons.Close, contentDescription = "Remove audio", modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        val trimmedDraft = textState.trim()
                        val isImagineCommand = trimmedDraft.equals("/imagine", ignoreCase = true) ||
                            trimmedDraft.startsWith("/imagine ", ignoreCase = true)
                        val activeBonsaiComposerModel = when {
                            selectedBonsaiModel != null -> selectedBonsaiModel
                            selectedT2iModel == null && selectedSdModel == null && isImagineCommand -> installedBonsaiModels.firstOrNull()
                            else -> null
                        }
                        val activeSdComposerModel = when {
                            selectedSdModel != null -> selectedSdModel
                            selectedT2iModel == null && activeBonsaiComposerModel == null && isImagineCommand -> installedSdModels.firstOrNull()
                            else -> null
                        }
                        val isSelectedImageGenModel = selectedModel != null && (
                            com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(selectedModel) ||
                                com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(selectedModel) ||
                                com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(selectedModel)
                            )
                        val effectiveImageGenSubmit = !effectiveSupportsAttachments && (
                            selectedT2iModel != null ||
                                selectedBonsaiModel != null ||
                                selectedSdModel != null ||
                                isSelectedImageGenModel ||
                                (isImagineCommand && (installedT2iModels.isNotEmpty() || installedBonsaiModels.isNotEmpty() || installedSdModels.isNotEmpty()))
                            )
                        var sdSize by rememberSaveable(activeSdComposerModel?.id) {
                            mutableStateOf(activeSdComposerModel?.defaults?.width ?: 512)
                        }
                        var sdSteps by rememberSaveable(activeSdComposerModel?.id) {
                            mutableStateOf(activeSdComposerModel?.defaults?.steps ?: 4)
                        }
                        var sdCfgScale by rememberSaveable(activeSdComposerModel?.id) {
                            mutableStateOf(activeSdComposerModel?.defaults?.cfgScale ?: 1.5f)
                        }
                        var sdSamplerIdx by rememberSaveable(activeSdComposerModel?.id) {
                            mutableStateOf(activeSdComposerModel?.defaults?.sampler?.ordinal ?: com.shounak.localmeshai.ai.image.SdSampleMethod.LCM.ordinal)
                        }
                        var sdSeedInput by rememberSaveable(activeSdComposerModel?.id) { mutableStateOf("") }
                        val sdSampler = com.shounak.localmeshai.ai.image.SdSampleMethod.entries.getOrElse(sdSamplerIdx) {
                            com.shounak.localmeshai.ai.image.SdSampleMethod.LCM
                        }
                        var bonsaiSize by rememberSaveable { mutableStateOf(256) }
                        var bonsaiSeedInput by rememberSaveable { mutableStateOf("") }
                        var bonsaiThreads by rememberSaveable { mutableStateOf(com.shounak.localmeshai.ai.image.bonsai.BonsaiPipeline.DEFAULT_THREADS) }
                        var bonsaiTokenizer by remember { mutableStateOf(bonsaiGenerator.tryGetCachedTokenizer()) }
                        LaunchedEffect(activeBonsaiComposerModel) {
                            if (activeBonsaiComposerModel != null && bonsaiTokenizer == null) {
                                bonsaiTokenizer = runCatching { bonsaiGenerator.getOrLoadTokenizer() }.getOrNull()
                            }
                        }
                        val cleanImagineBody = if (isImagineCommand) {
                            trimmedDraft.replaceFirst(Regex("^/imagine\\s*", RegexOption.IGNORE_CASE), "").trim()
                        } else trimmedDraft
                        val bonsaiPromptCount = remember(cleanImagineBody, bonsaiTokenizer, activeBonsaiComposerModel) {
                            if (activeBonsaiComposerModel == null) null
                            else bonsaiTokenizer?.let { com.shounak.localmeshai.ai.image.bonsai.PromptRules.count(cleanImagineBody, it) }
                        }
                        val bonsaiTokenCount = bonsaiPromptCount?.tokens ?: if (cleanImagineBody.isBlank()) 0 else ((cleanImagineBody.length + 3) / 4)
                        val bonsaiMaxTokens = bonsaiPromptCount?.max ?: 244
                        val bonsaiOverTokenLimit = activeBonsaiComposerModel != null &&
                            (bonsaiPromptCount?.fits == false || bonsaiTokenCount > bonsaiMaxTokens)

                        val canSendImageGen = effectiveImageGenSubmit &&
                            !isDeletingTextHistory &&
                            !isGenerating &&
                            !imageGenerationState.isActive &&
                            !bonsaiOverTokenLimit &&
                            (!isImagineCommand || cleanImagineBody.isNotBlank()) &&
                            trimmedDraft.isNotBlank()

                        if (activeBonsaiComposerModel != null && !effectiveSupportsAttachments) {
                            val is512Installed = activeBonsaiComposerModel.is512Ready
                            if (bonsaiSize == 512 && !is512Installed) bonsaiSize = 256
                            BonsaiComposerParamsRow(
                                is512Installed = is512Installed,
                                bonsaiSize = bonsaiSize,
                                bonsaiThreads = bonsaiThreads,
                                bonsaiSeedInput = bonsaiSeedInput,
                                bonsaiTokenCount = bonsaiTokenCount,
                                bonsaiMaxTokens = bonsaiMaxTokens,
                                bonsaiOverTokenLimit = bonsaiOverTokenLimit,
                                hazeState = hazeState,
                                onSizeChange = { bonsaiSize = it },
                                onThreadsChange = { bonsaiThreads = it },
                                onSeedChange = { bonsaiSeedInput = it }
                            )
                        }

                        val charCount = textState.length
                        val canSendMessage = if (effectiveImageGenSubmit) {
                            canSendImageGen
                        } else {
                            !isDeletingTextHistory && !isDeletingVisionHistory && selectedModelPath != null &&
                                !isCurrentModelResponding &&
                                !isDecodingAudioFile &&
                                (hasVisionAttachment || textState.isNotBlank())
                        }
                        val composerGenerating = if (effectiveSupportsAttachments) isVisionAnalyzing else (isGenerating || isInitializing || imageGenerationState.isActive)
                        val composerCanThink = selectedT2iModel == null && selectedBonsaiModel == null && selectedSdModel == null && isCurrentModelReady && !isCurrentModelResponding

                        if (activeSdComposerModel != null && !effectiveSupportsAttachments) {
                            SdComposerParamsRow(
                                defaults = activeSdComposerModel.defaults,
                                sdSize = sdSize,
                                sdSampler = sdSampler,
                                sdSteps = sdSteps,
                                sdCfgScale = sdCfgScale,
                                sdSeedInput = sdSeedInput,
                                hazeState = hazeState,
                                onSizeChange = { sdSize = it },
                                onSamplerChange = { sdSamplerIdx = it.ordinal },
                                onStepsChange = { sdSteps = it },
                                onCfgChange = { sdCfgScale = it },
                                onSeedChange = { sdSeedInput = it }
                            )
                        }
                        val composerSupportsAudioInput = effectiveSupportsAttachments && (
                            selectedSupportsAudio || (selectedDeclaredAudio && !isCurrentModelReady)
                            )

                        MorphingChatComposer(
                            expandProgressState = expandProgressState,
                            isRecordingAudio = isRecordingAudio,
                            text = textState,
                            onDraftTextChange = chatViewModel::setDraftText,
                            textAtMaxHeight = isComposerTextOverflowing,
                            inputSlot = {
                                if (isRecordingAudio) {
                                    RecordingComposerPanel(
                                        loudnessHistory = recordingLoudnessHistory,
                                        elapsedMs = recordingElapsedMs,
                                        limitMs = audioRecordLimitMs,
                                        isPaused = isRecordingPaused,
                                        onTogglePause = { togglePauseMicRecording() },
                                        onCancel = { cancelMicRecording() },
                                        onDone = { stopAndSaveMicRecording() }
                                    )
                                } else {
                                    val placeholderText = when {
                                        selectedT2iModel != null || selectedBonsaiModel != null || selectedSdModel != null -> "Describe an image to generate offline…"
                                        selectedModelPath == null -> "Type a draft… select a model to send"
                                        selectedSupportsAttachments -> "Ask about an image, file, or audio…"
                                        else -> "Ask something…"
                                    }
                                    ComposerDraftInputField(
                                        text = textState,
                                        onDraftTextChange = chatViewModel::setDraftText,
                                        onFocusChanged = { isComposerFocused = it },
                                        onOverflowChanged = { isComposerTextOverflowing = it },
                                        canEditDraft = canEditDraft,
                                        reduceMotion = composerReduceMotion,
                                        placeholderText = placeholderText,
                                        charCount = charCount
                                    )
                                }
                            },
                            models = downloadedChatModels,
                            validationStates = validationStates,
                            selectedModelPath = selectedModelPath,
                            isModelReady = isCurrentModelReady,
                            isInitializing = if (effectiveSupportsAttachments) isVisionInitializing else isInitializing,
                            onSelectModel = onSelectModelAction,
                            onTryAnyway = onTryAnywayAction,
                            onGoToModels = onGoToModels,
                            onModelMenuExpandedChange = { isModelMenuOpen = it },
                            thinkingMode = thinkingMode,
                            isThinkingAvailable = selectedThinkingAvailable,
                            canSend = canSendMessage,
                            isGenerating = composerGenerating,
                            canThink = composerCanThink,
                            supportsAttachments = selectedModelPath != null,
                            hasAttachment = hasVisionAttachment,
                            supportsAudioInput = composerSupportsAudioInput,
                            hazeState = hazeState,
                            attachmentMenuExpanded = attachmentMenuExpanded,
                            onToggleAttachmentMenu = { attachmentMenuExpanded = it },
                            onToggleThinking = { enabled ->
                                chatViewModel.setThinkingMode(enabled)
                                visionViewModel.setThinkingMode(enabled)
                            },
                            onMicRecord = {
                                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                    startMicRecording()
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            onMicUnavailable = {
                                chatViewModel.setDraftText(textState.ifBlank {
                                    when {
                                        selectedModelPath == null -> "Choose an audio-capable multimodal model first."
                                        selectedModel?.type != ModelType.Vision -> "${selectedModel?.cleanDisplayName ?: "Selected model"} is a text-only model. Raw audio input needs a multimodal model with audio encoders, such as Gemma 4 or Gemma 3n."
                                        else -> "${selectedModel.cleanDisplayName} does not include audio encoder assets in this downloaded bundle."
                                    }
                                })
                            },
                            onOpenVoiceMode = { openHandsFreeVoiceMode() },
                            onSend = send@{
                                if (effectiveImageGenSubmit) {
                                    val rawPrompt = textState.trim()
                                    val genPrompt = if (isImagineCommand) {
                                        rawPrompt.replaceFirst(Regex("^/imagine\\s*", RegexOption.IGNORE_CASE), "").trim()
                                    } else {
                                        rawPrompt
                                    }
                                    if (genPrompt.isBlank()) {
                                        Toast.makeText(context, "Enter an image description to generate.", Toast.LENGTH_SHORT).show()
                                        return@send
                                    }
                                    val sdToRun = activeSdComposerModel ?: if (canFallBackTo(selectedModel, com.shounak.localmeshai.ai.image.ImageBackendKind.StableDiffusionCpp) &&
                                        selectedT2iModel == null && activeBonsaiComposerModel == null && installedT2iModels.isEmpty() && installedBonsaiModels.isEmpty()) installedSdModels.firstOrNull() else null
                                    if (sdToRun != null) {
                                        val parsedSeed = sdSeedInput.trim().toLongOrNull()
                                        val sdBundle = mainViewModel.availableModels.firstOrNull { it.id == sdToRun.id }?.bundle
                                        attachmentMenuExpanded = false
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val acceptedImg = chatViewModel.generateStableDiffusionImage(
                                            prompt = genPrompt,
                                            sdModel = sdToRun,
                                            bundle = sdBundle,
                                            width = sdSize,
                                            height = sdSize,
                                            steps = sdSteps.coerceIn(sdToRun.defaults.minSteps, sdToRun.defaults.maxSteps),
                                            cfgScale = sdCfgScale,
                                            sampler = sdSampler,
                                            seed = parsedSeed,
                                            userDisplayPrompt = rawPrompt
                                        )
                                        if (acceptedImg) {
                                            scrollController.onUserMessageSent()
                                            chatViewModel.clearDraftText()
                                        }
                                        return@send
                                    }
                                    val bonsaiToRun = activeBonsaiComposerModel ?: if (canFallBackTo(selectedModel, com.shounak.localmeshai.ai.image.ImageBackendKind.Bonsai) &&
                                        selectedT2iModel == null && installedT2iModels.isEmpty()) installedBonsaiModels.firstOrNull() else null
                                    if (bonsaiToRun != null) {
                                        val parsedSeed = bonsaiSeedInput.trim().toLongOrNull()
                                        attachmentMenuExpanded = false
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val acceptedImg = chatViewModel.generateBonsaiImage(
                                            prompt = genPrompt,
                                            bonsaiModel = bonsaiToRun,
                                            size = bonsaiSize,
                                            threads = bonsaiThreads,
                                            seed = parsedSeed,
                                            userDisplayPrompt = rawPrompt
                                        )
                                        if (acceptedImg) {
                                            scrollController.onUserMessageSent()
                                            chatViewModel.clearDraftText()
                                        }
                                        return@send
                                    }
                                    val t2iModel = selectedT2iModel
                                        ?: selectedModel?.takeIf { com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(it) }
                                            ?.let { com.shounak.localmeshai.ai.image.OnnxT2iCatalog.resolveInstalled(it) }
                                        ?: installedT2iModels.firstOrNull().takeIf {
                                            canFallBackTo(selectedModel, com.shounak.localmeshai.ai.image.ImageBackendKind.OnnxMiniT2i)
                                        }
                                    if (t2iModel == null) {
                                        val msg = missingImageModelMessage(selectedModel)
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        return@send
                                    }
                                    attachmentMenuExpanded = false
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val acceptedImg = chatViewModel.generateImage(
                                        prompt = genPrompt,
                                        t2iModel = t2iModel,
                                        userDisplayPrompt = rawPrompt
                                    )
                                    if (acceptedImg) {
                                        scrollController.onUserMessageSent()
                                        chatViewModel.clearDraftText()
                                    }
                                    return@send
                                }
                                if (!effectiveSupportsAttachments && (selectedBitmap != null || selectedAudioUri != null || selectedAudioBytes?.isNotEmpty() == true)) {
                                    Toast.makeText(context, "Start a multimodal chat to send the image or audio. Your draft was kept.", Toast.LENGTH_LONG).show()
                                    return@send
                                }
                                attachmentMenuExpanded = false
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val documentUri = selectedFileUri
                                val documentName = selectedFileName ?: "document"
                                val accepted = if (effectiveSupportsAttachments) {
                                    visionViewModel.ask(
                                        bitmap = selectedBitmap,
                                        question = textState.trim(),
                                        fileUri = documentUri,
                                        fileName = if (documentUri != null) documentName else null,
                                        audioUri = selectedAudioUri,
                                        audioName = selectedAudioName,
                                        audioBytes = selectedAudioBytes,
                                        thinkingMode = thinkingMode
                                    )
                                } else {
                                    chatViewModel.sendMessage(
                                        text = textState.trim(),
                                        documentUri = documentUri,
                                        documentName = if (documentUri != null) documentName else null
                                    )
                                }
                                if (accepted) {
                                    scrollController.onUserMessageSent()
                                    selectedBitmap = null
                                    selectedFileUri = null
                                    selectedFileName = null
                                    selectedAudioUri = null
                                    selectedAudioName = null
                                    selectedAudioBytes = null
                                    chatViewModel.clearDraftText()
                                    if (effectiveSupportsAttachments) {
                                        visionViewModel.currentSessionId.value?.let { visionSid ->
                                            chatViewModel.rekeyDraftContext("vision:$visionSid")
                                        }
                                    }
                                }
                            },
                            onStop = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                when {
                                    imageGenerationState.isActive -> chatViewModel.cancelImageGeneration()
                                    effectiveSupportsAttachments -> visionViewModel.stopAnalyzing()
                                    else -> chatViewModel.stopGenerating()
                                }
                            }
                        )
                    }
                }
                }
            }

            // Edge-to-edge progressive blur behind status bar icons and floating top controls.
            StatusBarProgressiveBlur(
                hazeState = hazeState,
                modifier = Modifier.align(Alignment.TopCenter),
                fadeHeight = 52.dp
            )

            // LAYER 2: Floating top controls (aligned at TopCenter over message list)
            ChatTopControlsOverlay(
                modifier = Modifier.align(Alignment.TopCenter),
                onTopControlsHeightChanged = { topControlsHeight = it },
                selectedModel = selectedModel,
                isModelReady = isModelReady,
                isVisionModelReady = isVisionModelReady,
                appSettingsData = appSettingsData,
                effectiveSupportsAttachments = effectiveSupportsAttachments,
                visionActiveBackend = visionActiveBackend,
                chatActiveBackend = chatActiveBackend,
                selectedVisionModelPath = selectedVisionModelPath,
                selectedTextModelPath = selectedTextModelPath,
                visionMessages = visionMessages,
                textMessages = textMessages,
                visionTokensPerSecond = visionTokensPerSecond,
                chatTokensPerSecond = chatTokensPerSecond,
                visionLastInferenceMs = visionLastInferenceMs,
                chatLastInferenceMs = chatLastInferenceMs,
                activeSessionState = activeSessionState,
                isChatStarted = isChatStarted,
                isTemporaryChat = isTemporaryChat,
                isBusyWithInference = isBusyWithInference,
                isNewChat = isNewChat,
                isCurrentChatPinned = isCurrentChatPinned,
                activeSessionKind = activeSessionKind,
                activeHistorySessionId = activeHistorySessionId,
                canPin = true,
                canCompact = isChatStarted,
                showContextIndicator = showContextIndicator,
                contextBudget = contextBudget,
                isFindInChatOpen = isFindInChatOpen,
                findInChatQuery = findInChatQuery,
                findMatchIndices = findMatchIndices,
                activeFindMatchIdx = activeFindMatchIdx,
                activeError = activeError,
                isRetryingModels = mainViewModel.retryingModelIds.isNotEmpty(),
                hazeState = hazeState,
                onHistory = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                    showHistory = true
                },
                onToggleTemporary = {
                    if (isBusyWithInference) {
                        Toast.makeText(context, "Wait for the current operation to finish", Toast.LENGTH_SHORT).show()
                    } else {
                        val next = !isTemporaryChat
                        if (isNewChat) {
                            val changed = com.shounak.localmeshai.features.ConversationPrivacy.setNewDraftMode(
                                next,
                                active = if (effectiveSupportsAttachments) visionViewModel::setTemporaryChat else chatViewModel::setTemporaryChat,
                                other = if (effectiveSupportsAttachments) chatViewModel::setTemporaryChat else visionViewModel::setTemporaryChat
                            )
                            if (changed) {
                                Toast.makeText(
                                    context,
                                    if (next) "Temporary chat on — history won't be saved"
                                    else "Temporary chat off — conversations will be saved",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            startFreshChat()
                            com.shounak.localmeshai.features.ConversationPrivacy.setNewDraftMode(
                                next,
                                active = if (effectiveSupportsAttachments) visionViewModel::setTemporaryChat else chatViewModel::setTemporaryChat,
                                other = if (effectiveSupportsAttachments) chatViewModel::setTemporaryChat else visionViewModel::setTemporaryChat
                            )
                            Toast.makeText(
                                context,
                                if (next) "Started new temporary chat"
                                else "Started new chat (saved)",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                onNewChat = { startFreshChat() },
                onFindInChat = { isFindInChatOpen = true },
                onTogglePin = {
                    val sid = activeHistorySessionId
                    if (sid == null) {
                        Toast.makeText(
                            context,
                            if (isTemporaryChat) "Temporary chats cannot be pinned" else "Start a saved chat first to pin",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        val nextPinned = !isCurrentChatPinned
                        workspacePreferences.togglePin(activeSessionKind, sid)
                        Toast.makeText(
                            context,
                            if (nextPinned) "Chat pinned" else "Chat unpinned",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onDeleteChat = { showDeleteCurrentChatConfirm = true },
                onShareChat = if (isChatStarted) {
                    {
                        val textSid = currentSessionId ?: pendingSessionId
                        val shareSid = (if (effectiveSupportsAttachments) visionCurrentSessionId else textSid)
                            ?: java.util.UUID.randomUUID().toString()
                        val shareTitle = if (effectiveSupportsAttachments) {
                            visionViewModel.imageChatSessions.firstOrNull { it.id == visionCurrentSessionId }?.title
                                ?: visionMessages.firstOrNull { it.isUser }?.text?.take(48)
                                ?: "Shared Solus Chat"
                        } else {
                            chatViewModel.chatSessions.firstOrNull { it.id == textSid }?.title
                                ?: textMessages.firstOrNull { it.isUser }?.text?.take(48)
                                ?: "Shared Solus Chat"
                        }
                        val msgs = if (effectiveSupportsAttachments) {
                            visionMessages.map { com.shounak.localmeshai.data.SharedChatMessage(it.isUser, it.text) }
                        } else {
                            textMessages.map { com.shounak.localmeshai.data.SharedChatMessage(it.isUser, it.text) }
                        }
                        val hasMedia = if (effectiveSupportsAttachments) {
                            visionMessages.any { !it.imagePath.isNullOrBlank() || it.bitmap != null || !it.documentPath.isNullOrBlank() || !it.audioPath.isNullOrBlank() }
                        } else {
                            textMessages.any { !it.imagePath.isNullOrBlank() || !it.documentPath.isNullOrBlank() }
                        }
                        activeShareSnapshot = com.shounak.localmeshai.features.ShareableChatSnapshot(
                            sessionId = shareSid,
                            title = shareTitle,
                            modelName = selectedModel?.cleanDisplayName,
                            messages = msgs,
                            hasMediaOrAttachments = hasMedia
                        )
                    }
                } else null,
                onCompactChat = {
                    when {
                        effectiveSupportsAttachments -> Toast.makeText(context, "Compact chat is available for text chats only", Toast.LENGTH_SHORT).show()
                        isBusyWithInference -> Toast.makeText(context, "Wait for the current operation to finish", Toast.LENGTH_SHORT).show()
                        activeMessageCount < 2 -> Toast.makeText(context, "Need at least 2 messages to compact", Toast.LENGTH_SHORT).show()
                        else -> chatViewModel.compactCurrentChat { _, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onFindQueryChange = {
                    findInChatQuery = it
                    activeFindMatchIdx = 0
                },
                onFindPrevious = {
                    if (findMatchIndices.isNotEmpty()) {
                        activeFindMatchIdx = (activeFindMatchIdx - 1 + findMatchIndices.size) % findMatchIndices.size
                    }
                },
                onFindNext = {
                    if (findMatchIndices.isNotEmpty()) {
                        activeFindMatchIdx = (activeFindMatchIdx + 1) % findMatchIndices.size
                    }
                },
                onFindClose = {
                    isFindInChatOpen = false
                    findInChatQuery = ""
                    activeFindMatchIdx = 0
                }
            )

            ChatFullscreenAndShareOverlays(
                fullscreenMessageIndex = fullscreenMessageIndex,
                fullscreenVisionMessageIndex = fullscreenVisionMessageIndex,
                fullscreenGeneratedImageMessage = fullscreenGeneratedImageMessage,
                activeShareSnapshot = activeShareSnapshot,
                pendingImportPayload = pendingImportPayload,
                chatViewModel = chatViewModel,
                visionViewModel = visionViewModel,
                hazeState = hazeState,
                onCloseFullscreenMessage = { fullscreenMessageIndex = null },
                onCloseFullscreenVisionMessage = { fullscreenVisionMessageIndex = null },
                onCloseGeneratedImage = { fullscreenGeneratedImageMessage = null },
                onDismissShare = { activeShareSnapshot = null },
                onImportSharedChat = { payload ->
                    val importedId = chatViewModel.importSharedChat(payload)
                    pendingImportPayload = null
                    openTextSessionFromUi(importedId)
                    Toast.makeText(context, "Imported shared chat", Toast.LENGTH_SHORT).show()
                },
                onCancelImport = { pendingImportPayload = null }
            )
        }
    }

        ChatHistoryHost(
            visible = showHistory,
            currentTextSessionId = currentSessionId ?: pendingSessionId,
            currentVisionSessionId = visionCurrentSessionId,
            isVisionModeActive = effectiveSupportsAttachments,
            selectedModelName = selectedModel?.cleanDisplayName,
            chatViewModel = chatViewModel,
            visionViewModel = visionViewModel,
            mainViewModel = mainViewModel,
            hazeState = hazeState,
            onSelectTextSession = ::openTextSessionFromUi,
            onSelectVisionSession = ::openVisionSessionFromUi,
            onShare = { activeShareSnapshot = it },
            onNewChat = {
                startFreshChat()
                showHistory = false
            },
            onActiveVisionChatDeleted = { activeHistoryChatType = null },
            onClearAll = { showClearConfirm = true },
            onDismiss = { showHistory = false },
            onGoToModels = onGoToModels,
            onOpenKnowledgeBase = { showKnowledgeBase = true }
        )
    }

    if (voiceModeState.isOpen) {
        ChatScreenVoiceOverlayHost(
            voiceModeState = voiceModeState,
            downloadedChatModels = downloadedChatModels,
            selectedModel = selectedModel,
            selectedModelPath = selectedModelPath,
            selectedT2iModel = selectedT2iModel,
            selectedBonsaiModel = selectedBonsaiModel,
            selectedSdModel = selectedSdModel,
            selectedSupportsAttachments = selectedSupportsAttachments,
            isVisionInitializing = isVisionInitializing,
            isInitializing = isInitializing,
            isCurrentModelReady = isCurrentModelReady,
            isCurrentModelBusy = isCurrentModelBusy,
            isModelReady = isModelReady,
            isVisionModelReady = isVisionModelReady,
            voiceConversationController = voiceConversationController,
            mainViewModel = mainViewModel,
            chatViewModel = chatViewModel,
            visionViewModel = visionViewModel,
            context = context,
            hazeState = hazeState,
            onClearActiveHistoryChatType = { activeHistoryChatType = null },
            onGoToModels = onGoToModels,
            onRequestAudioPermission = { voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        )
    }
}

// These live outside ChatScreen on purpose: that composable is at the JVM's 64 KB method limit.

private fun imageBackendKindOf(model: ModelInfo?): com.shounak.localmeshai.ai.image.ImageBackendKind? = when {
    model == null -> null
    com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(model) ->
        com.shounak.localmeshai.ai.image.ImageBackendKind.StableDiffusionCpp
    com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(model) ->
        com.shounak.localmeshai.ai.image.ImageBackendKind.Bonsai
    com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(model) ->
        com.shounak.localmeshai.ai.image.ImageBackendKind.OnnxMiniT2i
    else -> null
}

/** A selected image model is never handed to another engine (an SDXL GGUF falling through to MiniT2I). */
private fun canFallBackTo(selectedModel: ModelInfo?, candidate: com.shounak.localmeshai.ai.image.ImageBackendKind): Boolean =
    com.shounak.localmeshai.ai.image.imageFallbackAllowed(imageBackendKindOf(selectedModel), candidate)

private fun missingImageModelMessage(selectedModel: ModelInfo?): String = when (imageBackendKindOf(selectedModel)) {
    com.shounak.localmeshai.ai.image.ImageBackendKind.OnnxMiniT2i ->
        "MiniT2I model files (minit2i.onnx + minit2i.onnx.data + vocab.json) are incomplete."
    null -> "Download an image generation model in Model Manager first."
    else -> "The selected image model isn't ready: its files are missing or incomplete. Check it in Model Manager."
}

@Composable
private fun ChatHistoryHost(
    visible: Boolean,
    currentTextSessionId: String?,
    currentVisionSessionId: String?,
    isVisionModeActive: Boolean,
    selectedModelName: String?,
    chatViewModel: ChatViewModel,
    visionViewModel: VisionViewModel,
    mainViewModel: MainViewModel,
    hazeState: HazeState,
    onSelectTextSession: (String) -> Unit,
    onSelectVisionSession: (String) -> Unit,
    onShare: (com.shounak.localmeshai.features.ShareableChatSnapshot) -> Unit,
    onNewChat: () -> Unit,
    onActiveVisionChatDeleted: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
    onGoToModels: (() -> Unit)?,
    onOpenKnowledgeBase: () -> Unit
) {
    val workspacePreferences = com.shounak.localmeshai.features.WorkspacePreferences.get(LocalContext.current)

    // A tapped "Response ready" notification opens its chat.
    val pendingOpenChatSessionId by mainViewModel.pendingOpenChatSessionId.collectAsState()
    LaunchedEffect(pendingOpenChatSessionId, chatViewModel.chatSessions.size) {
        val sessionId = pendingOpenChatSessionId ?: return@LaunchedEffect
        // History may still be loading after a cold start; wait for it before giving up on the id.
        if (chatViewModel.chatSessions.none { it.id == sessionId }) {
            if (chatViewModel.chatSessions.isEmpty()) return@LaunchedEffect
        } else {
            onSelectTextSession(sessionId)
        }
        mainViewModel.consumePendingOpenChatSession()
    }

    ChatHistoryDrawer(
        visible = visible,
        draftSessionIdsFlow = chatViewModel.sessionIdsWithDrafts,
        textSessions = chatViewModel.chatSessions,
        visionSessions = visionViewModel.imageChatSessions,
        currentTextSessionId = currentTextSessionId,
        currentVisionSessionId = currentVisionSessionId,
        isVisionModeActive = isVisionModeActive,
        onSelectTextSession = onSelectTextSession,
        onSelectVisionSession = onSelectVisionSession,
        onShareTextSession = { session ->
            onShare(com.shounak.localmeshai.features.ShareableChatSnapshot(
                sessionId = session.id,
                title = workspacePreferences.title("text", session.id, session.title),
                modelName = selectedModelName,
                messages = session.messages.map { com.shounak.localmeshai.data.SharedChatMessage(it.isUser, it.text) },
                hasMediaOrAttachments = session.messages.any { !it.imagePath.isNullOrBlank() || !it.documentPath.isNullOrBlank() }
            ))
        },
        onShareVisionSession = { session ->
            val msgs = if (session.messages.isNotEmpty()) {
                session.messages.map { com.shounak.localmeshai.data.SharedChatMessage(it.isUser, it.text) }
            } else {
                listOfNotNull(
                    session.question.takeIf { it.isNotBlank() }?.let { com.shounak.localmeshai.data.SharedChatMessage(true, it) },
                    session.answer.takeIf { it.isNotBlank() }?.let { com.shounak.localmeshai.data.SharedChatMessage(false, it) }
                )
            }
            val hasMedia = !session.imagePath.isNullOrBlank() || !session.audioPath.isNullOrBlank() ||
                session.messages.any { !it.imagePath.isNullOrBlank() || it.bitmap != null || !it.documentPath.isNullOrBlank() || !it.audioPath.isNullOrBlank() }
            onShare(com.shounak.localmeshai.features.ShareableChatSnapshot(
                sessionId = session.id,
                title = workspacePreferences.title("vision", session.id, session.title),
                modelName = selectedModelName,
                messages = msgs,
                hasMediaOrAttachments = hasMedia
            ))
        },
        onNewChat = onNewChat,
        onDeleteTextSession = chatViewModel::deleteChatSession,
        onDeleteVisionSession = { sessionId ->
            val wasActive = currentVisionSessionId == sessionId
            chatViewModel.clearSessionDraft("vision:$sessionId")
            if (wasActive) {
                onActiveVisionChatDeleted()
                chatViewModel.clearDraftContextIfActive("vision:$sessionId")
            }
            visionViewModel.deleteChatSession(sessionId)
        },
        onDeleteTextSessions = chatViewModel::deleteChatSessions,
        onDeleteVisionSessions = { sessionIds ->
            val distinctIds = sessionIds.distinct()
            distinctIds.forEach { sessionId ->
                chatViewModel.clearSessionDraft("vision:$sessionId")
                if (currentVisionSessionId == sessionId) {
                    onActiveVisionChatDeleted()
                    chatViewModel.clearDraftContextIfActive("vision:$sessionId")
                }
            }
            visionViewModel.deleteChatSessions(distinctIds)
        },
        onClearAll = onClearAll,
        onDismiss = onDismiss,
        hazeState = hazeState,
        onSettings = { mainViewModel.openSettings(false) },
        onGoToModels = onGoToModels,
        onOpenKnowledgeBase = onOpenKnowledgeBase
    )
}

@Composable
private fun ComposerDraftInputField(
    text: String,
    onDraftTextChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onOverflowChanged: (Boolean) -> Unit,
    canEditDraft: Boolean,
    reduceMotion: Boolean,
    placeholderText: String,
    charCount: Int
) {
    val draftScrollState = rememberScrollState()
    var composerLineCount by remember { mutableStateOf(1) }
    LaunchedEffect(draftScrollState, text) {
        snapshotFlow {
            text.isNotEmpty() && (draftScrollState.maxValue > 0 || composerLineCount >= 4)
        }.collect { overflowing ->
            onOverflowChanged(overflowing)
        }
    }
    val draftFadeHeightPx = with(LocalDensity.current) { 22.dp.toPx() }
    // The cursor lives with the field. A draft restored from storage, or a different chat's draft,
    // arrives as new text from outside and must leave the cursor at the end, not at the start.
    var fieldValue by remember { mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length))) }
    LaunchedEffect(text) {
        if (text != fieldValue.text) {
            fieldValue = TextFieldValue(text = text, selection = TextRange(text.length))
        }
    }
    BasicTextField(
        value = fieldValue,
        onValueChange = { updated ->
            val textChanged = updated.text != fieldValue.text
            fieldValue = updated
            if (textChanged) onDraftTextChange(updated.text)
        },
        onTextLayout = { layoutResult -> composerLineCount = layoutResult.lineCount },
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { onFocusChanged(it.isFocused) }
            .animateContentSize(
                animationSpec = if (reduceMotion) {
                    androidx.compose.animation.core.snap()
                } else {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = 420f
                    )
                }
            ),
        enabled = canEditDraft,
        minLines = 1,
        maxLines = Int.MAX_VALUE,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { innerTextField ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(
                            min = 44.dp,
                            max = LocalComposerTextMaxHeight.current
                        )
                        .verticalScroll(draftScrollState)
                        .graphicsLayer(
                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                        )
                        .drawWithContent {
                            drawContent()
                            if (draftScrollState.value > 0) {
                                val fadeFraction = (draftFadeHeightPx / size.height.coerceAtLeast(1f))
                                    .coerceIn(0f, 1f)
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        fadeFraction to Color.Black
                                    ),
                                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                )
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = placeholderText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    innerTextField()
                }
                if (charCount > 300) {
                    Text(
                        "$charCount chars",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                    )
                }
            }
        }
    )
}

@Composable
private fun BonsaiComposerParamsRow(
    is512Installed: Boolean,
    bonsaiSize: Int,
    bonsaiThreads: Int,
    bonsaiSeedInput: String,
    bonsaiTokenCount: Int,
    bonsaiMaxTokens: Int,
    bonsaiOverTokenLimit: Boolean,
    hazeState: HazeState,
    onSizeChange: (Int) -> Unit,
    onThreadsChange: (Int) -> Unit,
    onSeedChange: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(256, 512).forEach { candidateSize ->
            val enabledSize = candidateSize == 256 || is512Installed
            val selectedSize = bonsaiSize == candidateSize
            Surface(
                onClick = { if (enabledSize) onSizeChange(candidateSize) },
                enabled = enabledSize,
                shape = RoundedCornerShape(10.dp),
                color = if (selectedSize) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    0.8.dp,
                    if (selectedSize) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                )
            ) {
                Text(
                    text = if (candidateSize == 512 && !is512Installed) "512×512 (Add-on)" else "${candidateSize}×${candidateSize}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!enabledSize) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    else if (selectedSize) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }
        Surface(
            onClick = {
                onThreadsChange(
                    when (bonsaiThreads) {
                        4 -> 5
                        5 -> 6
                        else -> 4
                    }
                )
            },
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        ) {
            Text(
                text = "${bonsaiThreads}T CPU",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
            )
        }
        SeedParamChip(
            seedInput = bonsaiSeedInput,
            hazeState = hazeState,
            onSeedChange = onSeedChange
        )
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (bonsaiOverTokenLimit) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = "$bonsaiTokenCount/$bonsaiMaxTokens tok",
                style = MaterialTheme.typography.labelSmall,
                color = if (bonsaiOverTokenLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
            )
        }
    }
}
@Composable
private fun SdComposerParamsRow(
    defaults: com.shounak.localmeshai.ai.image.SdGenerationDefaults,
    sdSize: Int,
    sdSampler: com.shounak.localmeshai.ai.image.SdSampleMethod,
    sdSteps: Int,
    sdCfgScale: Float,
    sdSeedInput: String,
    hazeState: HazeState,
    onSizeChange: (Int) -> Unit,
    onSamplerChange: (com.shounak.localmeshai.ai.image.SdSampleMethod) -> Unit,
    onStepsChange: (Int) -> Unit,
    onCfgChange: (Float) -> Unit,
    onSeedChange: (String) -> Unit
) {
    val sizeOptions = listOf(384, 512, 640, 768)
    val samplerOptions = listOf(
        com.shounak.localmeshai.ai.image.SdSampleMethod.LCM,
        com.shounak.localmeshai.ai.image.SdSampleMethod.EULER_A,
        com.shounak.localmeshai.ai.image.SdSampleMethod.EULER,
        com.shounak.localmeshai.ai.image.SdSampleMethod.DPM_PP_2M,
        com.shounak.localmeshai.ai.image.SdSampleMethod.DDIM_TRAILING,
        com.shounak.localmeshai.ai.image.SdSampleMethod.TCD
    )
    val stepOptions = remember(defaults.minSteps, defaults.maxSteps, defaults.isLcm) {
        val candidates = if (defaults.isLcm) {
            listOf(1, 2, 4, 6, 8, 12, 16, 20)
        } else {
            listOf(4, 8, 12, 16, 20, 25, 30, 40, 50)
        }
        candidates.filter { it in defaults.minSteps..defaults.maxSteps }
            .ifEmpty { listOf(defaults.steps) }
    }
    val cfgOptions = if (defaults.isLcm) {
        listOf(1.0f, 1.2f, 1.5f, 1.8f, 2.0f, 3.0f)
    } else {
        listOf(1.5f, 3.0f, 5.0f, 7.0f, 7.5f, 9.0f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ParamDropdownChip(
            label = "${sdSize}×${sdSize}",
            selectedValue = sdSize,
            options = sizeOptions,
            optionLabel = { "${it}×${it}" },
            highlighted = true,
            hazeState = hazeState,
            onSelect = onSizeChange
        )
        ParamDropdownChip(
            label = sdSampler.displayName,
            selectedValue = sdSampler,
            options = samplerOptions,
            optionLabel = { it.displayName },
            highlighted = false,
            hazeState = hazeState,
            onSelect = onSamplerChange
        )
        ParamDropdownChip(
            label = "$sdSteps steps",
            selectedValue = sdSteps,
            options = stepOptions,
            optionLabel = { "$it steps" },
            highlighted = false,
            hazeState = hazeState,
            onSelect = onStepsChange
        )
        ParamDropdownChip(
            label = String.format(java.util.Locale.US, "CFG %.1f", sdCfgScale),
            selectedValue = cfgOptions.firstOrNull { kotlin.math.abs(it - sdCfgScale) < 0.05f } ?: sdCfgScale,
            options = cfgOptions,
            optionLabel = { String.format(java.util.Locale.US, "CFG %.1f", it) },
            highlighted = false,
            hazeState = hazeState,
            onSelect = onCfgChange
        )
        SeedParamChip(
            seedInput = sdSeedInput,
            hazeState = hazeState,
            onSeedChange = onSeedChange
        )
    }
}

@Composable
private fun <T> ParamDropdownChip(
    label: String,
    selectedValue: T,
    options: List<T>,
    optionLabel: (T) -> String,
    highlighted: Boolean,
    hazeState: HazeState,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var lastDismissTime by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "sd_param_chip_arrow"
    )

    BackHandler(enabled = expanded) {
        expanded = false
    }

    Box {
        Surface(
            onClick = {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastDismissTime > 250L) {
                    expanded = !expanded
                }
            },
            shape = RoundedCornerShape(10.dp),
            color = if (highlighted) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = BorderStroke(
                0.8.dp,
                if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                }
            )
        ) {
            Row(
                modifier = Modifier.padding(start = 8.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
                Icon(
                    imageVector = AppIcons.Dropdown,
                    contentDescription = null,
                    modifier = Modifier
                        .size(14.dp)
                        .rotate(arrowRotation),
                    tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        GlassDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                lastDismissTime = android.os.SystemClock.uptimeMillis()
            },
            hazeState = hazeState,
            offset = androidx.compose.ui.unit.DpOffset(0.dp, (-6).dp),
            transformOrigin = TransformOrigin(0.5f, 1f),
            properties = PopupProperties(focusable = false)
        ) {
            options.forEach { option ->
                val isSelected = option == selectedValue
                androidx.compose.material3.DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = optionLabel(option),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = AppIcons.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        lastDismissTime = android.os.SystemClock.uptimeMillis()
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun ImageGenerationWakeEffect(isGeneratingImage: Boolean) {
    val wakeView = LocalView.current
    DisposableEffect(isGeneratingImage, wakeView) {
        var ctx: android.content.Context? = wakeView.context
        var hostActivity: android.app.Activity? = null
        while (ctx != null) {
            if (ctx is android.app.Activity) {
                hostActivity = ctx
                break
            }
            ctx = (ctx as? android.content.ContextWrapper)?.baseContext
        }
        val activityWindow = hostActivity?.window
        if (isGeneratingImage) {
            wakeView.keepScreenOn = true
            activityWindow?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            wakeView.keepScreenOn = false
            activityWindow?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

@Composable
private fun ComposerImagePreviewChip(
    bitmap: android.graphics.Bitmap,
    hazeState: HazeState,
    onRemove: () -> Unit
) {
    var previewTilted by remember(bitmap) { mutableStateOf(false) }
    LaunchedEffect(bitmap) {
        previewTilted = true
    }
    val previewTilt by animateFloatAsState(
        targetValue = if (previewTilted) -1.5f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "chat_preview_tilt"
    )
    Box(
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .size(72.dp)
            .fluidReveal(initialScale = 0.72f, initialYOffset = 8.dp)
            .graphicsLayer { rotationZ = previewTilt }
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Selected image preview",
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop
        )
        LiquidGlassButton(
            onClick = onRemove,
            hazeState = hazeState,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 7.dp, y = (-7).dp)
                .size(24.dp),
            shape = RoundedCornerShape(12.dp),
            tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.18f),
            contentPadding = PaddingValues(0.dp)
        ) {
            Icon(AppIcons.Close, contentDescription = "Remove image", modifier = Modifier.size(13.dp))
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
}

@Composable
private fun ComposerFilePreviewChip(
    fileName: String,
    hazeState: HazeState,
    onRemove: () -> Unit
) {
    Box(
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .fluidReveal(initialScale = 0.94f, initialYOffset = 6.dp)
            .glassEffect(
                hazeState = hazeState,
                shape = RoundedCornerShape(16.dp),
                blurRadius = 14.dp,
                tintColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                borderAlpha = 0.28f
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(end = 28.dp)
        ) {
            Icon(
                imageVector = AppIcons.File,
                contentDescription = "Attached file",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "RAG Document Knowledge Base",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        LiquidGlassButton(
            onClick = onRemove,
            hazeState = hazeState,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 8.dp, y = (-8).dp)
                .size(24.dp),
            shape = RoundedCornerShape(12.dp),
            tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.18f),
            contentPadding = PaddingValues(0.dp)
        ) {
            Icon(AppIcons.Close, contentDescription = "Remove file", modifier = Modifier.size(13.dp))
        }
    }
}

@Composable
private fun SeedParamChip(
    seedInput: String,
    hazeState: HazeState,
    onSeedChange: (String) -> Unit
) {
    var showSeedDialog by remember { mutableStateOf(false) }
    var draftSeed by remember(seedInput, showSeedDialog) { mutableStateOf(seedInput) }
    val hasCustomSeed = seedInput.isNotBlank()

    Surface(
        onClick = {
            draftSeed = seedInput
            showSeedDialog = true
        },
        shape = RoundedCornerShape(10.dp),
        color = if (hasCustomSeed) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            0.8.dp,
            if (hasCustomSeed) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            }
        )
    ) {
        Text(
            text = if (hasCustomSeed) "Seed: $seedInput" else "Seed: Auto",
            style = MaterialTheme.typography.labelSmall,
            color = if (hasCustomSeed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }

    if (showSeedDialog) {
        com.shounak.localmeshai.ui.components.GlassContentDialog(
            onDismissRequest = { showSeedDialog = false },
            hazeState = hazeState,
            title = { Text("Generation Seed") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Leave empty for a random seed on each generation, or enter a fixed number to reproduce results.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = draftSeed,
                        onValueChange = { s ->
                            if (s.length <= 12 && s.all { it.isDigit() }) {
                                draftSeed = s
                            }
                        },
                        singleLine = true,
                        label = { Text("Seed") },
                        placeholder = { Text("Auto (random)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                com.shounak.localmeshai.ui.components.GlassActionButton(
                    onClick = {
                        onSeedChange(draftSeed.trim())
                        showSeedDialog = false
                    },
                    hazeState = hazeState
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                com.shounak.localmeshai.ui.components.GlassActionButton(
                    onClick = {
                        onSeedChange("")
                        showSeedDialog = false
                    },
                    hazeState = hazeState
                ) {
                    Text("Auto")
                }
            }
        )
    }
}

@Composable
private fun ChatScreenVoiceOverlayHost(
    voiceModeState: com.shounak.localmeshai.models.state.VoiceModeUiState,
    downloadedChatModels: List<ModelInfo>,
    selectedModel: ModelInfo?,
    selectedModelPath: String?,
    selectedT2iModel: com.shounak.localmeshai.ai.image.InstalledOnnxT2iModel?,
    selectedBonsaiModel: com.shounak.localmeshai.ai.image.bonsai.InstalledBonsaiModel?,
    selectedSdModel: com.shounak.localmeshai.ai.image.InstalledSdGgufModel?,
    selectedSupportsAttachments: Boolean,
    isVisionInitializing: Boolean,
    isInitializing: Boolean,
    isCurrentModelReady: Boolean,
    isCurrentModelBusy: Boolean,
    isModelReady: Boolean,
    isVisionModelReady: Boolean,
    voiceConversationController: com.shounak.localmeshai.ai.voice.VoiceConversationController,
    mainViewModel: MainViewModel,
    chatViewModel: ChatViewModel,
    visionViewModel: VisionViewModel,
    context: Context,
    hazeState: HazeState,
    onClearActiveHistoryChatType: () -> Unit,
    onGoToModels: (() -> Unit)?,
    onRequestAudioPermission: () -> Unit
) {
    ChatVoiceModeSection(
        voiceModeState = voiceModeState,
        downloadedChatModels = downloadedChatModels,
        selectedModel = selectedModel,
        selectedModelPath = selectedModelPath,
        selectedT2iModel = selectedT2iModel,
        selectedBonsaiModel = selectedBonsaiModel,
        selectedSdModel = selectedSdModel,
        selectedSupportsAttachments = selectedSupportsAttachments,
        isVisionInitializing = isVisionInitializing,
        isInitializing = isInitializing,
        isCurrentModelReady = isCurrentModelReady,
        voiceConversationController = voiceConversationController,
        hazeState = hazeState,
        onSelectModel = { model ->
            val target = model.localPath ?: model.id
            val isAlreadySelected = selectedModelPath != null &&
                (model.id == selectedModelPath || model.localPath == selectedModelPath)
            if (isAlreadySelected && (isCurrentModelReady || isCurrentModelBusy)) {
                return@ChatVoiceModeSection
            }
            voiceConversationController.onLlmReadinessChanged(false)
            onClearActiveHistoryChatType()
            if (model.isMultimodal) {
                mainViewModel.selectVisionModel(target)
                visionViewModel.automaticModelSelection.clear()
                if (isAlreadySelected && !isVisionModelReady) {
                    val unsafeOverride = mainViewModel.unsafeInitOverrideIds.contains(model.id) ||
                        InitCrashGuard.hasSuccessfulRetry(context, model.id)
                    visionViewModel.initModel(
                        path = target,
                        modelId = model.id,
                        modelName = model.name,
                        modelSize = model.size,
                        contextWindowTokens = model.effectiveContextWindowTokens,
                        supportsAudioInput = model.supportsAudio,
                        allowUnsafeOverride = unsafeOverride,
                        forceReload = true,
                        bundle = model.bundle
                    )
                }
            } else {
                mainViewModel.selectTextModel(target)
                chatViewModel.automaticModelSelection.clear()
                if (isAlreadySelected && !isModelReady) {
                    val unsafeOverride = mainViewModel.unsafeInitOverrideIds.contains(model.id) ||
                        InitCrashGuard.hasSuccessfulRetry(context, model.id)
                    chatViewModel.initModel(
                        path = target,
                        modelId = model.id,
                        modelName = model.name,
                        modelSize = model.size,
                        contextWindowTokens = model.effectiveContextWindowTokens,
                        allowUnsafeOverride = unsafeOverride,
                        bundle = model.bundle,
                        deferLoad = false,
                        forceReload = true
                    )
                }
            }
        },
        onOpenModelsTab = {
            voiceConversationController.close()
            onGoToModels?.invoke()
        },
        onRequestAudioPermission = onRequestAudioPermission
    )
}

private tailrec fun Context.findLifecycleOwner(): LifecycleOwner? {
    return when (this) {
        is LifecycleOwner -> this
        is ContextWrapper -> baseContext.findLifecycleOwner()
        else -> null
    }
}

private fun ModelInfo?.supportsAudioInputByMetadata(): Boolean {
    val model = this ?: return false
    return model.supportsAudio
}

private fun File.containsAudioModelAssets(): Boolean {
    if (!exists()) return false
    val audioMarkers = listOf("AUDIO_ENCODER", "AUDIO_ADAPTER", "AUDIO_EMBEDDER", "AUDIO")
    return when {
        isDirectory -> walkTopDown()
            .take(80)
            .any { file -> audioMarkers.any { marker -> file.name.contains(marker, ignoreCase = true) } }
        else -> runCatching {
            ZipFile(this).use { zip ->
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
    val markerBytes = markers.map { it.uppercase(Locale.US).toByteArray(Charsets.US_ASCII) }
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

private class MicRecordingController {
    @Volatile
    var isStopRequested: Boolean = false
        private set

    @Volatile
    var isCancelled: Boolean = false
        private set

    @Volatile
    var isPaused: Boolean = false
        private set

    fun stop() {
        isStopRequested = true
    }

    fun cancel() {
        isCancelled = true
    }

    fun pause() {
        isPaused = true
    }

    fun resume() {
        isPaused = false
    }

    fun togglePause(): Boolean {
        isPaused = !isPaused
        return isPaused
    }
}

private data class RecordedPcmAudio(
    val wavBytes: ByteArray,
    val sampleRateHz: Int,
    val label: String,
    val cacheUri: Uri
)

@SuppressLint("MissingPermission")
private suspend fun recordPcm16Mono(
    context: Context,
    controller: MicRecordingController,
    durationMs: Long = 30_000L,
    onLevel: suspend (inputLevel: Float, speechActivity: Float, elapsedMs: Long) -> Unit = { _, _, _ -> }
): RecordedPcmAudio = withContext(Dispatchers.IO) {
    val recorder = com.shounak.localmeshai.utils.PcmRecorder(context)
    val result = recorder.record(
        maxDurationMs = durationMs,
        isStopRequested = { controller.isStopRequested },
        isCancelled = { controller.isCancelled },
        isPaused = { controller.isPaused },
        onLevel = onLevel
    )
    when (result) {
        is com.shounak.localmeshai.utils.PcmRecordingResult.Success -> {
            val cacheFile = result.cacheFile ?: error("Cache file was not generated")
            val elapsedSeconds = (result.durationMs / 1000L).coerceAtLeast(1L)
            RecordedPcmAudio(
                wavBytes = result.wavBytes,
                sampleRateHz = result.sampleRateHz,
                label = "Voice recording (${elapsedSeconds}s)",
                cacheUri = Uri.fromFile(cacheFile)
            )
        }
        is com.shounak.localmeshai.utils.PcmRecordingResult.Failure -> {
            if (result.errorType == com.shounak.localmeshai.utils.PcmRecorderErrorType.RECORDING_FAILED &&
                result.message.contains("cancelled", ignoreCase = true)
            ) {
                throw CancellationException(result.message)
            }
            val userMsg = com.shounak.localmeshai.utils.AudioUtils.getRecorderErrorMessage(result.errorType)
            throw IllegalStateException(userMsg, result.cause)
        }
    }
}

private fun pcm16RmsLevel(buffer: ByteArray, read: Int): Float {
    return AudioUtils.pcm16RmsLevel(buffer, read)
}

/**
 * Floating Aurora Glass tray for the composer's `+` actions.
 *
 * It is a sibling of the composer card on purpose: expanding or collapsing the tray animates only
 * this card, so the composer's height and its persistent Haze backdrop never flicker.
 */
@Composable
private fun ComposerAttachmentTray(
    visible: Boolean,
    hazeState: HazeState,
    supportsVision: Boolean,
    supportsAudio: Boolean,
    visionDisabledReason: String?,
    onCameraSelect: () -> Unit,
    onPhotosSelect: () -> Unit,
    onAudioSelect: () -> Unit,
    onFilesSelect: () -> Unit,
    onKnowledgeBaseSelect: () -> Unit,
    onTrayPositioned: (LayoutCoordinates) -> Unit = {}
) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.fadeIn(animationSpec = tween(200)) +
            androidx.compose.animation.expandVertically(
                expandFrom = Alignment.Bottom,
                animationSpec = tween(200)
            ),
        exit = androidx.compose.animation.fadeOut(animationSpec = tween(200)) +
            androidx.compose.animation.shrinkVertically(
                shrinkTowards = Alignment.Bottom,
                animationSpec = tween(200)
            )
    ) {
        val trayShape = RoundedCornerShape(20.dp)
        val trayScrollState = rememberScrollState()
        Box(
            modifier = Modifier
                // A single card: no wider outer container, so no dead dark region can show to
                // the right of the hairline border.
                .widthIn(min = 240.dp, max = 310.dp)
                .wrapContentHeight()
                .padding(bottom = 8.dp)
                // Clip before Haze so the card never paints square corners mid-animation.
                .clipToBounds()
                .clip(trayShape)
                .onGloballyPositioned(onTrayPositioned)
        ) {
            // Real Haze blur: `glassEffect` deliberately paints a cached translucent tint instead
            // of blurring, so the tray uses hazeEffect directly (same approach as the composer).
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(trayShape)
                    .hazeEffect(
                        state = hazeState,
                        style = HazeStyle(
                            backgroundColor = MaterialTheme.colorScheme.background,
                            blurRadius = 24.dp,
                            tint = HazeTint(
                                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.24f)
                            ),
                            noiseFactor = 0f
                        )
                    )
                    .border(
                        0.9.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.48f),
                        trayShape
                    )
            )
            Column(
                modifier = Modifier
                    // Vertical drags are consumed here, so scrolling never reaches the composer's
                    // outside-tap dismiss handler.
                    .heightIn(max = 280.dp)
                    .verticalScroll(trayScrollState)
                    .padding(6.dp)
            ) {
                AttachmentInlineMenu(
                    hazeState = hazeState,
                    supportsVision = supportsVision,
                    supportsAudio = supportsAudio,
                    visionDisabledReason = visionDisabledReason,
                    onCameraSelect = onCameraSelect,
                    onPhotosSelect = onPhotosSelect,
                    onAudioSelect = onAudioSelect,
                    onFilesSelect = onFilesSelect,
                    onKnowledgeBaseSelect = onKnowledgeBaseSelect
                )
            }
        }
    }
}

@Composable
private fun MorphingChatComposer(
    expandProgressState: State<Float>,
    isRecordingAudio: Boolean,
    text: String = "",
    onDraftTextChange: (String) -> Unit = {},
    textAtMaxHeight: Boolean = false,
    inputSlot: @Composable () -> Unit,
    models: List<ModelInfo>,
    validationStates: Map<String, ModelValidationState>,
    selectedModelPath: String?,
    isModelReady: Boolean = false,
    isInitializing: Boolean = false,
    onSelectModel: (ModelInfo) -> Unit,
    onTryAnyway: (ModelInfo) -> Unit,
    onGoToModels: (() -> Unit)? = null,
    onModelMenuExpandedChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    thinkingMode: Boolean,
    isThinkingAvailable: Boolean = true,
    canSend: Boolean,
    isGenerating: Boolean,
    canThink: Boolean,
    supportsAttachments: Boolean,
    hasAttachment: Boolean,
    supportsAudioInput: Boolean,
    hazeState: HazeState,
    attachmentMenuExpanded: Boolean,
    onToggleAttachmentMenu: (Boolean) -> Unit,
    onToggleThinking: (Boolean) -> Unit,
    onMicRecord: () -> Unit,
    onMicUnavailable: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val showSendButton = canSend || isGenerating
    val sendFlight = com.shounak.localmeshai.utils.rememberSendFlightState(
        resetImmediately = isGenerating || !showSendButton
    )
    val sendAnimationDensity = LocalDensity.current
    val attachmentMenuOpen = attachmentMenuExpanded
    LaunchedEffect(supportsAttachments) {
        if (!supportsAttachments) {
            onToggleAttachmentMenu(false)
        }
    }
    val attachmentIconRotation by animateFloatAsState(
        targetValue = if (attachmentMenuOpen) 45f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "attachment_menu_icon_rotation"
    )
    // The card itself wraps its content; only the text viewport is capped, so the bottom action
    // row (`+`, model picker, mic/send) can never be clipped by a card-level max height.
    val composerTextMaxHeight = rememberComposerViewportHeights()
    // The full-screen editor button only shows once the inline viewport has reached its cap.
    val showDraftExpandToggle = textAtMaxHeight
    var showFullscreenEditor by remember { mutableStateOf(false) }
    val thinkButtonEnabled = canThink && isThinkingAvailable
    val thinkActive = thinkButtonEnabled && thinkingMode
    val thinkContentColor = when {
        !isThinkingAvailable -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
        thinkActive -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.86f)
    }

    // The `+` tray is rendered by [ComposerAttachmentTray] above this card, never inside it.
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val canRecordAudio = supportsAttachments && supportsAudioInput

        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                // Slot 0: Input field (stays mounted at fixed tree index to preserve IME focus)
                Box(modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalComposerTextMaxHeight provides composerTextMaxHeight
                    ) {
                        inputSlot()
                    }
                }

                // Slot 1: Attachment (+) button
                Box {
                    LiquidGlassButton(
                        onClick = {
                            onToggleAttachmentMenu(!attachmentMenuExpanded)
                        },
                        hazeState = hazeState,
                        enabled = supportsAttachments,
                        modifier = Modifier
                            .size(40.dp)
                            .dropdownTriggerBounce(attachmentMenuOpen),
                        shape = CircleShape,
                        tintColor = when {
                            hasAttachment || attachmentMenuOpen -> MaterialTheme.colorScheme.primary.copy(alpha = 0.26f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Add,
                            contentDescription = if (attachmentMenuOpen) {
                                "Close attachments"
                            } else if (supportsAttachments) {
                                "Add image, audio, or file"
                            } else {
                                "Selected model does not support attachments"
                            },
                            modifier = Modifier
                                .size(22.dp)
                                .rotate(attachmentIconRotation),
                            tint = if (supportsAttachments) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f)
                        )
                    }
                }

                // Slot 2: Expanded middle row controls (Model selector & Thinking toggle)
                Row(
                    modifier = Modifier.graphicsLayer {
                        val t = if (isRecordingAudio) 1f else expandProgressState.value.coerceIn(0f, 1f)
                        val reveal = ((t - 0.16f) / 0.84f).coerceIn(0f, 1f)
                        val eased = 1f - (1f - reveal) * (1f - reveal)
                        alpha = eased
                        val scale = 0.94f + 0.06f * eased
                        scaleX = scale
                        scaleY = scale
                        translationY = (1f - eased) * 5.dp.toPx()
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        ComposerModelPicker(
                            models = models,
                            selectedPath = selectedModelPath,
                            isModelReady = isModelReady,
                            isInitializing = isInitializing,
                            onSelect = onSelectModel,
                            validationStates = validationStates,
                            onTryAnyway = onTryAnyway,
                            onGoToModels = onGoToModels,
                            onExpandedChange = onModelMenuExpandedChange,
                            hazeState = hazeState
                        )
                    }

                    if (showDraftExpandToggle) {
                        LiquidGlassButton(
                            onClick = { showFullscreenEditor = true },
                            hazeState = hazeState,
                            modifier = Modifier.size(38.dp),
                            shape = CircleShape,
                            tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Fullscreen,
                                contentDescription = "Open full-screen editor",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (canThink && isThinkingAvailable) {
                        LiquidGlassButton(
                            onClick = {
                                if (thinkButtonEnabled) {
                                    onToggleThinking(!thinkingMode)
                                }
                            },
                            hazeState = hazeState,
                            enabled = thinkButtonEnabled,
                            modifier = Modifier
                                .height(38.dp)
                                .dropdownTriggerBounce(thinkActive),
                            shape = RoundedCornerShape(19.dp),
                            tintColor = when {
                                thinkActive -> MaterialTheme.colorScheme.primaryContainer
                                thinkButtonEnabled -> MaterialTheme.colorScheme.surfaceContainerHighest
                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                AppIcons.Psychology,
                                contentDescription = if (thinkActive) "Disable thinking mode" else "Enable thinking mode",
                                tint = thinkContentColor,
                                modifier = Modifier.size(18.dp)
                            )
                            if (thinkActive) {
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Think",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = thinkContentColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Slot 3: Mic / Send / Stop button
                AnimatedContent(
                    targetState = showSendButton,
                    transitionSpec = {
                        (fadeIn(tween(180)) + scaleIn(initialScale = 0.85f)) togetherWith
                            (fadeOut(tween(130)) + scaleOut(targetScale = 0.85f))
                    },
                    label = "composer_action_mic_or_send"
                ) { isSend ->
                    if (isSend) {
                        LiquidGlassButton(
                            onClick = {
                                when {
                                    isGenerating -> onStop()
                                    canSend -> {
                                        sendFlight.launch()
                                        onSend()
                                    }
                                }
                            },
                            hazeState = hazeState,
                            enabled = isGenerating || canSend,
                            modifier = Modifier
                                .size(40.dp)
                                .graphicsLayer {
                                    val flight = sendFlight.progress.value
                                    val pulse = kotlin.math.sin(flight * Math.PI).toFloat()
                                    val s = 1f + pulse * 0.06f
                                    scaleX = s
                                    scaleY = s
                                },
                            shape = CircleShape,
                            tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            androidx.compose.animation.Crossfade(
                                targetState = isGenerating,
                                animationSpec = tween(180),
                                label = "chat_send_stop_icon"
                            ) { generating ->
                                if (generating) {
                                    Icon(AppIcons.Stop, contentDescription = "Stop responding", modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                                } else {
                                    Icon(
                                        AppIcons.Send,
                                        contentDescription = "Send",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .size(20.dp)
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
                    } else {
                        LiquidGlassButton(
                            onClick = {
                                if (canRecordAudio) {
                                    onMicRecord()
                                } else {
                                    onMicUnavailable()
                                }
                            },
                            hazeState = hazeState,
                            enabled = !isGenerating,
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            tintColor = if (canRecordAudio) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                AppIcons.Mic,
                                contentDescription = if (canRecordAudio) "Record audio" else "Selected model does not support raw audio input",
                                tint = if (canRecordAudio) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Slot 4: Hands-Free Voice Mode launcher (next to Mic when closed; smoothly above Mic when opened)
                Box(
                    modifier = Modifier.graphicsLayer {
                        alpha = if (isRecordingAudio) 0f else 1f
                    }
                ) {
                    val voiceBarColor = MaterialTheme.colorScheme.primary
                    LiquidGlassButton(
                        onClick = onOpenVoiceMode,
                        hazeState = hazeState,
                        enabled = !isRecordingAudio,
                        modifier = Modifier
                            .size(40.dp)
                            .border(
                                0.8.dp,
                                voiceBarColor.copy(alpha = 0.44f),
                                CircleShape
                            ),
                        shape = CircleShape,
                        tintColor = voiceBarColor.copy(alpha = 0.20f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Canvas(
                            modifier = Modifier.size(18.dp)
                        ) {
                            val heights = floatArrayOf(0.42f, 0.78f, 1.0f, 0.78f, 0.42f)
                            val strokeW = size.width / 8.2f
                            val step = (size.width - strokeW) / (heights.size - 1)
                            heights.forEachIndexed { idx, frac ->
                                val barH = size.height * frac
                                val x = strokeW * 0.5f + idx * step
                                val yTop = (size.height - barH) * 0.5f
                                drawLine(
                                    color = voiceBarColor,
                                    start = Offset(x, yTop),
                                    end = Offset(x, yTop + barH),
                                    strokeWidth = strokeW,
                                    cap = StrokeCap.Round
                                )
                            }
                        }
                    }
                }
            }
        ) { measurables, constraints ->
            val gapPx = 8.dp.roundToPx()
            val btnGapPx = 6.dp.roundToPx()
            val rowGapPx = 4.dp.roundToPx()
            val totalWidth = constraints.maxWidth.coerceAtLeast(1)

            val attachPlaceable = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
            val endPlaceable = measurables[3].measure(constraints.copy(minWidth = 0, minHeight = 0))
            val voicePlaceable = measurables[4].measure(constraints.copy(minWidth = 0, minHeight = 0))

            val t = if (isRecordingAudio) 1f else expandProgressState.value.coerceIn(0f, 1f)
            val collapsedInputWidth = (totalWidth - attachPlaceable.width - gapPx - endPlaceable.width - btnGapPx - voicePlaceable.width - gapPx).coerceAtLeast(1)
            val expandedInputWidth = if (isRecordingAudio) totalWidth else (totalWidth - voicePlaceable.width - gapPx).coerceAtLeast(1)
            val currentInputWidth = (collapsedInputWidth + (expandedInputWidth - collapsedInputWidth) * t)
                .roundToInt().coerceIn(1, totalWidth)

            val inputPlaceable = measurables[0].measure(
                constraints.copy(minWidth = currentInputWidth, maxWidth = currentInputWidth, minHeight = 0)
            )

            val middleMaxWidth = (totalWidth - attachPlaceable.width - endPlaceable.width - gapPx * 2).coerceAtLeast(0)
            val middlePlaceable = measurables[2].measure(
                constraints.copy(minWidth = middleMaxWidth, maxWidth = middleMaxWidth, minHeight = 0)
            )

            val collapsedHeight = maxOf(inputPlaceable.height, attachPlaceable.height, endPlaceable.height, voicePlaceable.height)
            val topExpandedHeight = if (isRecordingAudio) inputPlaceable.height else maxOf(inputPlaceable.height, voicePlaceable.height)
            val actionRowHeight = maxOf(attachPlaceable.height, middlePlaceable.height, endPlaceable.height)
            val expandedHeight = topExpandedHeight + rowGapPx + actionRowHeight
            val layoutHeight = (collapsedHeight + (expandedHeight - collapsedHeight) * t)
                .roundToInt().coerceAtLeast(collapsedHeight)

            layout(totalWidth, layoutHeight) {
                val collapsedInputX = (attachPlaceable.width + gapPx).toFloat()
                val inputX = (collapsedInputX + (0f - collapsedInputX) * t).roundToInt()
                val collapsedInputY = (collapsedHeight - inputPlaceable.height) / 2f
                val expandedInputY = ((topExpandedHeight - inputPlaceable.height) / 2f).coerceAtLeast(0f)
                val inputY = (collapsedInputY + (expandedInputY - collapsedInputY) * t).roundToInt()
                inputPlaceable.placeRelative(inputX, inputY)

                val actionRowTop = topExpandedHeight + rowGapPx

                val collapsedAttachY = (collapsedHeight - attachPlaceable.height) / 2f
                val expandedAttachY = actionRowTop + (actionRowHeight - attachPlaceable.height) / 2f
                val attachY = (collapsedAttachY + (expandedAttachY - collapsedAttachY) * t).roundToInt()
                attachPlaceable.placeRelative(0, attachY)

                val collapsedEndX = (totalWidth - voicePlaceable.width - btnGapPx - endPlaceable.width).toFloat()
                val expandedEndX = (totalWidth - endPlaceable.width).toFloat()
                val endX = (collapsedEndX + (expandedEndX - collapsedEndX) * t).roundToInt()
                val collapsedEndY = (collapsedHeight - endPlaceable.height) / 2f
                val expandedEndY = actionRowTop + (actionRowHeight - endPlaceable.height) / 2f
                val endY = (collapsedEndY + (expandedEndY - collapsedEndY) * t).roundToInt()
                endPlaceable.placeRelative(endX, endY)

                if (!isRecordingAudio) {
                    val voiceX = totalWidth - voicePlaceable.width
                    val collapsedVoiceY = (collapsedHeight - voicePlaceable.height) / 2f
                    val expandedVoiceY = (topExpandedHeight - voicePlaceable.height).coerceAtLeast(0).toFloat()
                    val voiceY = (collapsedVoiceY + (expandedVoiceY - collapsedVoiceY) * t).roundToInt()
                    voicePlaceable.placeRelative(voiceX, voiceY)
                }

                if (t > 0.01f) {
                    val collapsedMiddleY = (collapsedHeight - middlePlaceable.height) / 2f
                    val expandedMiddleY = actionRowTop + (actionRowHeight - middlePlaceable.height) / 2f
                    val middleY = (collapsedMiddleY + (expandedMiddleY - collapsedMiddleY) * t).roundToInt()
                    middlePlaceable.placeRelative(attachPlaceable.width + gapPx, middleY)
                }
            }
        }
    }

    if (showFullscreenEditor) {
        ComposerDraftFullscreenEditor(
            text = text,
            onTextChange = onDraftTextChange,
            onDismiss = { showFullscreenEditor = false }
        )
    }
}

/**
 * Full-screen draft editor opened from the composer's expand button. It edits the same draft as
 * the chatbox, so closing it returns the prompt to the composer unchanged.
 */
@Composable
private fun ComposerDraftFullscreenEditor(
    text: String,
    onTextChange: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val editorScrollState = rememberScrollState()
    val editorCoroutineScope = rememberCoroutineScope()
    var textFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = text,
                selection = TextRange(text.length)
            )
        )
    }
    LaunchedEffect(text) {
        if (text != textFieldValue.text) {
            val clampedCursor = textFieldValue.selection.end.coerceIn(0, text.length)
            textFieldValue = textFieldValue.copy(
                text = text,
                selection = TextRange(clampedCursor)
            )
        }
    }
    LaunchedEffect(Unit) {
        delay(80)
        focusRequester.requestFocus()
        delay(80)
        keyboardController?.show()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                WindowCompat.setDecorFitsSystemWindows(this, false)
                @Suppress("DEPRECATION")
                run {
                    statusBarColor = android.graphics.Color.TRANSPARENT
                    navigationBarColor = android.graphics.Color.TRANSPARENT
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.surfaceContainerLowest,
                            MaterialTheme.colorScheme.surfaceContainerLow
                        )
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Edit prompt",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (textFieldValue.text.isNotEmpty()) {
                        Text(
                            text = "${textFieldValue.text.length} chars",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            onClick = {
                                textFieldValue = TextFieldValue(text = "", selection = TextRange(0))
                                onTextChange("")
                                focusRequester.requestFocus()
                                keyboardController?.show()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                            border = BorderStroke(
                                0.8.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            )
                        ) {
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        border = BorderStroke(
                            0.8.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        )
                    ) {
                        Text(
                            text = "Done",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 10.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(editorScrollState)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            focusRequester.requestFocus()
                            keyboardController?.show()
                        }
                ) {
                    BasicTextField(
                        value = textFieldValue,
                        onValueChange = { updated ->
                            textFieldValue = updated
                            if (updated.text != text) {
                                onTextChange(updated.text)
                            }
                        },
                        onTextLayout = { layoutResult ->
                            val cursorRect = layoutResult.getCursorRect(
                                textFieldValue.selection.end.coerceIn(0, textFieldValue.text.length)
                            )
                            val targetBottom = cursorRect.bottom.toInt()
                            val maxVisible = editorScrollState.value + 400
                            if (targetBottom > maxVisible && editorScrollState.maxValue > 0) {
                                editorCoroutineScope.launch {
                                    editorScrollState.animateScrollTo(
                                        targetBottom.coerceAtMost(editorScrollState.maxValue)
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp)
                            .focusRequester(focusRequester),
                        maxLines = Int.MAX_VALUE,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { innerTextField ->
                            if (textFieldValue.text.isEmpty()) {
                                Text(
                                    text = "Type your prompt…",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                            innerTextField()
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Edits are saved to the chatbox draft.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
        }
    }
}

@Composable
private fun AttachmentInlineMenu(
    hazeState: HazeState,
    supportsVision: Boolean,
    supportsAudio: Boolean,
    visionDisabledReason: String? = null,
    onCameraSelect: () -> Unit,
    onPhotosSelect: () -> Unit,
    onAudioSelect: () -> Unit,
    onFilesSelect: () -> Unit,
    onKnowledgeBaseSelect: () -> Unit
) {
    // The tray glass card is the only container and border; this column is just scroll content.
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
            val isVisionEnabled = supportsVision && visionDisabledReason == null
            listOf(
                AttachmentMenuSpec(
                    icon = AppIcons.Camera,
                    title = "Camera",
                    subtitle = visionDisabledReason,
                    enabled = isVisionEnabled,
                    onClick = onCameraSelect
                ),
                AttachmentMenuSpec(
                    icon = AppIcons.PhotoLibrary,
                    title = "Photos",
                    subtitle = visionDisabledReason,
                    enabled = isVisionEnabled,
                    onClick = onPhotosSelect
                ),
                AttachmentMenuSpec(
                    icon = AppIcons.Audiotrack,
                    title = "Audio file",
                    subtitle = if (supportsAudio) "WAV, MP3, AAC, M4A" else "Audio-capable model required",
                    enabled = supportsAudio,
                    onClick = onAudioSelect
                ),
                AttachmentMenuSpec(
                    icon = AppIcons.File,
                    title = "Files (RAG)",
                    subtitle = "PDF, DOCX, TXT, Code",
                    enabled = true,
                    onClick = onFilesSelect
                ),
                AttachmentMenuSpec(
                    icon = AppIcons.File,
                    title = "Knowledge Base",
                    subtitle = "Choose a document for this chat",
                    enabled = true,
                    onClick = onKnowledgeBaseSelect
                )
            ).forEachIndexed { index, item ->
                AttachmentInlineMenuItem(
                    icon = item.icon,
                    title = item.title,
                    subtitle = item.subtitle,
                    enabled = item.enabled,
                    index = index,
                    onClick = item.onClick
                )
            }
    }
}

private data class AttachmentMenuSpec(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val title: String,
    val subtitle: String? = null,
    val enabled: Boolean,
    val onClick: () -> Unit
)

@Composable
private fun AttachmentInlineMenuItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String? = null,
    enabled: Boolean,
    index: Int = 0,
    onClick: () -> Unit
) {
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.46f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .fluidReveal(delayMillis = index * 55, initialScale = 0.88f, initialYOffset = 10.dp)
            .clip(RoundedCornerShape(17.dp))
            .clickable(enabled = enabled) { onClick() }
            .graphicsLayer { alpha = if (enabled) 1f else 0.54f }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = contentColor)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f),
                    softWrap = true
                )
            }
        }
    }
}

@Composable
private fun RecordingComposerPanel(
    loudnessHistory: List<Float>,
    elapsedMs: Long,
    limitMs: Long,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "recording_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val currentSeconds = (elapsedMs / 1000L).coerceAtMost(limitMs / 1000L)
    val totalSeconds = limitMs / 1000L
    val timerText = String.format(Locale.US, "%02d:%02d / %02d:%02d", currentSeconds / 60, currentSeconds % 60, totalSeconds / 60, totalSeconds % 60)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Status header: Pulsing recording dot + Live label + Digital monospace timer
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .graphicsLayer {
                        if (!isPaused) {
                            scaleX = pulseScale
                            scaleY = pulseScale
                            alpha = pulseAlpha
                        }
                    }
                    .clip(CircleShape)
                    .background(if (isPaused) Color(0xFFFFA000) else MaterialTheme.colorScheme.error)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isPaused) "Recording paused" else "Recording audio…",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isPaused) Color(0xFFFFA000) else MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = timerText,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = if (isPaused) Color(0xFFFFA000) else MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
        }

        // Live Dynamic Loudness Bars Canvas
        AudioLoudnessBarsCanvas(
            loudnessHistory = if (isPaused) loudnessHistory.map { it * 0.35f } else loudnessHistory,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )

        // Action controls: Discard (Cancel), Pause/Resume, and Save (Done)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            com.shounak.localmeshai.utils.SolusGlassFilledButton(
                onClick = onCancel,
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                contentColor = MaterialTheme.colorScheme.error,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = "Cancel recording",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            com.shounak.localmeshai.utils.SolusGlassFilledButton(
                onClick = onTogglePause,
                containerColor = if (isPaused) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f) else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.70f),
                contentColor = if (isPaused) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = if (isPaused) AppIcons.Play else AppIcons.Pause,
                    contentDescription = if (isPaused) "Resume recording" else "Pause recording",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isPaused) "Resume" else "Pause",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            com.shounak.localmeshai.utils.SolusGlassFilledButton(
                onClick = onDone,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = "Finish and attach recording",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Done",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun AudioLoudnessBarsCanvas(
    loudnessHistory: List<Float>,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val minBarHeightDp = 4.dp
    val density = LocalDensity.current

    Canvas(modifier = modifier) {
        val barCount = loudnessHistory.size.coerceAtLeast(1)
        val gap = 3.dp.toPx()
        val totalGaps = gap * (barCount - 1)
        val barWidth = ((size.width - totalGaps) / barCount).coerceAtLeast(2f)
        val centerY = size.height / 2f
        val minHeightPx = with(density) { minBarHeightDp.toPx() }
        val maxHeightPx = size.height * 0.92f

        for (i in 0 until barCount) {
            val loudness = loudnessHistory.getOrElse(i) { 0.05f }.coerceIn(0f, 1f)
            val dynamicHeight = minHeightPx + (maxHeightPx - minHeightPx) * loudness
            val x = i * (barWidth + gap) + barWidth / 2f

            val barColor = if (loudness > 0.45f) {
                tertiaryColor.copy(alpha = (0.6f + loudness * 0.4f).coerceIn(0f, 1f))
            } else {
                primaryColor.copy(alpha = (0.4f + loudness * 0.6f).coerceIn(0f, 1f))
            }

            drawLine(
                color = barColor,
                start = Offset(x, centerY - dynamicHeight / 2f),
                end = Offset(x, centerY + dynamicHeight / 2f),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun HazeCircleActionButton(
    onClick: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tintColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.52f),
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.44f),
    content: @Composable BoxScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion && enabled) 0.92f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "haze_circle_button_scale"
    )

    Box(
        modifier = modifier
            .size(46.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.5f
            }
            .clip(CircleShape)
            .hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = colors.background,
                    blurRadius = 24.dp,
                    tint = HazeTint(tintColor),
                    noiseFactor = 0f
                )
            )
            .border(
                width = 0.85.dp,
                color = borderColor,
                shape = CircleShape
            )
            .liquidGlassTap(
                interactionSource = interactionSource,
                shape = CircleShape,
                pressedScale = 0.90f,
                sheenAlpha = 0.15f
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun HistoryButton(
    onClick: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val barColor = MaterialTheme.colorScheme.onSurface

    HazeCircleActionButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        hazeState = hazeState,
        modifier = modifier
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val strokeWidth = 2.4.dp.toPx()
            val lineWidth = size.width * 0.72f
            val startX = (size.width - lineWidth) / 2f
            val endX = startX + lineWidth
            val gap = 6.dp.toPx()
            val centerY = size.height / 2f

            // Top horizontal bar
            drawLine(
                color = barColor,
                start = Offset(startX, centerY - gap / 2f),
                end = Offset(endX, centerY - gap / 2f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            // Bottom horizontal bar
            drawLine(
                color = barColor,
                start = Offset(startX, centerY + gap / 2f),
                end = Offset(endX, centerY + gap / 2f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun TemporaryChatButton(
    isTemporary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val activeColor = MaterialTheme.colorScheme.primary
    val normalColor = MaterialTheme.colorScheme.onSurfaceVariant
    val iconColor = if (isTemporary) activeColor else normalColor

    HazeCircleActionButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        hazeState = hazeState,
        enabled = enabled,
        modifier = modifier,
        tintColor = if (isTemporary) {
            activeColor.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.26f)
        },
        borderColor = if (isTemporary) {
            activeColor.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.44f)
        }
    ) {
        Canvas(modifier = Modifier.size(24.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val strokeWidth = 1.8.dp.toPx()
            val orbitRadius = size.width * 0.44f

            // Dashed circular orbit (ephemeral / timer theme)
            val dashInterval = floatArrayOf(4.5.dp.toPx(), 3.5.dp.toPx())
            drawCircle(
                color = iconColor.copy(alpha = if (isTemporary) 0.95f else 0.70f),
                radius = orbitRadius,
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = strokeWidth,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(dashInterval, 0f)
                )
            )

            // Inner chat bubble
            val bubbleWidth = size.width * 0.46f
            val bubbleHeight = size.height * 0.36f
            val bLeft = center.x - bubbleWidth / 2f
            val bTop = center.y - bubbleHeight / 2f - 0.5.dp.toPx()
            val cornerRadius = 4.dp.toPx()

            val bubblePath = androidx.compose.ui.graphics.Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = bLeft,
                        top = bTop,
                        right = bLeft + bubbleWidth,
                        bottom = bTop + bubbleHeight,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadius, cornerRadius)
                    )
                )
                // Chat tail
                moveTo(bLeft + 3.dp.toPx(), bTop + bubbleHeight)
                lineTo(bLeft - 1.dp.toPx(), bTop + bubbleHeight + 3.dp.toPx())
                lineTo(bLeft + 6.dp.toPx(), bTop + bubbleHeight)
            }

            if (isTemporary) {
                drawPath(bubblePath, color = iconColor, style = androidx.compose.ui.graphics.drawscope.Fill)
            } else {
                drawPath(bubblePath, color = iconColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeWidth))
            }
        }
    }
}

/**
 * Fixed inline composer text viewport limit (`160.dp`, only clamped on very short landscape screens).
 * Independent of IME visibility so opening/closing the keyboard never resizes the chatbox.
 */
@Composable
private fun rememberComposerViewportHeights(): androidx.compose.ui.unit.Dp {
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val fixedCap = 160.dp
    return if (screenHeight < 360.dp) (screenHeight * 0.40f).coerceAtLeast(96.dp) else fixedCap
}

/**
 * Height cap for the inner composer text viewport, provided by [MorphingChatComposer] so the text
 * slot is capped without adding parameters to `ChatScreen` itself.
 */
private val LocalComposerTextMaxHeight = androidx.compose.runtime.compositionLocalOf { 160.dp }

/**
 * Built outside `ChatScreen` on purpose: inlining this much is enough to push the composable's
 * JVM method past the 64 KB method-size limit.
 */
private fun buildChatDetailsMetadata(
    sessionId: String,
    kind: String,
    textMessages: List<ChatMessage>,
    visionMessages: List<com.shounak.localmeshai.ui.viewmodels.VisionChatMessage>
): com.shounak.localmeshai.features.ChatDetailsMetadata {
    if (kind == "vision") {
        val totalChars = visionMessages.sumOf { it.text.length }
        return com.shounak.localmeshai.features.ChatDetailsMetadata(
            sessionId = sessionId,
            typeLabel = "Multimodal (Vision / Audio)",
            updatedAt = 0L,
            messageCount = visionMessages.size,
            userMessageCount = visionMessages.count { it.isUser },
            assistantMessageCount = visionMessages.count { !it.isUser },
            attachmentSummary = buildList {
                if (visionMessages.any { !it.imagePath.isNullOrBlank() || it.bitmap != null }) add("Image")
                if (visionMessages.any { !it.audioPath.isNullOrBlank() }) add("Audio")
                if (visionMessages.any { !it.documentName.isNullOrBlank() }) add("Document")
            }.joinToString(", ").ifBlank { null },
            estimatedTokens = (totalChars / 4).coerceAtLeast(if (totalChars > 0) 1 else 0)
        )
    }
    val totalChars = textMessages.sumOf { it.text.length }
    val attachments = textMessages.mapNotNull { it.documentName?.takeIf { name -> name.isNotBlank() } }.distinct()
    val images = textMessages.count { !it.imagePath.isNullOrBlank() }
    return com.shounak.localmeshai.features.ChatDetailsMetadata(
        sessionId = sessionId,
        typeLabel = "Text Chat",
        updatedAt = 0L,
        messageCount = textMessages.size,
        userMessageCount = textMessages.count { it.isUser },
        assistantMessageCount = textMessages.count { !it.isUser },
        attachmentSummary = buildList {
            if (attachments.isNotEmpty()) add("${attachments.size} file${if (attachments.size == 1) "" else "s"}")
            if (images > 0) add("$images generated image${if (images == 1) "" else "s"}")
        }.joinToString(", ").ifBlank { null },
        estimatedTokens = (totalChars / 4).coerceAtLeast(if (totalChars > 0) 1 else 0)
    )
}

@Composable
private fun ChatControlRow(
    onHistory: () -> Unit,
    isChatStarted: Boolean,
    isTemporary: Boolean,
    isTemporaryBusy: Boolean,
    onToggleTemporary: () -> Unit,
    onNewChat: () -> Unit,
    onFindInChat: (() -> Unit)? = null,
    onShowChatDetails: (() -> Unit)? = null,
    isPinned: Boolean = false,
    onTogglePin: (() -> Unit)? = null,
    onDeleteChat: (() -> Unit)? = null,
    onShareChat: (() -> Unit)? = null,
    onCompactChat: () -> Unit,
    canCompact: Boolean,
    hazeState: HazeState,
    centerContent: (@Composable () -> Unit)? = null
) {
    var topMenuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        HistoryButton(
            onClick = onHistory,
            hazeState = hazeState
        )
        if (centerContent != null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                centerContent()
            }
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        AnimatedContent(
            targetState = isChatStarted,
            transitionSpec = {
                (fadeIn(animationSpec = tween(180)) + scaleIn(initialScale = 0.85f)) togetherWith
                (fadeOut(animationSpec = tween(120)) + scaleOut(targetScale = 0.85f))
            },
            label = "chat_top_right_action"
        ) { started ->
            if (started) {
                CombinedChatActionsPill(
                    onNewChat = onNewChat,
                    menuExpanded = topMenuExpanded,
                    onMenuExpandedChange = { topMenuExpanded = it },
                    onFindInChat = onFindInChat,
                    onShowChatDetails = onShowChatDetails,
                    isPinned = isPinned,
                    onTogglePin = onTogglePin,
                    onShareChat = onShareChat,
                    canCompact = canCompact,
                    onCompactChat = onCompactChat,
                    onDeleteChat = onDeleteChat,
                    hazeState = hazeState
                )
            } else {
                TemporaryChatButton(
                    isTemporary = isTemporary,
                    enabled = !isTemporaryBusy,
                    onClick = onToggleTemporary,
                    hazeState = hazeState
                )
            }
        }
    }
}

@Composable
private fun CombinedChatActionsPill(
    onNewChat: () -> Unit,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onFindInChat: (() -> Unit)?,
    onShowChatDetails: (() -> Unit)?,
    isPinned: Boolean,
    onTogglePin: (() -> Unit)?,
    onShareChat: (() -> Unit)?,
    canCompact: Boolean,
    onCompactChat: () -> Unit,
    onDeleteChat: (() -> Unit)?,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val pillShape = CircleShape
    val tintColor = colors.surfaceContainerHigh.copy(alpha = 0.52f)
    val borderColor = colors.outline.copy(alpha = 0.44f)
    var lastDismissTime by remember { androidx.compose.runtime.mutableLongStateOf(0L) }

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .height(46.dp)
                .clip(pillShape)
                .hazeEffect(
                    state = hazeState,
                    style = HazeStyle(
                        backgroundColor = colors.background,
                        blurRadius = 24.dp,
                        tint = HazeTint(tintColor),
                        noiseFactor = 0f
                    )
                )
                .border(0.85.dp, borderColor, pillShape),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = 23.dp, bottomStart = 23.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNewChat()
                    }
                    .padding(start = 14.dp, end = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                com.shounak.localmeshai.ui.components.AppIcons.NewChat(tint = colors.onSurface)
            }
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topEnd = 23.dp, bottomEnd = 23.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val now = android.os.SystemClock.uptimeMillis()
                        if (menuExpanded) {
                            onMenuExpandedChange(false)
                            lastDismissTime = now
                        } else if (now - lastDismissTime > 300L) {
                            onMenuExpandedChange(true)
                        }
                    }
                    .padding(start = 8.dp, end = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.MoreVert,
                    contentDescription = "Chat options",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        GlassDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = {
                if (menuExpanded) {
                    lastDismissTime = android.os.SystemClock.uptimeMillis()
                }
                onMenuExpandedChange(false)
            },
            hazeState = hazeState
        ) {
            onFindInChat?.let { findAction ->
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.Search,
                            contentDescription = null,
                            tint = colors.primary
                        )
                    },
                    text = { Text("Find in chat") },
                    onClick = {
                        onMenuExpandedChange(false)
                        findAction()
                    }
                )
            }
            onShowChatDetails?.let { detailsAction ->
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.Info,
                            contentDescription = null,
                            tint = colors.primary
                        )
                    },
                    text = { Text("Chat details") },
                    onClick = {
                        onMenuExpandedChange(false)
                        detailsAction()
                    }
                )
            }
            onTogglePin?.let { pinAction ->
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.Pin,
                            contentDescription = null,
                            tint = colors.primary
                        )
                    },
                    text = { Text(if (isPinned) "Unpin" else "Pin") },
                    onClick = {
                        onMenuExpandedChange(false)
                        pinAction()
                    }
                )
            }
            onShareChat?.let { share ->
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.Share,
                            contentDescription = null,
                            tint = colors.primary
                        )
                    },
                    text = { Text("Share link") },
                    onClick = {
                        onMenuExpandedChange(false)
                        share()
                    }
                )
            }
            if (canCompact) {
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = {
                        com.shounak.localmeshai.ui.components.AppIcons.CompactChat(tint = colors.primary)
                    },
                    text = { Text("Compact chat") },
                    onClick = {
                        onMenuExpandedChange(false)
                        onCompactChat()
                    }
                )
            }
            onDeleteChat?.let { deleteAction ->
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.Delete,
                            contentDescription = null,
                            tint = colors.error
                        )
                    },
                    text = { Text("Delete chat", color = colors.error) },
                    onClick = {
                        onMenuExpandedChange(false)
                        deleteAction()
                    }
                )
            }
        }
    }
}

@Composable
private fun FindInChatBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    currentMatchIndex: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    hazeState: HazeState
) {
    val colors = MaterialTheme.colorScheme
    val barShape = RoundedCornerShape(18.dp)
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var isFindFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bouncyFocusPop(isFindFocused, focusedScale = 1.02f)
            .clip(barShape)
            .hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = colors.background,
                    blurRadius = 24.dp,
                    tint = HazeTint(colors.surfaceContainerHigh.copy(alpha = 0.28f)),
                    noiseFactor = 0f
                )
            )
            .border(0.85.dp, if (isFindFocused) colors.primary.copy(alpha = 0.65f) else colors.outline.copy(alpha = 0.44f), barShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = AppIcons.Search,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(18.dp)
        )
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { isFindFocused = it.isFocused },
            decorationBox = { innerTextField ->
                if (query.isEmpty()) {
                    Text(
                        text = "Find in chat...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                innerTextField()
            }
        )
        if (query.isNotBlank()) {
            if (matchCount > 0) {
                Text(
                    text = "${currentMatchIndex + 1}/$matchCount",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary
                )
            } else {
                Text(
                    text = "No results found",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.error
                )
            }
        }
        IconButton(
            onClick = onPrevious,
            enabled = matchCount > 0,
            modifier = Modifier.size(30.dp)
        ) {
            Icon(
                imageVector = AppIcons.ExpandLess,
                contentDescription = "Previous match",
                tint = if (matchCount > 0) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onNext,
            enabled = matchCount > 0,
            modifier = Modifier.size(30.dp)
        ) {
            Icon(
                imageVector = AppIcons.ExpandMore,
                contentDescription = "Next match",
                tint = if (matchCount > 0) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier.size(30.dp)
        ) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = "Close find",
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ChatFindAndDeleteController(
    isFindInChatOpen: Boolean,
    findInChatQuery: String,
    activeFindMatchIdx: Int,
    findMatchIndices: List<Int>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onResetFind: () -> Unit,
    onClampMatchIdx: (Int) -> Unit,
    showDeleteConfirm: Boolean,
    hasSavedSession: Boolean,
    hazeState: HazeState,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    BackHandler(enabled = isFindInChatOpen) {
        onResetFind()
    }

    LaunchedEffect(findMatchIndices) {
        if (findMatchIndices.isEmpty() || activeFindMatchIdx >= findMatchIndices.size) {
            onClampMatchIdx(0)
        }
    }

    LaunchedEffect(isFindInChatOpen, findInChatQuery, activeFindMatchIdx, findMatchIndices) {
        if (isFindInChatOpen && findMatchIndices.isNotEmpty()) {
            val targetIdx = findMatchIndices[activeFindMatchIdx.coerceIn(0, findMatchIndices.lastIndex)]
            try {
                listState.animateScrollToItem(targetIdx)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            }
        }
    }

    if (showDeleteConfirm) {
        com.shounak.localmeshai.features.GlassActionDialog(
            hazeState = hazeState,
            onDismiss = onDismissDelete,
            title = "Delete chat?",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = onConfirmDelete
        ) {
            Text(
                if (hasSavedSession) {
                    "This conversation and its attached media will be permanently deleted."
                } else {
                    "Discard the current unsaved conversation?"
                }
            )
        }
    }
}

@Composable
private fun ChatFullscreenAndShareOverlays(
    fullscreenMessageIndex: Int?,
    fullscreenVisionMessageIndex: Int?,
    fullscreenGeneratedImageMessage: ChatMessage?,
    activeShareSnapshot: com.shounak.localmeshai.features.ShareableChatSnapshot?,
    pendingImportPayload: com.shounak.localmeshai.data.SharedChatPayload?,
    chatViewModel: ChatViewModel,
    visionViewModel: VisionViewModel,
    hazeState: HazeState,
    onCloseFullscreenMessage: () -> Unit,
    onCloseFullscreenVisionMessage: () -> Unit,
    onCloseGeneratedImage: () -> Unit,
    onDismissShare: () -> Unit,
    onImportSharedChat: (com.shounak.localmeshai.data.SharedChatPayload) -> Unit,
    onCancelImport: () -> Unit
) {
    val context = LocalContext.current
    if (fullscreenMessageIndex != null) {
        FullscreenAnswerPanel(
            messageProvider = { chatViewModel.messages.getOrNull(fullscreenMessageIndex) },
            onClose = onCloseFullscreenMessage,
            hazeState = hazeState
        )
    }
    if (fullscreenVisionMessageIndex != null) {
        VisionFullscreenAnswerPanel(
            messageProvider = { visionViewModel.messages.getOrNull(fullscreenVisionMessageIndex) },
            onClose = onCloseFullscreenVisionMessage,
            hazeState = hazeState
        )
    }
    fullscreenGeneratedImageMessage?.let { imgMsg ->
        val imgPath = imgMsg.imagePath
        if (!imgPath.isNullOrBlank()) {
            com.shounak.localmeshai.ui.components.GeneratedImageFullscreenDialog(
                imagePath = imgPath,
                promptText = imgMsg.text,
                seed = imgMsg.imageSeed,
                generationTimeMs = imgMsg.imageGenerationTimeMs,
                modelName = imgMsg.imageModelName,
                stageTimingsSummary = imgMsg.imageStageTimings,
                hazeState = hazeState,
                onSaveToGallery = {
                    val res = com.shounak.localmeshai.ai.image.ImageGallerySaver.saveToGallery(context, imgPath)
                    Toast.makeText(
                        context,
                        if (res.isSuccess) "Saved image to Pictures/Solus" else "Save failed: ${res.exceptionOrNull()?.message ?: "Unknown error"}",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onOpenExternal = {
                    AttachmentViewerUtils.openImageInExternalViewer(context, null, imgPath)
                },
                onClose = onCloseGeneratedImage
            )
        }
    }
    activeShareSnapshot?.let { snap ->
        com.shounak.localmeshai.features.ChatShareDialog(
            snapshot = snap,
            hazeState = hazeState,
            onDismiss = onDismissShare
        )
    }
    pendingImportPayload?.let { payload ->
        com.shounak.localmeshai.features.SharedChatImportDialog(
            payload = payload,
            hazeState = hazeState,
            onImport = { onImportSharedChat(payload) },
            onCancel = onCancelImport
        )
    }
}

@Composable
private fun ChatTopControlsOverlay(
    modifier: Modifier = Modifier,
    onTopControlsHeightChanged: (Dp) -> Unit,
    selectedModel: ModelInfo?,
    isModelReady: Boolean,
    isVisionModelReady: Boolean,
    appSettingsData: com.shounak.localmeshai.utils.AppSettingsData,
    effectiveSupportsAttachments: Boolean,
    visionActiveBackend: String?,
    chatActiveBackend: String?,
    selectedVisionModelPath: String?,
    selectedTextModelPath: String?,
    visionMessages: List<com.shounak.localmeshai.ui.viewmodels.VisionChatMessage>,
    textMessages: List<ChatMessage>,
    visionTokensPerSecond: Float,
    chatTokensPerSecond: Float,
    visionLastInferenceMs: Long,
    chatLastInferenceMs: Long,
    activeSessionState: InferenceSessionState,
    isChatStarted: Boolean,
    isTemporaryChat: Boolean,
    isBusyWithInference: Boolean,
    isNewChat: Boolean,
    isCurrentChatPinned: Boolean,
    activeSessionKind: String = "text",
    activeHistorySessionId: String? = null,
    canPin: Boolean,
    canCompact: Boolean,
    showContextIndicator: Boolean,
    contextBudget: com.shounak.localmeshai.features.ContextBudget,
    isFindInChatOpen: Boolean,
    findInChatQuery: String,
    findMatchIndices: List<Int>,
    activeFindMatchIdx: Int,
    activeError: String?,
    isRetryingModels: Boolean,
    hazeState: HazeState,
    onHistory: () -> Unit,
    onToggleTemporary: () -> Unit,
    onNewChat: () -> Unit,
    onFindInChat: () -> Unit,
    onTogglePin: () -> Unit,
    onDeleteChat: () -> Unit,
    onShareChat: (() -> Unit)?,
    onCompactChat: () -> Unit,
    onFindQueryChange: (String) -> Unit,
    onFindPrevious: () -> Unit,
    onFindNext: () -> Unit,
    onFindClose: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var showChatDetails by remember { mutableStateOf(false) }
    // Computed here rather than in ChatScreen so this screen's root method stays under the JVM limit.
    val activeChatTitle = remember(activeSessionKind, activeHistorySessionId) {
        activeHistorySessionId?.let { sid ->
            com.shounak.localmeshai.features.WorkspacePreferences.get(context).title(
                activeSessionKind,
                sid,
                if (activeSessionKind == "vision") "Vision chat" else "Text chat"
            ).ifBlank { "Untitled session" }
        }
    }
    val activeChatDetails = remember(activeSessionKind, activeHistorySessionId, textMessages, visionMessages) {
        activeHistorySessionId?.let { sid ->
            buildChatDetailsMetadata(sid, activeSessionKind, textMessages, visionMessages)
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { onTopControlsHeightChanged(with(density) { it.height.toDp() }) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val guardsLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        val guards by produceState<Pair<Float?, Long?>>(
            initialValue = null to null,
            key1 = listOf(
                selectedModel?.id,
                isModelReady,
                isVisionModelReady,
                appSettingsData.showThermalGuard,
                appSettingsData.showRamGuard,
                guardsLifecycleOwner
            )
        ) {
            if (!appSettingsData.showThermalGuard && !appSettingsData.showRamGuard) {
                value = null to null
                return@produceState
            }
            guardsLifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                while (true) {
                    value = withContext(Dispatchers.IO) {
                        (if (appSettingsData.showThermalGuard) DeviceUtils.getBatteryTemperatureCelsius(context) else null) to
                            (if (appSettingsData.showRamGuard) DeviceUtils.getAvailableRamMb(context) else null)
                    }
                    delay(15_000L)
                }
            }
        }
        val (batteryTempC, availableRamMb) = guards
        val modelAccentColor = remember(selectedModel?.id, appSettingsData.enableDynamicThemes) {
            if (appSettingsData.enableDynamicThemes) ModelTheme.getAccentColor(selectedModel?.id) else Color(0xFF3B82F6)
        }

        val activeBackendFromVm = if (effectiveSupportsAttachments) visionActiveBackend else chatActiveBackend
        val activeModelPath = if (effectiveSupportsAttachments) selectedVisionModelPath else selectedTextModelPath
        val isActiveRuntimeReady = if (effectiveSupportsAttachments) {
            isVisionModelReady && !visionActiveBackend.isNullOrBlank()
        } else {
            isModelReady && !chatActiveBackend.isNullOrBlank()
        }
        val chatAppSettings = remember { com.shounak.localmeshai.utils.AppSettings.getInstance(context) }
        val npuStateRevision by com.shounak.localmeshai.utils.InitCrashGuard.npuStateRevision.collectAsState()
        val npuSnapshot by produceState<com.shounak.localmeshai.ai.NpuCapabilitySnapshot?>(
            initialValue = null,
            key1 = selectedModel?.id,
            key2 = npuStateRevision
        ) {
            value = withContext(Dispatchers.IO) {
                com.shounak.localmeshai.ai.NpuCapabilityDetector.detect(context, selectedModel?.id)
            }
        }
        val hardwareNames by produceState(
            initialValue = DeviceUtils.HardwareAcceleratorNames(
                npuName = "NPU",
                cpuName = "CPU",
                gpuName = "GPU",
                manufacturerName = "Unknown"
            ),
            key1 = npuSnapshot
        ) {
            value = withContext(Dispatchers.IO) {
                DeviceUtils.getHardwareAcceleratorNames(context, npuSnapshot)
            }
        }
        val preferenceBackendLabel = when (appSettingsData.llamaBackendPreference.uppercase()) {
            "NPU" -> hardwareNames.npuName
            "VULKAN", "GPU" -> hardwareNames.gpuName
            "CPU" -> hardwareNames.cpuName
            else -> "Auto"
        }
        val effectiveBackend = if (activeModelPath == null || !isActiveRuntimeReady || activeBackendFromVm.isNullOrBlank()) {
            preferenceBackendLabel
        } else {
            activeBackendFromVm
        }

        val latestMessageMetrics = if (effectiveSupportsAttachments) {
            visionMessages.lastOrNull { !it.isUser && it.metrics != null }?.metrics
        } else {
            textMessages.lastOrNull { !it.isUser && it.metrics != null }?.metrics
        }

        val effectiveTokensPerSecond = when {
            effectiveSupportsAttachments && visionTokensPerSecond > 0f -> visionTokensPerSecond
            !effectiveSupportsAttachments && chatTokensPerSecond > 0f -> chatTokensPerSecond
            latestMessageMetrics?.decodeThroughputTokPerSec != null && latestMessageMetrics.decodeThroughputTokPerSec > 0.0 -> latestMessageMetrics.decodeThroughputTokPerSec.toFloat()
            effectiveSupportsAttachments -> visionTokensPerSecond
            else -> chatTokensPerSecond
        }

        val effectiveLastInferenceMs = when {
            effectiveSupportsAttachments && visionLastInferenceMs > 0L -> visionLastInferenceMs
            !effectiveSupportsAttachments && chatLastInferenceMs > 0L -> chatLastInferenceMs
            latestMessageMetrics?.decodeDurationMs != null && latestMessageMetrics.decodeDurationMs > 0L -> latestMessageMetrics.decodeDurationMs
            effectiveSupportsAttachments -> visionLastInferenceMs
            else -> chatLastInferenceMs
        }

        val runtimeStatus = if (activeModelPath == null) "No model" else when (activeSessionState) {
            is InferenceSessionState.Idle -> "Not loaded"
            is InferenceSessionState.Preparing -> if (activeSessionState.stage is com.shounak.localmeshai.ai.ModelLoadStage.ContextPreparation) "Preparing…" else "Loading…"
            is InferenceSessionState.Ready -> "Ready"
            is InferenceSessionState.Generating -> "Generating…"
            is InferenceSessionState.Stopping -> "Stopping"
            is InferenceSessionState.Failed -> "Load failed"
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp)
                .padding(top = 6.dp)
        ) {
            ChatControlRow(
                onHistory = onHistory,
                isChatStarted = isChatStarted,
                isTemporary = isTemporaryChat,
                isTemporaryBusy = isBusyWithInference,
                onToggleTemporary = onToggleTemporary,
                onNewChat = onNewChat,
                onFindInChat = onFindInChat,
                isPinned = isCurrentChatPinned,
                onTogglePin = if (canPin) onTogglePin else null,
                onDeleteChat = if (isChatStarted) onDeleteChat else null,
                onShareChat = onShareChat,
                onCompactChat = onCompactChat,
                canCompact = canCompact,
                onShowChatDetails = if (activeChatDetails != null) ({ showChatDetails = true }) else null,
                hazeState = hazeState,
                centerContent = if (appSettingsData.enableTelemetryBar) {
                    {
                        InferenceTelemetryBar(
                            tokensPerSecond = effectiveTokensPerSecond,
                            lastInferenceMs = effectiveLastInferenceMs,
                            runtimeStatus = runtimeStatus,
                            activeBackend = effectiveBackend,
                            selectedBackendPreference = appSettingsData.llamaBackendPreference,
                            npuLabel = hardwareNames.npuName,
                            cpuLabel = hardwareNames.cpuName,
                            gpuLabel = hardwareNames.gpuName,
                            npuEnabled = npuSnapshot?.anyNpuSupported == true,
                            npuUnavailableReason = npuSnapshot?.summaryReason,
                            npuWarningReason = npuSnapshot?.npuWarningMessage,
                            onSelectBackendPreference = { backendPref ->
                                selectedModel?.let { activeModel ->
                                    val workspacePrefs = com.shounak.localmeshai.features.WorkspacePreferences.get(context)
                                    val profile = workspacePrefs.profile(activeModel.id)
                                    if (profile.backendPreference != null) {
                                        workspacePrefs.setProfile(activeModel.id, profile.copy(backendPreference = backendPref))
                                    }
                                    if (backendPref in setOf("NPU", "VULKAN", "GPU", "AUTO")) {
                                        InitCrashGuard.clearBackendFallback(
                                            context,
                                            activeModel.id,
                                            when (backendPref) {
                                                "NPU" -> InitCrashGuard.BACKEND_NPU
                                                "VULKAN", "GPU" -> InitCrashGuard.BACKEND_GPU
                                                else -> null
                                            }
                                        )
                                    }
                                }
                                chatAppSettings.updateSettings { it.copy(llamaBackendPreference = backendPref) }
                            },
                            cpuThreadsOverride = appSettingsData.cpuThreadsOverride,
                            cpuBatchThreadsOverride = appSettingsData.cpuBatchThreadsOverride,
                            onSelectThreadPreset = { decodeOverride, batchOverride ->
                                chatAppSettings.updateSettings {
                                    it.copy(
                                        cpuThreadsOverride = decodeOverride,
                                        cpuBatchThreadsOverride = batchOverride
                                    )
                                }
                            },
                            batteryTempC = batteryTempC,
                            availableRamMb = availableRamMb,
                            accentColor = modelAccentColor,
                            hazeState = hazeState,
                            contextIndicator = if (showContextIndicator) {
                                { com.shounak.localmeshai.features.ContextUsageIndicator(contextBudget, hazeState) }
                            } else null
                        )
                    }
                } else null
            )
        }

        if (showChatDetails && activeChatDetails != null) {
            com.shounak.localmeshai.features.ChatDetailsDialog(
                title = activeChatTitle ?: "Untitled session",
                kind = if (effectiveSupportsAttachments) "vision" else "text",
                sessionId = activeChatDetails.sessionId,
                pinned = isCurrentChatPinned,
                details = activeChatDetails,
                hazeState = hazeState,
                onDismiss = { showChatDetails = false }
            )
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = isFindInChatOpen,
            enter = fadeIn(tween(180)) + expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
            exit = fadeOut(tween(130)) + shrinkVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            FindInChatBar(
                query = findInChatQuery,
                onQueryChange = onFindQueryChange,
                matchCount = findMatchIndices.size,
                currentMatchIndex = if (findMatchIndices.isEmpty()) 0 else activeFindMatchIdx.coerceIn(0, findMatchIndices.lastIndex) + 1,
                onPrevious = onFindPrevious,
                onNext = onFindNext,
                onClose = onFindClose,
                hazeState = hazeState
            )
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = activeError != null,
            enter = fadeIn(tween(180)) +
                slideInHorizontally(
                    initialOffsetX = { -it / 3 },
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 480f)
                ),
            exit = fadeOut(tween(120)) +
                shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.92f, stiffness = 620f)
                ),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
        ) {
            activeError?.let { ErrorCard(it) }
        }

        if (isRetryingModels) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Checking model for retry…", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ChatVoiceModeSection(
    voiceModeState: com.shounak.localmeshai.models.state.VoiceModeUiState,
    downloadedChatModels: List<ModelInfo>,
    selectedModel: ModelInfo?,
    selectedModelPath: String?,
    selectedT2iModel: com.shounak.localmeshai.ai.image.InstalledOnnxT2iModel?,
    selectedBonsaiModel: com.shounak.localmeshai.ai.image.bonsai.InstalledBonsaiModel?,
    selectedSdModel: com.shounak.localmeshai.ai.image.InstalledSdGgufModel?,
    selectedSupportsAttachments: Boolean,
    isVisionInitializing: Boolean,
    isInitializing: Boolean,
    isCurrentModelReady: Boolean,
    voiceConversationController: com.shounak.localmeshai.ai.voice.VoiceConversationController,
    hazeState: HazeState,
    onSelectModel: (ModelInfo) -> Unit,
    onOpenModelsTab: () -> Unit,
    onRequestAudioPermission: () -> Unit
) {
    val context = LocalContext.current
    BackHandler(enabled = true) {
        voiceConversationController.close()
    }
    val availableVoiceModels = remember(downloadedChatModels) {
        downloadedChatModels.filter { model ->
            model.status == ModelStatus.Available &&
                !com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(model) &&
                !com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(model) &&
                !com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(model)
        }
    }
    LaunchedEffect(
        voiceModeState.isOpen,
        voiceModeState.phase,
        isCurrentModelReady,
        selectedModel?.id,
        selectedT2iModel,
        selectedBonsaiModel,
        selectedSdModel
    ) {
        if (!voiceModeState.isOpen) return@LaunchedEffect
        val llmReady = isCurrentModelReady &&
            selectedModel != null &&
            selectedT2iModel == null &&
            selectedBonsaiModel == null &&
            selectedSdModel == null
        if (!llmReady) {
            voiceConversationController.onLlmReadinessChanged(false)
        } else if (
            (voiceModeState.phase == com.shounak.localmeshai.models.state.VoiceModePhase.Idle ||
                voiceModeState.phase == com.shounak.localmeshai.models.state.VoiceModePhase.Error) &&
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            voiceConversationController.onLlmReadinessChanged(true)
        }
    }
    val activeVoiceModelName = selectedModel?.takeIf {
        !com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(it) &&
            !com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(it) &&
            !com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(it)
    }?.cleanDisplayName
    val isVoiceModelInitializing = if (selectedSupportsAttachments) isVisionInitializing else isInitializing
    HandsFreeVoiceOverlay(
        state = voiceModeState,
        hazeState = hazeState,
        activeModelName = activeVoiceModelName,
        availableModels = availableVoiceModels,
        selectedModelIdOrPath = selectedModelPath,
        isModelInitializing = isVoiceModelInitializing,
        isModelReady = isCurrentModelReady,
        onSelectModel = onSelectModel,
        onDownloadVoiceAssets = { voiceConversationController.downloadMissingAssets() },
        onOpenModelsTab = onOpenModelsTab,
        onToggleMute = { voiceConversationController.toggleMute() },
        onInterrupt = { voiceConversationController.manualBargeInOrInterrupt() },
        onRetry = {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                voiceConversationController.startIfReadyAfterPermissionOrDownload()
            } else {
                onRequestAudioPermission()
            }
        },
        onClose = { voiceConversationController.close() }
    )
}

@Composable
private fun CompactChatButton(
    onClick: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val normalColor = MaterialTheme.colorScheme.onSurfaceVariant

    HazeCircleActionButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        hazeState = hazeState,
        modifier = modifier
    ) {
        com.shounak.localmeshai.ui.components.AppIcons.CompactChat(tint = normalColor)
    }
}

@Composable
private fun ModernNewChatButton(
    onClick: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme

    LiquidGlassButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        hazeState = hazeState,
        shape = CircleShape,
        tintColor = colors.surfaceContainerHigh.copy(alpha = 0.35f),
        modifier = modifier.size(46.dp),
        contentPadding = PaddingValues(0.dp)
    ) {
        com.shounak.localmeshai.ui.components.AppIcons.NewChat(tint = colors.onSurface)
    }
}

@Composable
private fun ComposerModelPicker(
    models: List<ModelInfo>,
    validationStates: Map<String, ModelValidationState>,
    selectedPath: String?,
    isModelReady: Boolean = false,
    isInitializing: Boolean = false,
    onSelect: (ModelInfo) -> Unit,
    onTryAnyway: (ModelInfo) -> Unit,
    onGoToModels: (() -> Unit)? = null,
    onExpandedChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    hazeState: HazeState
) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        onExpandedChange(expanded)
    }
    var lastDismissTime by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var blockedModelForDetails by remember { mutableStateOf<ModelInfo?>(null) }
    var failedModelForDetails by remember { mutableStateOf<ModelInfo?>(null) }
    val selected = models.firstOrNull { it.id == selectedPath || it.localPath == selectedPath }
    val selectedName = selected?.cleanDisplayName ?: "Select model"
    val configuration = LocalConfiguration.current
    val popupWidth = minOf(255.dp, (configuration.screenWidthDp.dp - 48.dp).coerceAtLeast(200.dp))
    val popupHeight = minOf(420.dp, configuration.screenHeightDp.dp / 2)

    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "composer_model_picker_arrow_rotation"
    )

    val colors = MaterialTheme.colorScheme
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val pillInteractionSource = remember { MutableInteractionSource() }
    val isPillPressed by pillInteractionSource.collectIsPressedAsState()
    val pillScale by animateFloatAsState(
        targetValue = if (isPillPressed && !reduceMotion) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "composer_model_picker_press_scale"
    )
    val pillShape = RoundedCornerShape(20.dp)

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .height(40.dp)
                .widthIn(min = 72.dp, max = 216.dp)
                .graphicsLayer {
                    scaleX = pillScale
                    scaleY = pillScale
                }
                .dropdownTriggerBounce(expanded)
                .clip(pillShape)
                .hazeEffect(
                    state = hazeState,
                    style = HazeStyle(
                        backgroundColor = colors.background,
                        blurRadius = 24.dp,
                        tint = HazeTint(colors.surfaceContainerHighest.copy(alpha = 0.26f)),
                        noiseFactor = 0f
                    )
                )
                .border(
                    width = 0.85.dp,
                    color = colors.outline.copy(alpha = 0.44f),
                    shape = pillShape
                )
                .liquidGlassTap(
                    interactionSource = pillInteractionSource,
                    shape = pillShape,
                    pressedScale = 0.94f,
                    sheenAlpha = 0.12f
                )
                .clickable(
                    interactionSource = pillInteractionSource,
                    indication = null
                ) {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (expanded) {
                        expanded = false
                        lastDismissTime = now
                    } else if (now - lastDismissTime > 300L) {
                        expanded = true
                    }
                }
                .padding(start = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(
                            color = when {
                                isModelReady -> Color(0xFF4CAF50)
                                isInitializing -> Color(0xFFFFB300)
                                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                            },
                            shape = CircleShape
                        )
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = selectedName,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(modifier = Modifier.width(2.dp))
            Icon(
                AppIcons.Dropdown,
                contentDescription = "Select model",
                modifier = Modifier
                    .size(18.dp)
                    .rotate(arrowRotation),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        GlassDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                lastDismissTime = android.os.SystemClock.uptimeMillis()
            },
            hazeState = hazeState,
            offset = androidx.compose.ui.unit.DpOffset(0.dp, (-6).dp),
            transformOrigin = TransformOrigin(0.14f, 1f),
            modifier = Modifier
                .width(popupWidth)
                .heightIn(max = popupHeight)
        ) {
            // Prominent "+" button to browse/import models in the Models tab
            androidx.compose.material3.DropdownMenuItem(
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "Add / Browse Models",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Download or import local models",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                onClick = {
                    expanded = false
                    onGoToModels?.invoke()
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            if (models.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No models available",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                models.forEach { model ->
                    val isSelected = model.id == selectedPath || model.localPath == selectedPath
                    androidx.compose.material3.DropdownMenuItem(
                        text = {
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        model.cleanDisplayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isSelected && isModelReady) {
                                        Icon(
                                            AppIcons.Check,
                                            contentDescription = "Initialized",
                                            tint = Color(0xFF4CAF50),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Text(
                                    when {
                                        isSelected && isModelReady -> "Loaded · Tap to eject"
                                        isSelected && isInitializing -> "Initialising / Loading… · Tap to eject"
                                        isSelected -> "Downloaded · Tap to initialize"
                                        com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(model) -> "Image generation"
                                        com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(model) -> "Image • stable-diffusion.cpp GGUF"
                                        model.supportsVision && model.supportsAudio -> "Images and audio"
                                        model.supportsVision -> "Images"
                                        model.supportsAudio -> "Audio"
                                        else -> "Text"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        isSelected && isModelReady -> Color(0xFF4CAF50)
                                        isSelected && isInitializing -> Color(0xFFFFB300)
                                        isSelected -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f)
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val validation = validationStates[model.id]
                                if (validation == ModelValidationState.Pending || validation == ModelValidationState.Checking) {
                                    Text("Checking model…", style = MaterialTheme.typography.labelSmall)
                                }
                                val stateLabel = when (model.status) {
                                    ModelStatus.Blocked -> "Blocked · ${model.loadRestriction?.reason ?: "Device restriction"}"
                                    ModelStatus.Failed -> "Needs attention · ${model.errorMessage ?: "Validation error"}"
                                    ModelStatus.Downloading -> "Checking · In progress"
                                    else -> null
                                }
                                if (stateLabel != null) {
                                    Text(
                                        text = stateLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        },
                        onClick = {
                            expanded = false
                            when (model.status) {
                                ModelStatus.Blocked -> {
                                    if (model.loadRestriction?.category == com.shounak.localmeshai.models.LoadRestrictionCategory.DeviceCompatibility) {
                                        onSelect(model)
                                    } else {
                                        blockedModelForDetails = model
                                    }
                                }
                                ModelStatus.Failed -> {
                                    failedModelForDetails = model
                                }
                                else -> {
                                    onSelect(model)
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    blockedModelForDetails?.let { blockedModel ->
        val isCrash = blockedModel.isCrashBlocked
        val canTry = blockedModel.canTryAnyway
        com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = { blockedModelForDetails = null }) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                GlassDispersionCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight()
                        .widthIn(max = 540.dp),
                    hazeState = hazeState,
                    cornerRadius = 20.dp,
                    blurRadius = 34.dp,
                    tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    borderAlpha = 0.50f,
                    contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = if (isCrash) "Model Blocked" else "Model Load Restriction",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = blockedModel.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val restrictionReason = blockedModel.loadRestriction?.reason
                            ?: blockedModel.errorMessage
                            ?: "This model cannot run safely on this device due to system limitations."
                        Text(
                            text = restrictionReason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isCrash) {
                            Text(
                                text = "This model previously crashed the app during native initialization. Try Anyway may crash the app again. A successful retry clears the device block.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else if (canTry) {
                            Text(
                                text = "Trying this model anyway may cause out-of-memory errors or app instability.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                        ) {
                            LiquidGlassButton(
                                onClick = { blockedModelForDetails = null },
                                hazeState = hazeState,
                                modifier = Modifier.height(40.dp),
                                shape = RoundedCornerShape(12.dp),
                                tintColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                            ) {
                                Text("Cancel")
                            }
                            if (canTry) {
                                LiquidGlassButton(
                                    onClick = {
                                        val m = blockedModel
                                        blockedModelForDetails = null
                                        onTryAnyway(m)
                                    },
                                    hazeState = hazeState,
                                    modifier = Modifier.height(40.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.30f),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                                ) {
                                    Icon(AppIcons.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Try Anyway")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    failedModelForDetails?.let { failedModel ->
        com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = { failedModelForDetails = null }) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                GlassDispersionCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight()
                        .widthIn(max = 540.dp),
                    hazeState = hazeState,
                    cornerRadius = 20.dp,
                    blurRadius = 34.dp,
                    tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    borderAlpha = 0.50f,
                    contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Model Needs Attention",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = failedModel.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = failedModel.errorMessage ?: "Validation failed for this model file. It may be incomplete, corrupted, or an unsupported architecture variant.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            LiquidGlassButton(
                                onClick = { failedModelForDetails = null },
                                hazeState = hazeState,
                                modifier = Modifier.height(40.dp),
                                shape = RoundedCornerShape(12.dp),
                                tintColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                            ) {
                                Text("Close")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricRow(modelName: String, lastDuration: Long, tokensPerSecond: Float) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AssistChip(onClick = {}, label = { Text(modelName) })
        if (lastDuration > 0L) {
            val timeLabel = if (lastDuration >= 1_000L) {
                String.format(Locale.US, "%.1f s", lastDuration / 1_000.0)
            } else {
                "${lastDuration} ms"
            }
            AssistChip(onClick = {}, label = { Text(timeLabel) })
            AssistChip(onClick = {}, label = { Text(String.format(Locale.US, "%.1f tok/s", tokensPerSecond)) })
        }
    }
}

private val ScrollFabSize = 46.dp
private val ScrollFabGap = 8.dp
/** Vertical distance between stacked FAB centres / dock slots. */
private val ScrollFabStep = ScrollFabSize + ScrollFabGap

/**
 * Two-slot scroll FAB stack with spring-docked motion.
 *
 * - Both visible: top in the upper slot, bottom in the lower dock.
 * - Only top (user at chat bottom): top eases **down** into the dock.
 * - Only bottom (user at chat top): bottom **stays** in the lower dock (never takes the top slot).
 *
 * Enter/exit use opposite directional flourishes so each button feels unique.
 */
@Composable
private fun ScrollFabCluster(
    showTop: Boolean,
    showBottom: Boolean,
    hazeState: HazeState,
    onScrollTop: () -> Unit,
    onScrollBottom: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val stepPx = with(density) { ScrollFabStep.toPx() }

    // Stack always reserves two slots so the top FAB can dock without layout jumps.
    val stackHeight = ScrollFabSize * 2 + ScrollFabGap

    // Offset from the TOP of the stack box.
    // Upper slot = 0.dp, dock (lower) slot = ScrollFabStep.
    val topTargetY = when {
        showTop && showBottom -> 0.dp
        showTop -> ScrollFabStep // slide down into dock when bottom FAB is gone
        else -> 0.dp
    }
    // Bottom FAB always occupies the lower dock — never moves into the upper slot.
    val bottomTargetY = ScrollFabStep

    val topY by animateDpAsState(
        targetValue = topTargetY,
        animationSpec = spring(
            dampingRatio = 0.62f,
            stiffness = 260f,
            visibilityThreshold = 0.1.dp
        ),
        label = "scroll_top_fab_dock_y"
    )
    val bottomY by animateDpAsState(
        targetValue = bottomTargetY,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = 360f,
            visibilityThreshold = 0.1.dp
        ),
        label = "scroll_bottom_fab_dock_y"
    )

    // Liquid settle only while the top FAB relocates between slots.
    val topTravel by animateFloatAsState(
        targetValue = if (showTop && showBottom) 0f else if (showTop) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 220f),
        label = "scroll_top_fab_travel"
    )

    Box(
        modifier = modifier
            .width(ScrollFabSize)
            .height(stackHeight)
    ) {
        // ── Scroll-to-top ────────────────────────────────────────────────────
        androidx.compose.animation.AnimatedVisibility(
            visible = showTop,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = topY)
                .graphicsLayer {
                    // Mild arc + jelly while relocating to/from dock.
                    val t = topTravel
                    translationX = -kotlin.math.sin(t * Math.PI.toFloat()) * stepPx * 0.08f
                    rotationZ = (1f - t) * -6f + t * 4f
                    scaleX = 1f + kotlin.math.sin(t * Math.PI.toFloat()) * 0.06f
                    scaleY = 1f - kotlin.math.sin(t * Math.PI.toFloat()) * 0.05f
                },
            enter = androidx.compose.animation.fadeIn(tween(200)) +
                androidx.compose.animation.scaleIn(
                    initialScale = 0.55f,
                    animationSpec = spring(
                        dampingRatio = 0.55f,
                        stiffness = 380f
                    )
                ) +
                androidx.compose.animation.slideInVertically(
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 320f),
                    initialOffsetY = { -it }
                ) +
                androidx.compose.animation.expandVertically(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
                    expandFrom = Alignment.Top
                ),
            exit = androidx.compose.animation.fadeOut(tween(150)) +
                androidx.compose.animation.scaleOut(
                    targetScale = 0.6f,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f)
                ) +
                androidx.compose.animation.slideOutVertically(
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                    targetOffsetY = { -it / 2 }
                ) +
                androidx.compose.animation.shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f),
                    shrinkTowards = Alignment.Top
                )
        ) {
            ScrollHazeFab(
                onClick = onScrollTop,
                hazeState = hazeState,
                tintAlpha = 0.18f,
                icon = AppIcons.ExpandLess,
                contentDescription = "Scroll to top"
            )
        }

        // ── Scroll-to-bottom ─────────────────────────────────────────────────
        androidx.compose.animation.AnimatedVisibility(
            visible = showBottom,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = bottomY),
            enter = androidx.compose.animation.fadeIn(tween(200)) +
                androidx.compose.animation.scaleIn(
                    initialScale = 0.55f,
                    animationSpec = spring(
                        dampingRatio = 0.55f,
                        stiffness = 380f
                    )
                ) +
                androidx.compose.animation.slideInVertically(
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 320f),
                    initialOffsetY = { it }
                ) +
                androidx.compose.animation.expandVertically(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
                    expandFrom = Alignment.Bottom
                ),
            exit = androidx.compose.animation.fadeOut(tween(150)) +
                androidx.compose.animation.scaleOut(
                    targetScale = 0.6f,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f)
                ) +
                androidx.compose.animation.slideOutVertically(
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                    targetOffsetY = { it / 2 }
                ) +
                androidx.compose.animation.shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f),
                    shrinkTowards = Alignment.Bottom
                )
        ) {
            ScrollHazeFab(
                onClick = onScrollBottom,
                hazeState = hazeState,
                tintAlpha = 0.26f,
                icon = AppIcons.ExpandMore,
                contentDescription = "Scroll to latest"
            )
        }
    }
}

/**
 * Circular scroll FAB with real Haze background blur.
 *
 * [LiquidGlassButton] / [glassEffect] paint an opaque scrim that hides Haze, and an
 * unclipped [hazeEffect] draws square corners. This path clips to a circle first, then
 * applies Haze only — no solid glass fill on top.
 */
@Composable
private fun ScrollHazeFab(
    onClick: () -> Unit,
    hazeState: HazeState,
    tintAlpha: Float,
    icon: ImageVector,
    contentDescription: String
) {
    val shape = RoundedCornerShape(23.dp)
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "scroll_haze_fab_scale"
    )

    Box(
        modifier = Modifier
            .size(ScrollFabSize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            // Clip first so Haze draws as a circle, not a square.
            .clip(shape)
            .hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = colors.background,
                    blurRadius = 24.dp,
                    tint = HazeTint(colors.primary.copy(alpha = tintAlpha)),
                    noiseFactor = 0f
                )
            )
            .border(
                width = 0.8.dp,
                color = colors.outline.copy(alpha = 0.42f),
                shape = shape
            )
            .liquidGlassTap(
                interactionSource = interactionSource,
                shape = shape,
                pressedScale = 0.93f,
                sheenAlpha = 0.14f
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
            tint = colors.onSurface
        )
    }
}

@Composable
private fun ChatScreenEmptyFallback(
    isPendingChatHold: Boolean,
    selectedModelPath: String?,
    isLocalCatalogReady: Boolean,
    hasAvailableChatModels: Boolean,
    canShowChatMessages: Boolean,
    isCurrentModelBusy: Boolean,
    isAnyModelInitializingNow: Boolean,
    modelName: String?,
    effectiveSupportsAttachments: Boolean,
    supportsVision: Boolean,
    supportsAudio: Boolean,
    hazeState: HazeState,
    topInset: Dp,
    bottomInset: Dp,
    onGoToModels: (() -> Unit)?,
    onCameraClick: () -> Unit,
    onPhotosClick: () -> Unit,
    onFilesClick: () -> Unit,
    onAudioClick: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onPrefillPrompt: (String) -> Unit,
    onPromptSelected: (String) -> Unit
) {
    when {
        isPendingChatHold -> {
            EmptyState(
                title = "Chat loaded",
                subtitle = "Initialise a model to continue",
                hazeState = hazeState,
                topInset = topInset,
                bottomInset = bottomInset
            )
        }
        selectedModelPath == null -> {
            if (!isLocalCatalogReady) {
                EmptyState(
                    title = "Checking local models",
                    subtitle = "Scanning downloaded models on your device…",
                    hazeState = hazeState,
                    topInset = topInset,
                    bottomInset = bottomInset
                )
            } else {
                EmptyState(
                    title = "No model selected",
                    subtitle = if (!hasAvailableChatModels) {
                        "Open Models and download a phone-ready model."
                    } else {
                        "Pick a local model to start private offline chat."
                    },
                    hazeState = hazeState,
                    topInset = topInset,
                    bottomInset = bottomInset,
                    actionLabel = if (!hasAvailableChatModels) "Open Models" else "Select model",
                    onActionClick = { onGoToModels?.invoke() }
                )
            }
        }
        !canShowChatMessages -> {
            if (isCurrentModelBusy) {
                ModelInitializingInteractiveState(
                    hazeState = hazeState,
                    topInset = topInset,
                    bottomInset = bottomInset,
                    modelName = modelName
                )
            } else {
                EmptyState(
                    title = "Model is not ready",
                    subtitle = "Send a message to load the selected model.",
                    hazeState = hazeState,
                    topInset = topInset,
                    bottomInset = bottomInset
                )
            }
        }
        effectiveSupportsAttachments -> {
            VisionInteractiveEmptyState(
                hazeState = hazeState,
                topInset = topInset,
                bottomInset = bottomInset,
                isPreparing = isAnyModelInitializingNow,
                modelName = modelName,
                supportsVision = supportsVision,
                supportsAudio = supportsAudio,
                onCameraClick = onCameraClick,
                onPhotosClick = onPhotosClick,
                onFilesClick = onFilesClick,
                onAudioClick = onAudioClick,
                onOpenVoiceMode = onOpenVoiceMode,
                onPrefillPrompt = onPrefillPrompt
            )
        }
        else -> {
            InteractiveStarterPrompts(
                hazeState = hazeState,
                topInset = topInset,
                bottomInset = bottomInset,
                isPreparing = isAnyModelInitializingNow,
                modelName = modelName,
                onPromptSelected = onPromptSelected
            )
        }
    }
}

@Composable
private fun EmptyState(
    title: String,
    subtitle: String,
    hazeState: HazeState,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    val cardTint = MaterialTheme.colorScheme.surfaceContainer
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topInset + 8.dp, bottom = bottomInset + 8.dp),
        verticalArrangement = Arrangement.Center
    ) {
        item {
    GlassDispersionCard(
        hazeState = hazeState,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .heightIn(min = 230.dp),
        cornerRadius = 28.dp,
        tintColor = cardTint,
        backdropAlpha = 0.72f,
        animatedCaustics = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 38.dp, horizontal = 20.dp),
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
                    imageVector = AppIcons.Psychology,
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
            if (actionLabel != null && onActionClick != null) {
                Spacer(modifier = Modifier.height(20.dp))
                LiquidGlassButton(
                    onClick = onActionClick,
                    hazeState = hazeState,
                    modifier = Modifier.height(42.dp),
                    shape = RoundedCornerShape(21.dp),
                    tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)
                ) {
                    Icon(
                        AppIcons.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        actionLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
        }
    }
}

@Composable
private fun ErrorCard(message: String) {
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
private fun ThinkingProcessCard(
    thinkingText: String,
    isThinkingActive: Boolean,
    messageId: String = ""
) {
    if (thinkingText.isBlank() && !isThinkingActive) {
        return
    }
    var isExpanded by rememberSaveable(messageId) { mutableStateOf(isThinkingActive) }
    LaunchedEffect(isThinkingActive) {
        if (isThinkingActive) {
            isExpanded = true
        }
    }

    val cardColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val arrowRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "thinking_process_arrow_rotation"
    )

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
                    .rotate(arrowRotation)
            )
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = isExpanded,
            enter = androidx.compose.animation.expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            ) + androidx.compose.animation.fadeOut()
        ) {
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
        "Validating backend…", "Validating backend...", "Processing prompt…", "Processing prompt...",
        "Unloading chat model…", "Generating 512×512 image…"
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatBubble(
    text: String,
    isUser: Boolean,
    hazeState: HazeState,
    progress: RequestProgress? = null,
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
    documentName: String? = null,
    documentPath: String? = null,
    imagePath: String? = null,
    imageSeed: Long? = null,
    imageGenerationTimeMs: Long? = null,
    imageModelName: String? = null,
    modelName: String? = null,
    imageStageTimings: String? = null,
    canRegenerateImage: Boolean = false,
    onRegenerateImage: (() -> Unit)? = null,
    activeImageGenState: com.shounak.localmeshai.models.state.ImageGenerationState? = null,
    onCancelImageGeneration: (() -> Unit)? = null,
    onImageFullscreenClick: (() -> Unit)? = null,
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    onFullscreenClick: () -> Unit
) {
    val context = LocalContext.current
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
                dampingRatio = if (isUser) 0.64f else 0.72f,
                stiffness = if (isUser) 470f else 410f,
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
    val displayText = presentation.displayText
    val segments = presentation.segments
    val showStreamingDots = presentation.showStreamingDots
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
                rotationZ = (1f - entryValue) * if (isUser) 0.65f else -0.42f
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
                if (isUser && !documentName.isNullOrBlank()) {
                    DocumentAttachmentCard(
                        documentName = documentName,
                        documentPath = documentPath,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (!isUser && toolUses.isNotEmpty()) ToolUseChip(toolUses, messageId)
                if (!isUser && presentation.showThinking) {
                    ThinkingProcessCard(
                        thinkingText = presentation.reasoningText.orEmpty(),
                        isThinkingActive = presentation.parsedThinking.isThinkingActive,
                        messageId = messageId
                    )
                }

                if (!isUser && !imagePath.isNullOrBlank()) {
                    // An image from the chat generate_image tool: caption with the tool's prompt, and no regenerate,
                    // because the assistant text is not an image prompt.
                    val toolImageUse = toolUses.lastOrNull { it.name == com.shounak.localmeshai.ai.tools.ImageGenerationTool.NAME }
                    com.shounak.localmeshai.ui.components.GeneratedImageBubbleContent(
                        imagePath = imagePath,
                        promptText = toolImageUse?.let { use ->
                            runCatching { org.json.JSONObject(use.arguments).optString("prompt") }.getOrNull()
                        }?.takeIf { it.isNotBlank() } ?: text,
                        seed = imageSeed,
                        generationTimeMs = imageGenerationTimeMs,
                        modelName = imageModelName,
                        stageTimingsSummary = imageStageTimings,
                        hazeState = hazeState,
                        canRegenerate = canRegenerateImage && onRegenerateImage != null && toolImageUse == null,
                        onSaveToGallery = {
                            val res = com.shounak.localmeshai.ai.image.ImageGallerySaver.saveToGallery(context, imagePath)
                            Toast.makeText(
                                context,
                                if (res.isSuccess) "Saved image to Pictures/Solus" else "Save failed: ${res.exceptionOrNull()?.message ?: "Unknown error"}",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onRegenerateNewSeed = { onRegenerateImage?.invoke() },
                        onFullscreenClick = { onImageFullscreenClick?.invoke() }
                    )
                }

                if (!isUser && activeImageGenState != null && activeImageGenState.isActive) {
                    com.shounak.localmeshai.ui.components.ImageGenerationProgressCard(
                        state = activeImageGenState,
                        hazeState = hazeState,
                        onCancel = { onCancelImageGeneration?.invoke() }
                    )
                } else if (!isUser && progress != null && displayText.isStreamingPlaceholderText()) {
                    com.shounak.localmeshai.ui.components.AnimatedInferenceStatusBanner(
                        progress = progress,
                        turnKey = messageId
                    )
                } else if (showStreamingDots) {
                    StreamingDotsIndicator(
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else if (!isUser && !imagePath.isNullOrBlank()) {
                    // Image bubble already renders prompt via fullscreen/alt and image + metadata pills.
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
                        com.shounak.localmeshai.ui.components.StreamingSelectableContent(
                            isStreaming = isStreaming,
                            displayText = displayText,
                            segments = segments
                        ) { renderedDisplayText, renderedSegments ->
                            val segmentRanges = remember(renderedDisplayText, renderedSegments) {
                                com.shounak.localmeshai.ui.components.computeSegmentRangesInDisplayText(renderedDisplayText, renderedSegments)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                renderedSegments.forEachIndexed { segIdx, segment ->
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
                                        is ModelAnswerSegment.Table -> {
                                            com.shounak.localmeshai.ui.components.ModelMarkdownTable(
                                                table = segment,
                                                hazeState = hazeState
                                            )
                                        }
                                    }
                                }
                            }
                        }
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
                                val classifiedError = remember(effectiveError) {
                                    com.shounak.localmeshai.utils.ErrorClassifier.classify(effectiveError)
                                        ?.takeIf { it.category != com.shounak.localmeshai.utils.ErrorCategory.General }
                                }
                                if (classifiedError != null) {
                                    Text(
                                        text = classifiedError.headline,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isRecoverableNotice) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        }
                                    )
                                }
                                Text(
                                    text = effectiveError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isRecoverableNotice) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    }
                                )
                                if (classifiedError != null && classifiedError.suggestion.isNotBlank()) {
                                    Text(
                                        text = "Tip: ${classifiedError.suggestion}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isRecoverableNotice) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.88f)
                                        }
                                    )
                                }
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
                                                    val reports = CrashReportManager.getAllReports(context)
                                                    val matching = reports.firstOrNull { it.isNativeCrash } ?: reports.firstOrNull()
                                                    if (matching != null) {
                                                        CrashReportManager.sendToGitHub(context, matching.details, matching.title)
                                                    } else {
                                                        CrashReportManager.openNewIssue(
                                                            context = context,
                                                            title = "[Model Inference Error] ${effectiveError.take(60)}",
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
            val isImageGenMessage = !imagePath.isNullOrBlank() || !imageModelName.isNullOrBlank()
            if (showAssistantActions) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.Start)
                ) {
                    com.shounak.localmeshai.features.MessageRevisionActions(text, onEditPrompt, onRegenerate, hazeState)
                    if (isImageGenMessage) {
                        MessageToolButton(
                            icon = com.shounak.localmeshai.ui.components.AppIcons.SaveMedia,
                            contentDescription = "Save image to gallery",
                            hazeState = hazeState,
                            enabled = !imagePath.isNullOrBlank(),
                            tintColor = MaterialTheme.colorScheme.primary,
                            onClick = {
                                imagePath?.let { path ->
                                    val res = com.shounak.localmeshai.ai.image.ImageGallerySaver.saveToGallery(context, path)
                                    Toast.makeText(
                                        context,
                                        if (res.isSuccess) "Saved image to Pictures/Solus" else "Save failed: ${res.exceptionOrNull()?.message ?: "Unknown error"}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                    if (!isImageGenMessage) {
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
                                CircularProgressIndicator(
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
                            val copyText = if (isUser) text else ModelOutputSanitizer.clean(text)
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("message", copyText))
                        }
                    )
                    com.shounak.localmeshai.features.MessageModelInfoButton(
                        modelName = modelName ?: imageModelName,
                        hazeState = hazeState
                    )
                }
            }
        }
    }
}

/**
 * Renders a single fenced code block with:
 * - Dark surface background distinct from the chat bubble
 * - Language label + dedicated copy button in the header
 * - Horizontally scrollable monospace content area
 */
@Composable
private fun CodeBlock(
    code: String,
    language: String,
    context: android.content.Context,
    hazeState: HazeState
) {
    com.shounak.localmeshai.ui.components.SolusCodeBlock(
        code = code,
        language = language,
        context = context,
        hazeState = hazeState
    )
}

private enum class HistoryFilterType {
    All,
    Text,
    Vision
}

private sealed interface UnifiedChatSessionItem {
    val id: String
    val title: String
    val updatedAt: Long
    val type: HistorySessionType

    data class TextSession(
        val session: ChatSession
    ) : UnifiedChatSessionItem {
        override val id: String get() = session.id
        override val title: String get() = session.title
        override val updatedAt: Long get() = session.updatedAt
        override val type: HistorySessionType get() = HistorySessionType.Text
    }

    data class VisionSession(
        val session: VisionChatSession
    ) : UnifiedChatSessionItem {
        override val id: String get() = session.id
        override val title: String get() = session.title
        override val updatedAt: Long get() = session.updatedAt
        override val type: HistorySessionType get() = HistorySessionType.Vision
    }
}

private data class SessionTagVisuals(
    val label: String,
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color
)

@Composable
private fun SessionTypeTag(
    type: HistorySessionType,
    modifier: Modifier = Modifier
) {
    val visuals = when (type) {
        HistorySessionType.Vision -> {
            val baseColor = MaterialTheme.colorScheme.primary
            val container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
            SessionTagVisuals(
                label = "Vision",
                icon = AppIcons.Visibility,
                containerColor = container,
                contentColor = baseColor,
                borderColor = baseColor.copy(alpha = 0.38f)
            )
        }
        HistorySessionType.Text -> {
            val baseColor = MaterialTheme.colorScheme.secondary
            val container = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
            SessionTagVisuals(
                label = "Text",
                icon = AppIcons.Chat,
                containerColor = container,
                contentColor = baseColor,
                borderColor = baseColor.copy(alpha = 0.38f)
            )
        }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = visuals.containerColor,
        border = BorderStroke(1.dp, visuals.borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = visuals.icon,
                contentDescription = null,
                tint = visuals.contentColor,
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = visuals.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.5.sp
                ),
                color = visuals.contentColor
            )
        }
    }
}

@Composable
private fun DrawerShortcutRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    isSelected: Boolean = false
) {
    val backgroundColor = if (isSelected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.22f)
    }
    val contentColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val iconColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
    }
    val rowShape = RoundedCornerShape(14.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(rowShape)
            .background(backgroundColor)
            .border(
                width = 0.6.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                shape = rowShape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 15.sp
            ),
            color = contentColor
        )
    }
}

@Composable
internal fun ChatHistoryDialog(
    textSessions: List<ChatSession>,
    visionSessions: List<VisionChatSession>,
    currentTextSessionId: String?,
    currentVisionSessionId: String?,
    isVisionModeActive: Boolean,
    onSelectTextSession: (String) -> Unit,
    onSelectVisionSession: (String) -> Unit,
    onNewChat: () -> Unit,
    onDeleteTextSession: (String) -> Unit,
    onDeleteVisionSession: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
    hazeState: HazeState,
    onSettings: (() -> Unit)? = null,
    onGoToModels: (() -> Unit)? = null,
    onOpenKnowledgeBase: (() -> Unit)? = null,
    onShareTextSession: ((ChatSession) -> Unit)? = null,
    onShareVisionSession: ((VisionChatSession) -> Unit)? = null
) {
    ChatHistoryDrawer(
        visible = true,
        textSessions = textSessions,
        visionSessions = visionSessions,
        currentTextSessionId = currentTextSessionId,
        currentVisionSessionId = currentVisionSessionId,
        isVisionModeActive = isVisionModeActive,
        onSelectTextSession = onSelectTextSession,
        onSelectVisionSession = onSelectVisionSession,
        onNewChat = onNewChat,
        onDeleteTextSession = onDeleteTextSession,
        onDeleteVisionSession = onDeleteVisionSession,
        onClearAll = onClearAll,
        onDismiss = onDismiss,
        hazeState = hazeState,
        onSettings = onSettings,
        onGoToModels = onGoToModels,
        onOpenKnowledgeBase = onOpenKnowledgeBase,
        onShareTextSession = onShareTextSession,
        onShareVisionSession = onShareVisionSession
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatHistoryDrawer(
    visible: Boolean,
    textSessions: List<ChatSession>,
    visionSessions: List<VisionChatSession>,
    currentTextSessionId: String?,
    currentVisionSessionId: String?,
    isVisionModeActive: Boolean,
    onSelectTextSession: (String) -> Unit,
    onSelectVisionSession: (String) -> Unit,
    onNewChat: () -> Unit,
    onDeleteTextSession: (String) -> Unit,
    onDeleteVisionSession: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
    hazeState: HazeState,
    onSettings: (() -> Unit)? = null,
    onGoToModels: (() -> Unit)? = null,
    onOpenKnowledgeBase: (() -> Unit)? = null,
    onShareTextSession: ((ChatSession) -> Unit)? = null,
    onShareVisionSession: ((VisionChatSession) -> Unit)? = null,
    onDeleteTextSessions: ((List<String>) -> Unit)? = null,
    onDeleteVisionSessions: ((List<String>) -> Unit)? = null,
    /** Text chats holding an unsent draft; each gets a pencil in the list. */
    draftSessionIdsFlow: kotlinx.coroutines.flow.StateFlow<Set<String>>? = null
) {
    val draftSessionIds = draftSessionIdsFlow?.collectAsState()?.value.orEmpty()
    val historyPreferences = com.shounak.localmeshai.features.WorkspacePreferences.get(LocalContext.current)
    val metadataRevision by historyPreferences.revision.collectAsState()
    var historyQuery by rememberSaveable { mutableStateOf("") }
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var filterType by rememberSaveable { mutableStateOf(HistoryFilterType.All) }
    var isSelectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedSessionKeys by remember { mutableStateOf(setOf<String>()) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    val historySearchFocusRequester = remember { FocusRequester() }
    val historyKeyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(visible) {
        if (!visible) {
            isSelectionMode = false
            selectedSessionKeys = emptySet()
            showDeleteSelectedConfirm = false
        }
    }
    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            historySearchFocusRequester.requestFocus()
            historyKeyboardController?.show()
        } else {
            historyKeyboardController?.hide()
        }
    }

    val mergedSessions = if (!visible) {
        emptyList()
    } else {
        val activeTextSessions = textSessions.toList()
        val activeVisionSessions = visionSessions.toList()
        remember(activeTextSessions, activeVisionSessions, filterType, historyQuery, metadataRevision) {
            val textItems = activeTextSessions.map { UnifiedChatSessionItem.TextSession(it) }
            val visionItems = activeVisionSessions.map { UnifiedChatSessionItem.VisionSession(it) }
            val combined = when (filterType) {
                HistoryFilterType.All -> textItems + visionItems
                HistoryFilterType.Text -> textItems
                HistoryFilterType.Vision -> visionItems
            }
            combined.filter { item ->
                if (historyQuery.isBlank()) return@filter true
                val title = historyPreferences.title(item.type.name.lowercase(), item.id, item.title)
                title.contains(historyQuery, ignoreCase = true) || when (item) {
                    is UnifiedChatSessionItem.TextSession -> item.session.messages.any { it.text.contains(historyQuery, ignoreCase = true) }
                    is UnifiedChatSessionItem.VisionSession -> item.session.messages.any { it.text.contains(historyQuery, ignoreCase = true) } ||
                        item.session.question.contains(historyQuery, ignoreCase = true) || item.session.answer.contains(historyQuery, ignoreCase = true)
                }
            }.sortedWith(
                compareByDescending<UnifiedChatSessionItem> { historyPreferences.pinned(it.type.name.lowercase(), it.id) }
                    .thenByDescending { it.updatedAt }
                    .thenBy { historyPreferences.title(it.type.name.lowercase(), it.id, it.title) }
            )
        }
    }

    val visibleKeys = remember(mergedSessions) { mergedSessions.map { "${it.type}_${it.id}" }.toSet() }
    val activeSelectedKeys = remember(selectedSessionKeys, visibleKeys) { selectedSessionKeys.intersect(visibleKeys) }
    val allVisibleSelected = visibleKeys.isNotEmpty() && activeSelectedKeys.size == visibleKeys.size

    fun exitSelectionMode() {
        isSelectionMode = false
        selectedSessionKeys = emptySet()
        showDeleteSelectedConfirm = false
    }

    BackHandler(enabled = visible) {
        if (isSelectionMode) exitSelectionMode() else onDismiss()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Scrim with smooth fade
        androidx.compose.animation.AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutLinearInEasing))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.58f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        // Sliding Drawer Sheet
        androidx.compose.animation.AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(
                initialOffsetX = { -it },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
            exit = slideOutHorizontally(
                targetOffsetX = { -it },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        ) {
            val drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.82f)
                    .widthIn(max = 340.dp)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            if (dragAmount < -16f) {
                                change.consume()
                                onDismiss()
                            }
                        }
                    }
                    .glassEffect(
                        hazeState = hazeState,
                        shape = drawerShape,
                        blurRadius = 28.dp,
                        tintColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.80f),
                        borderAlpha = 0.38f
                    )
                    .clip(drawerShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {} // Consume taps on drawer body
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    // Header: Solus Title + Clear All / Select / Search (or Selection Mode toolbar)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (isSelectionMode) {
                            Text(
                                text = "${activeSelectedKeys.size} selected",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (visibleKeys.isNotEmpty()) {
                                    com.shounak.localmeshai.utils.SolusGlassTextButton(
                                        onClick = {
                                            selectedSessionKeys = if (allVisibleSelected) emptySet() else visibleKeys
                                        }
                                    ) {
                                        Text(if (allVisibleSelected) "None" else "All", maxLines = 1)
                                    }
                                }
                                LiquidGlassButton(
                                    onClick = { exitSelectionMode() },
                                    hazeState = hazeState,
                                    modifier = Modifier.size(38.dp),
                                    shape = CircleShape,
                                    tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Close,
                                        contentDescription = "Cancel selection",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "Solus",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 23.sp,
                                    letterSpacing = (-0.5).sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (textSessions.isNotEmpty() || visionSessions.isNotEmpty()) {
                                    LiquidGlassButton(
                                        onClick = {
                                            isSelectionMode = true
                                            selectedSessionKeys = emptySet()
                                        },
                                        hazeState = hazeState,
                                        modifier = Modifier.size(38.dp),
                                        shape = CircleShape,
                                        tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.CheckCircle,
                                            contentDescription = "Select chats",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    LiquidGlassButton(
                                        onClick = onClearAll,
                                        hazeState = hazeState,
                                        modifier = Modifier.size(38.dp),
                                        shape = CircleShape,
                                        tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.ClearAll,
                                            contentDescription = "Clear all",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                LiquidGlassButton(
                                    onClick = { isSearchActive = !isSearchActive },
                                    hazeState = hazeState,
                                    modifier = Modifier.size(38.dp),
                                    shape = CircleShape,
                                    tintColor = if (isSearchActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                               else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Search,
                                        contentDescription = "Search chats",
                                        tint = if (isSearchActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Search text field with frosted glass
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isSearchActive,
                        enter = androidx.compose.animation.expandVertically() + fadeIn(),
                        exit = androidx.compose.animation.shrinkVertically() + fadeOut()
                    ) {
                        OutlinedTextField(
                            value = historyQuery,
                            onValueChange = { historyQuery = it },
                            placeholder = {
                                Text(
                                    "Search conversations...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            singleLine = true,
                            maxLines = 1,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            leadingIcon = {
                                Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                            },
                            trailingIcon = {
                                if (historyQuery.isNotEmpty()) {
                                    IconButton(onClick = { historyQuery = "" }) {
                                        Icon(AppIcons.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.28f),
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f),
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.60f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .focusRequester(historySearchFocusRequester)
                        )
                    }

                    // Shortcuts section (Library, Models)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DrawerShortcutRow(
                            icon = AppIcons.File,
                            label = "Library",
                            onClick = {
                                onDismiss()
                                onOpenKnowledgeBase?.invoke()
                            }
                        )
                        DrawerShortcutRow(
                            icon = AppIcons.Memory,
                            label = "Models",
                            onClick = {
                                onDismiss()
                                onGoToModels?.invoke()
                            }
                        )
                    }

                    // Subtle horizontal divider
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        thickness = 0.8.dp
                    )

                    Text(
                        text = "RECENT CHATS",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            letterSpacing = 1.2.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 4.dp)
                    )

                    // Chat History List
                    if (mergedSessions.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            contentAlignment = Alignment.TopStart
                        ) {
                            Text(
                                text = if (historyQuery.isNotBlank()) "No conversations match your search."
                                       else when (filterType) {
                                           HistoryFilterType.All -> "No messages yet."
                                           HistoryFilterType.Text -> "No text chats yet."
                                           HistoryFilterType.Vision -> "No vision chats yet."
                                       },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        val sidebarListState = androidx.compose.foundation.lazy.rememberLazyListState()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                        LazyColumn(
                            state = sidebarListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(
                                mergedSessions,
                                key = { _, item -> "${item.type}_${item.id}" },
                                contentType = { _, item -> item.type.name }
                            ) { _, item ->
                                val itemKey = "${item.type}_${item.id}"
                                val isChecked = itemKey in activeSelectedKeys
                                val selected = when (item) {
                                    is UnifiedChatSessionItem.TextSession -> item.id == currentTextSessionId && !isVisionModeActive
                                    is UnifiedChatSessionItem.VisionSession -> item.id == currentVisionSessionId && isVisionModeActive
                                }
                                val title = historyPreferences.title(item.type.name.lowercase(), item.id, item.title).ifBlank { "Untitled session" }
                                val rowShape = RoundedCornerShape(12.dp)
                                var showHistoryMenu by remember(item.id) { mutableStateOf(false) }
                                val haptics = LocalHapticFeedback.current
                                val details = if (showHistoryMenu && !isSelectionMode) {
                                    remember(item, historyQuery) {
                                        when (item) {
                                            is UnifiedChatSessionItem.TextSession -> {
                                                val msgs = item.session.messages
                                                val totalChars = msgs.sumOf { it.text.length }
                                                val attachments = msgs.mapNotNull { it.documentName?.takeIf { n -> n.isNotBlank() } }.distinct()
                                                val images = msgs.count { !it.imagePath.isNullOrBlank() }
                                                val attachSummary = buildList {
                                                    if (attachments.isNotEmpty()) add("${attachments.size} file${if (attachments.size == 1) "" else "s"}")
                                                    if (images > 0) add("$images generated image${if (images == 1) "" else "s"}")
                                                }.joinToString(", ").ifBlank { null }
                                                com.shounak.localmeshai.features.ChatDetailsMetadata(
                                                    sessionId = item.id,
                                                    typeLabel = "Text Chat",
                                                    updatedAt = item.updatedAt,
                                                    messageCount = msgs.size,
                                                    userMessageCount = msgs.count { it.isUser },
                                                    assistantMessageCount = msgs.count { !it.isUser },
                                                    attachmentSummary = attachSummary,
                                                    estimatedTokens = (totalChars / 4).coerceAtLeast(if (totalChars > 0) 1 else 0)
                                                )
                                            }
                                            is UnifiedChatSessionItem.VisionSession -> {
                                                val msgs = item.session.messages
                                                val count = if (msgs.isNotEmpty()) msgs.size else listOf(item.session.question, item.session.answer).count { it.isNotBlank() }
                                                val userCount = if (msgs.isNotEmpty()) msgs.count { it.isUser } else if (item.session.question.isNotBlank()) 1 else 0
                                                val assistantCount = if (msgs.isNotEmpty()) msgs.count { !it.isUser } else if (item.session.answer.isNotBlank()) 1 else 0
                                                val totalChars = if (msgs.isNotEmpty()) msgs.sumOf { it.text.length } else item.session.question.length + item.session.answer.length
                                                val attachSummary = buildList {
                                                    if (!item.session.imagePath.isNullOrBlank() || msgs.any { !it.imagePath.isNullOrBlank() || it.bitmap != null }) add("Image")
                                                    if (!item.session.audioPath.isNullOrBlank() || msgs.any { !it.audioPath.isNullOrBlank() }) add("Audio")
                                                    if (!item.session.documentName.isNullOrBlank() || msgs.any { !it.documentName.isNullOrBlank() }) add("Document")
                                                }.joinToString(", ").ifBlank { null }
                                                com.shounak.localmeshai.features.ChatDetailsMetadata(
                                                    sessionId = item.id,
                                                    typeLabel = "Multimodal (Vision / Audio)",
                                                    updatedAt = item.updatedAt,
                                                    messageCount = count,
                                                    userMessageCount = userCount,
                                                    assistantMessageCount = assistantCount,
                                                    attachmentSummary = attachSummary,
                                                    estimatedTokens = (totalChars / 4).coerceAtLeast(if (totalChars > 0) 1 else 0)
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    null
                                }

                                Box(modifier = Modifier.fillMaxWidth()) {
                                    val rowHighlighted = if (isSelectionMode) isChecked else selected
                                    @OptIn(ExperimentalFoundationApi::class)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 56.dp)
                                            .clip(rowShape)
                                            .background(
                                                if (isSelectionMode && isChecked) MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                                                else if (rowHighlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                                else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.12f)
                                            )
                                            .border(
                                                width = if (rowHighlighted) 1.2.dp else 0.6.dp,
                                                color = if (isSelectionMode && isChecked) MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
                                                        else if (rowHighlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f),
                                                shape = rowShape
                                            )
                                            .combinedClickable(
                                                onClick = {
                                                    if (isSelectionMode) {
                                                        selectedSessionKeys = if (isChecked) {
                                                            selectedSessionKeys - itemKey
                                                        } else {
                                                            selectedSessionKeys + itemKey
                                                        }
                                                    } else {
                                                        when (item) {
                                                            is UnifiedChatSessionItem.TextSession -> onSelectTextSession(item.id)
                                                            is UnifiedChatSessionItem.VisionSession -> onSelectVisionSession(item.id)
                                                        }
                                                    }
                                                },
                                                onLongClickLabel = "Conversation actions for $title",
                                                onLongClick = {
                                                    if (!isSelectionMode) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        showHistoryMenu = true
                                                    }
                                                }
                                            )
                                            .padding(horizontal = 14.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (isSelectionMode) {
                                            Box(
                                                modifier = Modifier
                                                    .padding(end = 10.dp)
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isChecked) MaterialTheme.colorScheme.error
                                                        else Color.Transparent
                                                    )
                                                    .border(
                                                        width = 1.6.dp,
                                                        color = if (isChecked) MaterialTheme.colorScheme.error
                                                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                                        shape = CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (isChecked) {
                                                    Icon(
                                                        imageVector = AppIcons.Check,
                                                        contentDescription = "Selected",
                                                        tint = MaterialTheme.colorScheme.onError,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        } else if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .padding(end = 10.dp)
                                                    .width(3.5.dp)
                                                    .height(22.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary)
                                            )
                                        }
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = if (rowHighlighted) FontWeight.Bold else FontWeight.Normal
                                            ),
                                            color = if (isSelectionMode && isChecked) MaterialTheme.colorScheme.error
                                                    else if (rowHighlighted) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )

                                        if (item is UnifiedChatSessionItem.TextSession && item.id in draftSessionIds) {
                                            Icon(
                                                imageVector = AppIcons.Edit,
                                                contentDescription = "Unsent draft",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp).padding(start = 4.dp)
                                            )
                                        }
                                        if (historyPreferences.pinned(item.type.name.lowercase(), item.id)) {
                                            Icon(
                                                imageVector = AppIcons.Pin,
                                                contentDescription = "Pinned",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp).padding(start = 4.dp)
                                            )
                                        }
                                    }

                                    com.shounak.localmeshai.features.HistoryEntryActions(
                                        kind = item.type.name.lowercase(),
                                        id = item.id,
                                        defaultTitle = item.title,
                                        expanded = showHistoryMenu && !isSelectionMode,
                                        onDismissMenu = { showHistoryMenu = false },
                                        hazeState = hazeState,
                                        details = details,
                                        onShare = {
                                            onDismiss()
                                            when (item) {
                                                is UnifiedChatSessionItem.TextSession -> onShareTextSession?.invoke(item.session)
                                                is UnifiedChatSessionItem.VisionSession -> onShareVisionSession?.invoke(item.session)
                                            }
                                        },
                                        onSelect = {
                                            isSelectionMode = true
                                            selectedSessionKeys = setOf(itemKey)
                                        }
                                    ) {
                                        when (item) {
                                            is UnifiedChatSessionItem.TextSession -> onDeleteTextSession(item.id)
                                            is UnifiedChatSessionItem.VisionSession -> onDeleteVisionSession(item.id)
                                        }
                                    }
                                }
                            }
                        }
                        com.shounak.localmeshai.features.LazyListFastScrollbar(
                            state = sidebarListState,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(vertical = 6.dp)
                        )
                        }
                    }

                    // Bottom Bar: Delete selected (in selection mode) OR "+ Chat" + Settings
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f),
                        thickness = 0.8.dp
                    )
                    if (isSelectionMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LiquidGlassButton(
                                onClick = { exitSelectionMode() },
                                hazeState = hazeState,
                                shape = RoundedCornerShape(14.dp),
                                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.35f),
                                modifier = Modifier.weight(1f).heightIn(min = 46.dp)
                            ) {
                                Text("Cancel", maxLines = 1)
                            }
                            LiquidGlassButton(
                                onClick = { showDeleteSelectedConfirm = true },
                                enabled = activeSelectedKeys.isNotEmpty(),
                                hazeState = hazeState,
                                shape = RoundedCornerShape(14.dp),
                                tintColor = MaterialTheme.colorScheme.error.copy(alpha = if (activeSelectedKeys.isNotEmpty()) 0.28f else 0.10f),
                                modifier = Modifier.weight(1.4f).heightIn(min = 46.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Delete,
                                    contentDescription = null,
                                    tint = if (activeSelectedKeys.isNotEmpty()) MaterialTheme.colorScheme.error
                                           else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (activeSelectedKeys.isEmpty()) "Delete" else "Delete (${activeSelectedKeys.size})",
                                    color = if (activeSelectedKeys.isNotEmpty()) MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    maxLines = 1
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Left: Pill button for "+ Chat" with liquid glass
                            ModernNewChatButton(
                                onClick = {
                                    onDismiss()
                                    onNewChat()
                                },
                                hazeState = hazeState
                            )

                            // Right: Circular Settings button with liquid glass
                            onSettings?.let { openSettings ->
                                LiquidGlassButton(
                                    onClick = {
                                        onDismiss()
                                        openSettings()
                                    },
                                    hazeState = hazeState,
                                    shape = CircleShape,
                                    tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.35f),
                                    modifier = Modifier.size(46.dp),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Settings,
                                        contentDescription = "Settings",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteSelectedConfirm && activeSelectedKeys.isNotEmpty()) {
        val count = activeSelectedKeys.size
        com.shounak.localmeshai.features.GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { showDeleteSelectedConfirm = false },
            title = if (count == 1) "Delete 1 conversation?" else "Delete $count conversations?",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                val chosen = mergedSessions.filter { "${it.type}_${it.id}" in activeSelectedKeys }
                val textIds = chosen.filterIsInstance<UnifiedChatSessionItem.TextSession>().map { it.id }
                val visionIds = chosen.filterIsInstance<UnifiedChatSessionItem.VisionSession>().map { it.id }
                if (textIds.isNotEmpty()) {
                    if (onDeleteTextSessions != null) onDeleteTextSessions(textIds)
                    else textIds.forEach(onDeleteTextSession)
                }
                if (visionIds.isNotEmpty()) {
                    if (onDeleteVisionSessions != null) onDeleteVisionSessions(visionIds)
                    else visionIds.forEach(onDeleteVisionSession)
                }
                exitSelectionMode()
            }
        ) {
            Text(
                if (count == 1) "This selected chat will be permanently deleted from this device."
                else "These $count selected chats will be permanently deleted from this device."
            )
        }
    }
}

@Composable
private fun FullscreenAnswerPanel(
    messageProvider: () -> ChatMessage?,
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
        label = "fullscreen_answer_offset"
    )
    val panelAlpha by animateFloatAsState(
        targetValue = if (panelVisible) 1f else 0f,
        animationSpec = tween(200),
        label = "fullscreen_answer_alpha"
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
                        shape = RoundedCornerShape(21.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(AppIcons.Close, contentDescription = "Close fullscreen answer", modifier = Modifier.size(20.dp))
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
                        if (!message.isUser && message.toolUses.isNotEmpty()) ToolUseChip(message.toolUses, message.id)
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
                        val rawVisibleText = presentation.displayText.ifBlank { if (message.isUser) "" else "Answers will appear here." }
                        val answerSegments = if (message.isUser || presentation.displayText.isBlank()) {
                            listOf(ModelAnswerSegment.Text(rawVisibleText))
                        } else {
                            presentation.segments
                        }
                        answerSegments.forEach { segment ->
                            when (segment) {
                                is ModelAnswerSegment.Text -> {
                                    if (segment.text.isNotBlank()) {
                                        com.shounak.localmeshai.ui.components.HighlightedMessageText(
                                            text = segment.text.trim('\n'),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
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
                                is ModelAnswerSegment.Table ->
                                    com.shounak.localmeshai.ui.components.ModelMarkdownTable(
                                        table = segment,
                                        hazeState = hazeState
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

@Composable
internal fun ToolUseChip(allUses: List<com.shounak.localmeshai.ai.tools.ToolUse>, messageId: String) {
    // JavaScript runs get their own visible cards beside the chip, which lists the other tools.
    allUses.filter { it.name == com.shounak.localmeshai.ai.tools.JavaScriptTool.NAME }.forEachIndexed { index, use ->
        JavaScriptRunCard(use, "$messageId-js-$index")
    }
    val uses = allUses.filterNot { it.name == com.shounak.localmeshai.ai.tools.JavaScriptTool.NAME }
    var expanded by rememberSaveable(messageId) { mutableStateOf(false) }
    if (uses.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
    ) {
        Column(Modifier.clickable { expanded = !expanded }.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Used ${uses.map { it.name }.distinct().joinToString()} ${if (expanded) "▴" else "▾"}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (expanded) uses.forEach { use ->
                val arguments = runCatching { org.json.JSONObject(use.arguments).optString("expression", use.arguments) }.getOrDefault(use.arguments)
                Text("${use.name}: $arguments = ${use.result}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                ToolSkillResultContent(use)
            }
        }
    }
}
