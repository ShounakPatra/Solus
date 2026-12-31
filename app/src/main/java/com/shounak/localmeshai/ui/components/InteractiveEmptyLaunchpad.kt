package com.shounak.localmeshai.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.jellyOnTouch
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val AURORA_CYAN = Color(0xFF38BDF8)
private val AURORA_VIOLET = Color(0xFFA855F7)
private val AURORA_EMERALD = Color(0xFF10B981)
private val AURORA_GOLD = Color(0xFFF59E0B)

private enum class PromptDeckCategory(val label: String) {
    Mix("✨ Mix"),
    Think("🧠 Think"),
    Code("💻 Code"),
    Create("✍️ Create"),
    Quick("⚡ Quick")
}

private data class CategorizedPrompt(
    val category: PromptDeckCategory,
    val display: String
) {
    val cleanPrompt: String get() = display.substringAfter(" ").trim()
}

private val CURATED_CHAT_PROMPTS = listOf(
    CategorizedPrompt(PromptDeckCategory.Think, "💡 Explain quantum computing in simple terms"),
    CategorizedPrompt(PromptDeckCategory.Think, "🧐 What are 5 habits that dramatically improve focus?"),
    CategorizedPrompt(PromptDeckCategory.Think, "📝 Summarise the core ideas of Stoic philosophy"),
    CategorizedPrompt(PromptDeckCategory.Think, "🌍 What creates the Northern Lights?"),
    CategorizedPrompt(PromptDeckCategory.Think, "🧭 How do I make tough decisions without regret?"),
    CategorizedPrompt(PromptDeckCategory.Code, "📊 Compare Python and Kotlin for mobile engineering"),
    CategorizedPrompt(PromptDeckCategory.Code, "🧩 Explain lock-free ring buffers cleanly"),
    CategorizedPrompt(PromptDeckCategory.Code, "🛠️ Give me a checklist for profiling Android UI jank"),
    CategorizedPrompt(PromptDeckCategory.Code, "🔐 How does AES-GCM keep encrypted backups tamper-proof?"),
    CategorizedPrompt(PromptDeckCategory.Code, "⚙️ Contrast Rust ownership with C++ RAII"),
    CategorizedPrompt(PromptDeckCategory.Create, "✍️ Write a 6-line poem about a quiet orbital sunrise"),
    CategorizedPrompt(PromptDeckCategory.Create, "🎬 Pitch a 60-second sci-fi short set inside a lighthouse"),
    CategorizedPrompt(PromptDeckCategory.Create, "🗺️ Invent 3 cozy weekend micro-adventures near home"),
    CategorizedPrompt(PromptDeckCategory.Create, "🎙️ Turn a boring Monday status update into a pirate log"),
    CategorizedPrompt(PromptDeckCategory.Quick, "⚡ Give me a 2-minute desk stretch routine"),
    CategorizedPrompt(PromptDeckCategory.Quick, "🍳 Suggest a high-protein 10-minute breakfast"),
    CategorizedPrompt(PromptDeckCategory.Quick, "🎯 Break down the Feynman technique in 4 steps"),
    CategorizedPrompt(PromptDeckCategory.Quick, "🧠 Teach me one counterintuitive cognitive bias")
)

private enum class VisionSparkFilter(val label: String) {
    All("✨ All"),
    Docs("📄 OCR & Docs"),
    Solve("🧮 Solve & Code"),
    Scene("📷 Scene")
}

private data class VisionSparkItem(
    val filter: VisionSparkFilter,
    val label: String,
    val prompt: String
)

