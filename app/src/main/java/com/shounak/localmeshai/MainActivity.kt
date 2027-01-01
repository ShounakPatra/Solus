package com.shounak.localmeshai

import com.shounak.localmeshai.ui.components.AppIcons
import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.material3.*
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shounak.localmeshai.ui.screens.ChatScreen
import com.shounak.localmeshai.ui.screens.ModelManagerScreen
import com.shounak.localmeshai.ui.theme.LocalMeshAITheme
import com.shounak.localmeshai.ui.viewmodels.MainViewModel
import com.shounak.localmeshai.utils.AppCacheCleaner
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.InitCrashGuard
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.LiteRtRuntimeCache
import com.shounak.localmeshai.utils.LiquidGlassBackdrop
import com.shounak.localmeshai.utils.LiquidGlassBox
import com.shounak.localmeshai.utils.animatedGlassHalo
import com.shounak.localmeshai.utils.fluidReveal
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.liquidGlassTap
import dev.chrisbanes.haze.HazeState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import com.shounak.localmeshai.utils.ModelRuntimeOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val BottomNavHeight = 84.dp
private val BottomNavVerticalPadding = 10.dp

class MainActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()
    private var showOpeningSplash by mutableStateOf(false)
    private var uiRevealProgress by mutableFloatStateOf(1f)

    override fun onStart() {
        super.onStart()
        com.shounak.localmeshai.utils.RepositoryFileDownloads.resumePending(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            com.shounak.localmeshai.ai.tts.TinyVocaManager.stopIfInitialized("app_exited")
            ModelRuntimeCoordinator.shutdownScope.launch {
                com.shounak.localmeshai.ai.tts.TinyVocaManager.releaseIfInitializedSafely("app_exited")
                ModelRuntimeCoordinator.releaseAll()
                AppCacheCleaner.clearAppCache(applicationContext)
            }
        }
    }

    @Volatile
    private var splashReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !splashReady }
        // Compose SolusOpeningSplash renders the exact solid #0A0F14 background and 112dp Solus
        // emblem on frame 1, so removing the system splash view immediately avoids double-drawing
        // or leaving a faded ghost logo behind the emblem.
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            splashScreenView.remove()
        }
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            uiRevealProgress = 0f
            showOpeningSplash = true
        } else {
            uiRevealProgress = 1f
            showOpeningSplash = false
        }
        handleIntent(intent)
        com.shounak.localmeshai.utils.CrashReportManager.install(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        preferHighestRefreshRate()
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                decor.viewTreeObserver.removeOnPreDrawListener(this)
                decor.post {
                    com.shounak.localmeshai.data.StartupCoordinator.getInstance(applicationContext).onFirstFrameRendered()
                    requestNotificationPermissionIfNeeded()
                }
                return true
            }
        })
        setContent {
            val appSettingsData by mainViewModel.appSettingsData.collectAsState()

            LocalMeshAITheme(
                darkTheme = appSettingsData.enableDarkMode,
                customTextColorArgb = appSettingsData.customTextColorArgb
            ) {
                com.shounak.localmeshai.features.WorkspaceAppearance {
                val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
                val revealOffsetPx = with(LocalDensity.current) { 20.dp.toPx() }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    if (showOpeningSplash && !reduceMotion) {
                                        val p = uiRevealProgress.coerceIn(0f, 1f)
                                        alpha = p
                                        translationY = (1f - p) * revealOffsetPx
                                    } else {
                                        alpha = 1f
                                        translationY = 0f
                                    }
                                }
                        ) {
                            MainNavigation(mainViewModel)
                        }
                        if (showOpeningSplash) {
                            com.shounak.localmeshai.ui.components.SolusOpeningSplash(
                                playKey = 1,
                                reduceMotion = reduceMotion,
                                onRevealProgress = { uiRevealProgress = it },
                                onFinished = {
                                    uiRevealProgress = 1f
                                    showOpeningSplash = false
                                }
                            )
                        }
                    }
                    androidx.compose.runtime.SideEffect {
                        splashReady = true
                    }
                }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun preferHighestRefreshRate() {
        val bestMode = findBestDisplayMode()
        val bestRefreshRate = bestMode?.refreshRate
            ?: runCatching { windowManager.defaultDisplay.refreshRate }.getOrNull()
            ?: return

        window.attributes = window.attributes.apply {
            preferredRefreshRate = bestRefreshRate
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && bestMode != null) {
                preferredDisplayModeId = bestMode.modeId
            }
        }

    }

    @Suppress("DEPRECATION")
    private fun findBestDisplayMode(): Display.Mode? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return windowManager.defaultDisplay.supportedModes.maxWithOrNull { first, second ->
            val refreshCompare = first.refreshRate.compareTo(second.refreshRate)
            if (refreshCompare != 0) {
                refreshCompare
            } else {
                val firstPixels = first.physicalWidth * first.physicalHeight
                val secondPixels = second.physicalWidth * second.physicalHeight
                firstPixels.compareTo(secondPixels)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(com.shounak.localmeshai.utils.AppUpdateManager.EXTRA_OPEN_GITHUB_RELEASES, false)) {
            intent.removeExtra(com.shounak.localmeshai.utils.AppUpdateManager.EXTRA_OPEN_GITHUB_RELEASES)
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        android.net.Uri.parse(com.shounak.localmeshai.utils.AppUpdateManager.GITHUB_RELEASES_URL)
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                )
            } catch (_: Throwable) {
            }
        }
        if (intent.getBooleanExtra(com.shounak.localmeshai.utils.AppUpdateManager.EXTRA_OPEN_SETTINGS_ABOUT, false)) {
            // Do not trust unverified incoming intent extras for download URLs or version data.
            // Trigger independent verification against the official repository release API.
            mainViewModel.checkForUpdates(silent = false, openDialog = true)
            intent.removeExtra(com.shounak.localmeshai.utils.AppUpdateManager.EXTRA_OPEN_SETTINGS_ABOUT)
        }
        intent.getStringExtra(com.shounak.localmeshai.services.ResponseReadyNotifier.EXTRA_OPEN_CHAT_SESSION_ID)?.let { sessionId ->
            intent.removeExtra(com.shounak.localmeshai.services.ResponseReadyNotifier.EXTRA_OPEN_CHAT_SESSION_ID)
            mainViewModel.openChatFromNotification(sessionId)
        }
        val action = intent.action
        if (action == Intent.ACTION_VIEW || action == Intent.ACTION_SEND) {
            val uri = extractIncomingUri(intent, action) ?: return
            val scheme = uri.scheme?.lowercase().orEmpty()
            val viewModel = mainViewModel
            when (scheme) {
                "https", "solus" -> {
                    val decoded = com.shounak.localmeshai.data.ChatShareCodec.decodeFromUri(uri)
                    if (decoded != null) {
                        viewModel.openIncomingSharedChat(decoded)
                    } else {
                        viewModel.reportShareLinkError("This shared Solus link is invalid or unsupported.")
                    }
                    clearIncomingShareIntent(intent)
                }
                "content", "file" -> {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val decoded = runCatching {
                            contentResolver.openInputStream(uri)?.use { stream ->
                                com.shounak.localmeshai.data.ChatShareCodec.decodeFromSolusChatStream(stream)
                            }
                        }.getOrNull()
                        if (decoded != null) {
                            viewModel.openIncomingSharedChat(decoded)
                        } else {
                            viewModel.reportShareLinkError("Could not read this .soluschat file.")
                        }
                    }
                    clearIncomingShareIntent(intent)
                }
            }
        }
    }

    private fun extractIncomingUri(intent: Intent, action: String): android.net.Uri? {
        val clipUri = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        return when (action) {
            Intent.ACTION_SEND -> androidx.core.content.IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_STREAM,
                android.net.Uri::class.java
            ) ?: intent.data ?: clipUri
            Intent.ACTION_VIEW -> intent.data ?: clipUri
            else -> null
        }
    }

    private fun clearIncomingShareIntent(intent: Intent) {
        intent.data = null
        intent.clipData = null
        intent.removeExtra(Intent.EXTRA_STREAM)
        if (intent.action == Intent.ACTION_SEND) {
            intent.action = null
        }
    }
}

