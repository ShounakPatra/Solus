package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.ai.tools.DuckDuckGoSearchEngine
import com.shounak.localmeshai.ai.tools.SearchResult
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AppSettingsData
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

@Composable
fun ChatDefaultsSubmenu(
    appSettings: AppSettings,
    settingsData: AppSettingsData,
    hazeState: HazeState
) {
    val colors = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "These defaults apply to every new answer generated on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )

        // 1. Temperature
        val isTempModified = kotlin.math.abs(settingsData.defaultTemperature - AppSettings.DEFAULT_TEMPERATURE) > 0.01f
        ChatDefaultSliderRow(
            title = "Temperature",
            valueText = String.format(Locale.US, "%.1f", settingsData.defaultTemperature),
            subtitle = "Lower is deterministic and focused; higher produces more diverse text.",
            value = settingsData.defaultTemperature,
            valueRange = 0.0f..2.0f,
            step = 0.1f,
            hazeState = hazeState,
            isModified = isTempModified,
            onReset = {
                appSettings.updateSettings { it.copy(defaultTemperature = AppSettings.DEFAULT_TEMPERATURE) }
            },
            onValueChange = { newVal ->
                appSettings.updateSettings { it.copy(defaultTemperature = newVal) }
            }
        )

        // 2. Top P
        val isTopPModified = kotlin.math.abs(settingsData.defaultTopP - AppSettings.DEFAULT_TOP_P) > 0.01f
        ChatDefaultSliderRow(
            title = "Top P",
            valueText = String.format(Locale.US, "%.2f", settingsData.defaultTopP),
            subtitle = "Nucleus sampling threshold.",
            value = settingsData.defaultTopP,
            valueRange = 0.05f..1.00f,
            step = 0.05f,
            hazeState = hazeState,
            isModified = isTopPModified,
            onReset = {
                appSettings.updateSettings { it.copy(defaultTopP = AppSettings.DEFAULT_TOP_P) }
            },
            onValueChange = { newVal ->
                appSettings.updateSettings { it.copy(defaultTopP = newVal) }
            }
        )

        // 3. Top K
        val isTopKModified = settingsData.defaultTopK != AppSettings.DEFAULT_TOP_K
        ChatDefaultSliderRow(
            title = "Top K",
            valueText = "${settingsData.defaultTopK}",
            subtitle = "Limits token candidates to the K most likely tokens.",
            value = settingsData.defaultTopK.toFloat(),
            valueRange = 1.0f..100.0f,
            step = 5.0f,
            hazeState = hazeState,
            isModified = isTopKModified,
            onReset = {
                appSettings.updateSettings { it.copy(defaultTopK = AppSettings.DEFAULT_TOP_K) }
            },
            onValueChange = { newVal ->
                appSettings.updateSettings { it.copy(defaultTopK = Math.round(newVal)) }
            }
        )

        // 4. Max length
        val isMaxLengthModified = settingsData.defaultMaxLength != AppSettings.DEFAULT_MAX_LENGTH
        ChatDefaultSliderRow(
            title = "Max length",
            valueText = if (settingsData.defaultMaxLength <= 0) "Auto" else "${settingsData.defaultMaxLength}",
            subtitle = "Longest answer in tokens. 0 lets the model decide naturally.",
            value = settingsData.defaultMaxLength.toFloat(),
            valueRange = 0.0f..4096.0f,
            step = 128.0f,
            hazeState = hazeState,
            isModified = isMaxLengthModified,
            onReset = {
                appSettings.updateSettings { it.copy(defaultMaxLength = AppSettings.DEFAULT_MAX_LENGTH) }
            },
            onValueChange = { newVal ->
                appSettings.updateSettings { it.copy(defaultMaxLength = Math.round(newVal)) }
            }
        )

        // 5. Auto-Unload Timer
        val isAutoUnloadModified = settingsData.autoUnloadMinutes != AppSettings.DEFAULT_AUTO_UNLOAD_MINUTES
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(20.dp),
                    blurRadius = 24.dp,
                    tintColor = colors.surfaceContainerHigh.copy(alpha = 0.52f),
                    borderAlpha = 0.40f
                ),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Auto-Unload Timer",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SliderResetGlassButton(
                            enabled = isAutoUnloadModified,
                            hazeState = hazeState,
                            onClick = {
                                appSettings.updateSettings { it.copy(autoUnloadMinutes = AppSettings.DEFAULT_AUTO_UNLOAD_MINUTES) }
                            }
                        )

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(28.dp),
                            color = if (settingsData.autoUnloadMinutes <= 0) colors.surfaceContainerHigh.copy(alpha = 0.5f) else colors.primary.copy(alpha = 0.14f),
                            border = BorderStroke(0.8.dp, if (settingsData.autoUnloadMinutes <= 0) colors.outlineVariant.copy(alpha = 0.35f) else colors.primary.copy(alpha = 0.35f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (settingsData.autoUnloadMinutes <= 0) "Off" else "${settingsData.autoUnloadMinutes}m",
                                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                                    fontWeight = FontWeight.Bold,
                                    color = if (settingsData.autoUnloadMinutes <= 0) colors.onSurfaceVariant else colors.primary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LiquidGlassButton(
                        onClick = {
                            val next = (settingsData.autoUnloadMinutes - 1).coerceAtLeast(0)
                            appSettings.updateSettings { it.copy(autoUnloadMinutes = next) }
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .size(42.dp)
                            .border(1.dp, colors.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.primary.copy(alpha = 0.12f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text("—", color = colors.primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }

                    AuroraGlassSlider(
                        value = settingsData.autoUnloadMinutes.toFloat().coerceIn(0f, 60f),
                        onValueChange = { newVal ->
                            appSettings.updateSettings { it.copy(autoUnloadMinutes = Math.round(newVal)) }
                        },
                        valueRange = 0f..60f,
                        hazeState = hazeState,
                        contentDescription = "Auto-Unload Timer",
                        stateText = if (settingsData.autoUnloadMinutes <= 0) "Off" else "${settingsData.autoUnloadMinutes} min",
                        modifier = Modifier.weight(1f)
                    )

                    LiquidGlassButton(
                        onClick = {
                            val next = (settingsData.autoUnloadMinutes + 1).coerceAtMost(60)
                            appSettings.updateSettings { it.copy(autoUnloadMinutes = next) }
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .size(42.dp)
                            .border(1.dp, colors.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.primary.copy(alpha = 0.12f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text("+", color = colors.primary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Quick preset pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val presets = listOf(
                        0 to "Off",
                        2 to "2m",
                        5 to "5m",
                        10 to "10m",
                        15 to "15m",
                        30 to "30m"
                    )
                    presets.forEach { (mins, label) ->
                        val isSelected = settingsData.autoUnloadMinutes == mins
                        LiquidGlassButton(
                            onClick = { appSettings.updateSettings { it.copy(autoUnloadMinutes = mins) } },
                            hazeState = hazeState,
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp),
                            shape = RoundedCornerShape(10.dp),
                            tintColor = if (isSelected) colors.primary.copy(alpha = 0.28f) else colors.surfaceContainerHighest.copy(alpha = 0.25f),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) colors.primary else colors.onSurfaceVariant
                            )
                        }
                    }
                }

                Text(
                    text = "Automatically unloads idle model from RAM after inactivity to save battery and memory. 0 turns auto-unload off.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.82f)
                )
            }
        }

        // 5. Compact automatically at
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(18.dp),
                    blurRadius = 20.dp,
                    tintColor = colors.surfaceContainer.copy(alpha = 0.50f),
                    borderAlpha = 0.35f
                ),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Compact automatically at",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LiquidGlassButton(
                        onClick = {
                            val next = (settingsData.compactAutomaticallyAt - 10).coerceAtLeast(0)
                            appSettings.updateSettings { it.copy(compactAutomaticallyAt = next) }
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .size(42.dp)
                            .border(1.dp, colors.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.primary.copy(alpha = 0.12f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text("—", color = colors.primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }

                    Box(
                        modifier = Modifier
                            .height(42.dp)
                            .widthIn(min = 68.dp)
                            .glassEffect(
                                hazeState = hazeState,
                                shape = RoundedCornerShape(12.dp),
                                blurRadius = 16.dp,
                                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.30f),
                                borderAlpha = 0.35f
                            )
                            .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.40f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${settingsData.compactAutomaticallyAt}",
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        )
                    }

                    LiquidGlassButton(
                        onClick = {
                            val next = (settingsData.compactAutomaticallyAt + 10).coerceAtMost(90)
                            appSettings.updateSettings { it.copy(compactAutomaticallyAt = next) }
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .size(42.dp)
                            .border(1.dp, colors.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.primary.copy(alpha = 0.12f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text("+", color = colors.primary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (settingsData.compactAutomaticallyAt <= 0) colors.surfaceContainerHigh.copy(alpha = 0.5f) else colors.primary.copy(alpha = 0.14f),
                        border = BorderStroke(0.8.dp, if (settingsData.compactAutomaticallyAt <= 0) colors.outlineVariant.copy(alpha = 0.35f) else colors.primary.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = if (settingsData.compactAutomaticallyAt <= 0) "Off" else "${settingsData.compactAutomaticallyAt}%",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (settingsData.compactAutomaticallyAt <= 0) colors.onSurfaceVariant else colors.primary
                        )
                    }
                }

                Text(
                    text = "When chat context fills this share of the active model memory, Solus automatically summarizes older turns. 0 turns it off.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }

        // Voice & Speech Settings (TinyVoca)
        VoiceSettingsSection(appSettings, settingsData, hazeState)
    }
}

@Composable
fun VoiceSettingsSubmenu(
    appSettings: AppSettings,
    settingsData: AppSettingsData,
    hazeState: HazeState
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Speech-to-text: which Whisper model listens in Hands-Free Voice Mode.
        com.shounak.localmeshai.ui.components.VoiceModelsCard(hazeState = hazeState, showReadAloud = false)

        // Read-aloud: pick the voice engine first, then its voice and speed.
        VoiceSettingsSection(appSettings, settingsData, hazeState, showEnginePicker = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsSection(
    appSettings: AppSettings,
    settingsData: AppSettingsData,
    hazeState: HazeState,
    /** Show the read-aloud engine picker (TinyVoca or Piper) at the top of the card. */
    showEnginePicker: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    val ttsManager = remember { com.shounak.localmeshai.ai.tts.TinyVocaManager.getInstance(context) }
    val tinyVocaDownloaded by ttsManager.isModelDownloaded.collectAsState()
    val isSpeaking by ttsManager.isSpeaking.collectAsState()
    val voiceRevision by com.shounak.localmeshai.ai.voice.VoiceModelCatalog.revision.collectAsState()
    // The engine chosen in the picker decides which voice options appear below.
    val piperSpec = remember(voiceRevision) { com.shounak.localmeshai.ai.tts.TtsEngineSettings.selectedPiperSpec(context) }
    val piperConfig = remember(voiceRevision) { com.shounak.localmeshai.ai.tts.TtsEngineSettings.selectedVoiceConfig(context) }
    val piperSpeaker = remember(voiceRevision) { com.shounak.localmeshai.ai.tts.TtsEngineSettings.selectedSpeaker(context) }
    val engineInstalled = remember(voiceRevision) { com.shounak.localmeshai.ai.tts.TtsEngineSettings.activePiperDirectory(context) != null }
    val isDownloaded = if (piperSpec == null) tinyVocaDownloaded else engineInstalled

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = RoundedCornerShape(18.dp),
                blurRadius = 20.dp,
                tintColor = colors.surfaceContainer.copy(alpha = 0.50f),
                borderAlpha = 0.35f
            ),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (showEnginePicker) "Read-Aloud Voice" else "Voice & Speech Preferences",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isDownloaded) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = colors.error.copy(alpha = 0.12f),
                        border = BorderStroke(0.8.dp, colors.error.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = "Not downloaded",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = colors.error,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (showEnginePicker) {
                com.shounak.localmeshai.ui.components.ReadAloudEnginePicker(
                    hazeState = hazeState,
                    includeTinyVocaActions = true
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))
            }

            // Voice: F2/M2 for TinyVoca, the Piper voice (and its speakers) for Piper.
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Voice",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface
                )
                if (piperSpec != null) {
                    val speakers = piperConfig?.let { cfg ->
                        if (cfg.speakerIdMap.isNotEmpty()) {
                            cfg.speakerIdMap.entries.sortedBy { it.value }.map { it.key to it.value }
                        } else {
                            (0 until cfg.numSpeakers).map { "Speaker ${it + 1}" to it }
                        }
                    }.orEmpty()
                    Text(
                        text = piperSpec.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary
                    )
                    if (speakers.size > 1) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            speakers.forEach { (name, id) ->
                                val selected = id == piperSpeaker
                                LiquidGlassButton(
                                    onClick = { com.shounak.localmeshai.ai.tts.TtsEngineSettings.setSelectedSpeaker(context, id) },
                                    hazeState = hazeState,
                                    modifier = Modifier.height(38.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    tintColor = if (selected) colors.primary.copy(alpha = 0.30f) else colors.surfaceContainerHighest.copy(alpha = 0.30f),
                                    contentPadding = PaddingValues(horizontal = 12.dp)
                                ) {
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) colors.primary else colors.onSurface
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = if (!engineInstalled) {
                                "Download this voice to use it."
                            } else {
                                "This voice has a single speaker. Pick another voice above to change it."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                } else Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isF2 = settingsData.ttsVoice.equals("F2", ignoreCase = true)
                    LiquidGlassButton(
                        onClick = { appSettings.updateSettings { it.copy(ttsVoice = "F2") } },
                        hazeState = hazeState,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = if (isF2) colors.primary.copy(alpha = 0.30f) else colors.surfaceContainerHighest.copy(alpha = 0.30f),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(
                            text = "F2 (Female)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isF2) FontWeight.Bold else FontWeight.Normal,
                            color = if (isF2) colors.primary else colors.onSurface
                        )
                    }

                    val isM2 = settingsData.ttsVoice.equals("M2", ignoreCase = true)
                    LiquidGlassButton(
                        onClick = { appSettings.updateSettings { it.copy(ttsVoice = "M2") } },
                        hazeState = hazeState,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = if (isM2) colors.primary.copy(alpha = 0.30f) else colors.surfaceContainerHighest.copy(alpha = 0.30f),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(
                            text = "M2 (Male)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isM2) FontWeight.Bold else FontWeight.Normal,
                            color = if (isM2) colors.primary else colors.onSurface
                        )
                    }
                }
            }

            // Speed Adjustment (1.0x / 1.25x / 1.5x)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Speech Speed",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val speeds = listOf(1.0f to "1.0x", 1.25f to "1.25x", 1.5f to "1.5x")
                    speeds.forEach { (speed, label) ->
                        val isSelected = kotlin.math.abs(settingsData.ttsSpeed - speed) < 0.05f
                        LiquidGlassButton(
                            onClick = { appSettings.updateSettings { it.copy(ttsSpeed = speed) } },
                            hazeState = hazeState,
                            modifier = Modifier.weight(1f).height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = if (isSelected) colors.primary.copy(alpha = 0.30f) else colors.surfaceContainerHighest.copy(alpha = 0.30f),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) colors.primary else colors.onSurface
                            )
                        }
                    }
                }
            }

            // Preview the chosen engine, voice and speed.
            if (isDownloaded) {
                LiquidGlassButton(
                    onClick = {
                        if (isSpeaking) {
                            ttsManager.stop()
                        } else {
                            ttsManager.speak(
                                text = if (piperSpec != null) {
                                    com.shounak.localmeshai.ai.tts.TtsEngineSettings
                                        .languageOf(context, piperSpec.id).sample
                                } else {
                                    "Hello! I am Solus, your private on-device AI assistant."
                                },
                                voice = settingsData.ttsVoice,
                                speed = settingsData.ttsSpeed
                            )
                        }
                    },
                    hazeState = hazeState,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    tintColor = if (isSpeaking) colors.error.copy(alpha = 0.25f) else colors.primary.copy(alpha = 0.20f),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = if (isSpeaking) AppIcons.Stop else AppIcons.Play,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (isSpeaking) colors.error else colors.primary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isSpeaking) "Stop preview" else "Test voice",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSpeaking) colors.error else colors.primary
                    )
                }
            }

            // Live Text Highlighting Switch with Glass UI
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(14.dp),
                        blurRadius = 16.dp,
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                        borderAlpha = 0.30f
                    ),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Live Text Highlight",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = "BETA",
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Text(
                            text = "Highlight words in real time as the voice model reads aloud",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                        )
                    }
                    SettingsSwitch(
                        checked = settingsData.enableVoiceLiveHighlight,
                        onCheckedChange = { isChecked ->
                            appSettings.updateSettings { it.copy(enableVoiceLiveHighlight = isChecked) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatDefaultSliderRow(
    title: String,
    valueText: String,
    subtitle: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    hazeState: HazeState,
    isModified: Boolean = false,
    onReset: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit
) {
    val colors = MaterialTheme.colorScheme

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = RoundedCornerShape(20.dp),
                blurRadius = 24.dp,
                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.52f),
                borderAlpha = 0.40f
            ),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onReset != null) {
                        SliderResetGlassButton(
                            enabled = isModified,
                            hazeState = hazeState,
                            onClick = onReset
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(28.dp),
                        color = colors.primary.copy(alpha = 0.14f),
                        border = BorderStroke(0.8.dp, colors.primary.copy(alpha = 0.35f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = valueText,
                                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.Bold,
                                color = colors.primary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    onClick = {
                        val updated = (value - step).coerceIn(valueRange.start, valueRange.endInclusive)
                        onValueChange(updated)
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .size(42.dp)
                        .border(1.dp, colors.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    tintColor = colors.primary.copy(alpha = 0.12f),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("—", color = colors.primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }

                AuroraGlassSlider(
                    value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    onValueChange = onValueChange,
                    valueRange = valueRange,
                    hazeState = hazeState,
                    contentDescription = title,
                    stateText = valueText,
                    modifier = Modifier.weight(1f)
                )

                LiquidGlassButton(
                    onClick = {
                        val updated = (value + step).coerceIn(valueRange.start, valueRange.endInclusive)
                        onValueChange(updated)
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .size(42.dp)
                        .border(1.dp, colors.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    tintColor = colors.primary.copy(alpha = 0.12f),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("+", color = colors.primary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.82f)
                )
            }
        }
    }
}

@Composable
fun WebSearchSubmenu(
    appSettings: AppSettings,
    settingsData: AppSettingsData,
    hazeState: HazeState
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var braveInput by remember { mutableStateOf(settingsData.braveApiKey) }
    var tavilyInput by remember { mutableStateOf(settingsData.tavilyApiKey) }
    var isBraveFocused by remember { mutableStateOf(false) }
    var isTavilyFocused by remember { mutableStateOf(false) }
    var isTestingSearch by remember { mutableStateOf(false) }
    var testResultDialog by remember { mutableStateOf<SearchResult?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Master on/off toggle card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(18.dp),
                    blurRadius = 20.dp,
                    tintColor = colors.surfaceContainer.copy(alpha = 0.50f),
                    borderAlpha = 0.35f
                ),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Enable Web Search",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Allow supported models to look up current live web data",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                }

                Switch(
                    checked = settingsData.enableWebSearch,
                    onCheckedChange = { enabled ->
                        appSettings.updateSettings { it.copy(enableWebSearch = enabled) }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.primary,
                        checkedTrackColor = colors.primary.copy(alpha = 0.35f)
                    )
                )
            }
        }

        // Section: SEARCH PROVIDER
        Text(
            text = "SEARCH PROVIDER",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = colors.onSurfaceVariant,
            letterSpacing = 1.sp
        )

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(18.dp),
                    blurRadius = 20.dp,
                    tintColor = colors.surfaceContainer.copy(alpha = 0.50f),
                    borderAlpha = 0.35f
                ),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val providers = listOf(
                    "Auto" to "Uses your key when one is saved, else free search.",
                    "DuckDuckGo" to "Free. No key needed. Runs fully client-side.",
                    "Brave" to "Add a Brave API key below first.",
                    "Tavily" to "Add a Tavily API key below first."
                )

                providers.forEachIndexed { index, (providerName, desc) ->
                    val isSelected = settingsData.webSearchProvider == providerName
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                appSettings.updateSettings { it.copy(webSearchProvider = providerName) }
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = providerName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }

                        RadioButton(
                            selected = isSelected,
                            onClick = {
                                appSettings.updateSettings { it.copy(webSearchProvider = providerName) }
                            },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = colors.primary,
                                unselectedColor = colors.onSurfaceVariant
                            )
                        )
                    }

                    if (index < providers.size - 1) {
                        HorizontalDivider(
                            color = colors.outlineVariant.copy(alpha = 0.25f),
                            thickness = 0.6.dp,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }
            }
        }

        // Section: API KEYS
        Text(
            text = "API KEYS",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = colors.onSurfaceVariant,
            letterSpacing = 1.sp
        )

        ApiKeyEntryBlock(
            label = "Brave API key",
            value = braveInput,
            savedValue = settingsData.braveApiKey,
            hazeState = hazeState,
            onFocusChange = { isBraveFocused = it },
            onValueChange = { braveInput = it },
            onSave = {
                focusManager.clearFocus()
                val trimmed = braveInput.trim()
                braveInput = trimmed
                appSettings.updateSettings { it.copy(braveApiKey = trimmed) }
                Toast.makeText(context, "Brave API key saved", Toast.LENGTH_SHORT).show()
            }
        )

        ApiKeyEntryBlock(
            label = "Tavily API key",
            value = tavilyInput,
            savedValue = settingsData.tavilyApiKey,
            hazeState = hazeState,
            onFocusChange = { isTavilyFocused = it },
            onValueChange = { tavilyInput = it },
            onSave = {
                focusManager.clearFocus()
                val trimmed = tavilyInput.trim()
                tavilyInput = trimmed
                appSettings.updateSettings { it.copy(tavilyApiKey = trimmed) }
                Toast.makeText(context, "Tavily API key saved", Toast.LENGTH_SHORT).show()
            }
        )

        Text(
            text = "Keys are kept securely on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        val isEditingAnyKey = isBraveFocused || isTavilyFocused
        val hasUnsavedKeyEdits = braveInput.trim() != settingsData.braveApiKey ||
            tavilyInput.trim() != settingsData.tavilyApiKey
        val selectedProviderMissingKey = (settingsData.webSearchProvider == "Brave" && settingsData.braveApiKey.isBlank()) ||
            (settingsData.webSearchProvider == "Tavily" && settingsData.tavilyApiKey.isBlank())
        val canTestSearch = !isTestingSearch && !isEditingAnyKey && !hasUnsavedKeyEdits && !selectedProviderMissingKey

        // Bottom Test Search Button with Liquid Glass UI
        LiquidGlassButton(
            onClick = {
                if (!canTestSearch) return@LiquidGlassButton
                focusManager.clearFocus()
                isTestingSearch = true
                scope.launch {
                    try {
                        val result = withTimeoutOrNull(12_000L) {
                            DuckDuckGoSearchEngine.searchWithProvider(
                                query = "Solus Android AI on-device",
                                provider = settingsData.webSearchProvider,
                                braveApiKey = settingsData.braveApiKey,
                                tavilyApiKey = settingsData.tavilyApiKey,
                                maxResults = 3
                            )
                        }
                        if (result == null) {
                            Toast.makeText(context, "Search test timed out.", Toast.LENGTH_LONG).show()
                        } else {
                            testResultDialog = result
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Toast.makeText(context, "Search failed: ${e.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        isTestingSearch = false
                    }
                }
            },
            enabled = canTestSearch,
            hazeState = hazeState,
            shape = CircleShape,
            tintColor = if (canTestSearch) colors.primary.copy(alpha = 0.35f) else colors.surfaceContainerHighest.copy(alpha = 0.25f),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            if (isTestingSearch) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = colors.primary,
                    strokeWidth = 2.dp
                )
            } else {
                val buttonLabel = when {
                    hasUnsavedKeyEdits -> "Save key before testing"
                    selectedProviderMissingKey -> "Save ${settingsData.webSearchProvider} key first"
                    else -> "Test search"
                }
                val labelColor = if (canTestSearch) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.65f)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = labelColor
                    )
                    Text(
                        text = buttonLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = labelColor
                    )
                }
            }
        }
    }

    // Scrollable Search Test Results Dialog with Glass UI
    testResultDialog?.let { res ->
        com.shounak.localmeshai.ui.components.SolusDialog(
            onDismissRequest = { testResultDialog = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .heightIn(max = 540.dp)
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(24.dp),
                        blurRadius = 24.dp,
                        tintColor = colors.surfaceContainer.copy(alpha = 0.65f),
                        borderAlpha = 0.40f
                    ),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Search Test Results (${res.provider})",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.onSurface
                        )
                        LiquidGlassButton(
                            onClick = { testResultDialog = null },
                            hazeState = hazeState,
                            modifier = Modifier.size(36.dp),
                            shape = CircleShape,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "Close",
                                tint = colors.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Text("Query: \"${res.query}\"", fontWeight = FontWeight.SemiBold, color = colors.primary)

                    if (res.items.isEmpty()) {
                        Text(res.note.ifBlank { "No items returned." }, color = colors.onSurfaceVariant)
                    } else {
                        res.items.forEachIndexed { i, it ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .glassEffect(
                                        hazeState = hazeState,
                                        shape = RoundedCornerShape(14.dp),
                                        blurRadius = 14.dp,
                                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.40f),
                                        borderAlpha = 0.25f
                                    ),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text("${i + 1}. ${it.title}", fontWeight = FontWeight.Bold, color = colors.primary)
                                    Text(it.snippet, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                                    Text(it.url, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    LiquidGlassButton(
                        onClick = { testResultDialog = null },
                        hazeState = hazeState,
                        shape = RoundedCornerShape(14.dp),
                        tintColor = colors.primary.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text("OK", fontWeight = FontWeight.Bold, color = colors.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ApiKeyEntryBlock(
    label: String,
    value: String,
    savedValue: String,
    hazeState: HazeState,
    onFocusChange: (Boolean) -> Unit,
    onValueChange: (String) -> Unit,
    onSave: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = RoundedCornerShape(18.dp),
                blurRadius = 20.dp,
                tintColor = colors.surfaceContainer.copy(alpha = 0.50f),
                borderAlpha = 0.35f
            ),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(12.dp),
                        blurRadius = 14.dp,
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                        borderAlpha = 0.25f
                    )
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var showKey by remember { mutableStateOf(false) }
                TextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { onFocusChange(it.isFocused) },
                    placeholder = {
                        Text("Paste key here", color = colors.onSurfaceVariant.copy(alpha = 0.6f))
                    },
                    visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None
                        else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        }
                    ),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = colors.onSurface,
                        unfocusedTextColor = colors.onSurface
                    ),
                    singleLine = true
                )

                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        imageVector = if (showKey) AppIcons.VisibilityOff else AppIcons.Visibility,
                        contentDescription = if (showKey) "Hide key" else "Show key",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val primaryClip = clipboard?.primaryClip
                        val clip = if (primaryClip != null && primaryClip.itemCount > 0) {
                            primaryClip.getItemAt(0)?.text?.toString()
                        } else null
                        if (!clip.isNullOrBlank()) {
                            onValueChange(clip.trim())
                            Toast.makeText(context, "Pasted from clipboard", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Icon(
                        imageVector = AppIcons.Copy,
                        contentDescription = "Paste key",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            val trimmed = value.trim()
            val hasUnsaved = trimmed != savedValue
            val isSaved = trimmed.isNotEmpty() && trimmed == savedValue
            val canSave = hasUnsaved && (trimmed.isNotEmpty() || savedValue.isNotEmpty())
            LiquidGlassButton(
                onClick = onSave,
                enabled = canSave,
                hazeState = hazeState,
                shape = RoundedCornerShape(12.dp),
                tintColor = if (canSave) colors.primary.copy(alpha = 0.30f) else colors.surfaceContainerHighest.copy(alpha = 0.20f),
                modifier = Modifier.fillMaxWidth(0.42f).height(40.dp)
            ) {
                Text(
                    text = when {
                        isSaved -> "Saved"
                        canSave && trimmed.isEmpty() -> "Clear key"
                        else -> "Save key"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        canSave -> colors.primary
                        isSaved -> Color(0xFF10B981)
                        else -> colors.onSurfaceVariant.copy(alpha = 0.50f)
                    }
                )
            }
        }
    }
}