private val VISION_SPARK_ITEMS = listOf(
    VisionSparkItem(
        VisionSparkFilter.Docs,
        "Extract tables & numbers",
        "Extract every table, figure, and key action item from this document cleanly."
    ),
    VisionSparkItem(
        VisionSparkFilter.Docs,
        "TL;DR bullet summary",
        "Summarise this document into 5 crisp bullets and flag anything urgent."
    ),
    VisionSparkItem(
        VisionSparkFilter.Solve,
        "Debug code / math",
        "Walk through the problem in this image step by step and point out any mistakes."
    ),
    VisionSparkItem(
        VisionSparkFilter.Solve,
        "Convert notes to Markdown",
        "Transcribe these handwritten or whiteboard notes into clean Markdown sections."
    ),
    VisionSparkItem(
        VisionSparkFilter.Scene,
        "Identify & explain details",
        "Describe what is in this photo in detail and explain any notable objects or text."
    ),
    VisionSparkItem(
        VisionSparkFilter.Scene,
        "Compare & critique",
        "Analyze the composition, readability, and key takeaways from this visual."
    )
)

private val LOCAL_AI_WAIT_TIPS = listOf(
    "Everything runs 100% locally — your prompts never touch a cloud server.",
    "Tip: Open the Aurora Pulse grid below while weights warm up in RAM.",
    "ARMv8.2 dotprod & fp16 / Vulkan kernels accelerate on-device inference.",
    "You can switch to Hands-Free Voice anytime using the waveform button.",
    "First load compiles & caches kernels; later loads start noticeably faster.",
    "Tip: Turn off unused tool skills in Settings to speed up the first token.",
    "Smaller context windows (2k–4k) use less RAM and answer faster.",
    "Keep Solus in the foreground while loading large models on 6–8 GB phones.",
    "Tip: Toggle off Thinking mode on 2B models for snappier everyday replies.",
    "Your chats stay private on-device with zero accounts or background telemetry."
)

/**
 * Interactive 3x3 Aurora Glass sequence memory mini-game so waiting for model warmup
 * or lingering on empty screens feels engaging instead of static.
 */
