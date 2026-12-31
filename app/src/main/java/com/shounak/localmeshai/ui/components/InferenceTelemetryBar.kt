package com.shounak.localmeshai.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shounak.localmeshai.utils.GlassDropdownMenu
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import java.util.Locale

@Composable
fun InferenceTelemetryBar(
    tokensPerSecond: Float,
    lastInferenceMs: Long,
    runtimeStatus: String = "Ready",
    activeBackend: String = "Auto",
    selectedBackendPreference: String = "AUTO",
    npuLabel: String = "NPU",
    cpuLabel: String = "CPU",
    gpuLabel: String = "GPU",
    npuEnabled: Boolean = false,
    npuUnavailableReason: String? = null,
    npuWarningReason: String? = null,
    onSelectBackendPreference: ((String) -> Unit)? = null,
    cpuThreadsOverride: Int = 0,
    cpuBatchThreadsOverride: Int = 0,
    onSelectThreadPreset: ((decodeOverride: Int, batchOverride: Int) -> Unit)? = null,
    batteryTempC: Float? = null,
    availableRamMb: Long? = null,
    accentColor: Color = Color(0xFF38BDF8),
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
    contextIndicator: (@Composable () -> Unit)? = null
) {
    val isNoModel = runtimeStatus.equals("No model", ignoreCase = true) || runtimeStatus.equals("Not loaded", ignoreCase = true)
    val colors = MaterialTheme.colorScheme
    val pillShape = CircleShape

    AnimatedVisibility(
        visible = true,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .wrapContentWidth()
                .clip(pillShape)
                .then(
                    if (hazeState != null) {
                        Modifier.hazeEffect(
                            state = hazeState,
                            style = HazeStyle(
                                backgroundColor = colors.background,
                                blurRadius = 24.dp,
                                tint = HazeTint(Color(0xFF0B132B).copy(alpha = 0.34f)),
                                noiseFactor = 0f
                            )
                        )
                    } else {
                        Modifier.background(Color(0xFF0B132B).copy(alpha = 0.88f))
                    }
                )
                .border(1.dp, accentColor.copy(alpha = 0.42f), pillShape)
        ) {
        Row(
            modifier = Modifier
                .clip(pillShape)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val showSpinner = runtimeStatus == "Loading…" || runtimeStatus == "Preparing…" || runtimeStatus == "Stopping"
            val prioritizeStatus = showSpinner || runtimeStatus == "Load failed"
            if (isNoModel) {
                Text(
                    text = "No model",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant,
                    maxLines = 1
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (showSpinner) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.5.dp,
                            color = accentColor
                        )
                    } else {
                        Icon(
                            imageVector = AppIcons.Speed,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = if (!prioritizeStatus && tokensPerSecond > 0f) String.format(Locale.US, "%.1f t/s", tokensPerSecond) else runtimeStatus,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        maxLines = 1
                    )
                }
            }

            if (!isNoModel && contextIndicator != null) {
                Text(text = "·", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569), maxLines = 1)
                contextIndicator()
            }

            if (!isNoModel && !prioritizeStatus && lastInferenceMs > 0L) {
                Text(text = "·", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569), maxLines = 1)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Bolt,
                        contentDescription = null,
                        tint = Color(0xFFA855F7),
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (lastInferenceMs >= 10_000L) {
                            String.format(Locale.US, "%.1fs", lastInferenceMs / 1000.0)
                        } else {
                            "${lastInferenceMs}ms"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFC084FC),
                        maxLines = 1
                    )
                }
            }

            Text(text = "·", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569), maxLines = 1)

            val (badgeLabel, badgeTint) = resolveBackendBadge(
                activeBackend = activeBackend,
                npuLabel = npuLabel,
                cpuLabel = cpuLabel,
                gpuLabel = gpuLabel
            )
            var backendMenuExpanded by remember { mutableStateOf(false) }
            var backendMenuDismissedAtMs by remember { mutableStateOf(0L) }
            val arrowRotation by animateFloatAsState(
                targetValue = if (backendMenuExpanded) 180f else 0f,
                label = "telemetry_backend_arrow_rotation"
            )
            Box {
                val badgeShape = CircleShape
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(badgeShape)
                        .background(badgeTint.copy(alpha = 0.16f))
                        .border(0.6.dp, badgeTint.copy(alpha = 0.45f), badgeShape)
                        .then(
                            if (onSelectBackendPreference != null) {
                                Modifier.clickable {
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (backendMenuExpanded) {
                                        backendMenuExpanded = false
                                        backendMenuDismissedAtMs = 0L
                                    } else if (now - backendMenuDismissedAtMs < 350L) {
                                        // Popup outside-touch dismissal already closed the menu on ACTION_DOWN;
                                        // consume the matching badge click instead of reopening it immediately.
                                        backendMenuDismissedAtMs = 0L
                                    } else {
                                        backendMenuExpanded = true
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Memory,
                        contentDescription = null,
                        tint = badgeTint,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = compactBackendBadgeLabel(badgeLabel),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (onSelectBackendPreference != null) {
                        Icon(
                            imageVector = AppIcons.Dropdown,
                            contentDescription = "Select compute accelerator",
                            tint = badgeTint,
                            modifier = Modifier
                                .size(14.dp)
                                .rotate(arrowRotation)
                        )
                    }
                }

                if (onSelectBackendPreference != null) {
                    GlassDropdownMenu(
                        expanded = backendMenuExpanded,
                        onDismissRequest = {
                            if (backendMenuExpanded) {
                                backendMenuDismissedAtMs = android.os.SystemClock.elapsedRealtime()
                            }
                            backendMenuExpanded = false
                        },
                        hazeState = hazeState,
                        offset = DpOffset(0.dp, 6.dp),
                        transformOrigin = TransformOrigin(0.5f, 0f),
                        centerUnderAnchor = true,
                        modifier = Modifier.widthIn(min = 240.dp, max = 310.dp)
                    ) {
                        val npuSubtitle = when {
                            !npuEnabled -> npuUnavailableReason ?: "NPU unavailable"
                            !npuWarningReason.isNullOrBlank() -> npuWarningReason
                            else -> "Hardware NPU ($npuLabel)"
                        }
                        val options = listOf(
                            Triple("AUTO", "Auto", "$npuLabel → $gpuLabel → $cpuLabel" to true),
                            Triple("NPU", npuLabel, npuSubtitle to npuEnabled),
                            Triple("VULKAN", gpuLabel, "Vulkan / LiteRT GPU" to true),
                            Triple("CPU", cpuLabel, "CPU Execution" to true)
                        )
                        options.forEach { (prefKey, title, subAndEnabled) ->
                            val (subtitle, enabled) = subAndEnabled
                            val isSelected = selectedBackendPreference.equals(prefKey, ignoreCase = true)
                            val isNpuWarning = prefKey == "NPU" && enabled && !npuWarningReason.isNullOrBlank()
                            DropdownMenuItem(
                                enabled = enabled,
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                color = when {
                                                    !enabled -> colors.onSurfaceVariant.copy(alpha = 0.45f)
                                                    isSelected -> colors.primary
                                                    else -> colors.onSurface
                                                },
                                                softWrap = true
                                            )
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when {
                                                    !enabled -> colors.onSurfaceVariant.copy(alpha = 0.55f)
                                                    isNpuWarning -> Color(0xFFF59E0B)
                                                    else -> colors.onSurfaceVariant
                                                },
                                                softWrap = true
                                            )
                                        }
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(8.dp))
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
                                    if (enabled) {
                                        backendMenuDismissedAtMs = 0L
                                        backendMenuExpanded = false
                                        onSelectBackendPreference(prefKey)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            if (onSelectThreadPreset != null) {
                val barContext = androidx.compose.ui.platform.LocalContext.current
                val maxCores = remember { maxOf(1, Runtime.getRuntime().availableProcessors()) }
                val autoThreads = remember(barContext, cpuThreadsOverride, cpuBatchThreadsOverride) {
                    com.shounak.localmeshai.ai.RuntimeExecutionPolicy.resolve(barContext).cpuThreads
                }
                var threadMenuExpanded by remember { mutableStateOf(false) }
                var threadMenuDismissedAtMs by remember { mutableStateOf(0L) }
                var showCustomThreadDialog by remember { mutableStateOf(false) }
                val threadBadgeLabel = if (cpuThreadsOverride <= 0 && cpuBatchThreadsOverride <= 0) {
                    "${autoThreads}T"
                } else {
                    com.shounak.localmeshai.ai.RuntimeExecutionPolicy.formatThreadPresetBadge(
                        decodeOverride = cpuThreadsOverride,
                        batchOverride = cpuBatchThreadsOverride
                    )
                }
                val threadArrowRot by animateFloatAsState(
                    targetValue = if (threadMenuExpanded) 180f else 0f,
                    label = "telemetry_thread_arrow_rotation"
                )
                val threadTint = Color(0xFF93C5FD)

                Text(text = "·", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569), maxLines = 1)
                Box {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(threadTint.copy(alpha = 0.14f))
                            .border(0.6.dp, threadTint.copy(alpha = 0.40f), CircleShape)
                            .clickable {
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (threadMenuExpanded) {
                                    threadMenuExpanded = false
                                    threadMenuDismissedAtMs = 0L
                                } else if (now - threadMenuDismissedAtMs < 350L) {
                                    threadMenuDismissedAtMs = 0L
                                } else {
                                    threadMenuExpanded = true
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = threadBadgeLabel,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = threadTint,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = AppIcons.Dropdown,
                            contentDescription = "Select CPU core/thread preset",
                            tint = threadTint,
                            modifier = Modifier.size(13.dp).rotate(threadArrowRot)
                        )
                    }

                    GlassDropdownMenu(
                        expanded = threadMenuExpanded,
                        onDismissRequest = {
                            if (threadMenuExpanded) {
                                threadMenuDismissedAtMs = android.os.SystemClock.elapsedRealtime()
                            }
                            threadMenuExpanded = false
                        },
                        hazeState = hazeState,
                        offset = DpOffset(0.dp, 6.dp),
                        transformOrigin = TransformOrigin(0.5f, 0f),
                        centerUnderAnchor = true,
                        modifier = Modifier.widthIn(min = 230.dp, max = 290.dp)
                    ) {
                        val presets = buildList {
                            add(Triple("Auto (Recommended)", "Dynamic (${autoThreads}T decode · ${autoThreads}T batch)", 0 to 0))
                            if (maxCores >= 2) add(Triple("2C / 2T", "2 decode · 2 batch (low heat)", 2 to 2))
                            if (maxCores >= 4) add(Triple("4C / 4T", "4 decode · 4 batch", 4 to 4))
                            if (maxCores >= 8) add(Triple("4C / 8T", "4 decode · 8 batch (fast prompt)", 4 to 8))
                            if (maxCores >= 6) add(Triple("6C / 6T", "6 decode · 6 batch", 6 to 6))
                            if (maxCores >= 8) add(Triple("8C / 8T", "8 decode · 8 batch (all cores)", 8 to 8))
                        }
                        presets.forEach { (title, subtitle, pair) ->
                            val isSelected = cpuThreadsOverride == pair.first && cpuBatchThreadsOverride == pair.second
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isSelected) colors.primary else colors.onSurface
                                            )
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant
                                            )
                                        }
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(8.dp))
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
                                    threadMenuDismissedAtMs = 0L
                                    threadMenuExpanded = false
                                    onSelectThreadPreset(pair.first, pair.second)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    Text(
                                        text = "Custom…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.primary
                                    )
                                    Text(
                                        text = "Pick decode & batch threads (1–$maxCores)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                threadMenuDismissedAtMs = 0L
                                threadMenuExpanded = false
                                showCustomThreadDialog = true
                            }
                        )
                    }
                }

                if (showCustomThreadDialog) {
                    var draftDecode by remember(cpuThreadsOverride) {
                        mutableStateOf((if (cpuThreadsOverride > 0) cpuThreadsOverride else minOf(4, maxCores)).coerceIn(1, maxCores))
                    }
                    var draftBatch by remember(cpuBatchThreadsOverride, draftDecode) {
                        mutableStateOf((if (cpuBatchThreadsOverride > 0) cpuBatchThreadsOverride else draftDecode).coerceIn(1, maxCores))
                    }
                    SolusDialog(
                        onDismissRequest = { showCustomThreadDialog = false }
                    ) {
                        val cardShape = RoundedCornerShape(24.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.9f)
                                .widthIn(max = 380.dp)
                                .clip(cardShape)
                                .background(colors.surfaceContainerHigh.copy(alpha = 0.96f))
                                .border(1.dp, colors.outlineVariant.copy(alpha = 0.45f), cardShape)
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Custom CPU Threads",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.onSurface
                                )
                                Text(
                                    text = "Tune decode (token gen) & batch (prompt eval) threads live on $maxCores available cores.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Decode threads", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                                    Text("${draftDecode}T", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colors.primary)
                                }
                                if (maxCores > 1) {
                                    androidx.compose.material3.Slider(
                                        value = draftDecode.toFloat(),
                                        onValueChange = { draftDecode = kotlin.math.round(it).toInt().coerceIn(1, maxCores) },
                                        valueRange = 1f..maxCores.toFloat(),
                                        steps = (maxCores - 2).coerceAtLeast(0)
                                    )
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Batch / prompt threads", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                                    Text("${draftBatch}T", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colors.primary)
                                }
                                if (maxCores > 1) {
                                    androidx.compose.material3.Slider(
                                        value = draftBatch.toFloat(),
                                        onValueChange = { draftBatch = kotlin.math.round(it).toInt().coerceIn(1, maxCores) },
                                        valueRange = 1f..maxCores.toFloat(),
                                        steps = (maxCores - 2).coerceAtLeast(0)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                androidx.compose.material3.TextButton(
                                    onClick = {
                                        onSelectThreadPreset(0, 0)
                                        showCustomThreadDialog = false
                                    }
                                ) {
                                    Text("Reset Auto", color = colors.onSurfaceVariant)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                com.shounak.localmeshai.utils.LiquidGlassButton(
                                    onClick = {
                                        onSelectThreadPreset(draftDecode, draftBatch)
                                        showCustomThreadDialog = false
                                    },
                                    hazeState = hazeState ?: remember { HazeState() },
                                    shape = RoundedCornerShape(14.dp),
                                    tintColor = colors.primary.copy(alpha = 0.28f),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Text("Apply", fontWeight = FontWeight.SemiBold, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }

            if (batteryTempC != null) {
                Text(text = "·", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569), maxLines = 1)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Thermostat,
                        contentDescription = null,
                        tint = if (batteryTempC > 42f) Color(0xFFEF4444) else Color(0xFFF59E0B),
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f°C", batteryTempC),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (batteryTempC > 42f) Color(0xFFEF4444) else Color(0xFFF59E0B),
                        maxLines = 1
                    )
                }
            }

            if (availableRamMb != null && availableRamMb > 0L) {
                Text(text = "·", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569), maxLines = 1)
                Text(
                    text = String.format(Locale.US, "%.1fGB free", availableRamMb / 1024f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
        }
    }
}

private fun compactBackendBadgeLabel(label: String): String {
    val trimmed = label.trim()
    return when {
        trimmed.length <= 10 -> trimmed
        trimmed.startsWith("MediaTek ", ignoreCase = true) -> trimmed.substring(9).trim()
        trimmed.startsWith("Qualcomm ", ignoreCase = true) -> trimmed.substring(9).trim()
        trimmed.startsWith("Samsung ", ignoreCase = true) -> trimmed.substring(8).trim()
        else -> trimmed
    }
}

private fun resolveBackendBadge(
    activeBackend: String,
    npuLabel: String = "NPU",
    cpuLabel: String = "CPU",
    gpuLabel: String = "GPU"
): Pair<String, Color> {
    val lower = activeBackend.lowercase(Locale.US)
    return when {
        lower == "auto" ->
            "Auto" to Color(0xFF38BDF8)
        activeBackend.equals(npuLabel, ignoreCase = true) ||
            lower.contains("qualcomm") || lower.contains("qnn") || lower.contains("hexagon") ->
            (if (activeBackend.equals("NPU", ignoreCase = true)) npuLabel else activeBackend) to Color(0xFF10B981)
        lower.contains("mediatek") || lower.contains("neuropilot") || lower.contains("apu") ->
            activeBackend to Color(0xFF22D3EE)
        lower.contains("npu") ->
            npuLabel to Color(0xFF22D3EE)
        activeBackend.equals(gpuLabel, ignoreCase = true) ||
            lower.contains("vulkan") || lower.contains("gpu") || lower.contains("adreno") || lower.contains("mali") || lower.contains("xclipse") || lower.contains("immortalis") ->
            gpuLabel to Color(0xFF38BDF8)
        activeBackend.equals(cpuLabel, ignoreCase = true) ||
            lower.contains("xnnpack") || lower.contains("cpu") ->
            cpuLabel to Color(0xFF6EE7B7)
        else ->
            activeBackend.ifBlank { "Auto" } to Color(0xFF6EE7B7)
    }
}
