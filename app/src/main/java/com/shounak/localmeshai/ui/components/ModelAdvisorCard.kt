package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.shounak.localmeshai.utils.SolusGlassTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.advisor.DeviceProfile
import com.shounak.localmeshai.advisor.FitLevel
import com.shounak.localmeshai.advisor.HfModelRecommender
import com.shounak.localmeshai.advisor.HfRecommendation
import com.shounak.localmeshai.advisor.ModelFit
import com.shounak.localmeshai.advisor.ModelFitScorer
import com.shounak.localmeshai.advisor.ModelStyle
import com.shounak.localmeshai.advisor.UseCase
import com.shounak.localmeshai.ai.hub.HubCompatibleModels
import com.shounak.localmeshai.ai.hub.HubModelClient
import com.shounak.localmeshai.ai.hub.HubVoiceRecommendations
import com.shounak.localmeshai.ai.voice.VoiceSttModels
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.GlassDropdownMenu
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.ModelMemoryAssessment
import com.shounak.localmeshai.utils.bouncyPressScale
import com.shounak.localmeshai.utils.liquidGlassTap
import com.shounak.localmeshai.utils.rememberDropdownToggle
import dev.chrisbanes.haze.HazeState
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val UNAVAILABLE_STATUSES = setOf(ModelStatus.ComingSoon, ModelStatus.Blocked, ModelStatus.NeedsConversion)

/** Dropdown value for "no style filter". Stored in rememberSaveable as a plain string. */
private const val ANY_STYLE_NAME = ""

/** Remembers across launches whether the Advisor card is open. Collapsed by default. */
private const val ADVISOR_PREFS = "model_advisor_prefs"
private const val KEY_EXPANDED = "expanded"

/** Hub rows shown before "Show more". */
private const val HUB_ROWS_COLLAPSED = 3

/** Debounce for Hub queries when Category or Style changes. */
private const val HUB_DEBOUNCE_MS = 400L

/** Production RAM estimate for the advisor: the same math as Solus' load guard (advice only). */
private val advisorEstimate: (ModelInfo, Int) -> Double? = { model, contextTokens ->
    ModelMemoryAssessment.estimate(model, contextTokens)?.requiredGiB
}

/** Fit of one model on this device, using the production RAM estimate. */
internal fun assessModelFit(model: ModelInfo, device: DeviceProfile): ModelFit =
    ModelFitScorer.assess(model, device, advisorEstimate)

/** State of the "From Hugging Face" section. */
private sealed interface HubPanelState {
    data object Idle : HubPanelState
    data object NoToken : HubPanelState
    data object Loading : HubPanelState
    data object Empty : HubPanelState
    data class Error(val reason: String) : HubPanelState
    data class Ready(val picks: List<HfRecommendation>) : HubPanelState
    data class VoiceReady(val voices: HubVoiceRecommendations) : HubPanelState
}