sealed class Screen(
    val route: String,
    val label: String,
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    object Chat : Screen("chat", "Chat", "Private Local AI", AppIcons.AutoAwesome)
    object Models : Screen("models", "Models", "Model Manager", AppIcons.Memory)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainNavigation(mainViewModel: MainViewModel) {
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val items = remember { listOf(Screen.Chat, Screen.Models) }
    val chatListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val chatScrollController = com.shounak.localmeshai.ui.models.rememberChatScrollController(chatListState)
    val pageState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var selectedIndex by androidx.compose.runtime.saveable.rememberSaveable {
        mutableIntStateOf(0)
    }
    // Keep indicator animation outside Scaffold's subcomposed bar and page lifetime.
    val navigationPosition by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (reduceMotion) androidx.compose.animation.core.snap()
            else tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "main_navigation_position"
    )
    // A destination never samples a cached capture from the outgoing tab.
    val hazeState = remember(selectedIndex) { HazeState() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val tabSwipeThresholdPx = with(density) { 64.dp.toPx() }
    val isKeyboardOpen = WindowInsets.isImeVisible

    val pendingCrashReport by mainViewModel.pendingCrashPrompt.collectAsState()
    val pendingRamWarning by mainViewModel.pendingRamWarning.collectAsState()
    val updateState by mainViewModel.updateState.collectAsState()
    val showUpdateDialog by mainViewModel.showUpdateDialog.collectAsState()
    val updateDownloadStatus by mainViewModel.updateDownloadStatus.collectAsState()
    val settingsDialogVisible by mainViewModel.settingsDialogVisible.collectAsState()
    val pendingSharedChat by mainViewModel.pendingSharedChat.collectAsState()
    val pendingWorkflowLaunch by mainViewModel.pendingWorkflowLaunch.collectAsState()
    val shareLinkError by mainViewModel.shareLinkError.collectAsState()

    LaunchedEffect(pendingSharedChat) {
        if (pendingSharedChat != null) {
            selectedIndex = 0
            if (settingsDialogVisible) mainViewModel.dismissSettings()
        }
    }
    LaunchedEffect(pendingWorkflowLaunch?.id) {
        if (pendingWorkflowLaunch != null) {
            selectedIndex = 0
            if (settingsDialogVisible) mainViewModel.dismissSettings()
        }
    }
    LaunchedEffect(shareLinkError) {
        shareLinkError?.let { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
            mainViewModel.dismissShareLinkError()
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shounak.localmeshai.data.StartupCoordinator.getInstance(context).awaitCrashGuardChecked()
        }
        InitCrashGuard.consumeFallbackNotice(context)?.let { notice ->
            android.widget.Toast.makeText(context, notice, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val scrollToAboutRequested by mainViewModel.scrollToAboutRequested.collectAsState()
    val initialSettingsSubMenu by mainViewModel.initialSettingsSubMenu.collectAsState()
    val appSettingsData by mainViewModel.appSettingsData.collectAsState()

    // Navigation bar removed completely; composer rests naturally with standard navigation bar padding.
    val bottomContentInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var autoHideWasEnabledWhenSettingsOpened by remember { mutableStateOf(false) }
    var autoHideTurnedOnInSettings by remember { mutableStateOf(false) }

    LaunchedEffect(settingsDialogVisible) {
        if (settingsDialogVisible) {
            autoHideWasEnabledWhenSettingsOpened = appSettingsData.enableAutoHideBottomBar
            autoHideTurnedOnInSettings = false
        }
    }

    // First launch: offer starter profiles. Users who finished the earlier welcome flow are not asked again.
    val profileScope = androidx.compose.runtime.rememberCoroutineScope()
    val legacyOnboardingDone = remember {
        context.getSharedPreferences("solus_prefs", android.content.Context.MODE_PRIVATE).getBoolean("onboarding_completed", false)
    }
    val offerStarterProfile = !legacyOnboardingDone &&
        com.shounak.localmeshai.ai.tools.StarterPackApplier.shouldOffer(appSettingsData)
    var starterPacks by remember { mutableStateOf<List<com.shounak.localmeshai.ai.tools.StarterPack>>(emptyList()) }
    LaunchedEffect(offerStarterProfile) {
        if (offerStarterProfile && starterPacks.isEmpty()) {
            starterPacks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { com.shounak.localmeshai.ai.tools.StarterPackApplier(context).bundledPacks() }.getOrDefault(emptyList())
            }
        }
    }

    com.shounak.localmeshai.ui.components.BlurredDialogHost(modifier = Modifier.fillMaxSize()) {
        if (offerStarterProfile && starterPacks.isNotEmpty()) {
            com.shounak.localmeshai.ui.components.OnboardingOverlay(
                isVisible = true,
                profileOptions = starterPacks.map {
                    com.shounak.localmeshai.ui.components.StarterProfileOption(
                        it.id, it.label, listOf(it.description, it.knowledgeNote).filter { part -> part.isNotEmpty() }.joinToString(". "),
                        it.summary, it.category
                    )
                },
                onProfileChosen = { id ->
                    val chosen = starterPacks.firstOrNull { it.id == id }
                    profileScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val applier = com.shounak.localmeshai.ai.tools.StarterPackApplier(context)
                        // A failed apply is treated as a skip so the picker never reappears in a loop.
                        if (chosen == null || runCatching { applier.apply(chosen) }.isFailure) applier.skip()
                        // Reference docs are indexed afterwards; failing to index never undoes the profile.
                        else runCatching { applier.ingestKnowledge(chosen) }
                    }
                },
                onGoToModels = {}
            )
        }

        pendingCrashReport?.let { report ->
            com.shounak.localmeshai.ui.components.CrashPromptDialog(
                report = report,
                hazeState = hazeState,
                onSend = {
                    mainViewModel.sendPendingCrashReport(context)
                },
                onCancel = {
                    mainViewModel.dismissPendingCrashPrompt()
                }
            )
        }

        pendingRamWarning?.let { warning ->
            RamWarningGlassDialog(
                warning = warning,
                hazeState = remember { HazeState() },
                onProceed = { mainViewModel.confirmPendingRamWarning() },
                onClose = { mainViewModel.dismissPendingRamWarning() }
            )
        }

        if (settingsDialogVisible) {
            com.shounak.localmeshai.ui.screens.SettingsDialog(
                mainViewModel = mainViewModel,
                // Settings must not sample the underlying Chat/Models capture.
                hazeState = remember { HazeState() },
                scrollToAbout = scrollToAboutRequested,
                initialSubMenu = initialSettingsSubMenu,
                onDismissRequest = {
                    val shouldGoToChat = (autoHideTurnedOnInSettings || !autoHideWasEnabledWhenSettingsOpened) &&
                        appSettingsData.enableAutoHideBottomBar
                    if (shouldGoToChat) {
                        selectedIndex = 0
                    }
                    mainViewModel.dismissSettings()
                },
                onAutoHideToggleChanged = { enabled ->
                    autoHideTurnedOnInSettings = enabled
                }
            )
        } else if (showUpdateDialog) {
            val available = updateState as? com.shounak.localmeshai.utils.AppUpdateManager.UpdateCheckResult.UpdateAvailable
            available?.updateInfo?.let { info ->
                com.shounak.localmeshai.ui.components.UpdateAvailableDialog(
                    updateInfo = info,
                    downloadStatus = updateDownloadStatus,
                    hazeState = hazeState,
                    onDownloadAndInstall = {
                        val url = info.downloadUrl
                        if (!url.isNullOrBlank()) {
                            mainViewModel.downloadAndInstallUpdate(info.latestVersion, url)
                        }
                    },
                    onCancelDownload = { mainViewModel.cancelUpdateDownload() },
                    onLater = { mainViewModel.dismissUpdateDialog(rememberForVersion = true) }
                )
            }
        }

        LiquidGlassBackdrop(hazeState = hazeState) {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            var previousSelectedIndex by remember { mutableIntStateOf(selectedIndex) }
            var openChatHistoryNonce by remember { mutableIntStateOf(0) }
            // Animate only when actually switching tabs; start settled at 0f on initial launch
            // so the screen never shifts left and exposes a grey strip along the right edge.
            key(selectedIndex) {
                val shouldSlide = !reduceMotion && selectedIndex != previousSelectedIndex
                val pageSlide = remember(reduceMotion) {
                    Animatable(if (!shouldSlide) 0f else if (selectedIndex == 1) 0.08f else -0.08f)
                }
                LaunchedEffect(selectedIndex, reduceMotion) {
                    previousSelectedIndex = selectedIndex
                    if (selectedIndex != 0) openChatHistoryNonce = 0
                    if (!shouldSlide) pageSlide.snapTo(0f)
                    else pageSlide.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .background(androidx.compose.ui.graphics.Color.Transparent)
                        .clipToBounds()
                        .pointerInput(selectedIndex, isKeyboardOpen, tabSwipeThresholdPx) {
                            if (isKeyboardOpen) return@pointerInput
                            var accumulatedDragX = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { accumulatedDragX = 0f },
                                onHorizontalDrag = { _, dragAmount ->
                                    accumulatedDragX += dragAmount
                                },
                                onDragCancel = { accumulatedDragX = 0f },
                                onDragEnd = {
                                    if (selectedIndex == 0 && accumulatedDragX >= tabSwipeThresholdPx) {
                                        openChatHistoryNonce++
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else {
                                        val targetIndex = when {
                                            accumulatedDragX <= -tabSwipeThresholdPx ->
                                                (selectedIndex + 1).coerceAtMost(items.lastIndex)
                                            accumulatedDragX >= tabSwipeThresholdPx ->
                                                (selectedIndex - 1).coerceAtLeast(0)
                                            else -> selectedIndex
                                        }
                                        if (targetIndex != selectedIndex) {
                                            openChatHistoryNonce = 0
                                            selectedIndex = targetIndex
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                    accumulatedDragX = 0f
                                }
                            )
                        }
                ) {
                    val page = selectedIndex
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = pageSlide.value * size.width }
                            .background(androidx.compose.ui.graphics.Color.Transparent)
                    ) {
                        when (page) {
                            0 -> pageState.SaveableStateProvider("chat") {
                                ChatScreen(
                                    mainViewModel = mainViewModel,
                                    hazeState = hazeState,
                                    bottomContentInset = bottomContentInset,
                                    retainedScrollController = chatScrollController,
                                    openHistoryNonce = openChatHistoryNonce,
                                    onHistoryOpened = { openChatHistoryNonce = 0 },
                                    onGoToModels = { selectedIndex = 1 }
                                )
                            }
                            1 -> Box(modifier = Modifier.fillMaxSize()) {
                                BackHandler(enabled = true) { selectedIndex = 0 }
                                ModelManagerScreen(
                                    mainViewModel = mainViewModel,
                                    hazeState = hazeState,
                                    bottomContentInset = bottomContentInset,
                                    onGoToChat = { selectedIndex = 0 }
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
private fun LiquidBottomNav(
    items: List<Screen>,
    selectedIndex: Int,
    selectionPosition: Float,
    hazeState: HazeState,
    onSelect: (Int) -> Unit
) {
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val density = LocalDensity.current
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var isIndicatorDragging by remember { mutableStateOf(false) }
    var previousSelectedIndex by remember { mutableIntStateOf(selectedIndex) }
    val tabSwitchBounce = remember { Animatable(0f) }
    val contentPaddingPx = with(density) { 10.dp.toPx() }
    val itemGapPx = with(density) { 8.dp.toPx() }
    val contentWidthPx = (containerWidthPx - contentPaddingPx * 2f).coerceAtLeast(0f)
    val itemWidthPx = if (items.isNotEmpty()) {
        (contentWidthPx - itemGapPx * (items.size - 1)) / items.size
    } else {
        0f
    }
    val indicatorInsetPx = with(density) { 4.dp.toPx() }
    val indicatorWidthPx = (itemWidthPx - indicatorInsetPx * 2f).coerceAtLeast(0f)
    val indicatorWidthDp = with(density) { indicatorWidthPx.toDp() }
    val yOffsetPx = with(density) { 2.dp.roundToPx() }
    val switchLiftPx = with(density) { 2.4.dp.toPx() }
    val maxIndicatorOffsetPx = (contentWidthPx - indicatorWidthPx).coerceAtLeast(0f)
    val stepPx = itemWidthPx + itemGapPx
    val baseIndicatorOffsetPx = if (itemWidthPx > 0f) {
        (selectedIndex * stepPx + indicatorInsetPx)
            .coerceIn(0f, maxIndicatorOffsetPx)
    } else {
        0f
    }
    val targetIndicatorOffsetPx = if (itemWidthPx > 0f) {
        (baseIndicatorOffsetPx + dragOffsetPx)
            .coerceIn(0f, (contentWidthPx - indicatorWidthPx).coerceAtLeast(0f))
    } else {
        0f
    }
    val animatedIndicatorOffsetPx = (selectionPosition * stepPx + indicatorInsetPx)
        .coerceIn(0f, maxIndicatorOffsetPx)
    val indicatorScale by animateFloatAsState(
        targetValue = if (isIndicatorDragging) 1.045f else 1f,
        animationSpec = if (reduceMotion) androidx.compose.animation.core.snap() else spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "bottom_nav_indicator_scale"
    )
    val indicatorOffsetPx = if (isIndicatorDragging) targetIndicatorOffsetPx else animatedIndicatorOffsetPx
    val switchPulse = if (reduceMotion) 0f else tabSwitchBounce.value

    LaunchedEffect(selectedIndex) {
        if (!isIndicatorDragging) {
            dragOffsetPx = 0f
        }
        if (previousSelectedIndex != selectedIndex) {
            previousSelectedIndex = selectedIndex
            tabSwitchBounce.snapTo(0f)
            tabSwitchBounce.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            tabSwitchBounce.animateTo(
                0f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val navShape = RoundedCornerShape(26.dp)
    Box(
        modifier = Modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .height(BottomNavHeight)
            .fluidReveal(delayMillis = 120, initialYOffset = 18.dp)
            .clip(navShape)
            .onSizeChanged { containerWidthPx = it.width.toFloat() }
            .pointerInput(items.size, selectedIndex, containerWidthPx) {
                var dragStartedOnIndicator = false
                detectDragGestures(
                    onDragStart = { offset ->
                        val indicatorLeft = contentPaddingPx + baseIndicatorOffsetPx
                        val indicatorRight = indicatorLeft + indicatorWidthPx
                        dragStartedOnIndicator = itemWidthPx > 0f && offset.x in indicatorLeft..indicatorRight
                        isIndicatorDragging = dragStartedOnIndicator
                    },
                    onDragEnd = {
                        if (dragStartedOnIndicator && itemWidthPx > 0f) {
                            val finalOffsetPx = (baseIndicatorOffsetPx + dragOffsetPx)
                                .coerceIn(0f, maxIndicatorOffsetPx)
                            val rawIndex = ((finalOffsetPx + indicatorWidthPx / 2f) / stepPx)
                                .roundToInt()
                                .coerceIn(0, items.lastIndex)
                            dragOffsetPx = 0f
                            isIndicatorDragging = false
                            onSelect(rawIndex)
                        } else {
                            dragOffsetPx = 0f
                            isIndicatorDragging = false
                        }
                    },
                    onDragCancel = {
                        dragOffsetPx = 0f
                        isIndicatorDragging = false
                    },
                    onDrag = { change, dragAmount ->
                        if (dragStartedOnIndicator) {
                            change.consume()
                            dragOffsetPx += dragAmount.x
                        }
                    }
                )
            }
    ) {
        LiquidGlassBox(
            modifier = Modifier.matchParentSize(),
            hazeState = hazeState,
            cornerRadius = 22.dp,
            refractionHeight = 30.dp,
            dispersion = 0.82f,
            blurRadius = 0.dp,
            animatedCaustics = true
        ) {}
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (containerWidthPx > 0f) {
                GlassDispersionCard(
                    hazeState = hazeState,
                    modifier = Modifier
                        .offset { IntOffset(indicatorOffsetPx.roundToInt(), yOffsetPx) }
                        .width(indicatorWidthDp)
                        .height(64.dp)
                        .graphicsLayer {
                            scaleX = indicatorScale + switchPulse * 0.09f
                            scaleY = (indicatorScale - switchPulse * 0.035f).coerceAtLeast(0.92f)
                            translationY = -switchPulse * switchLiftPx
                        },
                    cornerRadius = 20.dp,
                    blurRadius = 0.dp,
                    refractionStrength = 0.17f,
                    dispersionAmount = 0.032f,
                    tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    borderAlpha = 0.52f,
                    contentPadding = PaddingValues(0.dp),
                    animatedCaustics = true
                )
            }

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, screen ->
                    LiquidTabItem(
                        screen = screen,
                        selected = selectedIndex == index,
                        switchTrigger = selectedIndex,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            dragOffsetPx = 0f
                            onSelect(index)
                        }
                    )
                }
            }
        }
    }
}



@Composable
private fun LiquidTabItem(
    screen: Screen,
    selected: Boolean,
    switchTrigger: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    var lastSwitchTrigger by remember { mutableIntStateOf(switchTrigger) }
    val selectedBounce = remember { Animatable(0f) }
    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.91f
            selected -> 1f
            else -> 0.96f
        },
        animationSpec = spring(
            dampingRatio = if (isPressed) 0.90f else 0.58f,
            stiffness = if (isPressed) 760f else 470f
        ),
        label = "liquid_tab_scale"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
        },
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 560f),
        label = "liquid_tab_content_color"
    )
    val bounce = selectedBounce.value
    val rotationDirection = if (screen.route == Screen.Chat.route) -1f else 1f

    LaunchedEffect(switchTrigger, selected) {
        val changed = lastSwitchTrigger != switchTrigger
        lastSwitchTrigger = switchTrigger
        if (changed && selected) {
            selectedBounce.snapTo(0f)
            selectedBounce.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            selectedBounce.animateTo(
                0f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    Box(
        modifier = modifier
            .liquidGlassTap(
                interactionSource = interactionSource,
                shape = CircleShape,
                pressedScale = 0.90f,
                sheenAlpha = 0.14f
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationY = -bounce * density * 4.5f
                    rotationZ = bounce * rotationDirection * 4.2f +
                        if (isPressed) rotationDirection * -1.2f else 0f
                }
                .widthIn(min = 96.dp, max = 126.dp)
                .height(64.dp)
                .padding(top = 6.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = screen.icon,
                contentDescription = screen.label,
                tint = contentColor,
                modifier = Modifier.size(if (selected) 24.dp else 22.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = screen.label,
                color = contentColor,
                style = MaterialTheme.typography.labelMedium.copy(lineHeight = 16.sp),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.padding(bottom = 2.dp)
            )
        }
    }
}

private fun formatMemoryBytes(bytes: Long): String {
    if (bytes <= 0L) return "Unknown"
    val gb = bytes / 1_000_000_000.0
    return if (gb >= 1.0) String.format(java.util.Locale.US, "%.2f GB", gb)
    else String.format(java.util.Locale.US, "%.0f MB", bytes / 1_000_000.0)
}

@Composable
private fun RamWarningGlassDialog(
    warning: MainViewModel.PendingRamWarning,
    hazeState: HazeState,
    onProceed: () -> Unit,
    onClose: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val warnAccent = androidx.compose.ui.graphics.Color(0xFFF59E0B)
    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassDispersionCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .widthIn(max = 520.dp)
                    .fluidReveal(initialScale = 0.92f, initialYOffset = 14.dp)
                    .animatedGlassHalo(alpha = 0.08f, durationMillis = 4_800),
                hazeState = hazeState,
                cornerRadius = 24.dp,
                blurRadius = 32.dp,
                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.72f),
                borderAlpha = 0.50f,
                contentPadding = PaddingValues(20.dp),
                animatedCaustics = true
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.78f).dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = warnAccent.copy(alpha = 0.18f)
                        ) {
                            Icon(
                                imageVector = AppIcons.Memory,
                                contentDescription = null,
                                tint = warnAccent,
                                modifier = Modifier.padding(10.dp).size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Low Available RAM Warning",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface
                            )
                            Text(
                                text = warning.modelName,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceContainerLow.copy(alpha = 0.75f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "Available RAM now: ${formatMemoryBytes(warning.availableRamBytes)}" +
                                    (if (warning.reclaimableRamBytes > 0L) " (+~${formatMemoryBytes(warning.reclaimableRamBytes)} reclaimable)" else "") +
                                    (if (warning.totalRamBytes > 0L) " of ${formatMemoryBytes(warning.totalRamBytes)} total" else ""),
                                style = MaterialTheme.typography.labelMedium,
                                color = warnAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (warning.modelSizeBytes > 0L) {
                                Text(
                                    text = "Model size: ${formatMemoryBytes(warning.modelSizeBytes)}" +
                                        if (warning.estimatedRequiredBytes > warning.modelSizeBytes)
                                            " • Est. runtime RAM: ~${formatMemoryBytes(warning.estimatedRequiredBytes)}"
                                        else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                            warning.reasonSummary?.takeIf { it.isNotBlank() }?.let { reason ->
                                Text(
                                    text = reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Text(
                        text = if (warning.isDownload) {
                            "What may happen: Downloading uses storage only and saves the model, but loading it later when model size exceeds available + reclaimable RAM may cause heavy lag, Android closing background apps, or Out-Of-Memory initialization failure."
                        } else {
                            "What may happen: Android can free some extra RAM by compressing memory (zRAM) and closing cached background apps, but this model still exceeds estimated free + reclaimable RAM—so loading may freeze, kill Solus (Out-Of-Memory), or fail initialization."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface
                    )

                    Text(
                        text = "What to do next: Close heavy background apps to free RAM, lower context length in Settings → Model Profiles, or use a smaller quantization (e.g. Q4_K_M / E2B).",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
                    ) {
                        LiquidGlassButton(
                            onClick = onClose,
                            hazeState = hazeState,
                            modifier = Modifier.height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = colors.surfaceContainerHighest.copy(alpha = 0.55f),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Text("Close", color = colors.onSurface)
                        }
                        LiquidGlassButton(
                            onClick = onProceed,
                            hazeState = hazeState,
                            modifier = Modifier.height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = warnAccent.copy(alpha = 0.28f),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Text(
                                text = if (warning.isDownload) "Download anyway" else "Initialise anyway",
                                color = warnAccent,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
