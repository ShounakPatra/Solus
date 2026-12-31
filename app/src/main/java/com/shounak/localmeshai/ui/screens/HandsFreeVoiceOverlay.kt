package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.state.VoiceModePhase
import com.shounak.localmeshai.models.state.VoiceModeUiState
import com.shounak.localmeshai.ui.components.LiveAuroraBackground
import com.shounak.localmeshai.utils.GlassDropdownMenu
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState

/**
 * Fullscreen Obsidian Dark Glassmorphism overlay for Milestone 2 Hands-Free Two-Way Offline Voice Mode.
 */
@Composable
fun HandsFreeVoiceOverlay(
    state: VoiceModeUiState,
    hazeState: HazeState,
    activeModelName: String?,
    availableModels: List<ModelInfo> = emptyList(),
    selectedModelIdOrPath: String? = null,
    isModelInitializing: Boolean = false,
    isModelReady: Boolean = false,
    onSelectModel: (ModelInfo) -> Unit = {},
    onDownloadVoiceAssets: () -> Unit,
    onOpenModelsTab: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val phaseAccent by animateColorAsState(
        targetValue = when (state.phase) {
            VoiceModePhase.Initializing -> Color(0xFF60A5FA)
            VoiceModePhase.Listening -> if (state.isMuted) Color(0xFF94A3B8) else Color(0xFF38BDF8)
            VoiceModePhase.Transcribing -> Color(0xFFF59E0B)
            VoiceModePhase.Thinking -> Color(0xFFA855F7)
            VoiceModePhase.Speaking -> Color(0xFF10B981)
            VoiceModePhase.MissingAssets -> Color(0xFF38BDF8)
            VoiceModePhase.Error -> colors.error
            VoiceModePhase.Idle -> Color(0xFF94A3B8)
        },
        label = "voice_phase_accent"
    )

    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val isActivelyAnimating = !reduceMotion && (
        state.phase == VoiceModePhase.Listening ||
            state.phase == VoiceModePhase.Transcribing ||
            state.phase == VoiceModePhase.Thinking ||
            state.phase == VoiceModePhase.Speaking
        )
    val idleBreath = if (!isActivelyAnimating) {
        1f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "voice_orb_pulse")
        infiniteTransition.animateFloat(
            initialValue = 0.96f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(1400),
                repeatMode = RepeatMode.Reverse
            ),
            label = "voice_orb_breath"
        ).value
    }
    val levelScale by animateFloatAsState(
        targetValue = if (state.phase == VoiceModePhase.Initializing) 1f else 1f + (state.micLevel * 0.48f).coerceIn(0f, 0.48f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "voice_mic_scale"
    )
    val smoothMicLevel by animateFloatAsState(
        targetValue = if (state.isMuted && state.phase == VoiceModePhase.Listening) 0f else state.micLevel.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "voice_smooth_mic_level"
    )
    var wavePhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state.phase, state.isMuted, isActivelyAnimating) {
        if (!isActivelyAnimating) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val speed = when {
                        state.isMuted && state.phase == VoiceModePhase.Listening -> 0.6f
                        state.phase == VoiceModePhase.Speaking -> 7.2f
                        state.phase == VoiceModePhase.Thinking || state.phase == VoiceModePhase.Transcribing -> 4.6f
                        else -> 5.4f
                    }
                    wavePhase = (wavePhase + dt * speed) % (2f * PI.toFloat() * 100f)
                }
                lastNanos = nanos
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF060913).copy(alpha = 0.985f))
    ) {
        LiveAuroraBackground(
            accentColor = phaseAccent,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hands-Free Voice",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface
                    )
                    Text(
                        text = activeModelName?.let { "Offline · $it" } ?: "100% On-Device",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }

                LiquidGlassButton(
                    onClick = onClose,
                    hazeState = hazeState,
                    modifier = Modifier.size(40.dp),
                    shape = CircleShape,
                    tintColor = colors.surfaceContainerHighest,
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = "Exit voice mode",
                        tint = colors.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Status Pill
            val statusLabel = when {
                state.phase == VoiceModePhase.Listening && state.isMuted -> "Muted"
                (state.phase == VoiceModePhase.Thinking || state.phase == VoiceModePhase.Speaking) && state.isMuted ->
                    "${state.phase.displayLabel} · Mic muted"
                state.phase == VoiceModePhase.Idle && isModelInitializing -> "Waiting for LLM…"
                state.phase == VoiceModePhase.Idle && !isModelReady -> "Idle · LLM not ready"
                else -> state.phase.displayLabel
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = phaseAccent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, phaseAccent.copy(alpha = 0.55f))
            ) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = phaseAccent,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            // Center Content: Missing Assets OR Live Orb + Transcript
            LaunchedEffect(state.phase, state.readiness.allReady, state.isDownloadingAssets) {
                if (state.phase == VoiceModePhase.MissingAssets && state.readiness.allReady && !state.isDownloadingAssets) {
                    onRetry()
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (state.phase == VoiceModePhase.MissingAssets) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassEffect(
                                hazeState = hazeState,
                                shape = RoundedCornerShape(24.dp),
                                blurRadius = 22.dp,
                                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.72f),
                                borderAlpha = 0.40f
                            )
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = AppIcons.VoiceWave,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Download Offline Voice Models",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Voice Mode runs 100% locally using Silero VAD, Whisper Tiny EN, and TinyVoca TTS. None are bundled in the APK.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            VoiceReadinessRow("Silero VAD ONNX (~2.3 MB)", state.readiness.hasSileroVad)
                            VoiceReadinessRow("Whisper Tiny EN INT8 (~43 MB)", state.readiness.hasWhisperStt)
                            VoiceReadinessRow("TinyVoca Neural TTS (~21.4 MB)", state.readiness.hasTinyVoca)
                        }

                        if (state.isDownloadingAssets) {
                            LinearProgressIndicator(
                                progress = { state.downloadProgress.coerceIn(0.01f, 0.99f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = Color(0xFF38BDF8)
                            )
                            Text(
                                text = state.downloadLabel.ifBlank { "Downloading voice models…" },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF38BDF8)
                            )
                        } else {
                            if (!state.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = state.errorMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.error,
                                    textAlign = TextAlign.Center
                                )
                            }
                            val assetsReadyNow = state.readiness.allReady
                            LiquidGlassButton(
                                onClick = if (assetsReadyNow) onRetry else onDownloadVoiceAssets,
                                hazeState = hazeState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.65f), RoundedCornerShape(12.dp)),
                                shape = RoundedCornerShape(12.dp),
                                tintColor = Color(0xFF38BDF8).copy(alpha = 0.28f),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Icon(AppIcons.Download, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (assetsReadyNow) "Start Voice Mode" else "Download Required Models",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    softWrap = true
                                )
                            }
                            com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = onOpenModelsTab) {
                                Text("Manage in Model Manager", color = colors.primary)
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Animated Voice Orb stays centered in the upper flex area so the
                        // subtitle box below stays anchored at a fixed position.
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(240.dp)
                                    .clip(CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(164.dp)
                                        .graphicsLayer {
                                            val s = (idleBreath * levelScale).coerceIn(0.9f, 1.44f)
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .clip(CircleShape)
                                        .background(
                                            Brush.radialGradient(
                                                listOf(
                                                    phaseAccent.copy(alpha = 0.44f),
                                                    phaseAccent.copy(alpha = 0.14f),
                                                    Color.Transparent
                                                )
                                            )
                                        )
                                )
                                Box(
                                    modifier = Modifier
                                        .size(134.dp)
                                        .graphicsLayer {
                                            val s = 0.96f + smoothMicLevel * 0.24f
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .clip(CircleShape)
                                        .border(1.dp, phaseAccent.copy(alpha = (0.14f + smoothMicLevel * 0.55f).coerceIn(0.14f, 0.72f)), CircleShape)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(112.dp)
                                        .clip(CircleShape)
                                        .background(phaseAccent.copy(alpha = 0.22f))
                                        .border(1.5.dp, phaseAccent.copy(alpha = 0.72f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (state.isMuted && state.phase == VoiceModePhase.Listening) {
                                        Icon(
                                            imageVector = AppIcons.MicOff,
                                            contentDescription = "Muted",
                                            tint = phaseAccent,
                                            modifier = Modifier.size(40.dp)
                                        )
                                    } else {
                                        VoiceIntensityBars(
                                            micLevel = smoothMicLevel,
                                            phase = state.phase,
                                            wavePhase = wavePhase,
                                            barColor = phaseAccent,
                                            modifier = Modifier.size(52.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Live Transcript & Streaming Reply Box (fixed height + previous colors without blur)
                        val subtitleScrollState = rememberScrollState()
                        var autoFollowSubtitleBottom by remember { mutableStateOf(true) }
                        LaunchedEffect(subtitleScrollState) {
                            snapshotFlow {
                                Triple(
                                    subtitleScrollState.isScrollInProgress,
                                    subtitleScrollState.value,
                                    subtitleScrollState.maxValue
                                )
                            }.collect { (dragging, value, max) ->
                                if (dragging) {
                                    autoFollowSubtitleBottom = (max - value) <= 32
                                } else if (max > 0 && value >= max - 8) {
                                    autoFollowSubtitleBottom = true
                                }
                            }
                        }
                        LaunchedEffect(state.lastUserTranscript) {
                            if (state.lastUserTranscript.isNotBlank() && !subtitleScrollState.isScrollInProgress) {
                                autoFollowSubtitleBottom = true
                                subtitleScrollState.animateScrollTo(subtitleScrollState.maxValue)
                            }
                        }
                        LaunchedEffect(state.spokenDisplayText, state.activeWordRange, state.errorMessage) {
                            if (autoFollowSubtitleBottom && !subtitleScrollState.isScrollInProgress) {
                                subtitleScrollState.animateScrollTo(subtitleScrollState.maxValue)
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp)
                                .glassEffect(
                                    hazeState = hazeState,
                                    shape = RoundedCornerShape(20.dp),
                                    blurRadius = 18.dp,
                                    tintColor = colors.surfaceContainer.copy(alpha = 0.65f),
                                    borderAlpha = 0.35f
                                )
                                .padding(16.dp)
                                .verticalScroll(subtitleScrollState),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                                if (!state.errorMessage.isNullOrBlank()) {
                                    Text(
                                        text = state.errorMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.error
                                    )
                                }
                                val displayCaption = state.spokenDisplayText.ifBlank { state.streamingAssistantText }
                                if (state.lastUserTranscript.isNotBlank()) {
                                    Text(
                                        text = "You: ${state.lastUserTranscript}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface
                                    )
                                } else if (state.phase == VoiceModePhase.Idle && displayCaption.isBlank()) {
                                    val idleText = when {
                                        !activeModelName.isNullOrBlank() && isModelInitializing ->
                                            "Initializing $activeModelName… Silero VAD, Whisper STT, and TinyVoca TTS sit idle until the LLM is ready."
                                        !activeModelName.isNullOrBlank() && !isModelReady ->
                                            "$activeModelName is not initialized yet. Voice engines sit idle until the LLM is initialized."
                                        else ->
                                            "Select a downloaded chat model below to start Voice Mode. Hearing and speaking models sit idle until the LLM is initialized."
                                    }
                                    Text(
                                        text = idleText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else if (state.phase == VoiceModePhase.Initializing && displayCaption.isBlank()) {
                                    Text(
                                        text = "Initializing Silero VAD, Whisper STT, and TinyVoca voice engines…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else if (state.phase == VoiceModePhase.Listening && displayCaption.isBlank()) {
                                    Text(
                                        text = if (state.isMuted) {
                                            "Microphone is muted — tap the mic button below to resume listening with Silero VAD and Whisper."
                                        } else {
                                            "Speak naturally — Solus listens with Silero VAD, transcribes locally with Whisper, and interrupts immediately if you speak over it."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (displayCaption.isNotBlank()) {
                                    val annotatedCaption = remember(
                                        displayCaption,
                                        state.activeWordRange,
                                        colors.onSurface,
                                        colors.onSurfaceVariant
                                    ) {
                                        androidx.compose.ui.text.buildAnnotatedString {
                                            append(displayCaption)
                                            val wr = state.activeWordRange
                                            if (!wr.isEmpty() && wr.first in 0 until displayCaption.length) {
                                                val safeEnd = (wr.last + 1).coerceAtMost(displayCaption.length)
                                                if (safeEnd > wr.first) {
                                                    addStyle(
                                                        style = androidx.compose.ui.text.SpanStyle(
                                                            color = Color.White,
                                                            fontWeight = FontWeight.SemiBold,
                                                            background = Color(0xFF38BDF8).copy(alpha = 0.28f)
                                                        ),
                                                        start = wr.first,
                                                        end = safeEnd
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Text(
                                        text = annotatedCaption,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurface.copy(alpha = 0.90f)
                                    )
                                } else if (state.phase == VoiceModePhase.Thinking) {
                                    Text(
                                        text = "Preparing spoken reply…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                            }
                        }
                }
            }

            // Bottom Control Bar
            if (state.phase != VoiceModePhase.MissingAssets) {
                var modelMenuExpanded by remember { mutableStateOf(false) }
                var modelMenuDismissedAtMs by remember { mutableStateOf(0L) }
                val arrowRotation by animateFloatAsState(
                    targetValue = if (modelMenuExpanded) 180f else 0f,
                    label = "voice_model_arrow_rotation"
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val interruptVisible = state.phase == VoiceModePhase.Speaking ||
                        state.phase == VoiceModePhase.Thinking ||
                        state.phase == VoiceModePhase.Transcribing
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = interruptVisible,
                            enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.92f, animationSpec = tween(160)),
                            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.92f, animationSpec = tween(140))
                        ) {
                            LiquidGlassButton(
                                onClick = onInterrupt,
                                hazeState = hazeState,
                                modifier = Modifier
                                    .height(42.dp)
                                    .border(1.dp, phaseAccent.copy(alpha = 0.65f), RoundedCornerShape(21.dp)),
                                shape = RoundedCornerShape(21.dp),
                                tintColor = phaseAccent.copy(alpha = 0.24f),
                                contentPadding = PaddingValues(horizontal = 18.dp)
                            ) {
                                Icon(AppIcons.Stop, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Interrupt", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidGlassButton(
                            onClick = onToggleMute,
                            hazeState = hazeState,
                            modifier = Modifier
                                .size(56.dp)
                                .border(
                                    1.dp,
                                    if (state.isMuted) colors.error.copy(alpha = 0.6f) else colors.outline.copy(alpha = 0.45f),
                                    CircleShape
                                ),
                            shape = CircleShape,
                            tintColor = if (state.isMuted) colors.error.copy(alpha = 0.22f) else colors.surfaceContainerHighest,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = if (state.isMuted) AppIcons.MicOff else AppIcons.Mic,
                                contentDescription = if (state.isMuted) "Unmute mic" else "Mute mic",
                                tint = if (state.isMuted) colors.error else colors.onSurface,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        // Always-available model selector replacing Retry Voice
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            LiquidGlassButton(
                                onClick = {
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (modelMenuExpanded) {
                                        modelMenuExpanded = false
                                        modelMenuDismissedAtMs = 0L
                                    } else if (now - modelMenuDismissedAtMs < 350L) {
                                        modelMenuDismissedAtMs = 0L
                                    } else {
                                        modelMenuExpanded = true
                                    }
                                },
                                hazeState = hazeState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .border(
                                        1.dp,
                                        if (activeModelName.isNullOrBlank()) colors.primary.copy(alpha = 0.65f) else colors.outline.copy(alpha = 0.45f),
                                        RoundedCornerShape(26.dp)
                                    ),
                                shape = RoundedCornerShape(26.dp),
                                tintColor = if (activeModelName.isNullOrBlank()) colors.primary.copy(alpha = 0.22f) else colors.surfaceContainerHighest,
                                contentPadding = PaddingValues(horizontal = 14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    if (!activeModelName.isNullOrBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        isModelReady -> Color(0xFF4CAF50)
                                                        isModelInitializing -> Color(0xFFFFB300)
                                                        else -> colors.outline.copy(alpha = 0.55f)
                                                    }
                                                )
                                        )
                                        Spacer(Modifier.width(7.dp))
                                    }
                                    Text(
                                        text = activeModelName?.takeIf { it.isNotBlank() } ?: "Select model",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = AppIcons.Dropdown,
                                        contentDescription = "Select voice chat model",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .rotate(arrowRotation)
                                    )
                                }
                            }

                            GlassDropdownMenu(
                                expanded = modelMenuExpanded,
                                onDismissRequest = {
                                    if (modelMenuExpanded) {
                                        modelMenuDismissedAtMs = android.os.SystemClock.elapsedRealtime()
                                    }
                                    modelMenuExpanded = false
                                },
                                hazeState = hazeState,
                                offset = DpOffset(0.dp, (-6).dp),
                                transformOrigin = TransformOrigin(0.5f, 1f),
                                centerUnderAnchor = true,
                                modifier = Modifier
                                    .widthIn(min = 220.dp, max = 300.dp)
                                    .heightIn(max = 320.dp)
                            ) {
                                if (availableModels.isEmpty()) {
                                    DropdownMenuItem(
                                        text = {
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = "No chat models downloaded",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.onSurface
                                                )
                                                Text(
                                                    text = "Tap to open Model Manager",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.primary
                                                )
                                            }
                                        },
                                        onClick = {
                                            modelMenuExpanded = false
                                            onOpenModelsTab()
                                        }
                                    )
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 304.dp)
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        availableModels.forEach { model ->
                                            val isSelected = model.id == selectedModelIdOrPath || model.localPath == selectedModelIdOrPath
                                            DropdownMenuItem(
                                                text = {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(vertical = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = model.cleanDisplayName,
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                                color = if (isSelected) colors.primary else colors.onSurface,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = when {
                                                                    isSelected && isModelReady -> "Loaded"
                                                                    isSelected && isModelInitializing -> "Initializing…"
                                                                    model.supportsVision -> "Multimodal · ${model.size}"
                                                                    else -> "Text · ${model.size}"
                                                                },
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = if (isSelected && isModelReady) Color(0xFF4CAF50) else colors.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        if (isSelected) {
                                                            Spacer(Modifier.width(8.dp))
                                                            Icon(
                                                                imageVector = AppIcons.Check,
                                                                contentDescription = "Selected",
                                                                tint = colors.primary,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                    }
                                                },
                                                onClick = {
                                                    modelMenuDismissedAtMs = 0L
                                                    modelMenuExpanded = false
                                                    onSelectModel(model)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        LiquidGlassButton(
                            onClick = onClose,
                            hazeState = hazeState,
                            modifier = Modifier
                                .size(56.dp)
                                .border(1.dp, colors.error.copy(alpha = 0.65f), CircleShape),
                            shape = CircleShape,
                            tintColor = colors.error.copy(alpha = 0.24f),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "End voice mode",
                                tint = colors.error,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceReadinessRow(label: String, ready: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = if (ready) "Downloaded" else "Missing",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (ready) Color(0xFF10B981) else MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun VoiceIntensityBars(
    micLevel: Float,
    phase: VoiceModePhase,
    wavePhase: Float,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barCount = 5
        val envelopes = floatArrayOf(0.46f, 0.78f, 1.0f, 0.78f, 0.46f)
        val totalWidth = size.width
        val totalHeight = size.height
        val barWidth = totalWidth / 9.2f
        val gap = (totalWidth - barWidth * barCount) / (barCount - 1)
        val minHeight = barWidth * 1.25f
        val maxHeight = totalHeight * 0.92f

        if (phase == VoiceModePhase.Initializing || phase == VoiceModePhase.Idle) {
            for (i in 0 until barCount) {
                val h = minHeight
                val x = i * (barWidth + gap)
                val y = (totalHeight - h) * 0.5f
                drawRoundRect(
                    color = barColor.copy(alpha = 0.72f),
                    topLeft = Offset(x, y),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
            return@Canvas
        }

        val baseDrive = when (phase) {
            VoiceModePhase.Listening -> (micLevel * 1.35f).coerceIn(0f, 1f)
            VoiceModePhase.Speaking -> maxOf(0.48f, (micLevel * 1.1f).coerceIn(0f, 1f))
            VoiceModePhase.Thinking, VoiceModePhase.Transcribing -> maxOf(0.28f, (micLevel * 0.9f).coerceIn(0f, 1f))
            else -> 0f
        }

        for (i in 0 until barCount) {
            val osc = (sin(wavePhase + i * 1.15f) + 1f) * 0.5f
            val secondaryOsc = (sin(wavePhase * 1.7f - i * 0.85f) + 1f) * 0.5f
            val waveMod = 0.42f + 0.58f * (osc * 0.65f + secondaryOsc * 0.35f)
            val fraction = (0.14f + baseDrive * waveMod).coerceIn(0.12f, 1f) * envelopes[i]
            val h = (minHeight + (maxHeight - minHeight) * fraction).coerceIn(minHeight, maxHeight)
            val x = i * (barWidth + gap)
            val y = (totalHeight - h) * 0.5f
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
