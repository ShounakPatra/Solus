package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.BuildConfig
import com.shounak.localmeshai.R
import com.shounak.localmeshai.ai.ChatInferenceManager
import com.shounak.localmeshai.ai.LlamaCppEngine
import com.shounak.localmeshai.features.WorkspaceAccessibilitySection
import com.shounak.localmeshai.features.WorkspaceBackupSection
import com.shounak.localmeshai.features.WorkspaceLocalApiServerSection
import com.shounak.localmeshai.features.WorkspaceMcpClientSection
import com.shounak.localmeshai.features.WorkspaceProfilesSection
import com.shounak.localmeshai.features.WorkspaceStorageSection
import com.shounak.localmeshai.ui.components.ChatBackgroundStorage
import com.shounak.localmeshai.ui.components.EditColorsDialog
import com.shounak.localmeshai.ui.components.defaultPersonas
import com.shounak.localmeshai.ui.viewmodels.MainViewModel
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AppUpdateManager
import java.io.File
import kotlinx.coroutines.Dispatchers
import com.shounak.localmeshai.utils.CrashReport
import com.shounak.localmeshai.utils.CrashReportManager
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.liquidGlassTap
import com.shounak.localmeshai.utils.bouncyFocusPop
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val HF_TOKEN_TUTORIAL_URL = "https://youtu.be/il58zFv0tmU?si=5o_gE8p-JqwWkekY"

enum class SettingsSubMenu(val title: String, val subtitle: String) {
    APPEARANCE("Appearance", "Themes and visual appearance"),
    CHAT_DEFAULTS("Chat defaults", "These apply to every new answer, on device and in the cloud."),
    VOICE("Voice & Speech", "Choose speech-to-text (Whisper) and read-aloud (TinyVoca / Piper) voices, plus speed"),
    WEB_SEARCH("Web search", "Web search providers and API keys"),
    PERSONAS("Personas", "System prompt persona presets"),
    MEMORY("Persistent Memory", "Long-term memories and facts across chats"),
    ACCESSIBILITY("Accessibility", "Motion reduction and touch targets"),
    AGENT_TOOLS("Agent & Tools", "Tool calling and skills for compatible models"),
    WORKFLOWS("Workflows", "Multi-step prompt pipelines & one-tap automations"),
    RAG("Knowledge Base (RAG)", "Offline document search and neural embeddings"),
    TELEMETRY("Telemetry & Thermal Guard", "Generation speed, battery temp and RAM free"),
    ENGINE("On-Device Engine", "Hardware backend, GPU acceleration and speed tuning"),
    PROVIDERS("Providers & API", "Hugging Face token & Local OpenAI-Compatible API Server"),
    MODEL_PROFILES("Model Profiles", "Per-model custom system instructions and context limits"),
    STORAGE("Storage & Downloads", "Storage usage inspection and cache cleanup"),
    BACKUP("Backup & Import", "Export and restore chat history and settings"),
    PRIVACY("Privacy & Architecture", "100% on-device AI security and data isolation"),
    TROUBLESHOOTING("Troubleshooting & Diagnostics", "Crash reports, logs and repo feedback"),
    ABOUT("About Solus", "App version, developer and update checks")
}