@Composable
fun AuroraPulseMiniGameCard(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    title: String = "Aurora Pulse",
    subtitle: String = "Match the glowing sequence while Solus stays ready"
) {
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    val nodeColors = remember {
        listOf(
            AURORA_CYAN,
            AURORA_VIOLET,
            AURORA_EMERALD,
            AURORA_GOLD,
            AURORA_CYAN,
            AURORA_EMERALD,
            AURORA_VIOLET,
            AURORA_GOLD,
            AURORA_CYAN
        )
    }

    var isPlaying by rememberSaveable { mutableStateOf(false) }
    var isShowingSequence by rememberSaveable { mutableStateOf(false) }
    var round by rememberSaveable { mutableIntStateOf(0) }
    var bestStreak by rememberSaveable { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf(subtitle) }
    var litIndex by remember { mutableIntStateOf(-1) }
    var inputCursor by rememberSaveable { mutableIntStateOf(0) }
    var sequenceTrigger by remember { mutableIntStateOf(0) }
    val sequence = remember { mutableStateListOf<Int>() }

    fun startNewGame() {
        sequence.clear()
        repeat(2) { sequence.add(Random.nextInt(9)) }
        round = 1
        inputCursor = 0
        isPlaying = true
        statusText = "Watch the pattern…"
        sequenceTrigger++
    }

    LaunchedEffect(sequenceTrigger) {
        if (sequenceTrigger == 0 || sequence.isEmpty()) return@LaunchedEffect
        isShowingSequence = true
        litIndex = -1
        delay(240L)
        for (idx in sequence) {
            litIndex = idx
            delay(360L)
            litIndex = -1
            delay(130L)
        }
        isShowingSequence = false
        statusText = "Your turn (${sequence.size} taps)"
    }

    GlassDispersionCard(
        hazeState = hazeState,
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        tintColor = colors.surfaceContainer.copy(alpha = 0.75f),
        backdropAlpha = 0.7f,
        animatedCaustics = isPlaying
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Icon(
                        imageVector = AppIcons.AutoAwesome,
                        contentDescription = null,
                        tint = AURORA_CYAN,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (bestStreak > 0) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(AURORA_EMERALD.copy(alpha = 0.16f))
                                .border(1.dp, AURORA_EMERALD.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "Best $bestStreak",
                                style = MaterialTheme.typography.labelSmall,
                                color = AURORA_EMERALD,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(AURORA_CYAN.copy(alpha = 0.16f))
                            .border(1.dp, AURORA_CYAN.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                startNewGame()
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isPlaying) "Restart" else "Play",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Text(
                text = if (isPlaying && round > 0) "Round $round • $statusText" else statusText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            // 3x3 Aurora Memory Matrix
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (rowIdx in 0 until 3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (colIdx in 0 until 3) {
                            val cellIndex = rowIdx * 3 + colIdx
                            val isLit = litIndex == cellIndex
                            val cellAccent = nodeColors[cellIndex]
                            val bgColor by animateColorAsState(
                                targetValue = if (isLit) {
                                    cellAccent.copy(alpha = 0.42f)
                                } else {
                                    colors.surfaceContainerHighest.copy(alpha = 0.55f)
                                },
                                animationSpec = tween(140),
                                label = "pulse_cell_bg_$cellIndex"
                            )
                            val borderColor by animateColorAsState(
                                targetValue = if (isLit) {
                                    cellAccent.copy(alpha = 0.95f)
                                } else {
                                    colors.outline.copy(alpha = 0.35f)
                                },
                                animationSpec = tween(140),
                                label = "pulse_cell_border_$cellIndex"
                            )
                            val scale by animateFloatAsState(
                                targetValue = if (isLit) 1.07f else 1f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                label = "pulse_cell_scale_$cellIndex"
                            )

                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    }
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(bgColor)
                                    .border(1.2.dp, borderColor, RoundedCornerShape(14.dp))
                                    .clickable(enabled = !isShowingSequence) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (!isPlaying) {
                                            startNewGame()
                                            return@clickable
                                        }
                                        litIndex = cellIndex
                                        if (cellIndex == sequence[inputCursor]) {
                                            inputCursor++
                                            if (inputCursor >= sequence.size) {
                                                val completedRound = round
                                                if (completedRound > bestStreak) {
                                                    bestStreak = completedRound
                                                }
                                                round = completedRound + 1
                                                inputCursor = 0
                                                sequence.add(Random.nextInt(9))
                                                statusText = "Nice! Next level…"
                                                sequenceTrigger++
                                            }
                                        } else {
                                            isPlaying = false
                                            val achieved = (round - 1).coerceAtLeast(0)
                                            statusText = if (achieved > 0) {
                                                "Reached round $achieved — tap Play to beat it!"
                                            } else {
                                                "Missed! Tap Play to try again."
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(if (isLit) 14.dp else 8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isLit) Color.White else cellAccent.copy(alpha = 0.52f)
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Interactive orbital halo & quick-launch studio for Vision / Multimodal empty state,
 * replacing the plain static square card.
 */
@Composable
fun VisionInteractiveEmptyState(
    hazeState: HazeState,
    topInset: Dp,
    bottomInset: Dp,
    isPreparing: Boolean,
    modelName: String? = null,
    supportsVision: Boolean,
    supportsAudio: Boolean,
    onCameraClick: () -> Unit,
    onPhotosClick: () -> Unit,
    onFilesClick: () -> Unit,
    onAudioClick: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onPrefillPrompt: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    var selectedFilter by rememberSaveable { mutableStateOf(VisionSparkFilter.All) }
    var sparkSeed by rememberSaveable { mutableIntStateOf(0) }
    var showPulseGame by rememberSaveable { mutableStateOf(false) }

    var waitTipIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(isPreparing) {
        if (!isPreparing) return@LaunchedEffect
        while (true) {
            delay(3800L)
            waitTipIndex = (waitTipIndex + 1) % LOCAL_AI_WAIT_TIPS.size
        }
    }

    val filteredSparks = remember(selectedFilter, sparkSeed) {
        val pool = if (selectedFilter == VisionSparkFilter.All) {
            VISION_SPARK_ITEMS
        } else {
            VISION_SPARK_ITEMS.filter { it.filter == selectedFilter }
        }
        val offset = if (pool.isEmpty()) 0 else sparkSeed % pool.size
        List(minOf(3, pool.size)) { idx -> pool[(offset + idx) % pool.size] }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "vision_halo")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000),
            repeatMode = RepeatMode.Restart
        ),
        label = "vision_orbit_angle"
    )
    val pulseRadius by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "vision_pulse_radius"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topInset + 12.dp,
            bottom = bottomInset + 12.dp
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
    ) {
        item(key = "vision_studio_card") {
            GlassDispersionCard(
                hazeState = hazeState,
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 26.dp,
                tintColor = colors.surfaceContainer.copy(alpha = 0.72f),
                backdropAlpha = 0.74f,
                animatedCaustics = true
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Animated orbital lens icon
                    Box(
                        modifier = Modifier.size(72.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val baseR = size.minDimension * 0.42f * pulseRadius
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    listOf(
                                        AURORA_CYAN.copy(alpha = 0.75f),
                                        AURORA_VIOLET.copy(alpha = 0.45f),
                                        AURORA_EMERALD.copy(alpha = 0.7f),
                                        AURORA_CYAN.copy(alpha = 0.75f)
                                    )
                                ),
                                radius = baseR,
                                center = center,
                                style = Stroke(width = 2.2.dp.toPx())
                            )
                            val rad = (orbitAngle * PI / 180.0)
                            val dotCenter = Offset(
                                x = center.x + (baseR * cos(rad)).toFloat(),
                                y = center.y + (baseR * sin(rad)).toFloat()
                            )
                            drawCircle(color = AURORA_CYAN, radius = 3.5.dp.toPx(), center = dotCenter)
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(colors.surfaceContainerHighest.copy(alpha = 0.85f))
                                .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(15.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.AutoAwesome,
                                contentDescription = null,
                                tint = AURORA_CYAN,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val heading = when {
                            isPreparing && !modelName.isNullOrBlank() -> "Warming up $modelName…"
                            isPreparing -> "Multimodal Studio • Warming up"
                            else -> "Multimodal Studio"
                        }
                        Text(
                            text = heading,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            textAlign = TextAlign.Center
                        )
                        AnimatedContent(
                            targetState = if (isPreparing) LOCAL_AI_WAIT_TIPS[waitTipIndex]
                            else "Snap, pick a file, or tap a vision starter below to prefill your prompt.",
                            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                            label = "vision_subtitle_switch"
                        ) { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isPreparing) AURORA_CYAN.copy(alpha = 0.92f) else colors.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Direct quick-launch action dock (no need to hunt for '+')
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VisionQuickDockTile(
                            icon = AppIcons.Camera,
                            label = "Camera",
                            accent = AURORA_CYAN,
                            enabled = supportsVision,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCameraClick()
                            }
                        )
                        VisionQuickDockTile(
                            icon = AppIcons.PhotoLibrary,
                            label = "Photos",
                            accent = AURORA_VIOLET,
                            enabled = supportsVision,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPhotosClick()
                            }
                        )
                        VisionQuickDockTile(
                            icon = AppIcons.File,
                            label = "Files",
                            accent = AURORA_EMERALD,
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onFilesClick()
                            }
                        )
                        VisionQuickDockTile(
                            icon = if (supportsAudio) AppIcons.Audiotrack else AppIcons.Mic,
                            label = if (supportsAudio) "Audio" else "Voice",
                            accent = AURORA_GOLD,
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (supportsAudio) onAudioClick() else onOpenVoiceMode()
                            }
                        )
                    }

                    // Filter tabs + shuffle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VisionSparkFilter.entries.forEach { filter ->
                            val selected = selectedFilter == filter
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (selected) AURORA_CYAN.copy(alpha = 0.22f)
                                        else colors.surfaceContainerHighest.copy(alpha = 0.45f)
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) AURORA_CYAN.copy(alpha = 0.65f) else colors.outline.copy(alpha = 0.25f),
                                        RoundedCornerShape(14.dp)
                                    )
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedFilter = filter
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = filter.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainerHighest.copy(alpha = 0.45f))
                                .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    sparkSeed++
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "🎲 Shuffle",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }

                    // Rotating Vision prompt sparks
                    AnimatedContent(
                        targetState = filteredSparks,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "vision_sparks_switch"
                    ) { sparks ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            sparks.forEach { spark ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .jellyOnTouch(sensitivity = 1.4f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(colors.surfaceContainerHighest.copy(alpha = 0.42f))
                                        .border(1.dp, colors.outline.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onPrefillPrompt(spark.prompt)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = spark.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onSurface
                                        )
                                        Text(
                                            text = spark.prompt,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Use",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AURORA_CYAN,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    // Toggleable mini-game pill
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (showPulseGame) AURORA_VIOLET.copy(alpha = 0.22f)
                                else colors.surfaceContainerHighest.copy(alpha = 0.4f)
                            )
                            .border(
                                1.dp,
                                if (showPulseGame) AURORA_VIOLET.copy(alpha = 0.6f) else colors.outline.copy(alpha = 0.3f),
                                RoundedCornerShape(16.dp)
                            )
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showPulseGame = !showPulseGame
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (showPulseGame) "Hide Aurora Pulse Game" else "🎮 Play Aurora Pulse while preparing",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurface
                        )
                    }
                }
            }
        }

        if (showPulseGame) {
            item(key = "vision_aurora_pulse_game") {
                AuroraPulseMiniGameCard(hazeState = hazeState)
            }
        }
    }
}