@Composable
internal fun ModelAdvisorCard(
    hazeState: HazeState,
    device: DeviceProfile?,
    models: List<ModelInfo>,
    onRemeasure: () -> Unit,
    huggingFaceToken: String,
    onOpenHfRepo: (String) -> Unit,
    modifier: Modifier = Modifier,
    isMeasuring: Boolean = false,
    onModelAction: ((ModelInfo) -> Unit)? = null
) {
    // Stored as enum names so the selections survive rememberSaveable.
    val initialContext = LocalContext.current
    // A starter profile may preselect the use case and style; the user can still change them.
    var useCaseName by rememberSaveable {
        mutableStateOf(com.shounak.localmeshai.advisor.AdvisorInitialSelection.readUseCase(initialContext) ?: UseCase.Chat.name)
    }
    var styleName by rememberSaveable {
        mutableStateOf(com.shounak.localmeshai.advisor.AdvisorInitialSelection.readStyle(initialContext) ?: ANY_STYLE_NAME)
    }
    var hubRefresh by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val advisorPrefs = remember(context) { context.getSharedPreferences(ADVISOR_PREFS, android.content.Context.MODE_PRIVATE) }
    var expanded by remember { mutableStateOf(advisorPrefs.getBoolean(KEY_EXPANDED, false)) }
    val toggleExpanded = {
        expanded = !expanded
        advisorPrefs.edit().putBoolean(KEY_EXPANDED, expanded).apply()
    }
    val chevronRotation = SolusExpandMotion.chevronRotation(
        expanded = expanded,
        reduceMotion = reduceMotion,
        label = "advisor_chevron_rotation"
    )
    // Speech picks follow the Español setting: English-only (.en) Whisper repos are hidden for Spanish.
    val spanishOnly = VoiceSttModels.languageCode(context) == VoiceSttModels.LANGUAGE_SPANISH
    val useCase: UseCase = UseCase.entries.firstOrNull { it.name == useCaseName } ?: UseCase.Chat
    val selectedStyle: ModelStyle? = ModelStyle.entries.firstOrNull { it.name == styleName }

    // Only models the user can actually get; keyed on ids+status so recomposition doesn't re-rank.
    val candidates = models.filter { it.status !in UNAVAILABLE_STATUSES }
    val candidatesKey = candidates.map { it.id to it.status }
    val topPicks = produceState(emptyList<ModelFit>(), device, candidatesKey, useCase, selectedStyle) {
        value = device?.let { profile ->
            withContext(Dispatchers.IO) {
                ModelFitScorer.rank(
                    candidates,
                    useCase,
                    profile,
                    advisorEstimate,
                    preferredStyle = selectedStyle,
                    styleFilter = selectedStyle?.let { setOf(it) } ?: emptySet()
                )
                    .filter { it.level != FitLevel.DoesNotFit && it.level != FitLevel.Unknown }
                    .take(3)
            }
        }.orEmpty()
    }.value

    // Hub search: runs only with a saved token, debounced, cancelled when any key changes.
    val hubState = produceState<HubPanelState>(
        HubPanelState.Idle,
        huggingFaceToken,
        useCase,
        selectedStyle,
        hubRefresh,
        device,
        spanishOnly,
        expanded
    ) {
        val profile = device
        if (!expanded) {
            // Collapsed: no network traffic until the user opens the card.
            value = HubPanelState.Idle
        } else if (huggingFaceToken.isBlank()) {
            value = HubPanelState.NoToken
        } else if (profile == null) {
            value = HubPanelState.Idle
        } else {
            value = HubPanelState.Loading
            delay(HUB_DEBOUNCE_MS)
            if (useCase == UseCase.Voice) {
                value = try {
                    val voices = HubModelClient.recommendVoices(huggingFaceToken, spanishOnly)
                    if (voices.speech.isEmpty() && voices.piper.isEmpty()) {
                        HubPanelState.Empty
                    } else {
                        HubPanelState.VoiceReady(voices)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    HubPanelState.Error(e.message ?: "unknown error")
                }
            } else {
                val result = HfModelRecommender.recommend(huggingFaceToken, useCase, selectedStyle, profile)
                value = result.fold(
                    onSuccess = { picks -> if (picks.isEmpty()) HubPanelState.Empty else HubPanelState.Ready(picks) },
                    onFailure = { error -> HubPanelState.Error(error.message ?: "unknown error") }
                )
            }
        }
    }.value

    val deviceLine = device?.let {
        val coreLabel = if (it.bigCores > 0) "${it.cpuCores} cores (${it.bigCores} big)" else "${it.cpuCores} cores"
        String.format(
            Locale.US,
            "%.1f\u00A0GB RAM · %s · %s · %.0f\u00A0GB/s%s",
            it.totalRamGiB,
            it.socName,
            coreLabel,
            it.bandwidthGBs,
            if (it.bandwidthMeasured) "" else " (est.)"
        )
    }

    val categoryDropdown: @Composable (Modifier) -> Unit = { dropdownModifier ->
        AdvisorDropdown(
            label = "Category",
            options = UseCase.entries,
            selected = useCase,
            optionLabel = { it.label },
            onSelect = { useCaseName = it.name },
            hazeState = hazeState,
            modifier = dropdownModifier
        )
    }
    val styleDropdown: @Composable (Modifier) -> Unit = { dropdownModifier ->
        AdvisorDropdown(
            label = "Style",
            options = listOf<ModelStyle?>(null) + ModelStyle.entries,
            selected = selectedStyle,
            optionLabel = { it?.label ?: "Any" },
            onSelect = { styleName = it?.name ?: ANY_STYLE_NAME },
            hazeState = hazeState,
            modifier = dropdownModifier
        )
    }

    val headerInteractionSource = remember { MutableInteractionSource() }
    GlassDispersionCard(
        hazeState = hazeState,
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        blurRadius = 26.dp,
        tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        borderAlpha = 0.40f,
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val bestPick = topPicks.firstOrNull()
            val headerSubtitle = when {
                expanded -> "Hardware fit & live Hugging Face picks"
                isMeasuring || device == null -> "Measuring this phone…"
                bestPick != null -> "Best for ${useCase.label}: ${bestPick.model.name} · ${bestPick.level.label}"
                else -> "Tap to see which models fit this phone"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassTap(
                        interactionSource = headerInteractionSource,
                        shape = RoundedCornerShape(12.dp),
                        pressedScale = 0.98f,
                        sheenAlpha = 0.08f
                    )
                    .clickable(
                        interactionSource = headerInteractionSource,
                        indication = null,
                        onClick = toggleExpanded
                    )
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Model Advisor",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    AnimatedContent(
                        targetState = headerSubtitle,
                        transitionSpec = {
                            if (reduceMotion) fadeIn(snap()) togetherWith fadeOut(snap())
                            else fadeIn(tween(200, easing = SolusExpandMotion.EASING)) togetherWith
                                fadeOut(tween(150, easing = SolusExpandMotion.EASING))
                        },
                        label = "advisor_header_subtitle"
                    ) { subtitle ->
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = AppIcons.ExpandMore,
                    contentDescription = if (expanded) "Collapse Model Advisor" else "Expand Model Advisor",
                    modifier = Modifier
                        .size(24.dp)
                        .rotate(chevronRotation),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SolusExpandableSection(
                expanded = expanded,
                reduceMotion = reduceMotion
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Spacer(Modifier.height(0.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            if (isMeasuring && device != null) "Re-measuring this phone…"
                            else deviceLine ?: "Measuring this phone…",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        SolusGlassTextButton(
                            onClick = onRemeasure,
                            enabled = device != null && !isMeasuring
                        ) {
                            AnimatedContent(
                                targetState = isMeasuring,
                                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                                label = "advisor_remeasure_state"
                            ) { measuring ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (measuring) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Measuring…", maxLines = 1)
                                    } else {
                                        Text("Re-measure", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                    // Side by side when there is room, stacked on narrow screens.
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        if (maxWidth < 340.dp) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                categoryDropdown(Modifier.fillMaxWidth())
                                styleDropdown(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                categoryDropdown(Modifier.weight(1f))
                                styleDropdown(Modifier.weight(1f))
                            }
                        }
                    }
                    var selectedFitForDialog by remember { mutableStateOf<ModelFit?>(null) }
                    if (device != null) {
                        if (topPicks.isEmpty()) {
                            Text(
                                "No downloaded or catalog model fits this use case yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            topPicks.forEach { fit ->
                                val speed = fit.tokensPerSec?.let { String.format(Locale.US, "≈%.0f tok/s", it) }
                                val styleText = fit.styles.sortedBy { it.ordinal }.joinToString(", ") { it.label }
                                val model = fit.model
                                val isDownloading = model.status == ModelStatus.Downloading
                                val isReady = model.status == ModelStatus.Available && (model.localPath != null || model.isStorageImport)
                                val isBlockedDownloaded = model.status == ModelStatus.Blocked && model.localPath != null
                                val actionLabel = when {
                                    isDownloading -> "${(model.progress * 100).toInt()}%"
                                    isReady -> "Use"
                                    isBlockedDownloaded -> "Try anyway"
                                    model.status == ModelStatus.Paused || model.status == ModelStatus.Failed -> "Resume"
                                    else -> "Download"
                                }
                                CompactRow(
                                    title = model.name,
                                    detail = listOfNotNull(fit.level.label, speed, styleText.ifEmpty { null }).joinToString(" · "),
                                    onClick = { selectedFitForDialog = fit },
                                    trailingAction = if (onModelAction != null) {
                                        {
                                            LiquidGlassButton(
                                                onClick = { if (!isDownloading) onModelAction(model) },
                                                hazeState = hazeState,
                                                enabled = !isDownloading,
                                                shape = RoundedCornerShape(10.dp),
                                                tintColor = if (isReady) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                                                },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                            ) {
                                                if (isDownloading) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(12.dp),
                                                        strokeWidth = 1.8.dp,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                    Spacer(Modifier.width(5.dp))
                                                }
                                                Text(
                                                    text = actionLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (isReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }
                    selectedFitForDialog?.let { fit ->
                        FitDetailsDialog(
                            hazeState = hazeState,
                            fit = fit,
                            onDismiss = { selectedFitForDialog = null },
                            onAction = onModelAction?.let { handler ->
                                {
                                    selectedFitForDialog = null
                                    handler(fit.model)
                                }
                            }
                        )
                    }
                    HubSection(
                        panel = hubState,
                        hasToken = huggingFaceToken.isNotBlank(),
                        useCase = useCase,
                        totalRamGiB = device?.totalRamGiB ?: 0.0,
                        onRefresh = { hubRefresh++ },
                        onOpenRepo = onOpenHfRepo
                    )
                }
            }
        }
    }
}

/** One short two-line row: bold single-line title, small single-line detail, optional action pill. */
@Composable
private fun CompactRow(
    title: String,
    detail: String,
    onClick: (() -> Unit)? = null,
    detailColor: Color? = null,
    trailingAction: (@Composable () -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { mod ->
                if (onClick != null) {
                    mod
                        .liquidGlassTap(
                            interactionSource = interactionSource,
                            shape = RoundedCornerShape(12.dp),
                            pressedScale = 0.97f,
                            sheenAlpha = 0.08f
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = onClick
                        )
                } else {
                    mod
                }
            }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = detailColor ?: colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailingAction?.invoke()
    }
}

/** 1234 → "1.2k", 2_500_000 → "2.5M". */
private fun compactCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1e6)
    n >= 1_000 -> String.format(Locale.US, "%.1fk", n / 1e3)
    else -> n.toString()
}

/** "From Hugging Face" block: token prompt, or the ranked Hub picks for the category. */
@Composable
private fun HubSection(
    panel: HubPanelState,
    hasToken: Boolean,
    useCase: UseCase,
    totalRamGiB: Double,
    onRefresh: () -> Unit,
    onOpenRepo: (String) -> Unit
) {
    if (!hasToken) {
        Text(
            "Add a Hugging Face token in Settings to get recommendations from the Hub.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "From Hugging Face",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        val isLoading = panel is HubPanelState.Loading
        SolusGlassTextButton(onClick = onRefresh, enabled = !isLoading) {
            AnimatedContent(
                targetState = isLoading,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                label = "advisor_hub_refresh_state"
            ) { loading ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Refreshing…", maxLines = 1)
                    } else {
                        Text("Refresh", maxLines = 1)
                    }
                }
            }
        }
    }
    when (panel) {
        HubPanelState.Idle -> Unit
        HubPanelState.NoToken -> Unit
        HubPanelState.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                "Searching the Hub and checking files…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HubPanelState.Empty -> Text(
            if (useCase == UseCase.Voice) {
                "No Whisper ONNX or Spanish Piper repos on the Hub fit this phone."
            } else {
                "No Hub repos with a variant Solus can load for ${useCase.label} fit this phone."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        is HubPanelState.Error -> {
            val friendly = com.shounak.localmeshai.utils.NetworkUtils.friendlyErrorMessage(
                panel.reason,
                target = "Hugging Face"
            )
            val displayText = if (
                friendly.contains("Hugging Face", ignoreCase = true) ||
                friendly.contains("No internet", ignoreCase = true)
            ) friendly else "Couldn't reach Hugging Face: $friendly"
            Text(
                displayText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        is HubPanelState.Ready -> {
            var showAll by remember(panel) { mutableStateOf(false) }
            val shown = if (showAll) panel.picks else panel.picks.take(HUB_ROWS_COLLAPSED)
            shown.forEach { pick ->
                val candidate = pick.candidate
                val variant = pick.variantName?.let { HubCompatibleModels.quantTag(it) ?: it }
                val sizeText = pick.variantSizeBytes?.let { bytes ->
                    if (bytes >= 1_000_000_000L) String.format(Locale.US, "%.1f GB", bytes / 1e9)
                    else String.format(Locale.US, "%.0f MB", (bytes / 1e6).coerceAtLeast(1.0))
                } ?: String.format(Locale.US, "~%.1f GB", pick.requiredGiB)
                CompactRow(
                    title = candidate.repoId.substringAfter('/'),
                    detail = listOfNotNull(
                        variant,
                        sizeText,
                        pick.level.label,
                        "${compactCount(candidate.downloads)} ↓",
                        candidate.repoId.substringBefore('/', "").ifEmpty { null }
                    ).joinToString(" · "),
                    onClick = { onOpenRepo(candidate.repoId) }
                )
            }
            if (panel.picks.size > HUB_ROWS_COLLAPSED) {
                SolusGlassTextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) "Show less" else "Show ${panel.picks.size - HUB_ROWS_COLLAPSED} more", maxLines = 1)
                }
            }
        }
        is HubPanelState.VoiceReady -> VoiceRows(panel.voices, totalRamGiB = totalRamGiB)
    }
}

/**
 * Voice picks from the Hub: the top Whisper ONNX repos and Spanish Piper voices, each with its fit against
 * this phone's RAM. Tapping a row explains where to install it; installing happens in the Specialized menu.
 */
@Composable
private fun VoiceRows(voices: HubVoiceRecommendations, totalRamGiB: Double) {
    var tapped by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    if (voices.speech.isNotEmpty()) {
        Text("Speech-to-text (Whisper ONNX)", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        voices.speech.forEach { candidate ->
            val hint = HubCompatibleModels.ramHint(candidate.totalBytes, totalRamGiB)
            VoiceRow(
                title = candidate.repoId,
                detail = (if (candidate.englishOnly) "English only" else "Multilingual") + " · " + hint.text,
                heavy = hint.verdict == com.shounak.localmeshai.ai.hub.RamVerdict.Heavy,
                onTap = { tapped = candidate.repoId }
            )
        }
    }
    if (voices.piper.isNotEmpty()) {
        Text("Spanish voices (Piper)", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        voices.piper.forEach { voice ->
            val hint = HubCompatibleModels.ramHint(voice.totalBytes, totalRamGiB)
            VoiceRow(
                title = voice.displayName,
                detail = "${voice.languageCode} · ${voice.quality} · " + hint.text,
                heavy = hint.verdict == com.shounak.localmeshai.ai.hub.RamVerdict.Heavy,
                onTap = { tapped = voice.displayName }
            )
        }
    }
    tapped?.let { name ->
        Text(
            "To install $name, open Voice models in the Specialized menu and choose it under Browse Hugging Face.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
    }
}

@Composable
private fun VoiceRow(title: String, detail: String, heavy: Boolean, onTap: () -> Unit) {
    CompactRow(
        title = title.substringAfter('/'),
        detail = detail,
        onClick = onTap,
        detailColor = if (heavy) Color(0xFFF59E0B) else null
    )
}

/** Label plus a Liquid Glass trigger that opens a single-select [GlassDropdownMenu]. */
@Composable
internal fun <T> AdvisorDropdown(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val toggleState = rememberDropdownToggle()
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val arrowRotation by animateFloatAsState(
        targetValue = if (toggleState.expanded) 180f else 0f,
        animationSpec = if (reduceMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "advisor_dropdown_arrow"
    )
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            LiquidGlassButton(
                onClick = { toggleState.toggle() },
                hazeState = hazeState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
            ) {
                Text(
                    optionLabel(selected),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Icon(
                    imageVector = AppIcons.Dropdown,
                    contentDescription = null,
                    modifier = Modifier.rotate(arrowRotation),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            GlassDropdownMenu(
                expanded = toggleState.expanded,
                onDismissRequest = { toggleState.dismiss() },
                hazeState = hazeState
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                optionLabel(option),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        },
                        onClick = {
                            toggleState.close()
                            onSelect(option)
                        }
                    )
                }
            }
        }
    }
}

/** Shows why a model got its fit level. Advice only: the load guard still applies. */
@Composable
internal fun FitDetailsDialog(
    hazeState: HazeState,
    fit: ModelFit,
    onDismiss: () -> Unit,
    onAction: (() -> Unit)? = null
) {
    val model = fit.model
    val isDownloading = model.status == ModelStatus.Downloading
    val isReady = model.status == ModelStatus.Available && (model.localPath != null || model.isStorageImport)
    val isBlockedDownloaded = model.status == ModelStatus.Blocked && model.localPath != null
    val actionLabel = when {
        isReady -> "Use model"
        isBlockedDownloaded -> "Try anyway"
        model.status == ModelStatus.Paused || model.status == ModelStatus.Failed -> "Resume download"
        else -> "Download"
    }
    GlassContentDialog(
        onDismissRequest = onDismiss,
        hazeState = hazeState,
        title = {
            Text(
                model.name,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    fit.level.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                fit.reasons.forEach { reason ->
                    Text(
                        "• $reason",
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    "Advice only — Solus still checks memory before loading.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            if (onAction != null && !isDownloading) {
                GlassActionButton(onClick = onAction, hazeState = hazeState) {
                    Text(actionLabel)
                }
            } else {
                GlassActionButton(onClick = onDismiss, hazeState = hazeState) {
                    Text("Close")
                }
            }
        },
        dismissButton = {
            if (onAction != null && !isDownloading) {
                GlassActionButton(onClick = onDismiss, hazeState = hazeState) {
                    Text("Close")
                }
            }
        }
    )
}