@Composable
fun SettingsDialog(
    mainViewModel: MainViewModel,
    hazeState: HazeState,
    scrollToAbout: Boolean = false,
    initialSubMenu: String? = null,
    onDismissRequest: () -> Unit,
    onAutoHideToggleChanged: ((Boolean) -> Unit)? = null
) {
    val settingsData by mainViewModel.appSettingsData.collectAsState()
    val appSettings = mainViewModel.appSettings
    var hfTokenDraft by remember { mutableStateOf(settingsData.huggingFaceToken) }
    var isTokenVisible by remember { mutableStateOf(false) }
    var showLastChar by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var showToolSkills by remember { mutableStateOf(false) }
    val speedScope = rememberCoroutineScope()
    var tuningSpeed by remember { mutableStateOf(false) }
    var speedStatus by remember { mutableStateOf<String?>(null) }
    if (showToolSkills) ToolSkillsDialog(hazeState = hazeState, onDismiss = { showToolSkills = false })

    // Navigation and search states
    var currentSubMenu by rememberSaveable {
        mutableStateOf<SettingsSubMenu?>(
            initialSubMenu?.let { name ->
                try { SettingsSubMenu.valueOf(name) } catch (e: Exception) { null }
            }
        )
    }
    val mainSettingsScrollState = rememberScrollState()
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            searchFocusRequester.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    // Intercept back gesture: if inside submenu or search, go back to main settings menu
    BackHandler(enabled = isSearchActive || currentSubMenu != null) {
        if (isSearchActive) {
            isSearchActive = false
            searchQuery = ""
        } else if (currentSubMenu != null) {
            currentSubMenu = null
        }
    }

    LaunchedEffect(scrollToAbout, initialSubMenu) {
        if (initialSubMenu != null) {
            currentSubMenu = try {
                SettingsSubMenu.valueOf(initialSubMenu)
            } catch (e: Exception) {
                null
            }
            mainViewModel.clearInitialSettingsSubMenu()
        } else if (scrollToAbout) {
            currentSubMenu = SettingsSubMenu.ABOUT
            mainViewModel.onScrolledToAbout()
        }
    }

    LaunchedEffect(hfTokenDraft) {
        if (hfTokenDraft.isNotEmpty() && !isTokenVisible) {
            showLastChar = true
            delay(1200L)
            showLastChar = false
        } else {
            showLastChar = false
        }
    }

    // Memory stats for main menu display
    val memoryManager = remember { com.shounak.localmeshai.memory.PersistentMemoryManager.getInstance(context) }
    LaunchedEffect(memoryManager) { memoryManager.loadAsync() }
    val savedMemories by memoryManager.memories.collectAsState()
    val memoryCount = savedMemories.size
    val activeMemoryCount = savedMemories.count { it.isEnabled }
    var showMemoryDialog by remember { mutableStateOf(false) }
    if (showMemoryDialog) {
        PersistentMemoryDialog(
            memoryManager = memoryManager,
            onDismissRequest = { showMemoryDialog = false }
        )
    }

    // RAG stats for main menu display
    val ragManager = remember { com.shounak.localmeshai.rag.RagManager.getInstance(context) }
    var ragDocCount by remember { mutableStateOf(ragManager.indexedDocuments.size) }
    var ragChunkCount by remember { mutableStateOf(ragManager.totalIndexedChunks) }
    val ragIndexNeedsRecovery by ragManager.indexNeedsRecovery.collectAsState()
    val ragClearScope = rememberCoroutineScope()
    var showRagDialog by remember { mutableStateOf(false) }
    if (showRagDialog) {
        RagKnowledgeBaseDialog(
            ragManager = ragManager,
            onDismissRequest = {
                showRagDialog = false
                ragDocCount = ragManager.indexedDocuments.size
                ragChunkCount = ragManager.totalIndexedChunks
            }
        )
    }

    // Crash reports
    val crashReports by mainViewModel.crashReports.collectAsState()
    var showCrashDialog by remember { mutableStateOf(false) }
    if (showCrashDialog) {
        CrashReportsDialog(
            reports = crashReports,
            onDismissRequest = { showCrashDialog = false },
            onDeleteReport = { report -> mainViewModel.deleteCrashReport(report) },
            onClearReports = { mainViewModel.clearCrashReports() },
            onSendReport = { report ->
                CrashReportManager.sendToGitHub(context, report.details, report.title)
            },
            hazeState = hazeState
        )
    }

    var activeAboutDialog by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    activeAboutDialog?.let { (title, content, onlineUrl) ->
        AboutInfoDialog(
            title = title,
            content = content,
            onlineUrl = onlineUrl,
            hazeState = hazeState,
            onDismiss = { activeAboutDialog = null }
        )
    }

    // Automatically synchronize settings search index upon opening settings
    LaunchedEffect(Unit) {
        SettingsSearchIndex.ensureIndexSynchronized(context)
        snapshotFlow { mainViewModel.availableModels.toList() }
            .collect { models ->
                SettingsSearchIndex.syncAvailableModels(models)
            }
    }

    LaunchedEffect(settingsData.customToolSkills, settingsData.mcpEndpointsJson) {
        SettingsSearchIndex.syncCustomToolSkills(settingsData.customToolSkills)
        SettingsSearchIndex.syncMcpServers(settingsData.mcpEndpointsJson)
    }

    // Dynamic, ranked multi-token search results from SettingsSearchIndex
    val searchIndexRevision by SettingsSearchIndex.indexRevision.collectAsState()
    val searchResults = remember(searchQuery, searchIndexRevision) {
        SettingsSearchIndex.search(searchQuery)
    }

    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = {
            if (isSearchActive) {
                isSearchActive = false
                searchQuery = ""
            } else if (currentSubMenu != null) {
                currentSubMenu = null
            } else {
                onDismissRequest()
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        ),
        hostDimAlpha = 0.28f,
        transparentWindowBackground = false,
        applySystemInsets = false
    ) {
        val window = (androidx.compose.ui.platform.LocalView.current.parent as?
            androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect {
            window?.apply {
                setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(colors.background.toArgb()))
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(this, false)
                @Suppress("DEPRECATION")
                run {
                    statusBarColor = android.graphics.Color.TRANSPARENT
                    navigationBarColor = android.graphics.Color.TRANSPARENT
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    isNavigationBarContrastEnforced = false
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                // Top Bar
                if (isSearchActive) {
                    var settingsSearchFocused by remember { mutableStateOf(false) }
                    var searchRowVisible by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { searchRowVisible = true }
                    val searchRowScale by androidx.compose.animation.core.animateFloatAsState(
                        targetValue = if (searchRowVisible) 1f else 0.90f,
                        animationSpec = androidx.compose.animation.core.spring(
                            dampingRatio = 0.60f,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                        ),
                        label = "settings_search_row_scale"
                    )
                    // Search Active Top Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp)
                            .graphicsLayer {
                                scaleX = searchRowScale
                                scaleY = searchRowScale
                            },
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidGlassButton(
                            onClick = {
                                isSearchActive = false
                                searchQuery = ""
                            },
                            hazeState = hazeState,
                            modifier = Modifier.size(42.dp),
                            shape = RoundedCornerShape(21.dp),
                            tintColor = colors.surfaceContainer,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.ArrowBack,
                                contentDescription = "Exit search",
                                tint = colors.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search settings, models, memory...", style = MaterialTheme.typography.bodyMedium) },
                            leadingIcon = {
                                Icon(AppIcons.Search, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
                            },
                            trailingIcon = {
                                AnimatedVisibility(
                                    visible = searchQuery.isNotEmpty(),
                                    enter = fadeIn(tween(120)) + scaleIn(
                                        initialScale = 0.5f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = 0.55f,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium
                                        )
                                    ),
                                    exit = fadeOut(tween(100)) + scaleOut(targetScale = 0.5f)
                                ) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(AppIcons.Close, contentDescription = "Clear search", tint = colors.onSurfaceVariant)
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .bouncyFocusPop(settingsSearchFocused, focusedScale = 1.022f)
                                .focusRequester(searchFocusRequester)
                                .onFocusChanged { settingsSearchFocused = it.isFocused },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = colors.surfaceContainerLow.copy(alpha = 0.65f),
                                unfocusedContainerColor = colors.surfaceContainerLow.copy(alpha = 0.45f),
                                focusedBorderColor = colors.primary,
                                unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.40f)
                            )
                        )
                    }
                } else if (currentSubMenu != null) {
                    // Submenu Top Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidGlassButton(
                            onClick = { currentSubMenu = null },
                            hazeState = hazeState,
                            modifier = Modifier.size(42.dp),
                            shape = RoundedCornerShape(21.dp),
                            tintColor = colors.surfaceContainer,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.ArrowBack,
                                contentDescription = "Back to Settings",
                                tint = colors.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentSubMenu?.title ?: "Settings",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 22.sp
                                ),
                                color = colors.onSurface
                            )
                            currentSubMenu?.subtitle?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        LiquidGlassButton(
                            onClick = { isSearchActive = true },
                            hazeState = hazeState,
                            modifier = Modifier.size(42.dp),
                            shape = RoundedCornerShape(21.dp),
                            tintColor = colors.surfaceContainer,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Search,
                                contentDescription = "Search settings",
                                tint = colors.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else {
                    // Main Settings Top Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LiquidGlassButton(
                                onClick = onDismissRequest,
                                hazeState = hazeState,
                                modifier = Modifier.size(42.dp),
                                shape = RoundedCornerShape(21.dp),
                                tintColor = colors.surfaceContainer,
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowBack,
                                    contentDescription = "Back to main screen",
                                    tint = colors.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Text(
                                "Settings",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 26.sp
                                ),
                                color = colors.onSurface
                            )
                        }

                        // Search Button in Top Bar
                        LiquidGlassButton(
                            onClick = { isSearchActive = true },
                            hazeState = hazeState,
                            modifier = Modifier.size(42.dp),
                            shape = RoundedCornerShape(21.dp),
                            tintColor = colors.surfaceContainer,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Search,
                                contentDescription = "Search settings",
                                tint = colors.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Body content: Main Menu or Submenu or Search Results
                Box(modifier = Modifier.weight(1f)) {
                    if (isSearchActive && searchQuery.isNotBlank()) {
                        // Search Results List
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (searchResults.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            AppIcons.SearchOff,
                                            contentDescription = null,
                                            tint = colors.onSurfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier.size(40.dp)
                                        )
                                        Text(
                                            "No settings matching \"$searchQuery\"",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "${searchResults.size} result(s) found",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
                                )

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .glassEffect(
                                            hazeState = hazeState,
                                            shape = RoundedCornerShape(20.dp),
                                            blurRadius = 20.dp,
                                            tintColor = colors.surfaceContainer.copy(alpha = 0.52f),
                                            borderAlpha = 0.35f
                                        ),
                                    shape = RoundedCornerShape(20.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        searchResults.forEachIndexed { index, item ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        currentSubMenu = item.targetSubMenu
                                                        isSearchActive = false
                                                        searchQuery = ""
                                                    }
                                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = item.category,
                                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                                        color = colors.primary,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    Text(
                                                        text = item.title,
                                                        style = MaterialTheme.typography.bodyLarge.copy(
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 15.sp
                                                        ),
                                                        color = colors.onSurface
                                                    )
                                                    Text(
                                                        text = item.subtitle,
                                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                        color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                                                        maxLines = 3,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Icon(
                                                    imageVector = AppIcons.ChevronRight,
                                                    contentDescription = null,
                                                    tint = colors.onSurfaceVariant.copy(alpha = 0.5f),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            if (index < searchResults.lastIndex) {
                                                HorizontalDivider(
                                                    color = colors.outlineVariant.copy(alpha = 0.20f),
                                                    thickness = 0.6.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val settingsReduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
                        AnimatedContent(
                            targetState = currentSubMenu,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                if (settingsReduceMotion) {
                                    fadeIn(androidx.compose.animation.core.snap()).togetherWith(fadeOut(androidx.compose.animation.core.snap()))
                                } else if (targetState != null && initialState == null) {
                                    (slideInHorizontally(
                                        initialOffsetX = { it },
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioLowBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) + fadeIn(tween(200)))
                                        .togetherWith(slideOutHorizontally(targetOffsetX = { -it / 4 }, animationSpec = tween(220)) + fadeOut(tween(140)))
                                } else if (targetState == null && initialState != null) {
                                    (slideInHorizontally(
                                        initialOffsetX = { -it / 4 },
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioLowBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) + fadeIn(tween(200)))
                                        .togetherWith(slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(220)) + fadeOut(tween(140)))
                                } else {
                                    fadeIn(tween(160)).togetherWith(fadeOut(tween(140)))
                                }
                            },
                            label = "settings_menu_navigation_anim"
                        ) { subMenu ->
                            if (subMenu == null) {
                                // Main Hierarchical Settings Menu (matches reference images)
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(mainSettingsScrollState),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                            // Solus 100% On-Device AI Banner Card (matching Image 1)
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentSubMenu = SettingsSubMenu.PRIVACY }
                                    .glassEffect(
                                        hazeState = hazeState,
                                        shape = RoundedCornerShape(20.dp),
                                        blurRadius = 20.dp,
                                        tintColor = colors.surfaceContainer.copy(alpha = 0.52f),
                                        borderAlpha = 0.38f
                                    ),
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.primary.copy(alpha = 0.16f),
                                        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = AppIcons.Memory,
                                                contentDescription = null,
                                                tint = colors.primary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            "Solus · 100% On-Device AI",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.onSurface
                                        )
                                        Text(
                                            "Private, local intelligence running directly on your phone hardware. Everything on this device works without an account.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        imageVector = AppIcons.ChevronRight,
                                        contentDescription = null,
                                        tint = colors.onSurfaceVariant.copy(alpha = 0.50f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            // Category: APP
                            SettingsGroupCard(title = "APP", hazeState = hazeState) {
                                SettingsNavRow(
                                    title = "Appearance",
                                    trailingValue = if (settingsData.enableDarkMode) "Dark" else "Light",
                                    icon = AppIcons.Palette,
                                    iconTint = Color(0xFFAB47BC),
                                    onClick = { currentSubMenu = SettingsSubMenu.APPEARANCE }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Chat defaults",
                                    subtitle = if (settingsData.autoUnloadMinutes > 0) "Auto-unload ${settingsData.autoUnloadMinutes}m" else "Auto-unload Off",
                                    icon = AppIcons.Tune,
                                    iconTint = Color(0xFF42A5F5),
                                    onClick = { currentSubMenu = SettingsSubMenu.CHAT_DEFAULTS }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Voice & Speech",
                                    subtitle = "TinyVoca neural voice (${settingsData.ttsVoice}), ${settingsData.ttsSpeed}x",
                                    icon = AppIcons.Speak,
                                    iconTint = Color(0xFF29B6F6),
                                    onClick = { currentSubMenu = SettingsSubMenu.VOICE }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Personas",
                                    trailingValue = defaultPersonas.firstOrNull { it.id == settingsData.selectedPersonaId }?.title?.substringAfter(" ") ?: "Default",
                                    icon = AppIcons.Person,
                                    iconTint = Color(0xFFFFA726),
                                    onClick = { currentSubMenu = SettingsSubMenu.PERSONAS }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Memory",
                                    trailingValue = if (settingsData.enablePersistentMemory) "$activeMemoryCount active" else "Off",
                                    icon = AppIcons.Psychology,
                                    iconTint = Color(0xFFEC407A),
                                    onClick = { currentSubMenu = SettingsSubMenu.MEMORY }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Accessibility",
                                    subtitle = "Reduce motion, touch targets",
                                    icon = AppIcons.Accessibility,
                                    iconTint = Color(0xFF26A69A),
                                    onClick = { currentSubMenu = SettingsSubMenu.ACCESSIBILITY }
                                )
                            }

                            // Category: AGENT & TOOLS
                            SettingsGroupCard(title = "AGENT & TOOLS", hazeState = hazeState) {
                                SettingsNavRow(
                                    title = "Agent and tools",
                                    trailingValue = if (settingsData.enableToolCalling) "On" else "Off",
                                    icon = AppIcons.SmartToy,
                                    iconTint = Color(0xFF66BB6A),
                                    onClick = { currentSubMenu = SettingsSubMenu.AGENT_TOOLS }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Web search",
                                    trailingValue = if (settingsData.enableWebSearch) "On" else "Off",
                                    icon = AppIcons.Language,
                                    iconTint = Color(0xFFA684FF),
                                    onClick = { currentSubMenu = SettingsSubMenu.WEB_SEARCH }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Knowledge Base (RAG)",
                                    trailingValue = if (settingsData.enableRag) "$ragDocCount docs" else "Off",
                                    icon = AppIcons.MenuBook,
                                    iconTint = Color(0xFF29B6F6),
                                    onClick = { currentSubMenu = SettingsSubMenu.RAG }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                val workflowCount by remember(context) {
                                    com.shounak.localmeshai.features.WorkflowStore.getInstance(context).workflows
                                }.collectAsState()
                                SettingsNavRow(
                                    title = "Workflows",
                                    subtitle = "One-tap multi-step prompt pipelines",
                                    trailingValue = "${workflowCount.size} ready",
                                    icon = AppIcons.AccountTree,
                                    iconTint = Color(0xFFAB47BC),
                                    onClick = { currentSubMenu = SettingsSubMenu.WORKFLOWS }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Telemetry & Thermal Guard",
                                    trailingValue = if (settingsData.enableTelemetryBar) "On" else "Off",
                                    icon = AppIcons.Speed,
                                    iconTint = Color(0xFFFF7043),
                                    onClick = { currentSubMenu = SettingsSubMenu.TELEMETRY }
                                )
                            }

                            // Category: MODELS AND CONNECTIONS
                            SettingsGroupCard(title = "MODELS AND CONNECTIONS", hazeState = hazeState) {
                                SettingsNavRow(
                                    title = "On device engine",
                                    trailingValue = settingsData.llamaBackendPreference,
                                    icon = AppIcons.Memory,
                                    iconTint = Color(0xFF9CCC65),
                                    onClick = { currentSubMenu = SettingsSubMenu.ENGINE }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                val localApiState by com.shounak.localmeshai.services.LocalApiServerController.state.collectAsState()
                                SettingsNavRow(
                                    title = "Providers & API",
                                    subtitle = "Hugging Face token & Local API Server",
                                    trailingValue = when {
                                        localApiState.isRunning -> "API Live :${localApiState.port}"
                                        settingsData.huggingFaceToken.isNotEmpty() -> "Configured"
                                        else -> "Not set"
                                    },
                                    icon = AppIcons.VpnKey,
                                    iconTint = Color(0xFFFFCA28),
                                    onClick = { currentSubMenu = SettingsSubMenu.PROVIDERS }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Model profiles",
                                    trailingValue = "${mainViewModel.availableModels.size} models",
                                    icon = AppIcons.SettingsSuggest,
                                    iconTint = Color(0xFF5C6BC0),
                                    onClick = { currentSubMenu = SettingsSubMenu.MODEL_PROFILES }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Storage and downloads",
                                    trailingValue = "Usage & cache",
                                    icon = AppIcons.Storage,
                                    iconTint = Color(0xFF78909C),
                                    onClick = { currentSubMenu = SettingsSubMenu.STORAGE }
                                )
                            }

                            // Category: DATA
                            SettingsGroupCard(title = "DATA", hazeState = hazeState) {
                                SettingsNavRow(
                                    title = "Backup and import",
                                    trailingValue = "Export / restore",
                                    icon = AppIcons.CloudUpload,
                                    iconTint = Color(0xFF26C6DA),
                                    onClick = { currentSubMenu = SettingsSubMenu.BACKUP }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "Privacy & Architecture",
                                    trailingValue = "100% offline",
                                    icon = AppIcons.Shield,
                                    iconTint = Color(0xFF81C784),
                                    onClick = { currentSubMenu = SettingsSubMenu.PRIVACY }
                                )
                            }

                            // Category: HELP
                            SettingsGroupCard(title = "HELP", hazeState = hazeState) {
                                SettingsNavRow(
                                    title = "Troubleshooting",
                                    trailingValue = if (crashReports.isEmpty()) "Operational ✓" else "${crashReports.size} reports",
                                    icon = AppIcons.Bug,
                                    iconTint = if (crashReports.isEmpty()) Color(0xFF66BB6A) else Color(0xFFEF5350),
                                    onClick = { currentSubMenu = SettingsSubMenu.TROUBLESHOOTING }
                                )
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                SettingsNavRow(
                                    title = "About Solus",
                                    trailingValue = BuildConfig.VERSION_NAME,
                                    icon = AppIcons.Info,
                                    iconTint = colors.primary,
                                    onClick = { currentSubMenu = SettingsSubMenu.ABOUT }
                                )
                            }

                            Spacer(modifier = Modifier.height(36.dp))
                        }
                    } else {
                        // Individual Submenu View
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            when (subMenu) {
                                SettingsSubMenu.APPEARANCE -> {
                                    SettingsCategory(title = "Visual Themes", hazeState = hazeState) {
                                        SettingsSwitchRow(
                                            title = "Dark Mode",
                                            subtitle = "Enable dark visual appearance throughout the app (default)",
                                            checked = settingsData.enableDarkMode,
                                            onCheckedChange = { enabled ->
                                                appSettings.updateSettings { it.copy(enableDarkMode = enabled) }
                                            }
                                        )
                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                        SettingsSwitchRow(
                                            title = "Dynamic Model Accent Themes",
                                            subtitle = "Adapt UI accents for DeepSeek (Cyan), Gemma (Amber), Qwen (Violet), Llama (Green)",
                                            checked = settingsData.enableDynamicThemes,
                                            onCheckedChange = { enabled ->
                                                appSettings.updateSettings { it.copy(enableDynamicThemes = enabled) }
                                            }
                                        )
                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                        AppTextColorPreferenceRow(
                                            appSettings = appSettings,
                                            settingsData = settingsData,
                                            hazeState = hazeState
                                        )
                                    }

                                    ChatBackgroundAppearanceCategory(
                                        appSettings = appSettings,
                                        settingsData = settingsData,
                                        hazeState = hazeState
                                    )
                                }

                                SettingsSubMenu.CHAT_DEFAULTS -> {
                                    ChatDefaultsSubmenu(
                                        appSettings = appSettings,
                                        settingsData = settingsData,
                                        hazeState = hazeState
                                    )
                                }

                                SettingsSubMenu.VOICE -> {
                                    VoiceSettingsSubmenu(
                                        appSettings = appSettings,
                                        settingsData = settingsData,
                                        hazeState = hazeState
                                    )
                                }

                                SettingsSubMenu.WEB_SEARCH -> {
                                    WebSearchSubmenu(
                                        appSettings = appSettings,
                                        settingsData = settingsData,
                                        hazeState = hazeState
                                    )
                                }

                                SettingsSubMenu.PERSONAS -> {
                                    // Separate Dedicated Persona Menu
                                    SettingsCategory(title = "Active Persona", hazeState = hazeState) {
                                        Text(
                                            "Select the active persona to guide model responses, tone, and system instructions across all chats.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                                        )

                                        var lastPersonaCategory = ""
                                        defaultPersonas.forEach { persona ->
                                            if (persona.category != lastPersonaCategory) {
                                                lastPersonaCategory = persona.category
                                                Text(
                                                    text = com.shounak.localmeshai.ai.tools.StarterCategories.find(persona.category)?.label ?: persona.category,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = colors.onSurfaceVariant,
                                                    modifier = Modifier.padding(top = 6.dp)
                                                )
                                            }
                                            val isSelected = persona.id == settingsData.selectedPersonaId
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (isSelected) colors.primary.copy(alpha = 0.12f) else colors.surfaceContainerLow,
                                                border = BorderStroke(
                                                    if (isSelected) 1.5.dp else 0.8.dp,
                                                    if (isSelected) colors.primary else colors.outlineVariant.copy(alpha = 0.35f)
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        appSettings.updateSettings { it.copy(selectedPersonaId = persona.id) }
                                                    }
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(14.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            RadioButton(
                                                                selected = isSelected,
                                                                onClick = { appSettings.updateSettings { it.copy(selectedPersonaId = persona.id) } }
                                                            )
                                                            Text(
                                                                text = persona.title,
                                                                style = MaterialTheme.typography.titleSmall,
                                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                                                color = if (isSelected) colors.primary else colors.onSurface
                                                            )
                                                        }
                                                        if (persona.systemPrompt.isNotBlank()) {
                                                            LiquidGlassButton(
                                                                onClick = {
                                                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                                    val clip = ClipData.newPlainText("Persona Prompt", persona.systemPrompt)
                                                                    clipboard?.setPrimaryClip(clip)
                                                                    Toast.makeText(context, "${persona.title} prompt copied", Toast.LENGTH_SHORT).show()
                                                                },
                                                                hazeState = hazeState,
                                                                modifier = Modifier.height(30.dp),
                                                                shape = RoundedCornerShape(8.dp),
                                                                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                                            ) {
                                                                Icon(AppIcons.Copy, contentDescription = null, modifier = Modifier.size(12.dp))
                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                Text("Copy", style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp))
                                                            }
                                                        }
                                                    }
                                                    Text(
                                                        text = if (persona.systemPrompt.isNotBlank()) persona.systemPrompt else "Default conversational model persona without custom system instructions.",
                                                        style = MaterialTheme.typography.bodySmall.copy(
                                                            fontFamily = if (persona.systemPrompt.isNotBlank()) FontFamily.Monospace else FontFamily.Default,
                                                            fontSize = 12.sp
                                                        ),
                                                        color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                                                        modifier = Modifier.padding(start = 36.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    SettingsCategory(title = "Custom Model Instructions", hazeState = hazeState) {
                                        Text(
                                            "You can also define custom persistent instructions and context limits for each individual model in Model Profiles.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.82f)
                                        )
                                        LiquidGlassButton(
                                            onClick = { currentSubMenu = SettingsSubMenu.MODEL_PROFILES },
                                            hazeState = hazeState,
                                            modifier = Modifier.fillMaxWidth().height(42.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            tintColor = colors.primary.copy(alpha = 0.20f)
                                        ) {
                                            Icon(AppIcons.Tune, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Configure Model Profiles", style = MaterialTheme.typography.labelMedium, color = colors.primary, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }

                                SettingsSubMenu.MEMORY -> {
                                    SettingsCategory(title = "Persistent Memory", hazeState = hazeState) {
                                        SettingsSwitchRow(
                                            title = "Enable Persistent Memory",
                                            subtitle = "Remember user identity, facts, preferences, and custom rules across chats",
                                            checked = settingsData.enablePersistentMemory,
                                            onCheckedChange = { isEnabled ->
                                                appSettings.updateSettings { it.copy(enablePersistentMemory = isEnabled) }
                                            }
                                        )

                                        if (settingsData.enablePersistentMemory) {
                                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                            SettingsSwitchRow(
                                                title = "Auto-Extract Memories",
                                                subtitle = "Automatically detect and save facts when you say 'Remember that...'",
                                                checked = settingsData.autoExtractMemories,
                                                onCheckedChange = { isEnabled ->
                                                    appSettings.updateSettings { it.copy(autoExtractMemories = isEnabled) }
                                                }
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(16.dp),
                                                color = colors.surfaceContainerLow,
                                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.40f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(14.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = "Saved Memories ($memoryCount)",
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = colors.onSurface
                                                        )
                                                        SuggestionChip(
                                                            onClick = { showMemoryDialog = true },
                                                            label = { Text("$activeMemoryCount active", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) },
                                                            shape = RoundedCornerShape(10.dp),
                                                            colors = SuggestionChipDefaults.suggestionChipColors(
                                                                containerColor = colors.surfaceContainer,
                                                                labelColor = colors.primary
                                                            )
                                                        )
                                                    }
                                                    Text(
                                                        text = "Memories are automatically included in system prompt context across all models without altering documents or RAG.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = colors.onSurfaceVariant.copy(alpha = 0.82f)
                                                    )
                                                    LiquidGlassButton(
                                                        onClick = { showMemoryDialog = true },
                                                        hazeState = hazeState,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(44.dp)
                                                            .border(0.9.dp, colors.primary.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                                                        shape = RoundedCornerShape(12.dp),
                                                        tintColor = colors.primary.copy(alpha = 0.20f)
                                                    ) {
                                                        Icon(AppIcons.Edit, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text("Manage Saved Memories", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                SettingsSubMenu.ACCESSIBILITY -> {
                                    WorkspaceAccessibilitySection(hazeState = hazeState)
                                }

                                SettingsSubMenu.AGENT_TOOLS -> {
                                    SettingsCategory(title = "Agent & Tool Execution", hazeState = hazeState) {
                                        SettingsSwitchRow(
                                            title = "Tool calling",
                                            subtitle = "Off by default for faster loading and replies. Turn on to let compatible LiteRT-LM and GGUF models use selected skills. Turning this off disables all skills.",
                                            checked = settingsData.enableToolCalling,
                                            onCheckedChange = { enabled ->
                                                appSettings.updateSettings {
                                                    if (enabled) it.copy(enableToolCalling = true)
                                                    else it.copy(enableToolCalling = false, enabledToolSkills = emptySet())
                                                }
                                            }
                                        )
                                        SettingsSwitchRow(
                                            title = "Ask before sensitive tools",
                                            subtitle = "Show Allow/Deny buttons in the chat before MCP, JavaScript, web search or image tools run",
                                            checked = settingsData.askBeforeSensitiveTools,
                                            onCheckedChange = { enabled -> appSettings.updateSettings { it.copy(askBeforeSensitiveTools = enabled) } }
                                        )
                                        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                            onClick = { showToolSkills = true },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Manage tool skills")
                                        }
                                    }
                                    StarterProfileSection(hazeState = hazeState)
                                    com.shounak.localmeshai.features.WorkspaceHardwareSection(hazeState = hazeState)
                                    com.shounak.localmeshai.features.WorkspaceSelfLearningSection(hazeState = hazeState)
                                    WorkspaceMcpClientSection(hazeState = hazeState)
                                }

                                SettingsSubMenu.WORKFLOWS -> {
                                    com.shounak.localmeshai.features.WorkflowsSubmenuContent(
                                        hazeState = hazeState,
                                        onRunWorkflow = { workflow ->
                                            mainViewModel.queueWorkflowLaunch(workflow)
                                        }
                                    )
                                }

                                SettingsSubMenu.RAG -> {
                                    val embeddingStatus by ragManager.embeddingStatus.collectAsState()
                                    val filesRevision by ragManager.embeddingFilesRevision.collectAsState()
                                    // Bumped when the picker changes the chosen model while neural search is off.
                                    var neuralChoiceRevision by remember { mutableIntStateOf(0) }
                                    val neuralSpec = remember(neuralChoiceRevision, settingsData.ragEmbeddingModel, filesRevision) {
                                        com.shounak.localmeshai.rag.embedding.EmbeddingModels.selectedOrDefault(context)
                                    }
                                    val neuralOn = settingsData.ragEmbeddingModel == neuralSpec.id
                                    val isModelInstalled = remember(filesRevision, embeddingStatus, neuralSpec.id) {
                                        com.shounak.localmeshai.rag.embedding.EmbeddingModels.isInstalled(context, neuralSpec)
                                    }
                                    val sizeLabel = com.shounak.localmeshai.utils.ByteSizeLabel.wholeMib(neuralSpec.downloadBytes)
                                    val switching = embeddingStatus is com.shounak.localmeshai.rag.EmbeddingModelStatus.Downloading ||
                                        embeddingStatus is com.shounak.localmeshai.rag.EmbeddingModelStatus.Reindexing
                                    var confirmDeleteModel by remember { mutableStateOf(false) }

                                    LaunchedEffect(embeddingStatus) {
                                        if (embeddingStatus is com.shounak.localmeshai.rag.EmbeddingModelStatus.Idle) {
                                            ragDocCount = ragManager.indexedDocuments.size
                                            ragChunkCount = ragManager.totalIndexedChunks
                                        }
                                    }

                                    if (confirmDeleteModel) {
                                        com.shounak.localmeshai.features.GlassActionDialog(
                                            hazeState = hazeState,
                                            onDismiss = { confirmDeleteModel = false },
                                            title = "Delete ${neuralSpec.displayName}?",
                                            confirmLabel = "Delete model",
                                            destructive = true,
                                            confirmEnabled = !switching,
                                            onConfirm = {
                                                confirmDeleteModel = false
                                                if (neuralOn) appSettings.updateSettings { it.copy(embeddingModelPromptSkipped = true) }
                                                ragManager.requestRemoveEmbeddingModel(neuralSpec.id)
                                            }
                                        ) {
                                            Text(
                                                if (neuralOn) {
                                                    "This removes ${neuralSpec.displayName} ($sizeLabel). Your documents stay in the knowledge base and use built-in keyword search. You can download the model again anytime."
                                                } else {
                                                    "This removes ${neuralSpec.displayName} ($sizeLabel) from this phone. You can download it again anytime."
                                                },
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.onSurfaceVariant
                                            )
                                        }
                                    }

                                    SettingsCategory(title = "Knowledge Base & Documents", hazeState = hazeState) {
                                        SettingsSwitchRow(
                                            title = "Enable RAG Knowledge Base",
                                            subtitle = "Semantically search indexed documents and inject relevant context into chats.",
                                            checked = settingsData.enableRag,
                                            onCheckedChange = { isEnabled ->
                                                appSettings.updateSettings { it.copy(enableRag = isEnabled) }
                                            }
                                        )

                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))

                                        SettingsSwitchRow(
                                            title = "VLM-Enhanced PDF Figures",
                                            subtitle = "Visually inspect top retrieved PDF figures when a Vision model is active (falls back to captions on text models).",
                                            checked = settingsData.enableVlmEnhancedRag,
                                            onCheckedChange = { isEnabled ->
                                                appSettings.updateSettings { it.copy(enableVlmEnhancedRag = isEnabled) }
                                            }
                                        )

                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))

                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassEffect(
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(16.dp),
                                                    blurRadius = 16.dp,
                                                    tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                                                    borderAlpha = 0.30f
                                                )
                                                .padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Knowledge Base Status",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = colors.onSurface,
                                                    modifier = Modifier.weight(1f),
                                                    maxLines = 2
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                val docSuffix = if (ragDocCount == 1) "doc" else "docs"
                                                val chunkSuffix = if (ragChunkCount == 1) "chunk" else "chunks"
                                                val ragBadgeText = when {
                                                    ragIndexNeedsRecovery -> "Needs recovery"
                                                    ragDocCount == 0 -> "0 docs • 0 chunks"
                                                    else -> "$ragDocCount $docSuffix • $ragChunkCount $chunkSuffix"
                                                }
                                                Surface(
                                                    onClick = { showRagDialog = true },
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = colors.surfaceContainerHighest.copy(alpha = 0.55f),
                                                    border = BorderStroke(0.8.dp, (if (ragIndexNeedsRecovery) colors.error else colors.primary).copy(alpha = 0.35f))
                                                ) {
                                                    Text(
                                                        text = ragBadgeText,
                                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                                        color = if (ragIndexNeedsRecovery) colors.error else colors.primary,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "Top-K Chunks: ${settingsData.ragTopK} | Min Relevance: ${(settingsData.ragMinSimilarity * 100).toInt()}%",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onSurfaceVariant.copy(alpha = 0.82f)
                                            )
                                            LiquidGlassButton(
                                                onClick = { showRagDialog = true },
                                                hazeState = hazeState,
                                                modifier = Modifier.fillMaxWidth().height(44.dp).border(0.9.dp, colors.primary.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = colors.primary.copy(alpha = 0.20f)
                                            ) {
                                                Icon(AppIcons.Tune, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "Manage Knowledge Base",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (ragChunkCount > 0) {
                                                LiquidGlassButton(
                                                    onClick = {
                                                        ragClearScope.launch {
                                                            val removal = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                                runCatching { ragManager.clearKnowledgeBase() }.getOrElse { com.shounak.localmeshai.rag.RagRemovalResult(false, it.message) }
                                                            }
                                                            ragDocCount = ragManager.indexedDocuments.size
                                                            ragChunkCount = ragManager.totalIndexedChunks
                                                            if (!removal.success) {
                                                                Toast.makeText(context, "Could not clear documents: ${removal.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    },
                                                    hazeState = hazeState,
                                                    modifier = Modifier.fillMaxWidth().height(42.dp).border(0.8.dp, colors.error.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                                                    shape = RoundedCornerShape(12.dp),
                                                    tintColor = colors.error.copy(alpha = 0.16f)
                                                ) {
                                                    Icon(AppIcons.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.error)
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text("Clear RAG Knowledge Base", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.error)
                                                }
                                            }
                                        }
                                    }

                                    SettingsCategory(title = "Neural Semantic Search", hazeState = hazeState) {
                                        val neuralSubtitle = when (val status = embeddingStatus) {
                                            is com.shounak.localmeshai.rag.EmbeddingModelStatus.Downloading ->
                                                "Downloading ${neuralSpec.displayName}… ${(status.bytesDone * 100 / status.bytesTotal.coerceAtLeast(1L)).toInt()}%"
                                            is com.shounak.localmeshai.rag.EmbeddingModelStatus.Reindexing ->
                                                "Re-indexing documents… ${status.chunksDone}/${status.chunksTotal} chunks"
                                            is com.shounak.localmeshai.rag.EmbeddingModelStatus.Failed ->
                                                "Couldn't switch search model: ${status.message}"
                                            else -> if (neuralOn) {
                                                "On: ${neuralSpec.displayName} · $sizeLabel · Fully offline vector search by meaning, not just words"
                                            } else if (isModelInstalled) {
                                                "Downloaded (${neuralSpec.displayName}) · $sizeLabel. Toggle on to search passages by meaning."
                                            } else {
                                                "Downloads a $sizeLabel search model (${neuralSpec.displayName}). Finds answers by meaning, not just matching keywords."
                                            }
                                        }

                                        SettingsSwitchRow(
                                            title = "Neural Semantic Search",
                                            subtitle = neuralSubtitle,
                                            checked = neuralOn,
                                            enabled = !switching,
                                            onCheckedChange = { enable ->
                                                if (enable && !settingsData.enableRag) {
                                                    appSettings.updateSettings { it.copy(enableRag = true) }
                                                }
                                                if (!enable) {
                                                    appSettings.updateSettings { it.copy(embeddingModelPromptSkipped = true) }
                                                }
                                                ragManager.requestEmbeddingModel(
                                                    if (enable) neuralSpec.id else com.shounak.localmeshai.rag.embedding.EmbeddingModels.LEXICAL_ID
                                                )
                                            }
                                        )

                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))

                                        // Choose which model the switch and the row below use.
                                        com.shounak.localmeshai.ui.components.SearchModelChooser(
                                            hazeState = hazeState,
                                            selected = neuralSpec,
                                            enabled = !switching,
                                            onChoose = { chosen ->
                                                com.shounak.localmeshai.rag.embedding.EmbeddingModels.setPreferred(context, chosen.id)
                                                neuralChoiceRevision++
                                                if (neuralOn) {
                                                    // Search is on: switch to the new model now (downloads it if needed).
                                                    appSettings.updateSettings { it.copy(embeddingModelPromptSkipped = false) }
                                                    ragManager.requestEmbeddingModel(chosen.id)
                                                }
                                            }
                                        )

                                        when (val s = embeddingStatus) {
                                            is com.shounak.localmeshai.rag.EmbeddingModelStatus.Downloading -> {
                                                val fraction = (s.bytesDone.toFloat() / s.bytesTotal.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    LinearProgressIndicator(
                                                        progress = { fraction },
                                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                                        color = colors.primary
                                                    )
                                                    Text(
                                                        "Downloading ${neuralSpec.displayName}… ${(fraction * 100).toInt()}% of $sizeLabel",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.primary
                                                    )
                                                }
                                            }
                                            is com.shounak.localmeshai.rag.EmbeddingModelStatus.Reindexing -> {
                                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    LinearProgressIndicator(
                                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                                        color = colors.primary
                                                    )
                                                    Text(
                                                        "Re-indexing documents… ${s.chunksDone}/${s.chunksTotal} chunks",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.primary
                                                    )
                                                }
                                            }
                                            else -> Unit
                                        }

                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    imageVector = if (isModelInstalled) AppIcons.CheckCircle else AppIcons.Search,
                                                    contentDescription = null,
                                                    tint = if (isModelInstalled) colors.primary else colors.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Column {
                                                    Text(
                                                        text = "${neuralSpec.displayName} (Static ${neuralSpec.dimension}-D)",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = colors.onSurface
                                                    )
                                                    Text(
                                                        text = if (isModelInstalled) "Installed · Runs offline · Auto-unloads" else "Not downloaded · $sizeLabel",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = colors.onSurfaceVariant.copy(alpha = 0.8f)
                                                    )
                                                }
                                            }

                                            if (!isModelInstalled && !switching) {
                                                LiquidGlassButton(
                                                    onClick = {
                                                        if (!settingsData.enableRag) {
                                                            appSettings.updateSettings { it.copy(enableRag = true) }
                                                        }
                                                        ragManager.requestEmbeddingModel(neuralSpec.id)
                                                    },
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(12.dp),
                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                                    tintColor = colors.primary.copy(alpha = 0.20f),
                                                    modifier = Modifier.border(0.8.dp, colors.primary.copy(alpha = 0.40f), RoundedCornerShape(12.dp))
                                                ) {
                                                    Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.primary)
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Download", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
                                                }
                                            } else if (isModelInstalled && !switching) {
                                                LiquidGlassButton(
                                                    onClick = { confirmDeleteModel = true },
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(12.dp),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                                    tintColor = colors.error.copy(alpha = 0.15f),
                                                    modifier = Modifier.border(0.8.dp, colors.error.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                                ) {
                                                    Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.error)
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Delete", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.error)
                                                }
                                            }
                                        }
                                    }
                                }

                                SettingsSubMenu.TELEMETRY -> {
                                    SettingsCategory(title = "Telemetry & Thermal Guard", hazeState = hazeState) {
                                        SettingsSwitchRow(
                                            title = "Performance Telemetry Bar",
                                            subtitle = "Show generation speed (t/s) and latency (ms) header pill",
                                            checked = settingsData.enableTelemetryBar,
                                            onCheckedChange = { enabled -> appSettings.updateSettings { it.copy(enableTelemetryBar = enabled) } }
                                        )
                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                        SettingsSwitchRow(
                                            title = "Battery Temperature (°C)",
                                            subtitle = "Display live battery thermal reading in telemetry bar",
                                            checked = settingsData.showThermalGuard,
                                            onCheckedChange = { enabled -> appSettings.updateSettings { it.copy(showThermalGuard = enabled) } }
                                        )
                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                        SettingsSwitchRow(
                                            title = "System Memory Indicator",
                                            subtitle = "Display available RAM (GB free) in telemetry bar",
                                            checked = settingsData.showRamGuard,
                                            onCheckedChange = { enabled -> appSettings.updateSettings { it.copy(showRamGuard = enabled) } }
                                        )
                                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                        SettingsSwitchRow(
                                            title = "Solus Bench Rating Button",
                                            subtitle = "Show device performance benchmark button on model cards",
                                            checked = settingsData.enableSolusBench,
                                            onCheckedChange = { enabled -> appSettings.updateSettings { it.copy(enableSolusBench = enabled) } }
                                        )
                                    }
                                }

                                SettingsSubMenu.ENGINE -> {
                                    SettingsCategory(title = "Hardware & Accelerator", hazeState = hazeState) {
                                        val selectedTextPath by mainViewModel.selectedTextModelPath.collectAsState()
                                        val selectedVisionPath by mainViewModel.selectedVisionModelPath.collectAsState()
                                        val activeModelPath = selectedTextPath ?: selectedVisionPath
                                        val activeModel = mainViewModel.availableModels.firstOrNull { it.localPath == activeModelPath || it.id == activeModelPath }
                                        val gpuName by produceState(initialValue = "Detecting…") {
                                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                val vulkanDeviceInfo = LlamaCppEngine.getVulkanDeviceInfo()
                                                vulkanDeviceInfo?.devices?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                                                    ?: if (LlamaCppEngine.isVulkanAvailable()) "GPU Supported" else "CPU Only"
                                            }
                                        }
                                        val npuStateRevision by com.shounak.localmeshai.utils.InitCrashGuard.npuStateRevision.collectAsState()
                                        val npuSnapshot by produceState<com.shounak.localmeshai.ai.NpuCapabilitySnapshot?>(
                                            initialValue = null,
                                            key1 = activeModel?.id,
                                            key2 = npuStateRevision
                                        ) {
                                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                com.shounak.localmeshai.ai.NpuCapabilityDetector.detect(context, activeModel?.id)
                                            }
                                        }
                                        val activeFormat = activeModel?.let {
                                            it.bundle?.format ?: com.shounak.localmeshai.models.ModelFormat.fromFileName(it.fileName)
                                        }
                                        val formatNpuCap = npuSnapshot?.let { snap ->
                                            if (activeFormat != null) snap.capabilityForFormat(activeFormat)
                                            else if (snap.anyNpuSupported) snap.litertLm
                                            else snap.litertLm
                                        }
                                        val isNpuOptionEnabled = npuSnapshot?.anyNpuSupported == true
                                        Text(
                                            text = "Detected Hardware: $gpuName" + (npuSnapshot?.let { " • ${it.chipsetName}" } ?: ""),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                                        )
                                        Text(
                                            text = "Auto selects the fastest crash-safe accelerator (NPU → Vulkan GPU → ARM CPU). Changing this automatically re-initializes the active model.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.72f)
                                        )
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            listOf(
                                                "AUTO" to "Auto (NPU/GPU/CPU)",
                                                "NPU" to (npuSnapshot?.takeIf { it.vendor != com.shounak.localmeshai.ai.NpuVendor.NONE }?.primaryBadgeLabel ?: "NPU"),
                                                "VULKAN" to "GPU (Vulkan / LiteRT)",
                                                "CPU" to "CPU (Safe)"
                                            ).forEach { (backendPref, label) ->
                                                val isNpuChip = backendPref == "NPU"
                                                val chipEnabled = if (isNpuChip) isNpuOptionEnabled else true
                                                val isSelected = settingsData.llamaBackendPreference.equals(backendPref, ignoreCase = true)
                                                FilterChip(
                                                    selected = isSelected,
                                                    enabled = chipEnabled,
                                                    onClick = {
                                                        if (chipEnabled) {
                                                            appSettings.updateSettings { it.copy(llamaBackendPreference = backendPref) }
                                                        }
                                                    },
                                                    label = { Text(label, maxLines = 2, softWrap = true, style = MaterialTheme.typography.labelSmall) },
                                                    shape = RoundedCornerShape(12.dp),
                                                    colors = FilterChipDefaults.filterChipColors(
                                                        selectedContainerColor = colors.primary.copy(alpha = 0.28f),
                                                        selectedLabelColor = Color.White,
                                                        containerColor = colors.surfaceContainerLow,
                                                        labelColor = colors.onSurfaceVariant,
                                                        disabledContainerColor = colors.surfaceContainerLow.copy(alpha = 0.45f),
                                                        disabledLabelColor = colors.onSurfaceVariant.copy(alpha = 0.42f)
                                                    ),
                                                    border = FilterChipDefaults.filterChipBorder(
                                                        enabled = chipEnabled,
                                                        selected = isSelected,
                                                        borderColor = colors.outlineVariant.copy(alpha = 0.50f),
                                                        selectedBorderColor = colors.primary.copy(alpha = 0.75f),
                                                        borderWidth = 0.8.dp,
                                                        selectedBorderWidth = 1.dp
                                                    )
                                                )
                                            }
                                        }
                                        if (!isNpuOptionEnabled && formatNpuCap != null) {
                                            Text(
                                                text = "NPU unavailable: ${formatNpuCap.reason}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant.copy(alpha = 0.72f)
                                            )
                                        } else if (isNpuOptionEnabled && !npuSnapshot?.npuWarningMessage.isNullOrBlank()) {
                                            Text(
                                                text = npuSnapshot!!.npuWarningMessage!!,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFFF59E0B)
                                            )
                                        } else if (isNpuOptionEnabled && formatNpuCap != null && !formatNpuCap.supported) {
                                            Text(
                                                text = "Note for selected model: ${formatNpuCap.reason}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant.copy(alpha = 0.72f)
                                            )
                                        }
                                    }

                                    SettingsCategory(title = "Background Execution", hazeState = hazeState) {
                                        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                                        var hasNotifPermission by remember {
                                            mutableStateOf(
                                                android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                                                    androidx.core.content.ContextCompat.checkSelfPermission(
                                                        context,
                                                        android.Manifest.permission.POST_NOTIFICATIONS
                                                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                            )
                                        }
                                        var isBatteryUnrestricted by remember {
                                            mutableStateOf(
                                                runCatching {
                                                    val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                                                    pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                                                }.getOrDefault(false)
                                            )
                                        }
                                        val checkPromotedAllowed: () -> Boolean = {
                                            if (android.os.Build.VERSION.SDK_INT >= 36) {
                                                runCatching {
                                                    val nm = context.getSystemService(android.app.NotificationManager::class.java)
                                                    nm?.canPostPromotedNotifications() == true
                                                }.getOrDefault(false)
                                            } else {
                                                hasNotifPermission
                                            }
                                        }
                                        var canPostPromoted by remember { mutableStateOf(checkPromotedAllowed()) }
                                        val notifPermissionLauncher = rememberLauncherForActivityResult(
                                            contract = ActivityResultContracts.RequestPermission()
                                        ) { granted ->
                                            hasNotifPermission = granted
                                            canPostPromoted = checkPromotedAllowed()
                                        }
                                        DisposableEffect(lifecycleOwner, context) {
                                            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                                    hasNotifPermission = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                                                        androidx.core.content.ContextCompat.checkSelfPermission(
                                                            context,
                                                            android.Manifest.permission.POST_NOTIFICATIONS
                                                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                                    isBatteryUnrestricted = runCatching {
                                                        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                                                        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                                                    }.getOrDefault(false)
                                                    canPostPromoted = checkPromotedAllowed()
                                                }
                                            }
                                            lifecycleOwner.lifecycle.addObserver(observer)
                                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                                        }
                                        val openLiveUpdatesSettings: () -> Unit = {
                                            val openedPromo = if (android.os.Build.VERSION.SDK_INT >= 36) {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                                                            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        }
                                                    )
                                                }.isSuccess
                                            } else {
                                                false
                                            }
                                            if (!openedPromo) {
                                                val openedNotif = runCatching {
                                                    context.startActivity(
                                                        Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                                            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        }
                                                    )
                                                }.isSuccess
                                                if (!openedNotif) {
                                                    runCatching {
                                                        context.startActivity(
                                                            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                                data = Uri.fromParts("package", context.packageName, null)
                                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        val openBatterySettings: () -> Unit = {
                                            val opened = runCatching {
                                                context.startActivity(
                                                    Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                )
                                            }.isSuccess
                                            if (!opened) {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                            data = Uri.fromParts("package", context.packageName, null)
                                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        SettingsSwitchRow(
                                            title = "Run models in background",
                                            subtitle = "Keep loading, preparing, and generating answers running when you exit or switch apps (text, vision, and image models)",
                                            checked = settingsData.runModelsInBackground,
                                            onCheckedChange = { enabled ->
                                                appSettings.updateSettings { it.copy(runModelsInBackground = enabled) }
                                                if (enabled) {
                                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
                                                        notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                                    } else if (!isBatteryUnrestricted) {
                                                        Toast.makeText(
                                                            context,
                                                            "Tip: Set Solus battery to Unrestricted so Android doesn't pause background generation.",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                } else {
                                                    com.shounak.localmeshai.services.ModelExecutionController.stopAll(context)
                                                }
                                            }
                                        )

                                        if (settingsData.runModelsInBackground) {
                                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable(enabled = !hasNotifPermission) {
                                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                                            notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                                        }
                                                    }
                                                    .padding(vertical = 4.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Notifications",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        color = colors.onSurface
                                                    )
                                                    Text(
                                                        text = if (hasNotifPermission) "Allowed — live progress & Stop button enabled" else "Required to show background status — tap to allow",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = colors.onSurfaceVariant.copy(alpha = 0.8f)
                                                    )
                                                }
                                                Text(
                                                    text = if (hasNotifPermission) "Allowed" else "Allow",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (hasNotifPermission) Color(0xFF4ADE80) else colors.primary
                                                )
                                            }

                                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { openLiveUpdatesSettings() }
                                                    .padding(vertical = 4.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Live Updates / Dynamic Island",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        color = colors.onSurface
                                                    )
                                                    Text(
                                                        text = if (android.os.Build.VERSION.SDK_INT >= 36) {
                                                            if (canPostPromoted) {
                                                                "Promoted pill active on supported Android 16+ & OEM shells (ColorOS, XOS, HyperOS, One UI)"
                                                            } else {
                                                                "Tap to allow Live Updates / promoted ongoing pills in system settings"
                                                            }
                                                        } else {
                                                            "Sends silent live progress pills — tap to manage Live Alerts / Dynamic Bar in system settings"
                                                        },
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = colors.onSurfaceVariant.copy(alpha = 0.8f)
                                                    )
                                                }
                                                Text(
                                                    text = if (android.os.Build.VERSION.SDK_INT >= 36 && canPostPromoted) "On" else "Open",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (android.os.Build.VERSION.SDK_INT >= 36 && canPostPromoted) Color(0xFF4ADE80) else colors.primary
                                                )
                                            }

                                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { openBatterySettings() }
                                                    .padding(vertical = 4.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Battery usage",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        color = colors.onSurface
                                                    )
                                                    Text(
                                                        text = if (isBatteryUnrestricted) "Unrestricted — best for background AI" else "Optimized — tap to set Solus to Unrestricted in system settings",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = colors.onSurfaceVariant.copy(alpha = 0.8f)
                                                    )
                                                }
                                                Text(
                                                    text = if (isBatteryUnrestricted) "OK" else "Open",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (isBatteryUnrestricted) Color(0xFF4ADE80) else colors.primary
                                                )
                                            }
                                        }

                                        Text(
                                            text = "Uses a lightweight ongoing notification while a model is loading, preparing, or generating. Uses Play Store safe foreground execution (no special restricted permissions).",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.78f)
                                        )
                                    }

                                    SettingsCategory(title = "CPU Threads", hazeState = hazeState) {
                                        val maxCores = remember { maxOf(1, Runtime.getRuntime().availableProcessors()) }
                                        val perfCores = remember {
                                            com.shounak.localmeshai.ai.RuntimeExecutionPolicy.detectPerformanceCoreCount()
                                        }
                                        val resolvedAutoThreads = remember(context, settingsData.cpuThreadsOverride) {
                                            com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolve(context).cpuThreads
                                        }
                                        val configuredOverride = settingsData.cpuThreadsOverride
                                        val configuredBatch = settingsData.cpuBatchThreadsOverride
                                        val isAutoMode = configuredOverride <= 0 && configuredBatch <= 0
                                        val displayedThreads = (if (configuredOverride <= 0) resolvedAutoThreads else configuredOverride).coerceIn(1, maxCores)
                                        val displayedBatch = (if (configuredBatch <= 0) displayedThreads else configuredBatch).coerceIn(1, maxCores)
                                        val modeLabel = when {
                                            isAutoMode -> "${displayedThreads}T (Auto · $perfCores perf)"
                                            displayedBatch != displayedThreads -> "${displayedThreads}C/${displayedBatch}T"
                                            else -> "$displayedThreads thread${if (displayedThreads == 1) "" else "s"}"
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Active thread target",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = modeLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.primary
                                            )
                                        }

                                        if (maxCores > 1) {
                                            AuroraGlassSlider(
                                                value = displayedThreads.toFloat(),
                                                onValueChange = { raw ->
                                                    val snapped = kotlin.math.round(raw).toInt().coerceIn(1, maxCores)
                                                    if (snapped != settingsData.cpuThreadsOverride) {
                                                        appSettings.updateSettings { it.copy(cpuThreadsOverride = snapped) }
                                                    }
                                                },
                                                valueRange = 1f..maxCores.toFloat(),
                                                hazeState = hazeState,
                                                contentDescription = "CPU Threads",
                                                stateText = modeLabel
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text("1", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                                Text("$maxCores cores", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                            }
                                        }

                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            val activeBatch = settingsData.cpuBatchThreadsOverride
                                            val chips = buildList {
                                                add(Triple("Auto (Default)", 0, 0))
                                                if (maxCores >= 4) add(Triple("4C/4T", 4, 4))
                                                if (maxCores >= 8) add(Triple("4C/8T", 4, 8))
                                                if (maxCores >= 6) add(Triple("6C/6T", 6, 6))
                                                if (maxCores >= 8) add(Triple("8C/8T", 8, 8))
                                            }
                                            chips.forEach { (label, dec, bat) ->
                                                FilterChip(
                                                    selected = configuredOverride == dec && activeBatch == bat,
                                                    onClick = {
                                                        appSettings.updateSettings {
                                                            it.copy(
                                                                cpuThreadsOverride = dec,
                                                                cpuBatchThreadsOverride = bat
                                                            )
                                                        }
                                                    },
                                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                                    shape = RoundedCornerShape(12.dp),
                                                    colors = FilterChipDefaults.filterChipColors(
                                                        selectedContainerColor = colors.primary.copy(alpha = 0.28f),
                                                        selectedLabelColor = Color.White,
                                                        containerColor = colors.surfaceContainerLow,
                                                        labelColor = colors.onSurfaceVariant
                                                    )
                                                )
                                            }
                                        }

                                        Text(
                                            text = "Auto uses Solus's default dynamic core/thread policy. Switch presets (like 4C/4T, 4C/8T, or 8C/8T) right here or from the top telemetry bar to tune decode vs. prompt speed on your SoC.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                                        )
                                    }

                                    SettingsCategory(title = "Runtime Speed Tuner", hazeState = hazeState) {
                                        val selectedTextPath by mainViewModel.selectedTextModelPath.collectAsState()
                                        val selectedVisionPath by mainViewModel.selectedVisionModelPath.collectAsState()
                                        val tuningPath = selectedTextPath ?: selectedVisionPath
                                        val tuningModel = mainViewModel.availableModels.firstOrNull { it.localPath == tuningPath || it.id == tuningPath }
                                        val canTuneSpeed = com.shounak.localmeshai.ai.RuntimeSpeedTuner.supports(tuningModel)
                                        LiquidGlassButton(
                                            hazeState = hazeState,
                                            enabled = !tuningSpeed && canTuneSpeed,
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = {
                                                val model = tuningModel ?: return@LiquidGlassButton
                                                tuningSpeed = true
                                                speedStatus = "Starting speed measurements…"
                                                speedScope.launch {
                                                    try {
                                                        speedStatus = com.shounak.localmeshai.ai.RuntimeSpeedTuner.run(context, model) { message ->
                                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { speedStatus = message }
                                                        } + " Reload the model to apply."
                                                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                                    catch (_: OutOfMemoryError) { speedStatus = "Not enough memory to tune this model. Lower context size." }
                                                    catch (failure: Exception) { speedStatus = failure.message ?: "Speed tuning failed" }
                                                    finally { tuningSpeed = false }
                                                }
                                            }
                                        ) { Text(if (tuningSpeed) "Tuning…" else "Tune speed") }
                                        Text(
                                            "Temporarily releases active runtime. Tests 2, 4 and 6 CPU threads when memory allows. LiteRT GPU must pass matching-output probes before Auto uses it.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant
                                        )
                                        if (!canTuneSpeed) {
                                            Text(
                                                tuningModel?.loadRestriction?.reason ?: "Select a downloaded GGUF or LiteRT-LM model to tune speed.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onSurfaceVariant
                                            )
                                        }
                                        speedStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary) }
                                    }
                                }

                                SettingsSubMenu.PROVIDERS -> {
                                    SettingsCategory(title = "Hugging Face Access Token", hazeState = hazeState) {
                                        OutlinedTextField(
                                            value = hfTokenDraft,
                                            onValueChange = { hfTokenDraft = it },
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                            label = { Text("Hugging Face Read Token") },
                                            leadingIcon = { Icon(AppIcons.Lock, contentDescription = null) },
                                            trailingIcon = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (hfTokenDraft.isNotEmpty()) {
                                                        IconButton(onClick = { hfTokenDraft = ""; showLastChar = false }) {
                                                            Icon(AppIcons.Close, contentDescription = "Clear token", tint = colors.onSurfaceVariant)
                                                        }
                                                    }
                                                    IconButton(onClick = { isTokenVisible = !isTokenVisible }) {
                                                        Icon(
                                                            imageVector = if (isTokenVisible) AppIcons.VisibilityOff else AppIcons.Visibility,
                                                            contentDescription = if (isTokenVisible) "Hide token" else "Show token",
                                                            tint = if (isTokenVisible) colors.primary else colors.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            },
                                            visualTransformation = if (isTokenVisible) VisualTransformation.None else LastCharPasswordVisualTransformation(showLastChar = showLastChar),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedContainerColor = colors.surfaceContainerLow,
                                                unfocusedContainerColor = colors.surfaceContainerLow,
                                                focusedBorderColor = colors.primary,
                                                unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.65f)
                                            )
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            LiquidGlassButton(
                                                onClick = {
                                                    try {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HF_TOKEN_TUTORIAL_URL)))
                                                    } catch (_: Throwable) {
                                                        Toast.makeText(context, "No browser found to open link", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                hazeState = hazeState,
                                                modifier = Modifier.weight(1.2f).height(42.dp).border(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f)
                                            ) {
                                                Icon(AppIcons.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("How to create token", maxLines = 1, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                            }

                                            val saveEnabled = hfTokenDraft.trim() != settingsData.huggingFaceToken
                                            LiquidGlassButton(
                                                onClick = {
                                                    runCatching { mainViewModel.setHuggingFaceToken(hfTokenDraft.trim()) }
                                                        .onFailure { Toast.makeText(context, "Could not save token.", Toast.LENGTH_LONG).show() }
                                                },
                                                enabled = saveEnabled,
                                                hazeState = hazeState,
                                                modifier = Modifier.weight(1f).height(42.dp).border(1.dp, if (saveEnabled) colors.primary.copy(alpha = 0.60f) else colors.outlineVariant.copy(alpha = 0.30f), RoundedCornerShape(12.dp)),
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = if (saveEnabled) colors.primary.copy(alpha = 0.25f) else colors.surfaceContainerHighest.copy(alpha = 0.20f)
                                            ) {
                                                Icon(AppIcons.Save, contentDescription = null, modifier = Modifier.size(16.dp), tint = if (saveEnabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.5f))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Save Token", maxLines = 1, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = if (saveEnabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.5f))
                                            }
                                        }
                                    }
                                    WorkspaceLocalApiServerSection(hazeState = hazeState)
                                }

                                SettingsSubMenu.MODEL_PROFILES -> {
                                    WorkspaceProfilesSection(models = mainViewModel.availableModels.toList(), hazeState = hazeState)
                                }

                                SettingsSubMenu.STORAGE -> {
                                    val downloadedForSummary = mainViewModel.availableModels.filter {
                                        it.localPath != null &&
                                            (it.status == com.shounak.localmeshai.models.ModelStatus.Available ||
                                                it.status == com.shounak.localmeshai.models.ModelStatus.Blocked ||
                                                it.status == com.shounak.localmeshai.models.ModelStatus.Failed)
                                    }
                                    com.shounak.localmeshai.ui.components.StorageSummaryCard(downloadedModels = downloadedForSummary, hazeState = hazeState)
                                    com.shounak.localmeshai.ui.components.DeviceHardwareCard(hazeState = hazeState)
                                    WorkspaceStorageSection(hazeState = hazeState)
                                }

                                SettingsSubMenu.BACKUP -> {
                                    WorkspaceBackupSection(hazeState = hazeState)
                                }

                                SettingsSubMenu.PRIVACY -> {
                                    SettingsCategory(title = "100% On-Device AI Architecture", hazeState = hazeState) {
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = colors.surfaceContainerLow,
                                            border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.40f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Icon(AppIcons.Shield, contentDescription = null, tint = colors.primary, modifier = Modifier.size(24.dp))
                                                    Text("Zero Cloud Processing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.onSurface)
                                                }
                                                Text(
                                                    "All text generation, vision analysis, memory queries, and RAG document embeddings execute 100% locally on your phone hardware. No model inputs or outputs are ever transmitted to any remote cloud server.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = colors.surfaceContainerLow,
                                            border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.40f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Icon(AppIcons.Lock, contentDescription = null, tint = colors.primary, modifier = Modifier.size(24.dp))
                                                    Text("Isolated Local Sandboxing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.onSurface)
                                                }
                                                Text(
                                                    "All conversations, attachments, long-term memories, and API keys are stored in encrypted private application sandbox storage and never shared with other applications.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = colors.surfaceContainerLow,
                                            border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.40f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Icon(AppIcons.WifiOff, contentDescription = null, tint = colors.primary, modifier = Modifier.size(24.dp))
                                                    Text("True Offline Freedom", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.onSurface)
                                                }
                                                Text(
                                                    "Solus functions completely without an internet connection or phone signal once models are downloaded. Airplane mode is fully supported.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                                                )
                                            }
                                        }
                                    }
                                }

                                SettingsSubMenu.TROUBLESHOOTING -> {
                                    SettingsCategory(title = "Diagnostics & Crash Reports", hazeState = hazeState) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassEffect(
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(20.dp),
                                                    blurRadius = 24.dp,
                                                    tintColor = colors.surfaceContainerHigh.copy(alpha = 0.55f),
                                                    borderAlpha = 0.35f
                                                )
                                                .padding(18.dp)
                                        ) {
                                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(46.dp)
                                                            .clip(RoundedCornerShape(14.dp))
                                                            .background(
                                                                if (crashReports.isEmpty()) colors.primary.copy(alpha = 0.14f)
                                                                else colors.error.copy(alpha = 0.16f)
                                                            )
                                                            .border(
                                                                1.dp,
                                                                if (crashReports.isEmpty()) colors.primary.copy(alpha = 0.40f)
                                                                else colors.error.copy(alpha = 0.40f),
                                                                RoundedCornerShape(14.dp)
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = if (crashReports.isEmpty()) AppIcons.CheckCircle else AppIcons.Bug,
                                                            contentDescription = null,
                                                            tint = if (crashReports.isEmpty()) colors.primary else colors.error,
                                                            modifier = Modifier.size(24.dp)
                                                        )
                                                    }
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                                    ) {
                                                        Text(
                                                            text = if (crashReports.isEmpty()) "All systems operational ✓" else "${crashReports.size} crash report(s) saved",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = colors.onSurface
                                                        )
                                                        Text(
                                                            text = if (crashReports.isEmpty()) "No crashes recorded. Engine runtimes are stable." else "Latest crash: ${crashReports.first().formattedDate}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = colors.onSurfaceVariant
                                                        )
                                                    }
                                                }

                                                HorizontalDivider(
                                                    color = colors.outlineVariant.copy(alpha = 0.25f),
                                                    thickness = 0.8.dp
                                                )

                                                val latestReportableCrash = crashReports.firstOrNull { report ->
                                                    com.shounak.localmeshai.utils.ErrorClassifier.explainCrashReport(report.title, report.details).isReportableBug
                                                }
                                                if (crashReports.isNotEmpty()) {
                                                    if (latestReportableCrash != null) {
                                                        LiquidGlassButton(
                                                            onClick = {
                                                                CrashReportManager.sendToGitHub(context, latestReportableCrash.details, latestReportableCrash.title)
                                                            },
                                                            hazeState = hazeState,
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .height(44.dp)
                                                                .border(1.dp, colors.error.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                                                            shape = RoundedCornerShape(12.dp),
                                                            tintColor = colors.error.copy(alpha = 0.22f)
                                                        ) {
                                                            Icon(AppIcons.Bug, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.error)
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Text(
                                                                "Send Latest Crash to Repo",
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = colors.error
                                                            )
                                                        }
                                                    }

                                                    LiquidGlassButton(
                                                        onClick = { showCrashDialog = true },
                                                        hazeState = hazeState,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(44.dp)
                                                            .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                                                        shape = RoundedCornerShape(12.dp),
                                                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f)
                                                    ) {
                                                        Icon(AppIcons.Visibility, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                            "View Saved Crash Reports (${crashReports.size})",
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.Medium,
                                                            color = colors.onSurfaceVariant
                                                        )
                                                    }
                                                } else {
                                                    LiquidGlassButton(
                                                        onClick = {
                                                            CrashReportManager.openNewIssue(
                                                                context,
                                                                title = "[Report / Feedback] Solus Issue",
                                                                body = "### Description\n(Describe your issue or feedback here)\n\n### Complete Device Specifications\n${DeviceUtils.formatFullDeviceDiagnostics(context)}"
                                                            )
                                                        },
                                                        hazeState = hazeState,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(44.dp)
                                                            .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                                                        shape = RoundedCornerShape(12.dp),
                                                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f)
                                                    ) {
                                                        Icon(com.shounak.localmeshai.ui.components.AppIcons.OpenExternal, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                            "Report Bug / Issue to Repo",
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.Medium,
                                                            color = colors.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                SettingsSubMenu.ABOUT -> {
                                    val updateState by mainViewModel.updateState.collectAsState()
                                    val updateDownloadStatus by mainViewModel.updateDownloadStatus.collectAsState()
                                    val isCheckingForUpdates by mainViewModel.isCheckingForUpdates.collectAsState()

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        // Hero Branding Header: Centered Logo + App Name + Tagline
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(76.dp)
                                                    .glassEffect(
                                                        hazeState = hazeState,
                                                        shape = CircleShape,
                                                        blurRadius = 24.dp,
                                                        tintColor = colors.surfaceContainerHigh.copy(alpha = 0.50f),
                                                        borderAlpha = 0.40f
                                                    )
                                                    .border(
                                                        1.2.dp,
                                                        colors.outlineVariant.copy(alpha = 0.45f),
                                                        CircleShape
                                                    )
                                                    .clip(CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Image(
                                                    painter = painterResource(id = R.drawable.splash_logo),
                                                    contentDescription = "Solus Logo",
                                                    modifier = Modifier
                                                        .size(54.dp)
                                                        .clip(CircleShape)
                                                )
                                            }

                                            Text(
                                                text = "Private AI on your phone.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                                            )
                                        }

                                        // Card 1: Version & Build
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassEffect(
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(20.dp),
                                                    blurRadius = 20.dp,
                                                    tintColor = colors.surfaceContainer.copy(alpha = 0.52f),
                                                    borderAlpha = 0.35f
                                                ),
                                            shape = RoundedCornerShape(20.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "Version",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = colors.onSurface
                                                    )
                                                    Text(
                                                        text = "${BuildConfig.VERSION_NAME} (Android)",
                                                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                                        fontWeight = FontWeight.Medium,
                                                        color = colors.onSurfaceVariant
                                                    )
                                                }
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "Build",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = colors.onSurface
                                                    )
                                                    Text(
                                                        text = if (BuildConfig.DEBUG) "Debug build" else "Release build",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = colors.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }

                                        // Card 2: Discovery & Information
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassEffect(
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(20.dp),
                                                    blurRadius = 20.dp,
                                                    tintColor = colors.surfaceContainer.copy(alpha = 0.52f),
                                                    borderAlpha = 0.35f
                                                ),
                                            shape = RoundedCornerShape(20.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                AboutRowAction(
                                                    icon = AppIcons.AutoAwesome,
                                                    title = "What is new",
                                                    onClick = {
                                                        activeAboutDialog = Triple(
                                                            "What is New in Solus v7.27.1",
                                                            "• Skills, MCP and connected hardware: Install SKILL.md skills, connect MCP servers and use USB or Bluetooth LE devices, with permission prompts for sensitive tools. These tools run only when Tool calling is on.\n\n" +
                                                            "• Starter profiles: Pick a category and a profile on the welcome screen to start with a matching set of tools, skills and MCP servers.\n\n" +
                                                            "• Skill and memory proposals: An optional setting, off by default, lets the model suggest saving a skill or a memory. Nothing is saved unless you allow it.\n\n" +
                                                            "• Background reply notifications: Solus notifies you when a reply finishes or fails while the app is in the background; tap to open that chat.\n\n" +
                                                            "• Tool calling is now the master switch: With it off, no tool runs, including web search and MCP. Control tokens are hidden, and a stalled reply ends with an error instead of generating forever.\n\n" +
                                                            "• Image models: Bonsai Image models load as image models, a selected image model no longer falls back to MiniT2I, non-MiniT2I ONNX models show a clear message, and failures report more detail.\n\n" +
                                                            "• Interface fixes: Update and welcome dialogs stay inside the system bars, Back goes up one level in Add Model, chats with an unsent draft show a pencil, and model weight files no longer show Open.",
                                                            null
                                                        )
                                                    }
                                                )
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                AboutRowAction(
                                                    icon = AppIcons.Article,
                                                    title = "Licenses",
                                                    onClick = {
                                                        activeAboutDialog = Triple(
                                                            "Open Source Licenses",
                                                            "Solus is free open-source software licensed under the Apache License, Version 2.0.\n\n" +
                                                            "Key Open Source Components:\n" +
                                                            "• llama.cpp — MIT License (Georgi Gerganov)\n" +
                                                            "• LiteRT-LM & MediaPipe — Apache 2.0 (Google LLC)\n" +
                                                            "• Jetpack Compose & AndroidX — Apache 2.0 (Google LLC)\n" +
                                                            "• Haze & LiquidGlass — Chris Banes / Solus Project\n" +
                                                            "• ONNX Runtime — MIT License (Microsoft Corp)\n" +
                                                            "• Kotlin & Coroutines — Apache 2.0 (JetBrains)",
                                                            null
                                                        )
                                                    }
                                                )
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                AboutRowAction(
                                                    icon = AppIcons.Language,
                                                    title = "Website",
                                                    subtitle = "Opens github.com/ShounakPatra/Solus in your browser",
                                                    onClick = {
                                                        try {
                                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdateManager.GITHUB_REPO_URL)))
                                                        } catch (_: Throwable) {
                                                            Toast.makeText(context, "No browser found to open link", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                )
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                AboutRowAction(
                                                    icon = AppIcons.Code,
                                                    title = "Source code",
                                                    subtitle = "Opens github.com in your browser",
                                                    onClick = {
                                                        try {
                                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdateManager.GITHUB_REPO_URL)))
                                                        } catch (_: Throwable) {
                                                            Toast.makeText(context, "No browser found to open link", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                )
                                            }
                                        }

                                        // Section: OTHER WORKS
                                        Text(
                                            text = "OTHER WORKS BY SHOUNAK",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                letterSpacing = 1.2.sp
                                            ),
                                            color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                                            modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 0.dp)
                                        )

                                        // Card: Other Works (Hugging Face)
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassEffect(
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(20.dp),
                                                    blurRadius = 20.dp,
                                                    tintColor = colors.surfaceContainer.copy(alpha = 0.52f),
                                                    borderAlpha = 0.35f
                                                ),
                                            shape = RoundedCornerShape(20.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                AboutRowAction(
                                                    icon = AppIcons.Psychology,
                                                    title = "Llama-3.1-8B-Refined-Codex-5.5",
                                                    subtitle = "Fine-tuned coding & reasoning LLM on Hugging Face",
                                                    onClick = {
                                                        try {
                                                            context.startActivity(
                                                                Intent(
                                                                    Intent.ACTION_VIEW,
                                                                    Uri.parse("https://huggingface.co/shounakpatra/Llama-3.1-8B-Refined-Codex-5.5")
                                                                )
                                                            )
                                                        } catch (_: Throwable) {
                                                            Toast.makeText(context, "No browser found to open link", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                )
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                AboutRowAction(
                                                    icon = AppIcons.SmartToy,
                                                    title = "Hugging Face Profile",
                                                    subtitle = "Explore models & datasets at huggingface.co/shounakpatra",
                                                    onClick = {
                                                        try {
                                                            context.startActivity(
                                                                Intent(
                                                                    Intent.ACTION_VIEW,
                                                                    Uri.parse("https://huggingface.co/shounakpatra")
                                                                )
                                                            )
                                                        } catch (_: Throwable) {
                                                            Toast.makeText(context, "No browser found to open link", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                )
                                            }
                                        }

                                        // Section: CONTACT
                                        Text(
                                            text = "CONTACT",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                letterSpacing = 1.2.sp
                                            ),
                                            color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                                            modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 0.dp)
                                        )

                                        // Card 3: Contact & Legal
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassEffect(
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(20.dp),
                                                    blurRadius = 20.dp,
                                                    tintColor = colors.surfaceContainer.copy(alpha = 0.52f),
                                                    borderAlpha = 0.35f
                                                ),
                                            shape = RoundedCornerShape(20.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                run {
                                                    val xInteraction = remember { MutableInteractionSource() }
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .liquidGlassTap(
                                                                interactionSource = xInteraction,
                                                                shape = RoundedCornerShape(14.dp),
                                                                pressedScale = 0.97f,
                                                                sheenAlpha = 0.09f
                                                            )
                                                            .clickable(
                                                                interactionSource = xInteraction,
                                                                indication = null,
                                                                onClick = {
                                                                    try {
                                                                        context.startActivity(
                                                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://x.com/shounakpatra"))
                                                                        )
                                                                    } catch (_: Exception) {
                                                                        Toast.makeText(context, "No app found to open X", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                }
                                                            )
                                                            .padding(horizontal = 16.dp, vertical = 13.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(40.dp)
                                                                .clip(CircleShape)
                                                                .background(colors.onSurface.copy(alpha = 0.08f))
                                                                .border(
                                                                    0.9.dp,
                                                                    colors.outlineVariant.copy(alpha = 0.45f),
                                                                    CircleShape
                                                                ),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Canvas(modifier = Modifier.size(19.dp)) {
                                                                val sx = size.width / 24f
                                                                val sy = size.height / 24f
                                                                val xPath = androidx.compose.ui.graphics.Path().apply {
                                                                    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                                                                    // Outer silhouette
                                                                    moveTo(18.244f * sx, 2.25f * sy)
                                                                    lineTo(21.552f * sx, 2.25f * sy)
                                                                    lineTo(14.325f * sx, 10.51f * sy)
                                                                    lineTo(22.827f * sx, 21.75f * sy)
                                                                    lineTo(16.170f * sx, 21.75f * sy)
                                                                    lineTo(10.956f * sx, 14.933f * sy)
                                                                    lineTo(4.990f * sx, 21.75f * sy)
                                                                    lineTo(1.680f * sx, 21.75f * sy)
                                                                    lineTo(9.410f * sx, 12.915f * sy)
                                                                    lineTo(1.254f * sx, 2.25f * sy)
                                                                    lineTo(8.080f * sx, 2.25f * sy)
                                                                    lineTo(12.793f * sx, 8.481f * sy)
                                                                    close()
                                                                    // Inner hollow bar cutout
                                                                    moveTo(17.083f * sx, 19.77f * sy)
                                                                    lineTo(18.916f * sx, 19.77f * sy)
                                                                    lineTo(7.084f * sx, 4.126f * sy)
                                                                    lineTo(5.117f * sx, 4.126f * sy)
                                                                    close()
                                                                }
                                                                drawPath(path = xPath, color = colors.onSurface)
                                                            }
                                                        }
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = "Made by Shounak Patra",
                                                                style = MaterialTheme.typography.bodyLarge,
                                                                fontWeight = FontWeight.Medium,
                                                                color = colors.onSurface
                                                            )
                                                            Text(
                                                                text = "@shounakpatra on X",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = colors.onSurfaceVariant.copy(alpha = 0.78f)
                                                            )
                                                        }
                                                        Icon(
                                                            imageVector = AppIcons.ChevronRight,
                                                            contentDescription = null,
                                                            tint = colors.onSurfaceVariant.copy(alpha = 0.55f),
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                val telegramInteraction = remember { MutableInteractionSource() }
                                                Surface(
                                                    color = Color.Transparent,
                                                    shape = RoundedCornerShape(14.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .defaultMinSize(minHeight = 64.dp)
                                                            .liquidGlassTap(
                                                                interactionSource = telegramInteraction,
                                                                shape = RoundedCornerShape(14.dp),
                                                                pressedScale = 0.97f,
                                                                sheenAlpha = 0.09f
                                                            )
                                                            .clickable(
                                                                interactionSource = telegramInteraction,
                                                                indication = null,
                                                                onClick = {
                                                                    try {
                                                                        context.startActivity(
                                                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/shounakpatra"))
                                                                        )
                                                                    } catch (_: Exception) {
                                                                        Toast.makeText(context, "No app found to open Telegram", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                }
                                                            )
                                                            .padding(horizontal = 16.dp, vertical = 13.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(40.dp)
                                                                .clip(CircleShape)
                                                                .background(Color(0xFF29B6F6).copy(alpha = 0.16f))
                                                                .border(
                                                                    0.9.dp,
                                                                    Color(0xFF29B6F6).copy(alpha = 0.42f),
                                                                    CircleShape
                                                                ),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Canvas(modifier = Modifier.size(21.dp)) {
                                                                val sx = size.width / 24f
                                                                val sy = size.height / 24f
                                                                val tgPath = androidx.compose.ui.graphics.Path().apply {
                                                                    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                                                                    moveTo(21.93f * sx, 4.18f * sy)
                                                                    cubicTo(22.15f * sx, 3.24f * sy, 21.25f * sx, 2.52f * sy, 20.36f * sx, 2.86f * sy)
                                                                    lineTo(2.42f * sx, 9.77f * sy)
                                                                    cubicTo(1.50f * sx, 10.12f * sy, 1.54f * sx, 11.44f * sy, 2.48f * sx, 11.73f * sy)
                                                                    lineTo(7.10f * sx, 13.17f * sy)
                                                                    lineTo(17.75f * sx, 6.46f * sy)
                                                                    cubicTo(18.25f * sx, 6.14f * sy, 18.71f * sx, 6.31f * sy, 18.33f * sx, 6.65f * sy)
                                                                    lineTo(9.71f * sx, 14.43f * sy)
                                                                    lineTo(9.39f * sx, 19.11f * sy)
                                                                    cubicTo(9.86f * sx, 19.11f * sy, 10.07f * sx, 18.90f * sy, 10.33f * sx, 18.64f * sy)
                                                                    lineTo(12.58f * sx, 16.45f * sy)
                                                                    lineTo(17.27f * sx, 19.91f * sy)
                                                                    cubicTo(18.14f * sx, 20.39f * sy, 18.76f * sx, 20.14f * sy, 18.97f * sx, 19.11f * sy)
                                                                    lineTo(21.93f * sx, 4.18f * sy)
                                                                    close()
                                                                }
                                                                drawPath(path = tgPath, color = Color(0xFF29B6F6))
                                                            }
                                                        }
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = "Telegram",
                                                                style = MaterialTheme.typography.bodyLarge,
                                                                fontWeight = FontWeight.Medium,
                                                                color = colors.onSurface
                                                            )
                                                            Text(
                                                                text = "t.me/shounakpatra",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = colors.onSurfaceVariant.copy(alpha = 0.78f)
                                                            )
                                                        }
                                                        Icon(
                                                            imageVector = AppIcons.ChevronRight,
                                                            contentDescription = null,
                                                            tint = colors.onSurfaceVariant.copy(alpha = 0.55f),
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                AboutRowAction(
                                                    icon = AppIcons.Shield,
                                                    title = "Privacy policy",
                                                    subtitle = "100% on-device & private: no data leaves device",
                                                    onClick = {
                                                        activeAboutDialog = Triple(
                                                            "Privacy Policy",
                                                            "Solus is built with a zero-telemetry, 100% offline-first architecture:\n\n" +
                                                            "• Local Processing: All AI inference, neural embeddings, document indexing, and speech synthesis occur strictly on your physical device hardware.\n\n" +
                                                            "• Zero Data Collection: We do not collect, transmit, or monetize your chats, prompts, documents, or personal data.\n\n" +
                                                            "• No External Trackers: Solus contains zero third-party telemetry, ad frameworks, or tracking SDKs.\n\n" +
                                                            "• Diagnostic Reports: Crash logs are created only upon application errors and are never sent automatically — they are only submitted when you explicitly tap 'Send to Repo'.",
                                                            "https://shounakpatra.github.io/Solus/privacy-policy.html"
                                                        )
                                                    }
                                                )
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)
                                                AboutRowAction(
                                                    icon = AppIcons.Gavel,
                                                    title = "Terms of use",
                                                    subtitle = "Apache 2.0 Open Source License",
                                                    onClick = {
                                                        activeAboutDialog = Triple(
                                                            "Terms of Use",
                                                            "Licensed under the Apache License, Version 2.0 (the \"License\"); you may not use this file except in compliance with the License.\n\n" +
                                                            "Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an \"AS IS\" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.\n\n" +
                                                            "See the License for the specific language governing permissions and limitations under the License.",
                                                            null
                                                        )
                                                    }
                                                )
                                            }
                                        }

                                        // Section: UPDATES
                                        Text(
                                            text = "UPDATES",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                letterSpacing = 1.2.sp
                                            ),
                                            color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                                            modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 0.dp)
                                        )

                                        // Card 4: Updates & Settings
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassEffect(
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(20.dp),
                                                    blurRadius = 20.dp,
                                                    tintColor = colors.surfaceContainer.copy(alpha = 0.52f),
                                                    borderAlpha = 0.35f
                                                ),
                                            shape = RoundedCornerShape(20.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                SettingsSwitchRow(
                                                    title = "Automatic Check for Updates",
                                                    subtitle = "Check for newer GitHub releases in background and remind once every 3 days if not updated",
                                                    checked = settingsData.autoCheckUpdates,
                                                    onCheckedChange = { isEnabled ->
                                                        appSettings.updateSettings { it.copy(autoCheckUpdates = isEnabled) }
                                                        if (isEnabled) {
                                                            AppUpdateManager.scheduleBackgroundUpdateCheck(context, force = true)
                                                            mainViewModel.checkForUpdates(silent = true)
                                                        } else {
                                                            AppUpdateManager.cancelBackgroundUpdateCheck(context)
                                                            AppUpdateManager.cancelUpdateNotification(context)
                                                        }
                                                    }
                                                )

                                                LiquidGlassButton(
                                                    onClick = { mainViewModel.checkForUpdates(silent = false, openDialog = true) },
                                                    enabled = !isCheckingForUpdates,
                                                    hazeState = hazeState,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(44.dp)
                                                        .border(1.dp, colors.primary.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                                                    shape = RoundedCornerShape(12.dp),
                                                    tintColor = colors.primary.copy(alpha = 0.20f)
                                                ) {
                                                    if (isCheckingForUpdates) {
                                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text("Checking for updates…", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                                                    } else {
                                                        Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text("Check for Updates Now", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
                                                    }
                                                }

                                                // Update state banner
                                                when (val result = updateState) {
                                                    is AppUpdateManager.UpdateCheckResult.UpdateAvailable -> {
                                                        Surface(
                                                            shape = RoundedCornerShape(14.dp),
                                                            color = colors.primary.copy(alpha = 0.12f),
                                                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.40f)),
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                                val formattedNotes = remember(result.updateInfo.releaseNotes) {
                                                                    AppUpdateManager.formatReleaseNotes(result.updateInfo.releaseNotes)
                                                                }
                                                                Text("Update Available: v${result.updateInfo.latestVersion}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.primary)
                                                                if (formattedNotes.isNotBlank()) {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .fillMaxWidth()
                                                                            .heightIn(min = 48.dp, max = 140.dp)
                                                                            .verticalScroll(rememberScrollState())
                                                                    ) {
                                                                        Text(
                                                                            text = formattedNotes,
                                                                            style = MaterialTheme.typography.bodySmall,
                                                                            color = colors.onSurfaceVariant
                                                                        )
                                                                    }
                                                                }
                                                                LiquidGlassButton(
                                                                    onClick = { mainViewModel.openUpdateDialog() },
                                                                    hazeState = hazeState,
                                                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp),
                                                                    shape = RoundedCornerShape(10.dp),
                                                                    tintColor = colors.primary.copy(alpha = 0.24f),
                                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                                                ) {
                                                                    Icon(AppIcons.Article, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                                                                    Spacer(modifier = Modifier.width(6.dp))
                                                                    Text("View Release Notes", color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                                }
                                                                Row(
                                                                    modifier = Modifier.fillMaxWidth(),
                                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                                ) {
                                                                    LiquidGlassButton(
                                                                        onClick = {
                                                                            val url = result.updateInfo.downloadUrl ?: result.updateInfo.htmlUrl
                                                                            try {
                                                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                                                            } catch (_: Throwable) {
                                                                                Toast.makeText(context, "No browser found to open link", Toast.LENGTH_SHORT).show()
                                                                            }
                                                                        },
                                                                        hazeState = hazeState,
                                                                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp),
                                                                        shape = RoundedCornerShape(10.dp),
                                                                        tintColor = colors.primary.copy(alpha = 0.35f),
                                                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                                                                    ) {
                                                                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                                        Spacer(modifier = Modifier.width(6.dp))
                                                                        Text("Download", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                                    }
                                                                    LiquidGlassButton(
                                                                        onClick = { mainViewModel.dismissUpdateState() },
                                                                        hazeState = hazeState,
                                                                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                                                        shape = RoundedCornerShape(10.dp),
                                                                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                                                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                                                                    ) {
                                                                        Text("Dismiss", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    is AppUpdateManager.UpdateCheckResult.UpToDate -> {
                                                        Text("✓ Solus is up to date (${result.currentVersion})", style = MaterialTheme.typography.bodySmall, color = colors.primary)
                                                    }
                                                    is AppUpdateManager.UpdateCheckResult.Error -> {
                                                        Text("Update check failed: ${result.message}", style = MaterialTheme.typography.bodySmall, color = colors.error)
                                                    }
                                                    null -> {}
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(36.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val showUpdateDialogInSettings by mainViewModel.showUpdateDialog.collectAsState()
    val updateStateInSettings by mainViewModel.updateState.collectAsState()
    val updateDownloadStatusInSettings by mainViewModel.updateDownloadStatus.collectAsState()
    if (showUpdateDialogInSettings) {
        val available = updateStateInSettings as? AppUpdateManager.UpdateCheckResult.UpdateAvailable
        available?.updateInfo?.let { info ->
            com.shounak.localmeshai.ui.components.UpdateAvailableDialog(
                updateInfo = info,
                downloadStatus = updateDownloadStatusInSettings,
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
}
}
}

@Composable
fun SettingsGroupCard(
    title: String,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val cardShape = RoundedCornerShape(20.dp)
    val cardTint = colors.surfaceContainer.copy(alpha = 0.52f)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                letterSpacing = 1.2.sp
            ),
            color = colors.onSurfaceVariant.copy(alpha = 0.75f),
            modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp)
        )

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = cardShape,
                    blurRadius = 20.dp,
                    tintColor = cardTint,
                    borderAlpha = 0.35f
                ),
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
fun SettingsNavRow(
    title: String,
    subtitle: String? = null,
    trailingValue: String? = null,
    icon: ImageVector,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassTap(
                interactionSource = interactionSource,
                shape = RoundedCornerShape(14.dp),
                pressedScale = 0.97f,
                sheenAlpha = 0.08f
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = iconTint.copy(alpha = 0.12f),
            border = BorderStroke(0.8.dp, iconTint.copy(alpha = 0.25f)),
            modifier = Modifier.size(38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                ),
                color = colors.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (!trailingValue.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = trailingValue,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = colors.onSurfaceVariant.copy(alpha = 0.75f)
            )
        }

        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun SettingsCategory(
    title: String,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val cardShape = RoundedCornerShape(20.dp)
    val cardTint = colors.surfaceContainer.copy(alpha = 0.52f)

    val cleanTitle = remember(title) {
        title.replace(Regex("^[\\p{So}\\p{Sk}\\p{Sm}\\p{Sc}\\p{Emoji}\\s]+"), "").trim().uppercase()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (cleanTitle.isNotBlank()) {
            Text(
                text = cleanTitle,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    letterSpacing = 1.2.sp
                ),
                color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp)
            )
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = cardShape,
                    blurRadius = 20.dp,
                    tintColor = cardTint,
                    borderAlpha = 0.35f
                ),
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassTap(
                interactionSource = interactionSource,
                shape = RoundedCornerShape(12.dp),
                pressedScale = 0.98f,
                sheenAlpha = 0.06f
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant.copy(alpha = 0.82f))
        }
        SettingsSwitch(checked, onCheckedChange, enabled)
    }
}

@Composable
internal fun SettingsSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = colors.primary,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = colors.onSurfaceVariant.copy(alpha = 0.7f),
            uncheckedTrackColor = colors.surfaceContainerHighest.copy(alpha = 0.40f),
            uncheckedBorderColor = colors.outlineVariant.copy(alpha = 0.50f)
        )
    )
}

private class LastCharPasswordVisualTransformation(
    private val showLastChar: Boolean,
    private val maskChar: Char = '•'
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.isEmpty()) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val transformedText = if (showLastChar) {
            if (text.length > 1) {
                maskChar.toString().repeat(text.length - 1) + text.last()
            } else {
                text.text
            }
        } else {
            maskChar.toString().repeat(text.length)
        }
        return TransformedText(AnnotatedString(transformedText), OffsetMapping.Identity)
    }
}

@Composable
private fun CrashReportsDialog(
    reports: List<CrashReport>,
    onDismissRequest: () -> Unit,
    onDeleteReport: (CrashReport) -> Unit,
    onClearReports: () -> Unit,
    onSendReport: (CrashReport) -> Unit,
    hazeState: HazeState
) {
    val context = LocalContext.current
    var selectedReport by remember { mutableStateOf(reports.firstOrNull()) }
    LaunchedEffect(reports) {
        if (selectedReport !in reports) {
            selectedReport = reports.firstOrNull()
        }
    }
    val activeReport = selectedReport?.takeIf { it in reports } ?: reports.firstOrNull()
    val colors = MaterialTheme.colorScheme

    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.85f)
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(24.dp),
                    blurRadius = 24.dp,
                    tintColor = colors.surfaceContainerHigh,
                    borderAlpha = 0.40f
                ),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(AppIcons.Bug, contentDescription = null, tint = colors.error)
                        Text(
                            "Crash Reports (${reports.size})",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LiquidGlassButton(
                        onClick = onDismissRequest,
                        hazeState = hazeState,
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(18.dp),
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            AppIcons.Close,
                            contentDescription = "Close",
                            modifier = Modifier.size(18.dp),
                            tint = colors.onSurfaceVariant
                        )
                    }
                }

                if (reports.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No crash reports available.", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    if (reports.size > 1) {
                        Text("Select report:", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            reports.forEachIndexed { index, report ->
                                val isSel = activeReport == report
                                FilterChip(
                                    selected = isSel,
                                    onClick = { selectedReport = report },
                                    label = { Text("#${index + 1} • ${report.formattedDate.takeLast(8)}") },
                                    leadingIcon = if (report.isNativeCrash) {
                                        { Icon(AppIcons.Memory, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null
                                )
                            }
                        }
                    }

                    activeReport?.let { report ->
                        val explanation = remember(report.title, report.details) {
                            com.shounak.localmeshai.utils.ErrorClassifier.explainCrashReport(report.title, report.details)
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            color = colors.surfaceContainerLow,
                            border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = report.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (report.isNativeCrash) colors.error else colors.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (report.isNativeCrash) colors.error.copy(alpha = 0.15f) else colors.primary.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            text = if (report.isNativeCrash) "NATIVE" else "JVM",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (report.isNativeCrash) colors.error else colors.primary
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.surfaceContainerHigh.copy(alpha = 0.72f),
                                    border = BorderStroke(0.6.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = explanation.headline,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (explanation.isMostReportedIssue) colors.primary else colors.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                            explanation.categoryBadge?.let { badge ->
                                                Text(
                                                    text = badge,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.primary
                                                )
                                            }
                                        }
                                        Text(
                                            text = explanation.summary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant
                                        )
                                        Text(
                                            text = "How to fix: ${explanation.recommendation}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurface
                                        )
                                    }
                                }

                                Text(
                                    text = report.details,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidGlassButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val clip = ClipData.newPlainText("Crash Report", report.details)
                                    clipboard?.setPrimaryClip(clip)
                                    Toast.makeText(context, "Full crash debug log copied to clipboard!", Toast.LENGTH_SHORT).show()
                                },
                                hazeState = hazeState,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                                shape = RoundedCornerShape(12.dp),
                                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Icon(AppIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Copy", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                            }

                            LiquidGlassButton(
                                onClick = {
                                    onDeleteReport(report)
                                    Toast.makeText(context, "Crash report deleted", Toast.LENGTH_SHORT).show()
                                },
                                hazeState = hazeState,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .border(0.8.dp, colors.error.copy(alpha = 0.42f), RoundedCornerShape(12.dp)),
                                shape = RoundedCornerShape(12.dp),
                                tintColor = colors.error.copy(alpha = 0.14f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.error)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Delete", style = MaterialTheme.typography.labelMedium, color = colors.error)
                            }

                            if (explanation.isReportableBug) {
                                LiquidGlassButton(
                                    onClick = { onSendReport(report) },
                                    hazeState = hazeState,
                                    modifier = Modifier
                                        .weight(1.3f)
                                        .height(42.dp)
                                        .border(1.dp, colors.primary.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                                    shape = RoundedCornerShape(12.dp),
                                    tintColor = colors.primary.copy(alpha = 0.22f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Icon(AppIcons.Bug, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Send to Repo", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
                                }
                            }
                        }

                        LiquidGlassButton(
                            onClick = { CrashReportManager.shareCrashReport(context, report) },
                            hazeState = hazeState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Icon(AppIcons.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save / Share Full Crash Log (.txt)", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }

                if (reports.isNotEmpty()) {
                    LiquidGlassButton(
                        onClick = {
                            onClearReports()
                            selectedReport = null
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .border(0.9.dp, colors.error.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.error.copy(alpha = 0.22f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.error)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear All Crash Reports", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutRowAction(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    showChevron: Boolean = true,
    accentColor: Color? = null
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassTap(
                interactionSource = interactionSource,
                shape = RoundedCornerShape(14.dp),
                pressedScale = 0.97f,
                sheenAlpha = 0.09f
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        val iconTint = accentColor ?: colors.primary
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.12f))
                .border(0.8.dp, iconTint.copy(alpha = 0.25f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = colors.onSurfaceVariant.copy(alpha = 0.75f)
                )
            }
        }
        if (showChevron) {
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun AboutFeatureItem(
    icon: ImageVector,
    title: String,
    description: String,
    accentColor: Color? = null
) {
    val colors = MaterialTheme.colorScheme
    val tint = accentColor ?: colors.primary
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tint.copy(alpha = 0.14f))
                .border(0.8.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun AboutInfoDialog(
    title: String,
    content: String,
    onlineUrl: String? = null,
    hazeState: HazeState,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val contentScrollState = rememberScrollState()

    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            val dialogMaxHeight = (maxHeight * 0.80f).coerceAtLeast(280.dp)

            GlassDispersionCard(
                hazeState = hazeState,
                modifier = Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth(0.95f)
                    .heightIn(max = dialogMaxHeight),
                cornerRadius = 24.dp,
                blurRadius = 30.dp,
                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.72f),
                borderAlpha = 0.45f,
                contentPadding = PaddingValues(20.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header (Pinned)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidGlassButton(
                            onClick = onDismiss,
                            hazeState = hazeState,
                            modifier = Modifier.size(34.dp),
                            shape = RoundedCornerShape(17.dp),
                            tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "Close",
                                modifier = Modifier.size(16.dp),
                                tint = colors.onSurfaceVariant
                            )
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.30f), thickness = 0.8.dp)

                    // Scrollable Content (weight(1f, fill = false) keeps action buttons pinned and unclipped)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(contentScrollState)
                    ) {
                        Text(
                            text = content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            lineHeight = 22.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                        )
                    }

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.20f), thickness = 0.6.dp)

                    // Action Buttons (Pinned)
                    val hasOnlineUrl = !onlineUrl.isNullOrBlank()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidGlassButton(
                            onClick = onDismiss,
                            hazeState = hazeState,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = if (hasOnlineUrl) {
                                colors.surfaceContainerHighest.copy(alpha = 0.45f)
                            } else {
                                colors.primary.copy(alpha = 0.25f)
                            }
                        ) {
                            Text(
                                "Close",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (hasOnlineUrl) colors.onSurface else colors.primary
                            )
                        }

                        if (hasOnlineUrl) {
                            LiquidGlassButton(
                                onClick = {
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(onlineUrl)))
                                    } catch (_: Throwable) {
                                    }
                                },
                                hazeState = hazeState,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                                tintColor = colors.primary.copy(alpha = 0.25f)
                            ) {
                                Text(
                                    "Open Online",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppTextColorPreferenceRow(
    appSettings: AppSettings,
    settingsData: com.shounak.localmeshai.utils.AppSettingsData,
    hazeState: HazeState
) {
    val colors = MaterialTheme.colorScheme
    var showColorPicker by remember { mutableStateOf(false) }
    val activeCustomArgb = settingsData.customTextColorArgb
    val previewColor = activeCustomArgb?.let { Color(it) } ?: colors.onSurface
    val statusText = if (activeCustomArgb != null) {
        "Custom ${AppSettings.formatHexColorRgb(activeCustomArgb)} · applies across all screens"
    } else {
        "Default theme color · tap to pick any text color"
    }

    if (showColorPicker) {
        val defaultArgb = colors.onSurface.toArgb()
        val initialArgb = activeCustomArgb ?: defaultArgb
        EditColorsDialog(
            initialColorArgb = initialArgb,
            hasCustomTextColor = activeCustomArgb != null,
            savedCustomSwatches = settingsData.customColorSwatches,
            hazeState = hazeState,
            onConfirm = { chosenArgb ->
                val resolved = com.shounak.localmeshai.ui.components.ColorPickerMath.resolveConfirmCustomColor(
                    hasCustomTextColor = activeCustomArgb != null,
                    initialColorArgb = initialArgb,
                    chosenArgb = chosenArgb
                )
                appSettings.updateSettings { it.copy(customTextColorArgb = resolved) }
                showColorPicker = false
            },
            onSaveCustomSwatch = { swatchArgb ->
                appSettings.updateSettings {
                    val next = (listOf(swatchArgb) + it.customColorSwatches.filterNot { existing -> existing == swatchArgb })
                        .take(AppSettings.MAX_CUSTOM_COLOR_SWATCHES)
                    it.copy(customColorSwatches = next)
                }
            },
            onRemoveCustomSwatch = { swatchArgb ->
                appSettings.updateSettings {
                    it.copy(
                        customColorSwatches = it.customColorSwatches.filterNot { existing -> existing == swatchArgb }
                    )
                }
            },
            onResetToDefault = {
                appSettings.updateSettings { it.copy(customTextColorArgb = null) }
                showColorPicker = false
            },
            onDismiss = { showColorPicker = false }
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { showColorPicker = true }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = "App Text Color",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant.copy(alpha = 0.82f)
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (activeCustomArgb != null) {
                SliderResetGlassButton(
                    enabled = true,
                    hazeState = hazeState,
                    onClick = {
                        appSettings.updateSettings { it.copy(customTextColorArgb = null) }
                    }
                )
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(previewColor)
                    .border(1.4.dp, colors.outline.copy(alpha = 0.70f), CircleShape)
            )
        }
    }
}

@Composable
private fun ChatBackgroundAppearanceCategory(
    appSettings: AppSettings,
    settingsData: com.shounak.localmeshai.utils.AppSettingsData,
    hazeState: HazeState
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var pendingPickMode by remember { mutableStateOf(AppSettings.CHAT_BG_IMAGE) }
    var isImporting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val customFile = remember(settingsData.chatBackgroundPath) {
        settingsData.chatBackgroundPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
    }
    val isCustomFileAnimated = remember(customFile) {
        val file = customFile ?: return@remember false
        try {
            val header = ByteArray(16)
            val n = file.inputStream().use { it.read(header) }.coerceAtLeast(0)
            ChatBackgroundStorage.detectMediaFormat(header.copyOf(n))?.isAnimatedContainer == true
        } catch (_: Throwable) {
            false
        }
    }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        isImporting = true
        statusMessage = null
        scope.launch {
            val result = try {
                ChatBackgroundStorage.importFromUri(
                    context = context,
                    uri = uri,
                    requestedMode = pendingPickMode
                )
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                isImporting = false
            }
            result.onSuccess { imported ->
                appSettings.updateSettings {
                    it.copy(
                        chatBackgroundMode = imported.resolvedMode,
                        chatBackgroundPath = imported.filePath
                    )
                }
                statusMessage = "Loaded ${imported.displayName} (${imported.format.name})"
            }.onFailure { err ->
                val msg = err.message ?: "Could not load selected background file."
                statusMessage = msg
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun launchPickerForMode(mode: String) {
        pendingPickMode = mode
        val mimeTypes = if (mode == AppSettings.CHAT_BG_GIF) {
            arrayOf("image/gif", "image/webp")
        } else {
            arrayOf("image/*")
        }
        mediaPickerLauncher.launch(mimeTypes)
    }

    val activeMode = remember(settingsData.chatBackgroundMode, customFile) {
        if (settingsData.chatBackgroundMode != AppSettings.CHAT_BG_AURORA && customFile == null) {
            AppSettings.CHAT_BG_AURORA
        } else {
            settingsData.chatBackgroundMode
        }
    }

    val modeOptions = listOf(
        Triple(AppSettings.CHAT_BG_AURORA, "Aurora", AppIcons.AutoAwesome),
        Triple(AppSettings.CHAT_BG_IMAGE, "Image", AppIcons.PhotoLibrary),
        Triple(AppSettings.CHAT_BG_GIF, "GIF", AppIcons.PlayCircle)
    )

    SettingsCategory(title = "Chat Background", hazeState = hazeState) {
        Text(
            text = "Background style",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface
        )
        Text(
            text = "Use the built-in Live Aurora shader or pick a private local photo or animated GIF.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant.copy(alpha = 0.82f)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            modeOptions.forEach { (modeKey, label, icon) ->
                val selected = activeMode == modeKey
                LiquidGlassButton(
                    onClick = {
                        when (modeKey) {
                            AppSettings.CHAT_BG_AURORA -> {
                                statusMessage = null
                                appSettings.updateSettings { it.copy(chatBackgroundMode = AppSettings.CHAT_BG_AURORA) }
                            }
                            AppSettings.CHAT_BG_IMAGE -> {
                                if (customFile != null) {
                                    appSettings.updateSettings { it.copy(chatBackgroundMode = AppSettings.CHAT_BG_IMAGE) }
                                } else if (!isImporting) {
                                    launchPickerForMode(AppSettings.CHAT_BG_IMAGE)
                                }
                            }
                            else -> {
                                if (customFile != null && isCustomFileAnimated) {
                                    appSettings.updateSettings { it.copy(chatBackgroundMode = AppSettings.CHAT_BG_GIF) }
                                } else if (!isImporting) {
                                    launchPickerForMode(AppSettings.CHAT_BG_GIF)
                                }
                            }
                        }
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .border(
                            width = if (selected) 1.2.dp else 0.7.dp,
                            color = if (selected) colors.primary.copy(alpha = 0.80f) else colors.outlineVariant.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(14.dp)
                        ),
                    shape = RoundedCornerShape(14.dp),
                    tintColor = if (selected) colors.primary.copy(alpha = 0.22f) else colors.surfaceContainerHighest.copy(alpha = 0.28f),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) colors.primary else colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (customFile != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassButton(
                    onClick = {
                        if (!isImporting) {
                            launchPickerForMode(
                                if (activeMode == AppSettings.CHAT_BG_GIF) AppSettings.CHAT_BG_GIF else AppSettings.CHAT_BG_IMAGE
                            )
                        }
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .border(1.dp, colors.primary.copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    tintColor = colors.primary.copy(alpha = 0.16f)
                ) {
                    Icon(
                        imageVector = AppIcons.FolderOpen,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            isImporting -> "Importing..."
                            activeMode == AppSettings.CHAT_BG_GIF -> "Change GIF"
                            else -> "Change Image"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary
                    )
                }

                LiquidGlassButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            ChatBackgroundStorage.clearImportedBackgrounds(context)
                        }
                        statusMessage = null
                        appSettings.updateSettings {
                            it.copy(
                                chatBackgroundMode = AppSettings.CHAT_BG_AURORA,
                                chatBackgroundPath = ""
                            )
                        }
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(42.dp)
                        .border(0.8.dp, colors.error.copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    tintColor = colors.error.copy(alpha = 0.12f),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Delete,
                        contentDescription = "Clear custom background",
                        tint = colors.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.error
                    )
                }
            }

            val kb = (customFile.length() / 1024L).coerceAtLeast(1L)
            val fileSummary = "Saved file: ${customFile.name} ($kb KB · downsampled automatically for low RAM)"
            Text(
                text = statusMessage ?: fileSummary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant.copy(alpha = 0.82f)
            )
        } else if (statusMessage != null) {
            Text(
                text = statusMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant.copy(alpha = 0.82f)
            )
        }

        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))

        val dimPercent = (settingsData.chatBackgroundDim * 100f).roundToInt()
        val dimChanged = abs(settingsData.chatBackgroundDim - AppSettings.DEFAULT_CHAT_BG_DIM) > 0.01f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Background Dim",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$dimPercent%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary
                )
                SliderResetGlassButton(
                    enabled = dimChanged,
                    hazeState = hazeState,
                    onClick = {
                        appSettings.updateSettings { it.copy(chatBackgroundDim = AppSettings.DEFAULT_CHAT_BG_DIM) }
                    }
                )
            }
        }
        AuroraGlassSlider(
            value = settingsData.chatBackgroundDim,
            onValueChange = { value ->
                appSettings.updateSettings { it.copy(chatBackgroundDim = value) }
            },
            valueRange = AppSettings.MIN_CHAT_BG_DIM..AppSettings.MAX_CHAT_BG_DIM,
            hazeState = hazeState,
            contentDescription = "Background Dim",
            stateText = "$dimPercent percent"
        )

        val blurValueDp = settingsData.chatBackgroundBlurDp.roundToInt()
        val blurChanged = abs(settingsData.chatBackgroundBlurDp - AppSettings.DEFAULT_CHAT_BG_BLUR_DP) > 0.4f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Background Blur",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${blurValueDp} dp",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary
                )
                SliderResetGlassButton(
                    enabled = blurChanged,
                    hazeState = hazeState,
                    onClick = {
                        appSettings.updateSettings { it.copy(chatBackgroundBlurDp = AppSettings.DEFAULT_CHAT_BG_BLUR_DP) }
                    }
                )
            }
        }
        AuroraGlassSlider(
            value = settingsData.chatBackgroundBlurDp,
            onValueChange = { value ->
                appSettings.updateSettings { it.copy(chatBackgroundBlurDp = value) }
            },
            valueRange = AppSettings.MIN_CHAT_BG_BLUR_DP..AppSettings.MAX_CHAT_BG_BLUR_DP,
            hazeState = hazeState,
            contentDescription = "Background Blur",
            stateText = "$blurValueDp dp"
        )

        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
        SettingsSwitchRow(
            title = "Pause animation when typing or generating",
            subtitle = "Battery & low-RAM saver: freezes GIF frames and Aurora motion while typing or replying",
            checked = settingsData.pauseBackgroundWhenTypingOrBusy,
            onCheckedChange = { enabled ->
                appSettings.updateSettings { it.copy(pauseBackgroundWhenTypingOrBusy = enabled) }
            }
        )
    }
}

@Composable
internal fun SliderResetGlassButton(
    enabled: Boolean,
    hazeState: HazeState,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    LiquidGlassButton(
        onClick = onClick,
        enabled = enabled,
        hazeState = hazeState,
        shape = CircleShape,
        tintColor = if (enabled) {
            colors.primary.copy(alpha = 0.16f)
        } else {
            colors.surfaceContainerHighest.copy(alpha = 0.24f)
        },
        modifier = Modifier
            .height(28.dp)
            .border(
                width = 0.8.dp,
                color = if (enabled) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant.copy(alpha = 0.28f),
                shape = CircleShape
            ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
    ) {
        Icon(
            imageVector = AppIcons.Refresh,
            contentDescription = "Reset",
            tint = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(13.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "Reset",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.55f)
        )
    }
}

@Composable
internal fun AuroraGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    hazeState: HazeState,
    contentDescription: String,
    stateText: String,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .glassEffect(
                hazeState = hazeState,
                shape = CircleShape,
                blurRadius = 18.dp,
                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.28f),
                borderAlpha = 0.36f
            )
            .padding(horizontal = 10.dp)
            .semantics {
                this.contentDescription = contentDescription
                this.stateDescription = stateText
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val trackHorizontalPadPx = with(density) { 10.dp.toPx() }
        val totalWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val thumbSizeDp = 22.dp
        val thumbRadiusPx = with(density) { thumbSizeDp.toPx() / 2f }
        val usableWidthPx = (totalWidthPx - thumbRadiusPx * 2f).coerceAtLeast(1f)

        fun updateFromX(xPx: Float) {
            val normalized = ((xPx - thumbRadiusPx) / usableWidthPx).coerceIn(0f, 1f)
            val next = valueRange.start + normalized * span
            currentOnValueChange(next.coerceIn(valueRange.start, valueRange.endInclusive))
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(valueRange) {
                    detectTapGestures { offset ->
                        updateFromX(offset.x)
                    }
                }
                .pointerInput(valueRange) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        updateFromX(change.position.x)
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            // Track rail inside frosted glass capsule
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = with(density) { trackHorizontalPadPx.toDp() } / 2f)
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(colors.onSurface.copy(alpha = 0.14f))
                    .border(0.6.dp, colors.outlineVariant.copy(alpha = 0.28f), CircleShape)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    colors.primary.copy(alpha = 0.58f),
                                    colors.primary
                                )
                            )
                        )
                )
            }

            // Frosted Aurora Glass Thumb
            val thumbOffsetX = (usableWidthPx * fraction).roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbOffsetX, 0) }
                    .size(thumbSizeDp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            listOf(
                                Color.White.copy(alpha = 0.96f),
                                Color.White.copy(alpha = 0.78f),
                                colors.primary.copy(alpha = 0.45f)
                            )
                        )
                    )
                    .border(1.4.dp, colors.primary.copy(alpha = 0.85f), CircleShape)
            )
        }
    }
}