@Composable
private fun VisionQuickDockTile(
    icon: ImageVector,
    label: String,
    accent: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .jellyOnTouch(sensitivity = 1.6f)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (enabled) accent.copy(alpha = 0.14f) else colors.surfaceContainerHighest.copy(alpha = 0.28f)
            )
            .border(
                1.dp,
                if (enabled) accent.copy(alpha = 0.42f) else colors.outline.copy(alpha = 0.18f),
                RoundedCornerShape(16.dp)
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) accent else colors.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.5f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Interactive Chat empty state replacing the static 6-item list with category decks,
 * live shuffle, and an optional Aurora Pulse mini-game while the model is warming up.
 */
@Composable
fun InteractiveStarterPrompts(
    hazeState: HazeState,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    isPreparing: Boolean = false,
    modelName: String? = null,
    onPromptSelected: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    var selectedCategory by rememberSaveable { mutableStateOf(PromptDeckCategory.Mix) }
    var shuffleRound by rememberSaveable { mutableIntStateOf(0) }
    var showPulseGame by rememberSaveable { mutableStateOf(false) }

    val shuffleSpin by animateFloatAsState(
        targetValue = shuffleRound * 180f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "starter_shuffle_spin"
    )

    val visiblePrompts = remember(selectedCategory, shuffleRound) {
        val pool = if (selectedCategory == PromptDeckCategory.Mix) {
            CURATED_CHAT_PROMPTS
        } else {
            CURATED_CHAT_PROMPTS.filter { it.category == selectedCategory }
        }
        val offset = if (pool.isEmpty()) 0 else (shuffleRound * 2) % pool.size
        List(minOf(4, pool.size)) { idx -> pool[(offset + idx) % pool.size] }
    }

    var tipIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(isPreparing) {
        if (!isPreparing) return@LaunchedEffect
        while (true) {
            delay(4200L)
            tipIndex = (tipIndex + 1) % LOCAL_AI_WAIT_TIPS.size
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = topInset + 14.dp, bottom = 14.dp + bottomInset),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
    ) {
        item(key = "starter_header") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 2.dp)
            ) {
                Text(
                    text = when {
                        isPreparing && !modelName.isNullOrBlank() -> "Warming up $modelName…"
                        isPreparing -> "Initialising local engine…"
                        else -> "Start a private conversation"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                AnimatedContent(
                    targetState = if (isPreparing) LOCAL_AI_WAIT_TIPS[tipIndex] else "Everything runs on-device. Nothing leaves your phone.",
                    transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
                    label = "starter_subtitle_switch"
                ) { subtitle ->
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isPreparing) AURORA_CYAN.copy(alpha = 0.9f) else colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }
            }
        }

        item(key = "starter_controls_bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PromptDeckCategory.entries.forEach { cat ->
                    val selected = selectedCategory == cat
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selected) colors.primary.copy(alpha = 0.24f)
                                else colors.surfaceContainer.copy(alpha = 0.65f)
                            )
                            .border(
                                1.dp,
                                if (selected) colors.primary.copy(alpha = 0.65f) else colors.outline.copy(alpha = 0.28f),
                                RoundedCornerShape(16.dp)
                            )
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedCategory = cat
                            }
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = cat.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }

                // Shuffle deck button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.surfaceContainer.copy(alpha = 0.65f))
                        .border(1.dp, colors.outline.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            shuffleRound++
                        }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Refresh,
                        contentDescription = "Shuffle prompts",
                        tint = AURORA_CYAN,
                        modifier = Modifier
                            .size(14.dp)
                            .rotate(shuffleSpin)
                    )
                    Text(
                        text = "Shuffle",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurface
                    )
                }

                // Toggle Aurora Pulse mini-game
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (showPulseGame) AURORA_VIOLET.copy(alpha = 0.24f)
                            else colors.surfaceContainer.copy(alpha = 0.65f)
                        )
                        .border(
                            1.dp,
                            if (showPulseGame) AURORA_VIOLET.copy(alpha = 0.65f) else colors.outline.copy(alpha = 0.28f),
                            RoundedCornerShape(16.dp)
                        )
                        .clickable(role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showPulseGame = !showPulseGame
                        }
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = if (showPulseGame) "✕ Game" else "🎮 Play",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        if (showPulseGame) {
            item(key = "chat_aurora_pulse_game") {
                AuroraPulseMiniGameCard(hazeState = hazeState)
            }
        }

        items(visiblePrompts.size, key = { visiblePrompts[it].display }) { index ->
            val promptItem = visiblePrompts[index]
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .jellyOnTouch(sensitivity = 1.8f)
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(18.dp),
                        blurRadius = 12.dp,
                        tintColor = colors.surfaceContainer,
                        borderAlpha = 0.25f
                    )
                    .clickable(role = Role.Button) { onPromptSelected(promptItem.cleanPrompt) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = promptItem.display,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/**
 * Interactive warmup screen shown when weights are actively initializing (`Initialising model`),
 * pairing live progress feedback & offline insights with the playable Aurora Pulse grid.
 */
@Composable
fun ModelInitializingInteractiveState(
    hazeState: HazeState,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    modelName: String? = null
) {
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    var tipIdx by remember { mutableIntStateOf(0) }
    var showPulseGame by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3800L)
            tipIdx = (tipIdx + 1) % LOCAL_AI_WAIT_TIPS.size
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topInset + 10.dp,
            bottom = bottomInset + 10.dp
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
    ) {
        item(key = "warmup_banner") {
            GlassDispersionCard(
                hazeState = hazeState,
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 22.dp,
                tintColor = colors.surfaceContainer.copy(alpha = 0.72f),
                backdropAlpha = 0.72f,
                animatedCaustics = true
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (!modelName.isNullOrBlank()) "Initialising $modelName…" else "Initialising model…",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center
                    )
                    AnimatedContent(
                        targetState = LOCAL_AI_WAIT_TIPS[tipIdx],
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                        label = "warmup_tip_switch"
                    ) { tip ->
                        Text(
                            text = tip,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (showPulseGame) AURORA_VIOLET.copy(alpha = 0.22f)
                                else colors.surfaceContainerHighest.copy(alpha = 0.45f)
                            )
                            .border(
                                1.dp,
                                if (showPulseGame) AURORA_VIOLET.copy(alpha = 0.6f) else colors.outline.copy(alpha = 0.3f),
                                RoundedCornerShape(16.dp)
                            )
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showPulseGame = !showPulseGame
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (showPulseGame) "Hide Aurora Pulse Game" else "🎮 Play Aurora Pulse while preparing",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurface
                        )
                    }
                }
            }
        }
        if (showPulseGame) {
            item(key = "warmup_pulse_game") {
                AuroraPulseMiniGameCard(
                    hazeState = hazeState,
                    title = "Aurora Pulse • Warmup Mini-Game",
                    subtitle = "Test your memory while local weights load in background"
                )
            }
        }
    }
}
