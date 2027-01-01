package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import com.shounak.localmeshai.ui.components.SlidingGlassTab
import com.shounak.localmeshai.ui.components.SlidingGlassTabs
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import com.shounak.localmeshai.utils.ModelOperationError
import com.shounak.localmeshai.utils.ModelErrorReason
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.LiquidGlassButton
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.wrapContentHeight
import com.shounak.localmeshai.models.ModelPackage
import com.shounak.localmeshai.models.ModelType
import com.shounak.localmeshai.ui.viewmodels.HfResolutionUiState
import com.shounak.localmeshai.ui.viewmodels.MainViewModel
import com.shounak.localmeshai.utils.LocalModelImporter
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddModelSheet(
    onDismiss: () -> Unit,
    mainViewModel: MainViewModel,
    sheetSessionId: String,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    initialTabIndex: Int = 0
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    var selectedTabIndex by rememberSaveable(sheetSessionId) { mutableIntStateOf(initialTabIndex) }
    var isDismissing by remember { mutableStateOf(false) }

    val performDismiss: () -> Unit = {
        if (!isDismissing) {
            isDismissing = true
            coroutineScope.launch {
                try {
                    sheetState.hide()
                } finally {
                    onDismiss()
                }
            }
        }
    }

    val completionEvent by mainViewModel.importCompletionEvent.collectAsState()
    LaunchedEffect(sheetSessionId) {
        mainViewModel.openImportSheet(sheetSessionId)
    }
    LaunchedEffect(completionEvent) {
        val event = completionEvent
        if (event != null && event.sheetSessionId == sheetSessionId) {
            performDismiss()
        }
    }

    val hasHostBlur = com.shounak.localmeshai.ui.components.LocalParentBlurController.current != null &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    ModalBottomSheet(
        onDismissRequest = {
            performDismiss()
        },
        sheetState = sheetState,
        // Material already handles IME padding. Its Surface also owns the bottom
        // safe inset, outside our glass content, so paint that area as well.
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        scrimColor = if (hasHostBlur) Color.Transparent else Color.Black.copy(alpha = 0.36f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 4.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(2.dp)
                    )
            )
        }
    ) {
        com.shounak.localmeshai.ui.components.ApplyDialogBackdropBlur()
        val sheetReduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
        var sheetContentVisible by remember { mutableStateOf(sheetReduceMotion) }
        LaunchedEffect(Unit) { sheetContentVisible = true }
        val sheetContentScale by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (sheetContentVisible) 1f else 0.94f,
            animationSpec = if (sheetReduceMotion) androidx.compose.animation.core.snap() else spring(
                dampingRatio = 0.62f,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "add_model_sheet_scale"
        )
        val sheetContentOffsetY by androidx.compose.animation.core.animateDpAsState(
            targetValue = if (sheetContentVisible) 0.dp else 22.dp,
            animationSpec = if (sheetReduceMotion) androidx.compose.animation.core.snap() else spring(
                dampingRatio = 0.62f,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "add_model_sheet_offset"
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .graphicsLayer {
                    scaleX = sheetContentScale
                    scaleY = sheetContentScale
                    translationY = sheetContentOffsetY.toPx()
                }
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                    borderAlpha = 0.40f
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Add Model",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    LiquidGlassButton(
                        onClick = { performDismiss() },
                        hazeState = hazeState,
                        modifier = Modifier
                            .size(40.dp)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                CircleShape
                            ),
                        shape = CircleShape,
                        tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                SlidingGlassTabs(
                    tabs = listOf(
                        SlidingGlassTab("Phone files", AppIcons.FolderOpen),
                        SlidingGlassTab("Hugging Face", AppIcons.CloudDownload)
                    ),
                    selectedIndex = selectedTabIndex,
                    onSelect = { selectedTabIndex = it },
                    hazeState = hazeState
                )

                Spacer(modifier = Modifier.height(16.dp))

                androidx.compose.animation.AnimatedContent(
                    targetState = selectedTabIndex,
                    transitionSpec = {
                        if (sheetReduceMotion) {
                            androidx.compose.animation.fadeIn(androidx.compose.animation.core.snap()) togetherWith
                                androidx.compose.animation.fadeOut(androidx.compose.animation.core.snap())
                        } else {
                            val dir = if (targetState > initialState) 1 else -1
                            (androidx.compose.animation.slideInHorizontally(
                                initialOffsetX = { it / 5 * dir },
                                animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow)
                            ) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180))) togetherWith
                                (androidx.compose.animation.slideOutHorizontally(
                                    targetOffsetX = { -it / 6 * dir },
                                    animationSpec = spring(dampingRatio = 0.90f, stiffness = Spring.StiffnessMedium)
                                ) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(130)))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = if (sheetReduceMotion) androidx.compose.animation.core.snap() else spring(
                                dampingRatio = 0.68f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ),
                    label = "add_model_tab_content"
                ) { tabIdx ->
                    when (tabIdx) {
                        0 -> PhoneImportSection(
                            mainViewModel = mainViewModel,
                            sheetSessionId = sheetSessionId,
                            hazeState = hazeState
                        )
                        1 -> HuggingFaceImportSection(
                            mainViewModel = mainViewModel,
                            sheetSessionId = sheetSessionId,
                            hazeState = hazeState,
                            onSuccess = {
                                performDismiss()
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun PhoneImportSection(
    mainViewModel: MainViewModel,
    sheetSessionId: String,
    hazeState: HazeState
) {
    val coroutineScope = rememberCoroutineScope()
    val isInspecting by mainViewModel.isImportInspecting.collectAsState()
    val inspectionStatus by mainViewModel.importInspectionStatus.collectAsState()
    val importError by mainViewModel.importInspectionError.collectAsState()
    val inspectedResult by mainViewModel.pendingImportDraft.collectAsState()
    val isRegistering by mainViewModel.isRegisteringLocalModel.collectAsState()
    val registrationError by mainViewModel.localModelRegistrationError.collectAsState()

    // System Back steps out of an inspected draft / inspection error first; only at the top
    // level does it fall through to the sheet and close it.
    BackHandler(enabled = !isRegistering && (inspectedResult != null || importError != null)) {
        mainViewModel.clearPendingImportDraft()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            mainViewModel.inspectAndSetPhoneUris(uris, sheetSessionId)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Select model weights along with configuration, tokenizer, or processor files. Multi-folder pipelines can be imported as .zip or .solusmodel archives.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("GGUF", "LiteRT", "ONNX", "Safetensors").forEach { format ->
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.50f),
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f))
                ) {
                    Text(
                        text = format,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                    )
                }
            }
        }

        LiquidGlassButton(
            onClick = {
                filePickerLauncher.launch(arrayOf("*/*"))
            },
            hazeState = hazeState,
            enabled = !isInspecting && !isRegistering,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        ) {
            Icon(AppIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(if (inspectedResult != null) "Choose different files" else "Select model files from phone")
        }

        if (isInspecting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(inspectionStatus, style = MaterialTheme.typography.bodyMedium)
            }
        }

        val effectiveError = importError ?: registrationError
        if (effectiveError != null) {
            val view = LocalView.current
            LaunchedEffect(effectiveError) {
                @Suppress("DEPRECATION")
                view.announceForAccessibility("${effectiveError.userTitle}: ${effectiveError.userMessage}")
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(16.dp),
                        tintColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        borderAlpha = 0.40f
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite },
                colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = effectiveError.userTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = effectiveError.userMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )

                    val details = effectiveError.sanitizedDetails
                    if (!details.isNullOrBlank()) {
                        var showDetails by rememberSaveable(effectiveError) { mutableStateOf(false) }
                        com.shounak.localmeshai.utils.SolusGlassTextButton(
                            onClick = { showDetails = !showDetails },
                            accentColor = MaterialTheme.colorScheme.error,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (showDetails) "Hide details" else "Details",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (showDetails) {
                            Text(
                                text = details,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.3f),
                                        RoundedCornerShape(6.dp)
                                    )
                                    .padding(8.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    LiquidGlassButton(
                        onClick = {
                            if (effectiveError.reason == ModelErrorReason.RegistrationFailed && inspectedResult != null) {
                                mainViewModel.registerPendingDraft(sheetSessionId)
                            } else {
                                filePickerLauncher.launch(arrayOf("*/*"))
                            }
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                    ) {
                        Text(effectiveError.actionText)
                    }
                }
            }
        }

        inspectedResult?.let { result ->
            val bundle = result.bundle
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(16.dp),
                        tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                        borderAlpha = 0.35f
                    ),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Inspected Model Ready",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text("Name: ${bundle.displayName}", style = MaterialTheme.typography.bodyMedium)
                    Text("Backend: ${bundle.backend}", style = MaterialTheme.typography.bodySmall)

                    val caps = mutableListOf<String>()
                    if (bundle.capabilities.supportsText) caps.add("Text generation")
                    if (bundle.capabilities.supportsVision) caps.add("Vision / Image")
                    if (bundle.capabilities.supportsAudio) caps.add("Audio")
                    val hasVisionCap = bundle.capabilities.supportsVision
                    val hasAudioCap = bundle.capabilities.supportsAudio
                    val isSpeechCap = bundle.capabilities.task == com.shounak.localmeshai.models.ModelTask.SpeechRecognition
                    val isMultiCap = hasVisionCap && hasAudioCap && !isSpeechCap
                    val visionColor = Color(0xFF2DD4BF)
                    val audioColor = Color(0xFFA78BFA)
                    val multiColor = Color(0xFF38BDF8)
                    val speechColor = Color(0xFF34D399)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isSpeechCap) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = speechColor.copy(alpha = 0.16f),
                                border = BorderStroke(0.7.dp, speechColor.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(AppIcons.Mic, contentDescription = null, tint = speechColor, modifier = Modifier.size(11.dp))
                                    Text("Speech", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = speechColor)
                                }
                            }
                        }
                        if (isMultiCap) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = multiColor.copy(alpha = 0.16f),
                                border = BorderStroke(0.7.dp, multiColor.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(AppIcons.AutoAwesome, contentDescription = null, tint = multiColor, modifier = Modifier.size(11.dp))
                                    Text("Multimodal", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = multiColor)
                                }
                            }
                        }
                        if (hasVisionCap) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = visionColor.copy(alpha = 0.16f),
                                border = BorderStroke(0.7.dp, visionColor.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(AppIcons.Visibility, contentDescription = null, tint = visionColor, modifier = Modifier.size(11.dp))
                                    Text("Vision", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = visionColor)
                                }
                            }
                        }
                        if (hasAudioCap) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = audioColor.copy(alpha = 0.16f),
                                border = BorderStroke(0.7.dp, audioColor.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(AppIcons.Audiotrack, contentDescription = null, tint = audioColor, modifier = Modifier.size(11.dp))
                                    Text("Audio", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = audioColor)
                                }
                            }
                        }
                        if (!hasVisionCap && !hasAudioCap && bundle.capabilities.supportsText) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    "Text",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                )
                            }
                        }
                    }
                    Text("Capabilities: ${caps.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)

                    val sizeMb = bundle.totalSizeBytes / (1024 * 1024)
                    val sizeStr = if (sizeMb > 1024) String.format(Locale.US, "%.1f GiB", sizeMb / 1024f) else "$sizeMb MiB"
                    Text("Total Size: $sizeStr (${bundle.allArtifacts.size} file${if (bundle.allArtifacts.size > 1) "s" else ""})", style = MaterialTheme.typography.bodySmall)

                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Artifacts:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    bundle.allArtifacts.forEach { artifact ->
                        Text("• [${artifact.role.name}] ${artifact.displayName}", style = MaterialTheme.typography.labelSmall)
                    }

                    val securityReport = result.securityReport
                    var confirmBlockedImport by remember(bundle.id) { mutableStateOf(false) }
                    if (securityReport != null) {
                        val isBlocked = securityReport.verdict == com.shounak.localmeshai.security.Verdict.Block
                        val isReview = securityReport.verdict == com.shounak.localmeshai.security.Verdict.Review
                        val badgeColor = when (securityReport.verdict) {
                            com.shounak.localmeshai.security.Verdict.Block -> MaterialTheme.colorScheme.error
                            com.shounak.localmeshai.security.Verdict.Review -> Color(0xFFF59E0B)
                            com.shounak.localmeshai.security.Verdict.Safe -> Color(0xFF10B981)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = badgeColor.copy(alpha = 0.12f),
                            border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = when {
                                        isBlocked -> "Security check: Blocked — unsafe file detected"
                                        isReview -> "Security check: Review before registering"
                                        else -> "Security check: No known risks found"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeColor
                                )
                                securityReport.findings
                                    .sortedByDescending { it.severity.ordinal }
                                    .forEach { finding ->
                                        Text(
                                            text = "• ${finding.message}${finding.file?.let { " ($it)" } ?: ""}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val isBlocked = securityReport?.verdict == com.shounak.localmeshai.security.Verdict.Block
                    LiquidGlassButton(
                        onClick = {
                            if (isBlocked) confirmBlockedImport = true
                            else mainViewModel.registerPendingDraft(sheetSessionId)
                        },
                        hazeState = hazeState,
                        enabled = !isRegistering && !isInspecting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        tintColor = if (isBlocked) MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                    ) {
                        if (isRegistering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Registering...")
                        } else {
                            Icon(
                                if (isBlocked) AppIcons.Warning else AppIcons.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (isBlocked) MaterialTheme.colorScheme.error else LocalContentColor.current
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (isBlocked) "Register anyway" else "Register Model",
                                color = if (isBlocked) MaterialTheme.colorScheme.error else Color.Unspecified
                            )
                        }
                    }

                    if (confirmBlockedImport) {
                        com.shounak.localmeshai.features.GlassActionDialog(
                            hazeState = hazeState,
                            onDismiss = { confirmBlockedImport = false },
                            title = "Security warning",
                            confirmLabel = "Register anyway",
                            destructive = true,
                            onConfirm = {
                                confirmBlockedImport = false
                                mainViewModel.registerPendingDraft(sheetSessionId)
                            }
                        ) {
                            Text("The security check flagged issues with this imported model. Only continue if you fully trust the source file.")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HuggingFaceImportSection(
    mainViewModel: MainViewModel,
    sheetSessionId: String,
    hazeState: HazeState,
    onSuccess: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val inputUrl by mainViewModel.hfInputUrl.collectAsState()
    val hfState by mainViewModel.hfResolutionState.collectAsState()
    val searchResults by mainViewModel.hfSearchResults.collectAsState()
    val isSearching by mainViewModel.isHfSearching.collectAsState()
    val searchError by mainViewModel.hfSearchError.collectAsState()
    val searchAuthor by mainViewModel.hfSearchAuthor.collectAsState()
    val searchSort by mainViewModel.hfSearchSort.collectAsState()

    // Fallback direct URL state
    val directName by mainViewModel.directName.collectAsState()
    val directType by mainViewModel.directType.collectAsState()
    val directSha256 by mainViewModel.directSha256.collectAsState()

    val selectedPaths by mainViewModel.hfSelectedPaths.collectAsState()
    val submissionSummary by mainViewModel.hfSubmissionSummary.collectAsState()
    val repositoryDownloadStates by com.shounak.localmeshai.utils.RepositoryFileDownloads.states.collectAsState()
    val context = LocalContext.current
    val totalRamGiB = remember(context) { com.shounak.localmeshai.utils.DeviceUtils.getTotalRamGB(context) }
    var previewTarget by remember { mutableStateOf<Pair<java.io.File, String>?>(null) }
    var showAuthorDialog by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var authorDraft by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shounak.localmeshai.utils.RepositoryFileDownloads.hydrate(context)
        }
    }
    LaunchedEffect(inputUrl) {
        val clean = inputUrl.trim()
        if (clean.length >= 2 && mainViewModel.isHuggingFaceSearchQuery(clean) && hfState is HfResolutionUiState.Idle) {
            kotlinx.coroutines.delay(450L)
            mainViewModel.searchHuggingFace(clean)
        }
    }
    var fileFilter by rememberSaveable { mutableStateOf("") }

    // Back goes up one level, like the in-sheet "Search results" button:
    // repository files / detail -> search results -> search form -> (sheet closes).
    val isRepoLevel = hfState !is HfResolutionUiState.Idle
    BackHandler(enabled = isRepoLevel || searchResults.isNotEmpty() || isSearching) {
        when {
            isRepoLevel -> mainViewModel.backToHfSearchResults()
            else -> mainViewModel.clearHfSearchResults()
        }
    }
    val isSubmittingVariant by mainViewModel.isSubmittingVariantDownload.collectAsState()
    val variantSubmissionError by mainViewModel.variantSubmissionError.collectAsState()
    var actionError by remember { mutableStateOf<String?>(null) }

    if (showAuthorDialog) {
        com.shounak.localmeshai.ui.components.SolusDialog(
            onDismissRequest = { showAuthorDialog = false }
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Filter by author",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedTextField(
                        value = authorDraft,
                        onValueChange = { authorDraft = it },
                        label = { Text("Hugging Face author (e.g. unsloth, bartowski)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                    ) {
                        if (searchAuthor.isNotBlank()) {
                            com.shounak.localmeshai.utils.SolusGlassTextButton(
                                onClick = {
                                    mainViewModel.updateHfSearchAuthor("")
                                    showAuthorDialog = false
                                }
                            ) { Text("Clear") }
                        }
                        com.shounak.localmeshai.utils.SolusGlassTextButton(
                            onClick = { showAuthorDialog = false }
                        ) { Text("Cancel") }
                        LiquidGlassButton(
                            onClick = {
                                mainViewModel.updateHfSearchAuthor(authorDraft)
                                showAuthorDialog = false
                            },
                            hazeState = hazeState,
                            shape = RoundedCornerShape(10.dp),
                            tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) { Text("Apply") }
                    }
                }
            }
        }
    }

    previewTarget?.let { (fileToView, repoForView) ->
        com.shounak.localmeshai.ui.components.InAppFileViewerDialog(
            file = fileToView,
            hazeState = hazeState,
            repoId = repoForView,
            onDismiss = { previewTarget = null }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (repositoryDownloadStates.values.any { it.isActive }) {
            com.shounak.localmeshai.utils.SolusGlassTextButton(
                onClick = { com.shounak.localmeshai.utils.RepositoryFileDownloads.cancel(context) },
                accentColor = MaterialTheme.colorScheme.error
            ) {
                Text("Cancel all repository downloads", color = MaterialTheme.colorScheme.error)
            }
        }
        Text(
            text = "Search Hugging Face by model name, owner/repo, or URL. Text, vision, audio, multimodal & speech models are detected automatically with memory estimates for this device (${String.format(Locale.US, "%.1f", totalRamGiB)} GB RAM).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("GGUF", "LiteRT", "ONNX", "Safetensors").forEach { format ->
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.50f),
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f))
                ) {
                    Text(
                        text = format,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val isSearchInput = mainViewModel.isHuggingFaceSearchQuery(inputUrl)
            OutlinedTextField(
                value = inputUrl,
                onValueChange = {
                    mainViewModel.updateHfInputUrl(it)
                    actionError = null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 2.dp),
                label = { Text("Search name, owner/repo, or URL") },
                leadingIcon = {
                    Icon(
                        imageVector = if (isSearchInput || inputUrl.isBlank()) AppIcons.Search else AppIcons.Link,
                        contentDescription = null
                    )
                },
                trailingIcon = if (inputUrl.isNotBlank()) {
                    {
                        IconButton(onClick = {
                            mainViewModel.updateHfInputUrl("")
                            actionError = null
                        }) {
                            Icon(AppIcons.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            // Author filter + Sort chips (like PocketPal AI) shown when browsing/searching
            if (hfState is HfResolutionUiState.Idle) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (searchAuthor.isNotBlank()) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                        border = BorderStroke(
                            0.7.dp,
                            if (searchAuthor.isNotBlank()) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                authorDraft = searchAuthor
                                showAuthorDialog = true
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (searchAuthor.isNotBlank()) "Author: $searchAuthor" else "Author",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (searchAuthor.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            Icon(AppIcons.ExpandMore, contentDescription = null, modifier = Modifier.size(15.dp))
                        }
                    }

                    Box {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                            border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { showSortMenu = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = searchSort.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(AppIcons.ExpandMore, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                        }
                        com.shounak.localmeshai.utils.GlassDropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                            hazeState = hazeState
                        ) {
                            com.shounak.localmeshai.utils.HfSearchSort.entries.forEach { option ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Text(
                                            option.label,
                                            fontWeight = if (option == searchSort) FontWeight.Bold else FontWeight.Normal,
                                            color = if (option == searchSort) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    onClick = {
                                        showSortMenu = false
                                        mainViewModel.updateHfSearchSort(option)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            val inputClass = mainViewModel.classifyModelInput(inputUrl)
            LiquidGlassButton(
                onClick = {
                    actionError = null
                    mainViewModel.submitLinkImport(inputUrl, sheetSessionId)
                },
                hazeState = hazeState,
                enabled = (inputUrl.isNotBlank() || searchAuthor.isNotBlank()) &&
                    hfState !is HfResolutionUiState.Loading && !isSearching,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                shape = RoundedCornerShape(12.dp),
                tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
            ) {
                Text(
                    when {
                        inputClass == com.shounak.localmeshai.ui.viewmodels.ModelInputClassification.HuggingFace ->
                            "Browse repository files"
                        inputClass == com.shounak.localmeshai.ui.viewmodels.ModelInputClassification.DirectDownload ->
                            "Add & download"
                        else -> "Search Hugging Face"
                    }
                )
            }
        }

        when (val state = hfState) {
            is HfResolutionUiState.Loading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Listing repository files...", style = MaterialTheme.typography.bodyMedium)
                }
            }

            is HfResolutionUiState.Error -> {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassEffect(
                            hazeState = hazeState,
                            shape = RoundedCornerShape(16.dp),
                            tintColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                            borderAlpha = 0.40f
                        ),
                    colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Resolution Notice",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = com.shounak.localmeshai.utils.NetworkUtils.friendlyErrorMessage(state.message, target = "Hugging Face"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )

                        if (state.isAuthError) {
                            Spacer(modifier = Modifier.height(8.dp))
                            com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                onClick = { mainViewModel.openSettings(false) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Open Settings for HF Token")
                            }
                        }
                    }
                }
            }

            is HfResolutionUiState.Success -> {
                val repoInfo = state.repoInfo
                LaunchedEffect(repoInfo.repoId, repoInfo.commitSha) { fileFilter = "" }
                val plan = remember(repoInfo, state.variants, selectedPaths) {
                    com.shounak.localmeshai.utils.RepositoryFileSelection.plan(repoInfo, state.variants,
                        selectedPaths.intersect(repoInfo.files.map { it.path }.toSet()))
                }
                val selectionSecurityReport = remember(repoInfo, plan.downloadFiles) {
                    if (plan.downloadFiles.isEmpty()) null
                    else com.shounak.localmeshai.security.ModelSecurityScanner.scan(
                        com.shounak.localmeshai.security.ScanInput(
                            repoFiles = repoInfo.files.map { com.shounak.localmeshai.security.ScanFile(it.path, it.sizeBytes, it.sha256) },
                            selectedPaths = plan.downloadFiles.map { it.path }.toSet()
                        )
                    )
                }
                val variantByMainPath = remember(state.variants) {
                    state.variants.flatMap { variant -> variant.mainFiles.map { it.path to variant } }.toMap()
                }
                val filtered = remember(state.browseFiles, fileFilter) {
                    state.browseFiles.filter { it.path.contains(fileFilter, ignoreCase = true) }
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (searchResults.isNotEmpty()) {
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { mainViewModel.backToHfSearchResults() },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
                                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(AppIcons.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text("Search results", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        val visionAccent = Color(0xFF2DD4BF)
                        val audioAccent = Color(0xFFA78BFA)
                        val multiAccent = Color(0xFF38BDF8)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically
                        ) {
                            if (repoInfo.author.isNotBlank()) {
                                Text(
                                    text = repoInfo.author,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val speechAccent = Color(0xFF34D399)
                            when {
                                repoInfo.isTextToImage -> {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                                        border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(AppIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(12.dp))
                                            Text("Image Gen", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary)
                                        }
                                    }
                                }
                                repoInfo.isSpeech -> {
                                    val speechLabel = when {
                                        repoInfo.isSpeechRecognition && repoInfo.isTextToSpeech -> "Speech"
                                        repoInfo.isTextToSpeech -> "Speech • TTS"
                                        else -> "Speech • STT"
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = speechAccent.copy(alpha = 0.16f),
                                        border = BorderStroke(0.7.dp, speechAccent.copy(alpha = 0.45f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(AppIcons.Mic, contentDescription = null, tint = speechAccent, modifier = Modifier.size(12.dp))
                                            Text(speechLabel, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = speechAccent)
                                        }
                                    }
                                }
                                repoInfo.isVision || repoInfo.isAudio -> {
                                    if (repoInfo.isMultimodal) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = multiAccent.copy(alpha = 0.16f),
                                            border = BorderStroke(0.7.dp, multiAccent.copy(alpha = 0.45f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(AppIcons.AutoAwesome, contentDescription = null, tint = multiAccent, modifier = Modifier.size(12.dp))
                                                Text("Multimodal", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = multiAccent)
                                            }
                                        }
                                    }
                                    if (repoInfo.isVision) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = visionAccent.copy(alpha = 0.16f),
                                            border = BorderStroke(0.7.dp, visionAccent.copy(alpha = 0.45f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(AppIcons.Visibility, contentDescription = null, tint = visionAccent, modifier = Modifier.size(12.dp))
                                                Text("Vision", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = visionAccent)
                                            }
                                        }
                                    }
                                    if (repoInfo.isAudio) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = audioAccent.copy(alpha = 0.16f),
                                            border = BorderStroke(0.7.dp, audioAccent.copy(alpha = 0.45f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(AppIcons.Audiotrack, contentDescription = null, tint = audioAccent, modifier = Modifier.size(12.dp))
                                                Text("Audio", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), fontWeight = FontWeight.SemiBold, color = audioAccent)
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                                    ) {
                                        Text(
                                            "Text",
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = repoInfo.modelName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val relAge = remember(repoInfo.lastModified) {
                            com.shounak.localmeshai.utils.HuggingFaceModelResolver.formatRelativeAge(repoInfo.lastModified)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (relAge != null) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(AppIcons.Schedule, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("Updated $relAge", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (repoInfo.downloads > 0L) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(com.shounak.localmeshai.utils.HuggingFaceModelResolver.formatCompactCount(repoInfo.downloads), style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (repoInfo.likes > 0L) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        "♥ ${com.shounak.localmeshai.utils.HuggingFaceModelResolver.formatCompactCount(repoInfo.likes)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                        Text("Revision: ${repoInfo.commitSha.take(10)} (${repoInfo.requestedRevision}) • Device RAM: ${String.format(Locale.US, "%.1f", totalRamGiB)} GB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Available files (${state.browseFiles.size})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            if (com.shounak.localmeshai.utils.RepositoryFileDownloads.huggingFaceRepoUrl(repoInfo.repoId) != null) {
                                Surface(
                                    modifier = Modifier
                                        .height(32.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { com.shounak.localmeshai.utils.RepositoryFileDownloads.openHuggingFaceRepo(context, repoInfo.repoId) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Link,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "HF Repo",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = "Select files to download. Shards and required companions are included automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(value = fileFilter, onValueChange = { fileFilter = it },
                            label = { Text("Filter files") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = { mainViewModel.selectAllHfFiles(true) }, enabled = !isSubmittingVariant) { Text("Select all files") }
                            com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = { mainViewModel.selectAllHfFiles(false) }, enabled = !isSubmittingVariant) { Text("Clear selection") }
                        }
                        val trackedModels = mainViewModel.availableModels.filter {
                            (it.status == com.shounak.localmeshai.models.ModelStatus.Available && !it.localPath.isNullOrBlank()) ||
                                it.status == com.shounak.localmeshai.models.ModelStatus.Downloading ||
                                it.status == com.shounak.localmeshai.models.ModelStatus.Paused
                        }
                        val trackedKey = trackedModels.map { "${it.id}:${it.status.name}:${it.localPath.orEmpty()}" }
                        val modelIdByFile = remember(repoInfo.repoId, trackedKey, state.browseFiles) {
                            fun statusPriority(status: com.shounak.localmeshai.models.ModelStatus): Int = when (status) {
                                com.shounak.localmeshai.models.ModelStatus.Downloading -> 3
                                com.shounak.localmeshai.models.ModelStatus.Available -> 2
                                com.shounak.localmeshai.models.ModelStatus.Paused -> 1
                                else -> 0
                            }
                            buildMap<String, String> {
                                state.browseFiles.forEach { rf ->
                                    val baseName = rf.path.substringAfterLast('/')
                                    val rfSha = rf.sha256?.trim()?.lowercase(Locale.ROOT).orEmpty()
                                    val matched = trackedModels
                                        .filter { m ->
                                            val localFile = m.localPath?.let { java.io.File(it) }
                                            if (m.status == com.shounak.localmeshai.models.ModelStatus.Available &&
                                                (localFile == null || !localFile.isFile)
                                            ) {
                                                return@filter false
                                            }
                                            val modelSha = m.sha256?.trim()?.lowercase(Locale.ROOT).orEmpty()
                                            val specShaMatch = rfSha.isNotBlank() &&
                                                m.downloadSpec?.artifacts?.any {
                                                    it.expectedSha256?.trim()?.lowercase(Locale.ROOT) == rfSha
                                                } == true
                                            if ((rfSha.isNotBlank() && modelSha.isNotBlank() && rfSha == modelSha) || specShaMatch) {
                                                return@filter true
                                            }
                                            val bundleMatch = m.bundle?.allArtifacts?.any { art ->
                                                art.displayName.equals(baseName, ignoreCase = true) ||
                                                    art.displayName.equals(rf.path, ignoreCase = true)
                                            } == true
                                            val specArtifact = m.downloadSpec?.artifacts?.firstOrNull { art ->
                                                art.fileName.equals(baseName, ignoreCase = true) ||
                                                    art.fileName.equals(rf.path, ignoreCase = true) ||
                                                    art.downloadUrl.substringBefore('?').endsWith("/$baseName", ignoreCase = true)
                                            }
                                            val nameMatches = m.fileName.equals(baseName, ignoreCase = true) ||
                                                localFile?.name.equals(baseName, ignoreCase = true) ||
                                                bundleMatch ||
                                                specArtifact != null
                                            if (!nameMatches) return@filter false
                                            val repoReferenced = m.downloadSpec?.repository?.equals(repoInfo.repoId, ignoreCase = true) == true ||
                                                m.url?.contains(repoInfo.repoId, ignoreCase = true) == true ||
                                                m.modelPageUrl?.contains(repoInfo.repoId, ignoreCase = true) == true ||
                                                m.description.contains(repoInfo.repoId, ignoreCase = true)
                                            val sizeMatches = rf.sizeBytes <= 0L ||
                                                localFile?.length() == rf.sizeBytes ||
                                                (m.expectedFileSizeBytes > 0L && m.expectedFileSizeBytes == rf.sizeBytes) ||
                                                (m.totalBytes > 0L && m.totalBytes == rf.sizeBytes) ||
                                                (specArtifact != null && specArtifact.expectedSizeBytes > 0L && specArtifact.expectedSizeBytes == rf.sizeBytes)
                                            repoReferenced || sizeMatches
                                        }
                                        .maxByOrNull { statusPriority(it.status) }
                                    if (matched != null) put(rf.path, matched.id)
                                }
                            }
                        }
                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            filtered.forEach { file ->
                                val checked = file.path in selectedPaths
                                val automatic = file.path in plan.automaticPaths
                                val key = remember(repoInfo.repoId, repoInfo.commitSha, file.path) {
                                    com.shounak.localmeshai.utils.RepositoryFileTransfer.key(repoInfo.repoId, repoInfo.commitSha, file.path)
                                }
                                val download = repositoryDownloadStates[key] ?: repositoryDownloadStates.values.firstOrNull { st ->
                                    st.repoId.equals(repoInfo.repoId, ignoreCase = true) &&
                                        st.filePath.equals(file.path, ignoreCase = true) &&
                                        (st.isActive || st.isCompleted)
                                }
                                val matchedModel = modelIdByFile[file.path]?.let { matchedId ->
                                    mainViewModel.availableModels.firstOrNull { it.id == matchedId }
                                }
                                val isModelDownloading = matchedModel?.status == com.shounak.localmeshai.models.ModelStatus.Downloading
                                val isModelPaused = matchedModel?.status == com.shounak.localmeshai.models.ModelStatus.Paused
                                val isAlreadyDownloaded = matchedModel?.status == com.shounak.localmeshai.models.ModelStatus.Available ||
                                    download?.isCompleted == true
                                val downloadedColor = Color(0xFF22C55E)
                                val downloadingColor = MaterialTheme.colorScheme.primary
                                val pausedColor = Color(0xFFF59E0B)
                                val modelProgress = matchedModel?.progress ?: 0f
                                val pct = (modelProgress * 100f).toInt().coerceIn(0, 100)
                                Row(modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                                    .background(
                                        when {
                                            checked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                            isModelDownloading -> downloadingColor.copy(alpha = 0.10f)
                                            isModelPaused -> pausedColor.copy(alpha = 0.08f)
                                            isAlreadyDownloaded -> downloadedColor.copy(alpha = 0.08f)
                                            else -> Color.Transparent
                                        },
                                        RoundedCornerShape(8.dp)
                                    )
                                    .border(
                                        0.7.dp,
                                        when {
                                            checked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                            isModelDownloading -> downloadingColor.copy(alpha = 0.55f)
                                            isModelPaused -> pausedColor.copy(alpha = 0.45f)
                                            isAlreadyDownloaded -> downloadedColor.copy(alpha = 0.45f)
                                            else -> MaterialTheme.colorScheme.outlineVariant
                                        },
                                        RoundedCornerShape(8.dp)
                                    )
                                    .toggleable(value = checked, enabled = !isSubmittingVariant && !isModelDownloading, role = Role.Checkbox,
                                        onValueChange = { mainViewModel.toggleHfFile(file.path) })
                                    .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TickFileSelector(checked)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(file.path, style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            fontWeight = if (checked || isAlreadyDownloaded || isModelDownloading || isModelPaused) FontWeight.Bold else FontWeight.Normal)
                                        val variant = variantByMainPath[file.path]
                                        val unsupportedReason = if (!automatic && variant == null) {
                                            com.shounak.localmeshai.utils.RepositoryFileSelection.classifyUnsupportedDownloadFile(file.path)
                                        } else null
                                        val category = when {
                                            automatic -> "Included automatically"
                                            variant != null -> "${variant.backendDisplayLabel} • checked before download"
                                            file.isProjector -> "Vision projector companion"
                                            unsupportedReason != null -> "Unsupported • won't download"
                                            else -> "Files only / companion"
                                        }
                                        val memoryLevel = remember(totalRamGiB, file.sizeBytes, variant?.totalSizeBytes, variant?.format, variant?.hasVisionCapability) {
                                            if (variant != null && !file.isProjector) {
                                                com.shounak.localmeshai.utils.ModelMemoryAssessment.assessFileForDeviceRam(
                                                    totalRamGiB = totalRamGiB,
                                                    fileSizeBytes = variant.totalSizeBytes.takeIf { it > 0L } ?: file.sizeBytes,
                                                    format = variant.format,
                                                    includeVisionOverhead = variant.hasVisionCapability
                                                )
                                            } else {
                                                com.shounak.localmeshai.utils.ModelMemoryAssessment.MemoryWarningLevel.Ok
                                            }
                                        }
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            itemVerticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "${repositoryFileSize(file.sizeBytes)} • $category",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when {
                                                    unsupportedReason != null -> MaterialTheme.colorScheme.error
                                                    automatic -> MaterialTheme.colorScheme.primary
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                            if (memoryLevel == com.shounak.localmeshai.utils.ModelMemoryAssessment.MemoryWarningLevel.Low) {
                                                val lowColor = MaterialTheme.colorScheme.error
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = lowColor.copy(alpha = 0.18f),
                                                    border = BorderStroke(0.6.dp, lowColor.copy(alpha = 0.50f))
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Icon(AppIcons.Memory, contentDescription = null, tint = lowColor, modifier = Modifier.size(11.dp))
                                                        Text("Low memory", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = lowColor)
                                                    }
                                                }
                                            } else if (memoryLevel == com.shounak.localmeshai.utils.ModelMemoryAssessment.MemoryWarningLevel.Tight) {
                                                val tightColor = Color(0xFFF59E0B)
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = tightColor.copy(alpha = 0.16f),
                                                    border = BorderStroke(0.6.dp, tightColor.copy(alpha = 0.45f))
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Icon(AppIcons.Memory, contentDescription = null, tint = tightColor, modifier = Modifier.size(11.dp))
                                                        Text("Memory tight", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = tightColor)
                                                    }
                                                }
                                            }
                                        }
                                        if (variant != null && (variant.hasVisionCapability || variant.hasAudioCapability || variant.isSpeechModel) && !file.isProjector) {
                                            val visionColor = Color(0xFF2DD4BF)
                                            val audioColor = Color(0xFFA78BFA)
                                            val multiColor = Color(0xFF38BDF8)
                                            val speechColor = Color(0xFF34D399)
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                                itemVerticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (variant.isSpeechModel) {
                                                    val speechLabel = if (variant.isTextToSpeechModel) "Speech • TTS" else "Speech • STT"
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = speechColor.copy(alpha = 0.14f),
                                                        border = BorderStroke(0.6.dp, speechColor.copy(alpha = 0.42f))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Icon(AppIcons.Mic, contentDescription = null, tint = speechColor, modifier = Modifier.size(11.dp))
                                                            Text(speechLabel, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = speechColor)
                                                        }
                                                    }
                                                }
                                                if (variant.hasMultimodalCapability) {
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = multiColor.copy(alpha = 0.14f),
                                                        border = BorderStroke(0.6.dp, multiColor.copy(alpha = 0.42f))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Icon(AppIcons.AutoAwesome, contentDescription = null, tint = multiColor, modifier = Modifier.size(11.dp))
                                                            Text("Multimodal", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = multiColor)
                                                        }
                                                    }
                                                }
                                                if (variant.hasVisionCapability) {
                                                    val visionLabel = when {
                                                        variant.projectorFile != null -> "Includes vision (${variant.projectorFile.fileName})"
                                                        variant.format == com.shounak.localmeshai.models.ModelFormat.GGUF && variant.availableProjectors.isEmpty() -> "Vision (pair mmproj)"
                                                        else -> "Includes vision capability"
                                                    }
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = visionColor.copy(alpha = 0.14f),
                                                        border = BorderStroke(0.6.dp, visionColor.copy(alpha = 0.42f))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Icon(AppIcons.Visibility, contentDescription = null, tint = visionColor, modifier = Modifier.size(11.dp))
                                                            Text(
                                                                text = visionLabel,
                                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                                                color = visionColor,
                                                                maxLines = 1,
                                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                }
                                                if (variant.hasAudioCapability && !variant.isSpeechModel) {
                                                    val audioLabel = if (variant.format == com.shounak.localmeshai.models.ModelFormat.GGUF && variant.projectorFile == null) {
                                                        "Audio (needs projector)"
                                                    } else {
                                                        "Includes audio"
                                                    }
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = audioColor.copy(alpha = 0.14f),
                                                        border = BorderStroke(0.6.dp, audioColor.copy(alpha = 0.42f))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Icon(AppIcons.Audiotrack, contentDescription = null, tint = audioColor, modifier = Modifier.size(11.dp))
                                                            Text(
                                                                text = audioLabel,
                                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                                                color = audioColor,
                                                                maxLines = 1,
                                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        if (isModelDownloading) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = downloadingColor.copy(alpha = 0.16f),
                                                border = BorderStroke(0.6.dp, downloadingColor.copy(alpha = 0.45f))
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(10.dp),
                                                        strokeWidth = 1.5.dp,
                                                        color = downloadingColor
                                                    )
                                                    Text(
                                                        text = if (pct > 0) "Downloading • $pct%" else "Downloading…",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
                                                        color = downloadingColor
                                                    )
                                                }
                                            }
                                            if (modelProgress > 0f) {
                                                LinearProgressIndicator(
                                                    progress = { modelProgress.coerceIn(0f, 1f) },
                                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp).height(3.dp).clip(RoundedCornerShape(999.dp)),
                                                    color = downloadingColor,
                                                    trackColor = downloadingColor.copy(alpha = 0.18f)
                                                )
                                            }
                                        } else if (isModelPaused) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = pausedColor.copy(alpha = 0.16f),
                                                border = BorderStroke(0.6.dp, pausedColor.copy(alpha = 0.45f))
                                            ) {
                                                Text(
                                                    text = if (pct > 0) "Paused • $pct%" else "Paused",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
                                                    color = pausedColor,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        } else if (isAlreadyDownloaded && download?.isActive != true) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = downloadedColor.copy(alpha = 0.16f),
                                                border = BorderStroke(0.6.dp, downloadedColor.copy(alpha = 0.45f))
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = AppIcons.Check,
                                                        contentDescription = null,
                                                        tint = downloadedColor,
                                                        modifier = Modifier.size(11.dp)
                                                    )
                                                    Text(
                                                        text = if (matchedModel?.status == com.shounak.localmeshai.models.ModelStatus.Available) "Downloaded" else "Saved in Repository Files",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
                                                        color = downloadedColor
                                                    )
                                                }
                                            }
                                        } else {
                                            download?.let { st ->
                                                if (st.isActive) {
                                                    val repoProgress = if (st.totalBytes > 0L) {
                                                        (st.bytesDownloaded.toFloat() / st.totalBytes.toFloat()).coerceIn(0f, 1f)
                                                    } else -1f
                                                    if (repoProgress >= 0f) {
                                                        LinearProgressIndicator(
                                                            progress = { repoProgress },
                                                            modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(3.5.dp).clip(RoundedCornerShape(999.dp)),
                                                            color = downloadingColor,
                                                            trackColor = downloadingColor.copy(alpha = 0.18f)
                                                        )
                                                    } else {
                                                        LinearProgressIndicator(
                                                            modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(3.5.dp).clip(RoundedCornerShape(999.dp)),
                                                            color = downloadingColor,
                                                            trackColor = downloadingColor.copy(alpha = 0.18f)
                                                        )
                                                    }
                                                }
                                                Text(
                                                    st.description,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (st.isActive) downloadingColor else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    if (download?.isActive == true) {
                                        com.shounak.localmeshai.utils.SolusGlassTextButton(
                                            onClick = { com.shounak.localmeshai.utils.RepositoryFileDownloads.cancelOne(context, key) },
                                            accentColor = MaterialTheme.colorScheme.error
                                        ) {
                                            Text("Cancel", color = MaterialTheme.colorScheme.error)
                                        }
                                    } else {
                                        download?.localPath?.let { path ->
                                            val localFile = java.io.File(path)
                                            com.shounak.localmeshai.utils.SolusGlassTextButton(
                                                onClick = {
                                                    com.shounak.localmeshai.ui.components.InAppFileViewer.openOrLaunchExternal(
                                                        context = context,
                                                        file = localFile,
                                                        onShowInApp = { previewTarget = it to repoInfo.repoId }
                                                    )
                                                }
                                            ) { Text("Open") }
                                        }
                                    }
                                }
                            }
                        }
                        if (filtered.isEmpty()) Text("No files match this filter.", style = MaterialTheme.typography.bodySmall)
                        val automaticFiles = plan.downloadFiles.filter { it.path in plan.automaticPaths }
                        if (automaticFiles.isNotEmpty()) {
                            Text("Automatic bundle files (${automaticFiles.size})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                automaticFiles.forEach { Text("• ${it.path} (${repositoryFileSize(it.sizeBytes)})", style = MaterialTheme.typography.labelSmall) }
                            }
                        }
                        if (selectionSecurityReport != null && selectionSecurityReport.findings.isNotEmpty()) {
                            val secBlocked = selectionSecurityReport.verdict == com.shounak.localmeshai.security.Verdict.Block
                            val secColor = if (secBlocked) MaterialTheme.colorScheme.error else Color(0xFFF59E0B)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = secColor.copy(alpha = 0.12f),
                                border = BorderStroke(0.8.dp, secColor.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = if (secBlocked) "Security check: unsafe file(s) selected"
                                               else "Security check: review before downloading",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = secColor
                                    )
                                    selectionSecurityReport.findings
                                        .sortedByDescending { it.severity.ordinal }
                                        .take(5)
                                        .forEach { finding ->
                                            Text(
                                                text = "• ${finding.message}${finding.file?.let { " ($it)" } ?: ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                }
                            }
                        }
                        if (plan.unsupportedFiles.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "Unsupported file(s) skipped (${plan.unsupportedFiles.size})",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    plan.unsupportedFiles.take(5).forEach { (uFile, reason) ->
                                        Text(
                                            text = "• ${uFile.path}: $reason",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (plan.unsupportedFiles.size > 5) {
                                        Text(
                                            text = "• +${plan.unsupportedFiles.size - 5} more unsupported file(s)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        if (plan.models.isNotEmpty()) Text("${plan.models.size} model bundle(s); ${plan.extraFiles.size} other file(s). Additional export-declared assets are fetched when needed.", style = MaterialTheme.typography.bodySmall)
                        if (plan.extraFiles.isNotEmpty()) Text("Other files stay accessible in Model Manager → Repository Files (with live progress, Cancel, Open, and Delete).", style = MaterialTheme.typography.bodySmall)
                        submissionSummary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                        (variantSubmissionError ?: actionError)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        val hfBlocked = selectionSecurityReport?.verdict == com.shounak.localmeshai.security.Verdict.Block
                        var confirmBlockedHfDownload by remember(repoInfo.repoId, selectedPaths) { mutableStateOf(false) }
                        LiquidGlassButton(
                            onClick = {
                                actionError = null
                                if (hfBlocked) confirmBlockedHfDownload = true
                                else mainViewModel.downloadSelectedHuggingFaceFiles(sheetSessionId)
                            },
                            enabled = plan.downloadFiles.isNotEmpty() && !isSubmittingVariant, hazeState = hazeState,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp),
                            tintColor = if (hfBlocked) MaterialTheme.colorScheme.error.copy(alpha = 0.24f)
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                        ) {
                            if (isSubmittingVariant) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (hfBlocked) AppIcons.Warning else AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(when {
                                isSubmittingVariant -> "Checking and queuing files…"
                                plan.downloadFiles.isEmpty() && plan.unsupportedFiles.isNotEmpty() -> "Only unsupported files selected"
                                plan.downloadFiles.isEmpty() -> "Select files to download"
                                hfBlocked -> "Download anyway (${plan.downloadFiles.size} files)"
                                else -> "Download ${plan.downloadFiles.size} files • ${repositoryFileSize(plan.downloadFiles.sumOf { it.sizeBytes })}"
                            })
                        }
                        if (confirmBlockedHfDownload) {
                            com.shounak.localmeshai.features.GlassActionDialog(
                                hazeState = hazeState,
                                onDismiss = { confirmBlockedHfDownload = false },
                                title = "Security warning",
                                confirmLabel = "Download anyway",
                                destructive = true,
                                onConfirm = {
                                    confirmBlockedHfDownload = false
                                    mainViewModel.downloadSelectedHuggingFaceFiles(sheetSessionId)
                                }
                            ) {
                                Text("One or more selected files were flagged as unsafe (executable, pickle, or unsafe path). Solus never needs scripts or pickle files to run models.")
                            }
                        }
                        if (plan.models.isNotEmpty()) {
                            com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                onClick = { actionError = null; mainViewModel.downloadSelectedHuggingFaceFiles(sheetSessionId, filesOnly = true) },
                                enabled = selectedPaths.isNotEmpty() && !isSubmittingVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Save files only (no model import)")
                            }
                        }
                    }
                }
            }

            HfResolutionUiState.Idle -> {
                // Show direct download option when input is a supported direct file format
                val cleanUrl = inputUrl.trim()
                val isDirectFormat = cleanUrl.isNotBlank() && (
                    cleanUrl.endsWith(".gguf", ignoreCase = true) ||
                    cleanUrl.endsWith(".tflite", ignoreCase = true) ||
                    cleanUrl.endsWith(".task", ignoreCase = true) ||
                    cleanUrl.endsWith(".litertlm", ignoreCase = true) ||
                    cleanUrl.endsWith(".zip", ignoreCase = true) ||
                    cleanUrl.contains(".gguf?", ignoreCase = true) ||
                    cleanUrl.contains(".tflite?", ignoreCase = true) ||
                    cleanUrl.contains(".task?", ignoreCase = true) ||
                    cleanUrl.contains(".litertlm?", ignoreCase = true)
                )
                if (isDirectFormat) {
                    val isSubmittingDirect by mainViewModel.isSubmittingDirectDownload.collectAsState()
                    val directError by mainViewModel.directSubmissionError.collectAsState()
                    DirectDownloadFallbackCard(
                        inputUrl = cleanUrl,
                        directName = directName,
                        onNameChange = { mainViewModel.updateDirectName(it) },
                        directType = directType,
                        onTypeChange = { mainViewModel.updateDirectType(it) },
                        directSha256 = directSha256,
                        onShaChange = { mainViewModel.updateDirectSha256(it) },
                        hazeState = hazeState,
                        isSubmitting = isSubmittingDirect,
                        errorMessage = directError ?: actionError,
                        onSubmit = {
                            actionError = null
                            mainViewModel.clearDirectSubmissionError()
                            val cleanSha = directSha256.trim().ifBlank { null }
                            mainViewModel.submitDirectDownload(
                                sheetSessionId = sheetSessionId,
                                name = directName,
                                url = cleanUrl,
                                type = directType,
                                sha256 = cleanSha
                            )
                        }
                    )
                } else {
                    if (isSearching) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Searching Hugging Face…", style = MaterialTheme.typography.bodyMedium)
                        }
                    } else if (searchError != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
                            border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = searchError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else if (searchResults.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Results (${searchResults.size})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val visionAccent = Color(0xFF2DD4BF)
                            searchResults.forEach { item ->
                                val relAge = remember(item.lastModified) {
                                    com.shounak.localmeshai.utils.HuggingFaceModelResolver.formatRelativeAge(item.lastModified)
                                }
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                                    border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            actionError = null
                                            mainViewModel.openHuggingFaceRepoFromSearch(item.repoId)
                                        }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = item.author,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.modelName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            itemVerticalAlignment = Alignment.CenterVertically
                                        ) {
                                            when {
                                                item.isTextToImage -> {
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                                                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Icon(AppIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(11.dp))
                                                            Text("Image Gen", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.tertiary)
                                                        }
                                                    }
                                                }
                                                item.isSpeech -> {
                                                    val speechAccent = Color(0xFF34D399)
                                                    val speechLabel = if (item.isTextToSpeech) "Speech • TTS" else "Speech • STT"
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = speechAccent.copy(alpha = 0.16f),
                                                        border = BorderStroke(0.6.dp, speechAccent.copy(alpha = 0.45f))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Icon(AppIcons.Mic, contentDescription = null, tint = speechAccent, modifier = Modifier.size(11.dp))
                                                            Text(speechLabel, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = speechAccent)
                                                        }
                                                    }
                                                }
                                                item.isVision || item.isAudio -> {
                                                    val audioAccent = Color(0xFFA78BFA)
                                                    val multiAccent = Color(0xFF38BDF8)
                                                    if (item.isMultimodal) {
                                                        Surface(
                                                            shape = RoundedCornerShape(999.dp),
                                                            color = multiAccent.copy(alpha = 0.16f),
                                                            border = BorderStroke(0.6.dp, multiAccent.copy(alpha = 0.45f))
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                            ) {
                                                                Icon(AppIcons.AutoAwesome, contentDescription = null, tint = multiAccent, modifier = Modifier.size(11.dp))
                                                                Text("Multimodal", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = multiAccent)
                                                            }
                                                        }
                                                    }
                                                    if (item.isVision) {
                                                        Surface(
                                                            shape = RoundedCornerShape(999.dp),
                                                            color = visionAccent.copy(alpha = 0.16f),
                                                            border = BorderStroke(0.6.dp, visionAccent.copy(alpha = 0.45f))
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                            ) {
                                                                Icon(AppIcons.Visibility, contentDescription = null, tint = visionAccent, modifier = Modifier.size(11.dp))
                                                                Text("Vision", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = visionAccent)
                                                            }
                                                        }
                                                    }
                                                    if (item.isAudio) {
                                                        Surface(
                                                            shape = RoundedCornerShape(999.dp),
                                                            color = audioAccent.copy(alpha = 0.16f),
                                                            border = BorderStroke(0.6.dp, audioAccent.copy(alpha = 0.45f))
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                            ) {
                                                                Icon(AppIcons.Audiotrack, contentDescription = null, tint = audioAccent, modifier = Modifier.size(11.dp))
                                                                Text("Audio", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = audioAccent)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            if (relAge != null) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Icon(AppIcons.Schedule, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    Text(relAge, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            if (item.downloads > 0L) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    Text(
                                                        com.shounak.localmeshai.utils.HuggingFaceModelResolver.formatCompactCount(item.downloads),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            if (item.likes > 0L) {
                                                Text(
                                                    "♥ ${com.shounak.localmeshai.utils.HuggingFaceModelResolver.formatCompactCount(item.likes)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (cleanUrl.isNotBlank() && mainViewModel.isHuggingFaceSearchQuery(cleanUrl)) {
                        Text(
                            text = "No matching Hugging Face models found. Try another name, author filter, or paste a repo URL.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TickFileSelector(selected: Boolean) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
    val shape = RoundedCornerShape(6.dp)

    Box(
        modifier = Modifier
            .size(22.dp)
            .border(
                width = if (selected) 0.dp else 1.5.dp,
                color = if (selected) Color.Transparent else outlineColor,
                shape = shape
            )
            .background(
                color = if (selected) primaryColor else Color.Transparent,
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private fun repositoryFileSize(bytes: Long): String = when {
    bytes <= 0 -> "size unknown"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KiB"
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MiB", bytes / (1024.0 * 1024))
    else -> String.format(Locale.US, "%.2f GiB", bytes / (1024.0 * 1024 * 1024))
}

@Composable
private fun DirectDownloadFallbackCard(
    inputUrl: String,
    directName: String,
    onNameChange: (String) -> Unit,
    directType: ModelType,
    onTypeChange: (ModelType) -> Unit,
    directSha256: String,
    onShaChange: (String) -> Unit,
    hazeState: HazeState,
    isSubmitting: Boolean = false,
    errorMessage: String? = null,
    onSubmit: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = RoundedCornerShape(16.dp),
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                borderAlpha = 0.35f
            ),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Direct Model Download",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Direct HTTP model URLs: .gguf, .task, .litertlm, .onnx, .tflite, .safetensors. Portable models also require config.json and tokenizer.json at the same URL folder.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            OutlinedTextField(
                value = directName,
                onValueChange = onNameChange,
                enabled = !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                label = { Text("Model Name (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (directType == ModelType.Text) {
                    com.shounak.localmeshai.utils.SolusGlassFilledButton(
                        onClick = { onTypeChange(ModelType.Text) },
                        enabled = !isSubmitting,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text("Text (LLM)") }
                } else {
                    com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                        onClick = { onTypeChange(ModelType.Text) },
                        enabled = !isSubmitting,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text("Text (LLM)") }
                }
                if (directType == ModelType.Vision) {
                    com.shounak.localmeshai.utils.SolusGlassFilledButton(
                        onClick = { onTypeChange(ModelType.Vision) },
                        enabled = !isSubmitting,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text("Vision / Multimodal") }
                } else {
                    com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                        onClick = { onTypeChange(ModelType.Vision) },
                        enabled = !isSubmitting,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text("Vision / Multimodal") }
                }
            }

            OutlinedTextField(
                value = directSha256,
                onValueChange = onShaChange,
                enabled = !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                label = { Text("SHA-256 Checksum (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            LiquidGlassButton(
                onClick = onSubmit,
                hazeState = hazeState,
                enabled = inputUrl.isNotBlank() && !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Adding and Enqueueing...")
                } else {
                    Icon(AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Add and Download Model")
                }
            }
        }
    }
}
