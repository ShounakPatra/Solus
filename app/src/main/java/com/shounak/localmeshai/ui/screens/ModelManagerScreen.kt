package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.shounak.localmeshai.models.ModelBundle
import com.shounak.localmeshai.utils.LocalModelImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import com.shounak.localmeshai.ui.components.GlassActionButton
import com.shounak.localmeshai.ui.components.GlassContentDialog
import com.shounak.localmeshai.ui.components.LocalSecurityGate
import com.shounak.localmeshai.ui.components.SecurityGateHost
import com.shounak.localmeshai.ui.components.FitDetailsDialog
import com.shounak.localmeshai.ui.components.ModelAdvisorCard
import com.shounak.localmeshai.ui.components.assessModelFit
import com.shounak.localmeshai.advisor.DeviceProfile
import com.shounak.localmeshai.advisor.DeviceProfiler
import com.shounak.localmeshai.advisor.FitLevel
import com.shounak.localmeshai.advisor.ModelFit
import com.shounak.localmeshai.ui.components.SlidingGlassTab
import com.shounak.localmeshai.ui.components.SlidingGlassTabs
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.ClickableText
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.shounak.localmeshai.utils.ErrorClassifier
import com.shounak.localmeshai.utils.CrashReportManager
import com.shounak.localmeshai.utils.glassmorphic
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.liquidGlassTap
import com.shounak.localmeshai.utils.bouncyFocusPop
import androidx.compose.animation.togetherWith
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.StatusBarProgressiveBlur
import com.shounak.localmeshai.utils.animatedGlassHalo
import com.shounak.localmeshai.utils.fluidReveal
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.*
import kotlinx.coroutines.delay
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.shounak.localmeshai.utils.ChatRuntimePolicy
import com.shounak.localmeshai.ai.GgufDiagnosticRunner
import com.shounak.localmeshai.ai.GgufDiagnosticReport
import com.shounak.localmeshai.ai.GgufBenchmarkRunner
import com.shounak.localmeshai.ai.NonGgufBenchmarkRunner
import com.shounak.localmeshai.ai.BenchmarkProgress
import com.shounak.localmeshai.ai.BenchmarkResult
import com.shounak.localmeshai.ai.GgufGpuValidator
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelType
import com.shounak.localmeshai.ui.theme.ModelTheme
import com.shounak.localmeshai.ui.viewmodels.MainViewModel
import com.shounak.localmeshai.utils.DeviceUtils
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

private data class ModelRenameCallbacks(
    val onRename: (ModelInfo, String) -> Unit,
    val onReset: (ModelInfo) -> Unit
)

private val LocalModelRenameController = compositionLocalOf<ModelRenameCallbacks?> { null }

/**
 * Parameter-count buckets shown as filter chips on the Models tab.
 * `All` matches every model; the others only match models whose parameter
 * count (extracted from the model name or size string) falls into the range.
 */
enum class SizeTier(val display: String) {
    All("All"),
    Small("<3B"),
    Medium("3B–<7B"),
    Large("7B–<12B"),
    XLarge("12B–<20B"),
    Huge("20B+");

    fun contains(paramsB: Float?): Boolean {
        if (this == All) return true
        val p = paramsB ?: return false
        if (!p.isFinite() || p < 0f) return false
        return when (this) {
            Small -> p < 3f
            Medium -> p >= 3f && p < 7f
            Large -> p >= 7f && p < 12f
            XLarge -> p >= 12f && p < 20f
            Huge -> p >= 20f
            All -> true
        }
    }
}

/**
 * Source filter selector on the Models tab: "All models" or "Imported" (custom imported models).
 */
enum class ModelSourceFilter(val display: String) {
    All("All models"),
    Imported("Imported");
}

/**
 * Category/section filter chips on the Models tab.
 */
enum class ModelCategoryFilter(val display: String) {
    All("All"),
    Downloaded("Downloaded"),
    Recommended("Recommended"),
    Text("Text models"),
    ImageGeneration("Image gen"),
    Multimodal("Image & audio"),
    Gated("Licensed / HF")
}


@Composable
private fun ModelSectionTitle(
    title: String,
    delayMillis: Int,
    enterFromEnd: Boolean = false
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier
            .padding(top = 4.dp)
            .fluidReveal(
                delayMillis = delayMillis,
                initialScale = 0.98f,
                initialYOffset = 4.dp,
                initialXOffset = if (enterFromEnd) 22.dp else (-22).dp,
                initialRotationZ = if (enterFromEnd) 0.65f else -0.65f
            )
    )
}

/**
 * Best-effort parameter count in billions. Tries the model name first
 * (e.g. "Qwen 3.5 0.8B", "Gemma 4 E2B", "InternLM3-8B", "Qwen3-30B-A3B"),
 * File sizes in GB/MB do not establish a parameter count.
 * Returns null when the model name has no parameter count.
 */
private fun ModelInfo.parametersBillions(): Float? {
    val nameMatch = Regex("""(\d+(?:\.\d+)?)\s*([BM])(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE).find(name)
    if (nameMatch != null) {
        val count = nameMatch.groupValues[1].toFloatOrNull() ?: return null
        return if (nameMatch.groupValues[2].equals("M", ignoreCase = true)) count / 1000f else count
    }
    return null
}

/**
 * True when the model name matches the MoE "XB-AYB" naming convention
 * (e.g. "Qwen3-30B-A3B", "Gemma 4 26B-A4B", "LFM2.5-8B-A1B").
 */
private fun ModelInfo.isMixtureOfExperts(): Boolean {
    return Regex("""\d+(?:\.\d+)?B-A\d+(?:\.\d+)?B?""").containsMatchIn(name)
}

internal fun ModelInfo.isPinnedDownloadCard(): Boolean {
    return when (status) {
        ModelStatus.Failed -> true
        ModelStatus.Downloading, ModelStatus.Paused -> true
        ModelStatus.Available -> true
        ModelStatus.Blocked -> localPath != null
        else -> false
    }
}

internal fun ModelInfo.downloadTime(): Long {
    if (downloadedAt > 0L) return downloadedAt
    val bundleTime = bundle?.addedAt ?: 0L
    if (bundleTime > 0L) return bundleTime
    val path = localPath ?: return 0L
    return try {
        val file = File(path)
        if (file.exists()) file.lastModified() else 0L
    } catch (_: Exception) {
        0L
    }
}

internal fun ModelInfo.downloadedSectionSortRank(): Int {
    return when (status) {
        ModelStatus.Failed -> 0
        ModelStatus.Downloading -> 1
        ModelStatus.Paused -> 2
        ModelStatus.Available -> 3
        ModelStatus.Blocked -> 3
        else -> 4
    }
}

/** Failed and resumable downloads lead so their Retry/Resume action is always visible first. */
internal fun orderDownloadedModels(models: List<ModelInfo>, usedAt: Map<String, Long>): List<ModelInfo> {
    val failed = models.filter { it.status == ModelStatus.Failed }
        .sortedWith(compareByDescending<ModelInfo> { it.downloadTime() }.thenBy { it.id })
    val downloading = models.filter { it.status == ModelStatus.Downloading || it.status == ModelStatus.Paused }
        .sortedWith(compareByDescending<ModelInfo> { it.downloadStartedAt }.thenBy { it.id })
    val used = models.filter { it.status == ModelStatus.Available && it.id in usedAt }.sortedByDescending { usedAt[it.id] }
    val newestDownload = models.filter { it.status == ModelStatus.Available }
        .maxByOrNull { it.downloadTime() }
        ?.takeIf { it.downloadTime() > (used.firstOrNull()?.let { model -> usedAt[model.id] } ?: 0L) }
    val promoted = (failed + downloading + listOfNotNull(newestDownload) + used).distinctBy { it.id }
    val promotedIds = promoted.map { it.id }.toSet()
    return promoted + models.filter { it.id !in promotedIds }.sortedWith(
        compareBy<ModelInfo> { it.downloadedSectionSortRank() }.thenByDescending { it.downloadTime() }.thenBy { it.id }
    )
}

/**
 * Combined search + tier filter used to scope which models show up
 * on the Models tab. Supports multi-word matching across name, id,
 * description, filename, backend, and tags.
 */
internal fun ModelInfo.matches(query: String, tier: SizeTier): Boolean {
    if (!tier.contains(parametersBillions())) return false
    if (query.isBlank()) return true
    val q = query.trim().lowercase()
    val words = q.split(Regex("""\s+""")).filter { it.isNotBlank() }
    if (words.isEmpty()) return true

    val cleanQuery = q.replace(Regex("""[^a-z0-9]"""), "")
    val cleanName = name.lowercase().replace(Regex("""[^a-z0-9]"""), "")
    val cleanId = id.lowercase().replace(Regex("""[^a-z0-9]"""), "")
    val nameLower = name.lowercase()
    val idLower = id.lowercase()
    val descLower = description.lowercase()
    val fileLower = fileName.lowercase()
    val backendLower = backend.lowercase()
    val typeLower = type.label.lowercase()

    // Fast path: direct substring match
    if (nameLower.contains(q) || idLower.contains(q) || descLower.contains(q) ||
        fileLower.contains(q) || backendLower.contains(q) || typeLower.contains(q)) {
        return true
    }

    // Normalized alphanumeric match (e.g. "llama3" matches "Llama 3")
    if (cleanQuery.isNotEmpty() && (cleanName.contains(cleanQuery) || cleanId.contains(cleanQuery))) {
        return true
    }

    // Match if all searched words are found across model metadata
    return words.all { word ->
        val cleanWord = word.replace(Regex("""[^a-z0-9]"""), "")
        nameLower.contains(word) ||
            idLower.contains(word) ||
            descLower.contains(word) ||
            fileLower.contains(word) ||
            backendLower.contains(word) ||
            typeLower.contains(word) ||
            (word == "moe" && isMixtureOfExperts()) ||
            (isCustom && (word == "imported" || word == "import" || q == "imported" || q == "import")) ||
            (cleanWord.isNotEmpty() && cleanName.contains(cleanWord))
    }
}

/**
 * Calculates search relevance score for ordering search results.
 * Higher score = closer match shown topmost.
 */
internal fun ModelInfo.searchRelevance(query: String): Int {
    val q = query.trim().lowercase()
    if (q.isBlank()) return 0
    val modelName = name.lowercase()
    val modelId = id.lowercase()
    val cleanQuery = q.replace(Regex("""[^a-z0-9]"""), "")
    val cleanName = modelName.replace(Regex("""[^a-z0-9]"""), "")
    val words = q.split(Regex("""\s+""")).filter { it.isNotBlank() }

    var score = 0

    // Exact name match
    if (modelName == q || (cleanQuery.isNotEmpty() && cleanName == cleanQuery)) {
        score += 1000
    }
    // Name starts with query
    else if (modelName.startsWith(q) || (cleanQuery.isNotEmpty() && cleanName.startsWith(cleanQuery))) {
        score += 800
    }
    // Name contains entire query as contiguous substring
    else if (modelName.contains(q) || (cleanQuery.isNotEmpty() && cleanName.contains(cleanQuery))) {
        score += 600
    }
    // All search words in name
    else if (words.isNotEmpty() && words.all { modelName.contains(it) }) {
        score += 500
    }
    // Model ID exact or contains
    else if (modelId == q) {
        score += 450
    } else if (modelId.contains(q)) {
        score += 400
    } else if (words.isNotEmpty() && words.all { modelId.contains(it) }) {
        score += 350
    }
    // Description contains query
    else if (description.lowercase().contains(q)) {
        score += 200
    } else if (words.isNotEmpty() && words.all { description.lowercase().contains(it) }) {
        score += 150
    } else if (isCustom && (q == "imported" || q == "import" || words.any { it == "imported" || it == "import" })) {
        score += 250
    } else {
        score += 100
    }

    return score
}

@OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)
@Composable
fun ModelManagerScreen(
    mainViewModel: MainViewModel = viewModel(),
    hazeState: HazeState,
    onGoToChat: (() -> Unit)? = null,
    bottomContentInset: androidx.compose.ui.unit.Dp = 0.dp
) {
    val context = LocalContext.current
    var advisorRefresh by remember { mutableIntStateOf(0) }
    var isAdvisorMeasuring by remember { mutableStateOf(false) }
    val device by produceState<DeviceProfile?>(null, advisorRefresh) {
        isAdvisorMeasuring = true
        try {
            value = DeviceProfiler.profile(context, forceProbe = advisorRefresh > 0)
        } finally {
            isAdvisorMeasuring = false
        }
    }
    val modelUsedAt by com.shounak.localmeshai.utils.ModelUsageStore.get(context).usedAt.collectAsState()
    val selectedTextModel by mainViewModel.selectedTextModelPath.collectAsState()
    val selectedVisionModel by mainViewModel.selectedVisionModelPath.collectAsState()
    val unloadingModelIds by mainViewModel.unloadingModelIds.collectAsState()
    val huggingFaceToken by mainViewModel.huggingFaceToken.collectAsState()
    val appSettingsData by mainViewModel.appSettingsData.collectAsState()
    val enableDynamicThemes = appSettingsData.enableDynamicThemes

    val hiddenIds by mainViewModel.hiddenFromPresentationIds.collectAsState()

    // Search + tier + source + category filter state. rememberSaveable so they survive config
    // changes (rotation, dark mode toggle, etc.).
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTier by rememberSaveable { mutableStateOf(SizeTier.All) }
    var selectedSourceFilter by rememberSaveable { mutableStateOf(ModelSourceFilter.All) }
    var selectedCategoryFilter by rememberSaveable { mutableStateOf(ModelCategoryFilter.All) }

    val isSearching = searchQuery.isNotBlank()

    val visibleAvailableModels = mainViewModel.availableModels.filter { it.id !in hiddenIds }
    val filteredSourceModels = when (selectedSourceFilter) {
        ModelSourceFilter.All -> visibleAvailableModels
        ModelSourceFilter.Imported -> visibleAvailableModels.filter { it.isCustom }
    }
    val filteredModels = filteredSourceModels.filter { it.matches(searchQuery, selectedTier) }
    val isImageGenCatalogEntry: (ModelInfo) -> Boolean = { model ->
        com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(model) ||
            com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(model) ||
            com.shounak.localmeshai.ai.image.StableDiffusionCatalog.isSdGgufEntry(model)
    }
    val generalCatalogModels = filteredModels

    // Active downloads and local files are pinned to the top, while still remaining listed
    // inside their respective type/catalog sections below.
    val downloadedModels = orderDownloadedModels(generalCatalogModels.filter { it.isPinnedDownloadCard() }, modelUsedAt)

    val imageGenerationModels = generalCatalogModels.filter {
        isImageGenCatalogEntry(it) &&
            it.status != ModelStatus.NeedsConversion &&
            it.status != ModelStatus.ComingSoon &&
            it.status != ModelStatus.Blocked &&
            !it.requiresHuggingFaceToken
    }
    val textModels = generalCatalogModels.filter {
        !isImageGenCatalogEntry(it) && it.type == ModelType.Text
    }
    val visionModels = generalCatalogModels.filter {
        !isImageGenCatalogEntry(it) && it.type == ModelType.Vision
    }

    val readyTextModels = textModels.filter {
        it.status != ModelStatus.NeedsConversion &&
            it.status != ModelStatus.ComingSoon &&
            it.status != ModelStatus.Blocked &&
            !it.requiresHuggingFaceToken
    }
    val readyVisionModels = visionModels.filter {
        it.status != ModelStatus.NeedsConversion &&
            it.status != ModelStatus.ComingSoon &&
            it.status != ModelStatus.Blocked &&
            !it.requiresHuggingFaceToken
    }

    val recommendedModels = (readyTextModels + readyVisionModels)
        .filter { it.isRecommended }
        .sortedWith(
            compareBy<ModelInfo> { model ->
                if (model.id == "gemma4_e2b_litertlm" || model.name.contains("Gemma 4 E2B", ignoreCase = true)) 0 else 1
            }
        )
    val standardTextModels = readyTextModels
    val standardVisionModels = readyVisionModels
    val gatedTextModels = textModels.filter {
        it.status != ModelStatus.NeedsConversion &&
            it.status != ModelStatus.ComingSoon &&
            it.status != ModelStatus.Blocked &&
            it.requiresHuggingFaceToken
    }
    val blockedTextModels = textModels.filter { it.status == ModelStatus.Blocked }
    val futureDenseTextModels = textModels.filter {
        (it.status == ModelStatus.NeedsConversion || it.status == ModelStatus.ComingSoon) && !it.isMixtureOfExperts()
    }
    val futureMoeTextModels = textModels.filter {
        (it.status == ModelStatus.NeedsConversion || it.status == ModelStatus.ComingSoon) && it.isMixtureOfExperts()
    }
    val gatedVisionModels = visionModels.filter {
        it.status != ModelStatus.NeedsConversion &&
            it.status != ModelStatus.ComingSoon &&
            it.status != ModelStatus.Blocked &&
            it.requiresHuggingFaceToken
    }
    val blockedVisionModels = visionModels.filter { it.status == ModelStatus.Blocked }
    val futureDenseVisionModels = visionModels.filter {
        (it.status == ModelStatus.NeedsConversion || it.status == ModelStatus.ComingSoon) && !it.isMixtureOfExperts()
    }
    val futureMoeVisionModels = visionModels.filter {
        (it.status == ModelStatus.NeedsConversion || it.status == ModelStatus.ComingSoon) && it.isMixtureOfExperts()
    }

    val specializedMiniT2iModels = visibleAvailableModels.filter {
        com.shounak.localmeshai.ai.image.OnnxT2iCatalog.isT2iEntry(it) &&
            !com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(it)
    }

    val categoryMatchesModel: (ModelInfo) -> Boolean = { model ->
        when (selectedCategoryFilter) {
            ModelCategoryFilter.All -> true
            ModelCategoryFilter.Downloaded -> model.isPinnedDownloadCard()
            ModelCategoryFilter.Recommended -> model.isRecommended &&
                model.status != ModelStatus.NeedsConversion &&
                model.status != ModelStatus.ComingSoon &&
                model.status != ModelStatus.Blocked &&
                !model.requiresHuggingFaceToken
            ModelCategoryFilter.Text -> !isImageGenCatalogEntry(model) &&
                model.type == ModelType.Text &&
                model.status != ModelStatus.NeedsConversion &&
                model.status != ModelStatus.ComingSoon &&
                model.status != ModelStatus.Blocked &&
                !model.requiresHuggingFaceToken
            ModelCategoryFilter.ImageGeneration -> isImageGenCatalogEntry(model) &&
                model.status != ModelStatus.NeedsConversion &&
                model.status != ModelStatus.ComingSoon &&
                model.status != ModelStatus.Blocked &&
                !model.requiresHuggingFaceToken
            ModelCategoryFilter.Multimodal -> !isImageGenCatalogEntry(model) &&
                model.type == ModelType.Vision &&
                model.status != ModelStatus.NeedsConversion &&
                model.status != ModelStatus.ComingSoon &&
                model.status != ModelStatus.Blocked &&
                !model.requiresHuggingFaceToken
            ModelCategoryFilter.Gated -> model.requiresHuggingFaceToken &&
                model.status != ModelStatus.NeedsConversion &&
                model.status != ModelStatus.ComingSoon &&
                model.status != ModelStatus.Blocked
        }
    }

    val matchingModels = if (!isSearching) {
        emptyList()
    } else {
        filteredModels.filter(categoryMatchesModel).sortedWith(
            compareByDescending<ModelInfo> { it.searchRelevance(searchQuery) }
                .thenBy { it.name }
        )
    }

    val showDownloadedSection = selectedCategoryFilter == ModelCategoryFilter.All || selectedCategoryFilter == ModelCategoryFilter.Downloaded
    val showRecommendedSection = selectedCategoryFilter == ModelCategoryFilter.All || selectedCategoryFilter == ModelCategoryFilter.Recommended
    val showTextSection = selectedCategoryFilter == ModelCategoryFilter.All || selectedCategoryFilter == ModelCategoryFilter.Text
    val showImageGenSection = selectedCategoryFilter == ModelCategoryFilter.All || selectedCategoryFilter == ModelCategoryFilter.ImageGeneration
    val showMultimodalSection = selectedCategoryFilter == ModelCategoryFilter.All || selectedCategoryFilter == ModelCategoryFilter.Multimodal
    val showGatedSection = selectedCategoryFilter == ModelCategoryFilter.All || selectedCategoryFilter == ModelCategoryFilter.Gated
    val showExtraCatalogSections = selectedCategoryFilter == ModelCategoryFilter.All

    val filterActive = isSearching || selectedTier != SizeTier.All || selectedSourceFilter != ModelSourceFilter.All || selectedCategoryFilter != ModelCategoryFilter.All
    val hasMatches = if (isSearching) {
        matchingModels.isNotEmpty()
    } else {
        when (selectedCategoryFilter) {
            ModelCategoryFilter.All -> filteredModels.isNotEmpty()
            ModelCategoryFilter.Downloaded -> downloadedModels.isNotEmpty()
            ModelCategoryFilter.Recommended -> recommendedModels.isNotEmpty()
            ModelCategoryFilter.Text -> standardTextModels.isNotEmpty()
            ModelCategoryFilter.ImageGeneration -> imageGenerationModels.isNotEmpty()
            ModelCategoryFilter.Multimodal -> standardVisionModels.isNotEmpty()
            ModelCategoryFilter.Gated -> gatedTextModels.isNotEmpty() || gatedVisionModels.isNotEmpty()
        }
    }
    val showEmpty = filterActive && !hasMatches

    val listState = rememberLazyListState()
    val isKeyboardOpen = WindowInsets.isImeVisible
    var showAddModelSheet by rememberSaveable { mutableStateOf(false) }
    var addModelSheetInitialTab by rememberSaveable { mutableStateOf(0) }
    var addModelSheetSessionId by rememberSaveable { mutableStateOf<String?>(null) }

    val density = LocalDensity.current
    val areAnimationsDisabled = remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            ) == 0.0f
        }.getOrDefault(false)
    }

    val itemFadeInSpec = if (areAnimationsDisabled) null else tween<Float>(durationMillis = 220)
    val itemFadeOutSpec = if (areAnimationsDisabled) null else tween<Float>(durationMillis = 180)
    // Keep fade specs for filter/delete transitions, but disable LazyColumn placement animation
    // so ModelItem cards stay glued to their section headers when Model Advisor expands/collapses.
    val itemPlacementSpec: androidx.compose.animation.core.FiniteAnimationSpec<androidx.compose.ui.unit.IntOffset>? = null

    var isAddModelExpanded by rememberSaveable {
        mutableStateOf(listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0)
    }

    LaunchedEffect(listState) {
        var previousIndex = listState.firstVisibleItemIndex
        var previousOffset = listState.firstVisibleItemScrollOffset
        var accumulatedScroll = 0
        val thresholdPx = with(density) { 16.dp.roundToPx() }

        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress
            )
        }.collect { (currentIndex, currentOffset, isScrolling) ->
            if (currentIndex == 0 && currentOffset == 0) {
                if (!isAddModelExpanded) isAddModelExpanded = true
                accumulatedScroll = 0
                previousIndex = 0
                previousOffset = 0
                return@collect
            }

            val delta = if (currentIndex == previousIndex) {
                currentOffset - previousOffset
            } else if (currentIndex > previousIndex) {
                thresholdPx + 1
            } else {
                -(thresholdPx + 1)
            }

            previousIndex = currentIndex
            previousOffset = currentOffset

            if (isScrolling) {
                if (delta > 0) {
                    if (accumulatedScroll < 0) accumulatedScroll = 0
                    accumulatedScroll += delta
                    if (accumulatedScroll >= thresholdPx && isAddModelExpanded) {
                        isAddModelExpanded = false
                    }
                } else if (delta < 0) {
                    if (accumulatedScroll > 0) accumulatedScroll = 0
                    accumulatedScroll += delta
                    if (accumulatedScroll <= -thresholdPx && !isAddModelExpanded) {
                        isAddModelExpanded = true
                    }
                }
            } else {
                accumulatedScroll = 0
            }
        }
    }

    val renameController = remember(mainViewModel) {
        ModelRenameCallbacks(
            onRename = { model, newName -> mainViewModel.renameModel(model.id, newName) },
            onReset = { model -> mainViewModel.resetModelName(model.id) }
        )
    }

    var isSearchExpanded by remember { mutableStateOf(false) }

    BackHandler(enabled = isSearchExpanded) {
        searchQuery = ""
        isSearchExpanded = false
    }

    SecurityGateHost(hazeState = hazeState, huggingFaceToken = huggingFaceToken, models = mainViewModel.availableModels) {
    CompositionLocalProvider(LocalModelRenameController provides renameController) {
        val securityGate = LocalSecurityGate.current
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .hazeSource(state = hazeState)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = statusBarTop + 66.dp,
                        end = 16.dp,
                        bottom = if (isKeyboardOpen) 24.dp else maxOf(bottomContentInset + 104.dp, 120.dp)
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "filter_controls") {
                        SearchAndFilterRow(
                            selectedTier = selectedTier,
                            onTierChange = { selectedTier = it },
                            selectedSourceFilter = selectedSourceFilter,
                            onSourceFilterChange = { selectedSourceFilter = it },
                            selectedCategoryFilter = selectedCategoryFilter,
                            onCategoryFilterChange = { selectedCategoryFilter = it },
                            onOpenSettings = { mainViewModel.openSettings(false) },
                            hazeState = hazeState
                        )
                    }

                    item(key = "model_advisor") {
                        ModelAdvisorCard(
                            hazeState = hazeState,
                            device = device,
                            models = visibleAvailableModels,
                            onRemeasure = { advisorRefresh++ },
                            isMeasuring = isAdvisorMeasuring,
                            huggingFaceToken = huggingFaceToken,
                            onModelAction = { target ->
                                when {
                                    target.status == ModelStatus.Available && (target.localPath != null || target.isStorageImport) -> {
                                        val targetPath = target.localPath ?: target.id
                                        if (target.isMultimodal) {
                                            mainViewModel.selectVisionModel(targetPath)
                                        } else {
                                            mainViewModel.selectTextModel(targetPath)
                                        }
                                        onGoToChat?.invoke()
                                    }
                                    target.status == ModelStatus.Blocked && target.localPath != null -> {
                                        mainViewModel.tryModelAnyway(target.id)
                                        onGoToChat?.invoke()
                                    }
                                    target.status == ModelStatus.Paused || target.status == ModelStatus.Failed -> {
                                        mainViewModel.resumeDownload(target.id)
                                    }
                                    else -> {
                                        securityGate?.request(target) { mainViewModel.startDownload(target.id) }
                                            ?: mainViewModel.startDownload(target.id)
                                    }
                                }
                            },
                            onOpenHfRepo = { repoId ->
                                // Same path as typing the repo into Add model: prefill the Hugging Face
                                // input, resolve it, and open the sheet on that result.
                                mainViewModel.updateHfInputUrl(repoId)
                                val sessionId = java.util.UUID.randomUUID().toString()
                                addModelSheetSessionId = sessionId
                                mainViewModel.openImportSheet(sessionId)
                                addModelSheetInitialTab = 1
                                showAddModelSheet = true
                                mainViewModel.resolveHuggingFace(repoId)
                            }
                        )
                    }

        if (!isSearching && selectedCategoryFilter == ModelCategoryFilter.All) {
            item(key = "specialized_models_menu") {
                com.shounak.localmeshai.ui.components.SpecializedModelsMenuCard(
                    hazeState = hazeState,
                    imageGenerationModels = specializedMiniT2iModels,
                    renderImageModelItem = { imageModel ->
                        val isImageSelected = (imageModel.localPath != null || imageModel.isStorageImport) &&
                            selectedTextModel != null && (selectedTextModel == imageModel.localPath || selectedTextModel == imageModel.id)
                        ModelItem(
                            device = device,
                            model = imageModel,
                            isSelected = isImageSelected,
                            isRemoving = mainViewModel.removingModelIds.contains(imageModel.id),
                            isCancelling = mainViewModel.cancellingModelIds.contains(imageModel.id),
                            isUnloading = unloadingModelIds.contains(imageModel.id),
                            onUnload = { mainViewModel.unloadModel(imageModel.id) },
                            onOpenPage = imageModel.modelPageUrl?.let { url -> { openUrl(context, url) } },
                            onAction = {
                                if (imageModel.status == ModelStatus.Available && imageModel.localPath != null) {
                                    mainViewModel.selectTextModel(imageModel.localPath)
                                } else if (imageModel.status == ModelStatus.Paused || imageModel.status == ModelStatus.Failed) {
                                    mainViewModel.resumeDownload(imageModel.id)
                                } else {
                                    mainViewModel.startDownload(imageModel.id)
                                }
                            },
                            onPause = { mainViewModel.pauseDownload(imageModel.id) },
                            onCancel = { mainViewModel.cancelDownload(imageModel.id) },
                            onDelete = { mainViewModel.deleteModel(imageModel.id) },
                            isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                            onOpenSettings = { mainViewModel.openSettings(false) },
                            onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                            enableDynamicThemes = enableDynamicThemes,
                            hazeState = hazeState
                        )
                    }
                )
            }

            item(key = "repository_file_downloads") {
                RepositoryFilesExpandableCard(
                    hazeState = hazeState,
                    onFindOnHf = { showAddModelSheet = true },
                    ggufModels = mainViewModel.availableModels.filter {
                        it.status == ModelStatus.Available &&
                            (it.bundle?.isGguf ?: ChatRuntimePolicy.isGgufModel(it.fileName))
                    },
                    onPairMmprojFile = { modelId, file -> mainViewModel.attachMmprojFileToModel(modelId, file) }
                )
            }

            item(key = "privacy_card") {
                PrivacyCard(hazeState = hazeState)
            }
        }

        if (isSearching) {
            if (showEmpty) {
                item(key = "empty_matching_models") {
                    NoModelsMatchCard(
                        searchQuery = searchQuery,
                        selectedTier = selectedTier,
                        selectedSourceFilter = selectedSourceFilter,
                        selectedCategoryFilter = selectedCategoryFilter,
                        onClear = {
                            searchQuery = ""
                            selectedTier = SizeTier.All
                            selectedSourceFilter = ModelSourceFilter.All
                            selectedCategoryFilter = ModelCategoryFilter.All
                        },
                        hazeState = hazeState
                    )
                }
            } else {
                itemsIndexed(
                    matchingModels,
                    key = { _, model -> "search_${model.id}" },
                    contentType = { _, _ -> "model_card" }
                ) { _, model ->
                    val isSelected = when (model.type) {
                        ModelType.Text -> selectedTextModel != null && (selectedTextModel == model.localPath || selectedTextModel == model.id)
                        ModelType.Vision -> selectedVisionModel != null && (selectedVisionModel == model.localPath || selectedVisionModel == model.id)
                    }
                    ModelItem(
                        device = device,
                        model = model,
                        isSelected = isSelected,
                        modifier = Modifier.animateItem(
                            fadeInSpec = itemFadeInSpec,
                            fadeOutSpec = itemFadeOutSpec,
                            placementSpec = itemPlacementSpec
                        ),
                        isRemoving = mainViewModel.removingModelIds.contains(model.id),
                        isUnloading = unloadingModelIds.contains(model.id),
                        onUnload = { mainViewModel.unloadModel(model.id) },
                        onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                        onAction = {
                            when {
                                model.status == ModelStatus.Available && (model.localPath != null || model.isStorageImport) -> {
                                    val targetPath = model.localPath ?: model.id
                                    when (model.type) {
                                        ModelType.Text -> mainViewModel.selectTextModel(targetPath)
                                        ModelType.Vision -> mainViewModel.selectVisionModel(targetPath)
                                    }
                                }
                                model.status == ModelStatus.Paused || model.status == ModelStatus.Failed -> {
                                    mainViewModel.resumeDownload(model.id)
                                }
                                model.status == ModelStatus.Downloading -> { /* active download */ }
                                model.status == ModelStatus.Blocked -> {
                                    if (model.localPath != null) {
                                        mainViewModel.tryModelAnyway(model.id)
                                        onGoToChat?.invoke()
                                    } else {
                                        securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                                    }
                                }
                                else -> securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                            }
                        },
                        onPause = { mainViewModel.pauseDownload(model.id) },
                        onCancel = { mainViewModel.cancelDownload(model.id) },
                        onDelete = if (model.status == ModelStatus.NeedsConversion || model.status == ModelStatus.ComingSoon) null else { { mainViewModel.deleteModel(model.id) } },
                        onUnsafeTry = {
                            mainViewModel.tryModelAnyway(model.id)
                            onGoToChat?.invoke()
                        },
                        onRelinkBundle = { importResult -> mainViewModel.relinkModelBundle(model.id, importResult) },
                        onAttachMmproj = { uri -> mainViewModel.attachMmprojToModel(model.id, uri) },
                    onAttachMmprojFile = { file -> mainViewModel.attachMmprojFileToModel(model.id, file) },
                        onDetachMmproj = { mainViewModel.detachMmprojFromModel(model.id) },
                        isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                        onOpenSettings = { mainViewModel.openSettings(false) },
                        onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                        enableDynamicThemes = enableDynamicThemes,
                        hazeState = hazeState
                    )
                }
            }
        } else {
            if (showEmpty) {
                item(key = "empty_all_models") {
                    NoModelsMatchCard(
                        searchQuery = searchQuery,
                        selectedTier = selectedTier,
                        selectedSourceFilter = selectedSourceFilter,
                        selectedCategoryFilter = selectedCategoryFilter,
                        onClear = {
                            searchQuery = ""
                            selectedTier = SizeTier.All
                            selectedSourceFilter = ModelSourceFilter.All
                            selectedCategoryFilter = ModelCategoryFilter.All
                        },
                        hazeState = hazeState
                    )
                }
            }

        if (showDownloadedSection && downloadedModels.isNotEmpty()) {
            item(key = "section_downloaded") {
                ModelSectionTitle("Downloaded models", delayMillis = 40)
            }
            itemsIndexed(
                downloadedModels,
                key = { _, model -> "downloaded_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                val isSelected = if (model.isMultimodal) {
                    selectedVisionModel != null && (selectedVisionModel == model.localPath || selectedVisionModel == model.id)
                } else {
                    selectedTextModel != null && (selectedTextModel == model.localPath || selectedTextModel == model.id)
                }
                ModelItem(
                    device = device,
                    model = model,
                    isSelected = isSelected,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isUnloading = unloadingModelIds.contains(model.id),
                    onUnload = { mainViewModel.unloadModel(model.id) },
                    onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                    onAction = {
                        if (model.status == ModelStatus.Paused || model.status == ModelStatus.Failed) {
                            mainViewModel.resumeDownload(model.id)
                        } else if (model.status == ModelStatus.Blocked && model.localPath == null && !model.isStorageImport) {
                            securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                        } else if (model.localPath != null || model.isStorageImport) {
                            val targetPath = model.localPath ?: model.id
                            if (model.isMultimodal) {
                                mainViewModel.selectVisionModel(targetPath)
                            } else {
                                mainViewModel.selectTextModel(targetPath)
                            }
                        }
                    },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = { mainViewModel.deleteModel(model.id) },
                    onUnsafeTry = {
                        mainViewModel.tryModelAnyway(model.id)
                        onGoToChat?.invoke()
                    },
                    onRelinkBundle = { importResult -> mainViewModel.relinkModelBundle(model.id, importResult) },
                    onAttachMmproj = { uri -> mainViewModel.attachMmprojToModel(model.id, uri) },
                    onAttachMmprojFile = { file -> mainViewModel.attachMmprojFileToModel(model.id, file) },
                    onDetachMmproj = { mainViewModel.detachMmprojFromModel(model.id) },
                    isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                    onOpenSettings = { mainViewModel.openSettings(false) },
                    onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showRecommendedSection && recommendedModels.isNotEmpty()) {
            item(key = "section_recommended") {
                ModelSectionTitle("Recommended downloads", delayMillis = 65, enterFromEnd = true)
            }

            itemsIndexed(
                recommendedModels,
                key = { _, model -> "recommended_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                val isSelected = (model.localPath != null) && if (model.isMultimodal) {
                    selectedVisionModel != null && (selectedVisionModel == model.localPath || selectedVisionModel == model.id)
                } else {
                    selectedTextModel != null && (selectedTextModel == model.localPath || selectedTextModel == model.id)
                }

                ModelItem(
                    device = device,
                    model = model,
                    isSelected = isSelected,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    isUnloading = unloadingModelIds.contains(model.id),
                    onUnload = { mainViewModel.unloadModel(model.id) },
                    onOpenPage = model.modelPageUrl?.let { url ->
                        { openUrl(context, url) }
                    },
                    onAction = {
                        if (model.status == ModelStatus.Available && model.localPath != null) {
                            if (model.isMultimodal) {
                                mainViewModel.selectVisionModel(model.localPath)
                            } else {
                                mainViewModel.selectTextModel(model.localPath)
                            }
                        } else if (model.status == ModelStatus.Blocked && model.localPath != null) {
                            if (model.isMultimodal) {
                                mainViewModel.selectVisionModel(model.localPath)
                            } else {
                                mainViewModel.selectTextModel(model.localPath)
                            }
                        } else if (model.status == ModelStatus.Paused || model.status == ModelStatus.Failed) {
                            mainViewModel.resumeDownload(model.id)
                        } else {
                            securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                        }
                    },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = { mainViewModel.deleteModel(model.id) },
                    isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                    onOpenSettings = { mainViewModel.openSettings(false) },
                    onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showTextSection && standardTextModels.isNotEmpty()) {
            item(key = "section_standard_text") {
                ModelSectionTitle("Text models", delayMillis = 80)
            }

            itemsIndexed(
                standardTextModels,
                key = { _, model -> "text_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                val isSelected = (model.localPath != null) &&
                    selectedTextModel != null && (selectedTextModel == model.localPath || selectedTextModel == model.id)

                ModelItem(
                    device = device,
                    model = model,
                    isSelected = isSelected,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    isUnloading = unloadingModelIds.contains(model.id),
                    onUnload = { mainViewModel.unloadModel(model.id) },
                    onOpenPage = model.modelPageUrl?.let { url ->
                        { openUrl(context, url) }
                    },
                    onAction = {
                        if (model.status == ModelStatus.Available && model.localPath != null) {
                            if (model.type == ModelType.Text) {
                                mainViewModel.selectTextModel(model.localPath)
                            }
                        } else if (model.status == ModelStatus.Blocked && model.localPath != null) {
                            mainViewModel.selectTextModel(model.localPath)
                        } else if (model.status == ModelStatus.Paused || model.status == ModelStatus.Failed) {
                            mainViewModel.resumeDownload(model.id)
                        } else {
                            securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                        }
                    },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = { mainViewModel.deleteModel(model.id) },
                    isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                    onOpenSettings = { mainViewModel.openSettings(false) },
                    onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showImageGenSection && imageGenerationModels.isNotEmpty()) {
            item(key = "section_image_generation") {
                ModelSectionTitle("Image generation models", delayMillis = 88)
            }
            itemsIndexed(
                imageGenerationModels,
                key = { _, model -> "imagegen_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                val isSelected = (model.localPath != null) &&
                    selectedTextModel != null && (selectedTextModel == model.localPath || selectedTextModel == model.id)

                ModelItem(
                    device = device,
                    model = model,
                    isSelected = isSelected,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    isUnloading = unloadingModelIds.contains(model.id),
                    onUnload = { mainViewModel.unloadModel(model.id) },
                    onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                    onAction = {
                        if (model.status == ModelStatus.Available && model.localPath != null) {
                            mainViewModel.selectTextModel(model.localPath)
                        } else if (model.status == ModelStatus.Blocked && model.localPath != null) {
                            mainViewModel.selectTextModel(model.localPath)
                        } else if (model.status == ModelStatus.Paused || model.status == ModelStatus.Failed) {
                            mainViewModel.resumeDownload(model.id)
                        } else {
                            securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                        }
                    },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = { mainViewModel.deleteModel(model.id) },
                    isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                    onOpenSettings = { mainViewModel.openSettings(false) },
                    onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showMultimodalSection && standardVisionModels.isNotEmpty()) {
            item(key = "section_standard_vision") {
                ModelSectionTitle("Image and audio models", delayMillis = 95, enterFromEnd = true)
            }
            itemsIndexed(
                standardVisionModels,
                key = { _, model -> "vision_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                val isSelected = model.localPath != null &&
                    selectedVisionModel != null && (selectedVisionModel == model.localPath || selectedVisionModel == model.id)

                ModelItem(
                    device = device,
                    model = model,
                    isSelected = isSelected,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    isUnloading = unloadingModelIds.contains(model.id),
                    onUnload = { mainViewModel.unloadModel(model.id) },
                    onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                    onAction = {
                        if (model.status == ModelStatus.Available && model.localPath != null) {
                            mainViewModel.selectVisionModel(model.localPath)
                        } else if (model.status == ModelStatus.Blocked && model.localPath != null) {
                            mainViewModel.selectVisionModel(model.localPath)
                        } else if (model.status == ModelStatus.Paused || model.status == ModelStatus.Failed) {
                            mainViewModel.resumeDownload(model.id)
                        } else {
                            securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                        }
                    },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = { mainViewModel.deleteModel(model.id) },
                    isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                    onOpenSettings = { mainViewModel.openSettings(false) },
                    onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showGatedSection && (gatedTextModels.isNotEmpty() || gatedVisionModels.isNotEmpty())) {
            item(key = "section_gated") {
                ModelSectionTitle("Requires license or Hugging Face token", delayMillis = 110)
            }
            itemsIndexed(
                gatedTextModels + gatedVisionModels,
                key = { _, model -> "gated_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                val isSelected = model.localPath != null && when (model.type) {
                    ModelType.Text -> selectedTextModel != null && (selectedTextModel == model.localPath || selectedTextModel == model.id)
                    ModelType.Vision -> selectedVisionModel != null && (selectedVisionModel == model.localPath || selectedVisionModel == model.id)
                }

                ModelItem(
                    device = device,
                    model = model,
                    isSelected = isSelected,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    isUnloading = unloadingModelIds.contains(model.id),
                    onUnload = { mainViewModel.unloadModel(model.id) },
                    onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                    onAction = {
                        when {
                            model.status == ModelStatus.Available && model.localPath != null -> {
                                when (model.type) {
                                    ModelType.Text -> mainViewModel.selectTextModel(model.localPath)
                                    ModelType.Vision -> mainViewModel.selectVisionModel(model.localPath)
                                }
                            }
                            model.status == ModelStatus.Paused || model.status == ModelStatus.Failed -> mainViewModel.resumeDownload(model.id)
                            else -> securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                        }
                    },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = { mainViewModel.deleteModel(model.id) },
                    isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                    onOpenSettings = { mainViewModel.openSettings(false) },
                    onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showExtraCatalogSections && (blockedTextModels.isNotEmpty() || blockedVisionModels.isNotEmpty())) {
            item(key = "section_blocked") {
                ModelSectionTitle("Blocked by device safety profile", delayMillis = 125, enterFromEnd = true)
            }
            itemsIndexed(
                blockedTextModels + blockedVisionModels,
                key = { _, model -> "blocked_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                val isSelected = model.localPath != null && when (model.type) {
                    ModelType.Text -> selectedTextModel != null && (selectedTextModel == model.localPath || selectedTextModel == model.id)
                    ModelType.Vision -> selectedVisionModel != null && (selectedVisionModel == model.localPath || selectedVisionModel == model.id)
                }
                ModelItem(
                    device = device,
                    model = model,
                    isSelected = isSelected,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    isUnloading = unloadingModelIds.contains(model.id),
                    onUnload = { mainViewModel.unloadModel(model.id) },
                    onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                    onAction = {
                        if (model.status == ModelStatus.Paused || model.status == ModelStatus.Failed) {
                            mainViewModel.resumeDownload(model.id)
                        } else if (model.localPath != null) {
                            mainViewModel.tryModelAnyway(model.id)
                            onGoToChat?.invoke()
                        } else {
                            securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id)
                        }
                    },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = { mainViewModel.deleteModel(model.id) },
                    onUnsafeTry = {
                        mainViewModel.tryModelAnyway(model.id)
                        onGoToChat?.invoke()
                    },
                    onRelinkBundle = { importResult -> mainViewModel.relinkModelBundle(model.id, importResult) },
                    onAttachMmproj = { uri -> mainViewModel.attachMmprojToModel(model.id, uri) },
                    onAttachMmprojFile = { file -> mainViewModel.attachMmprojFileToModel(model.id, file) },
                    onDetachMmproj = { mainViewModel.detachMmprojFromModel(model.id) },
                    isHfTokenBlank = appSettingsData.huggingFaceToken.isBlank(),
                    onOpenSettings = { mainViewModel.openSettings(false) },
                    onOpenSettingsWithTarget = { target -> mainViewModel.openSettings(targetSubMenu = target) },
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showExtraCatalogSections && (futureDenseTextModels.isNotEmpty() || futureDenseVisionModels.isNotEmpty())) {
            item(key = "section_future_dense") {
                ModelSectionTitle("Future Android builds", delayMillis = 140)
            }
            itemsIndexed(
                futureDenseTextModels + futureDenseVisionModels,
                key = { _, model -> "future_dense_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                ModelItem(
                    device = device,
                    model = model,
                    isSelected = false,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                    onAction = { securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id) },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = null,
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }

        if (showExtraCatalogSections && (futureMoeTextModels.isNotEmpty() || futureMoeVisionModels.isNotEmpty())) {
            item(key = "section_future_moe") {
                ModelSectionTitle("MoE future builds", delayMillis = 155, enterFromEnd = true)
            }
            itemsIndexed(
                futureMoeTextModels + futureMoeVisionModels,
                key = { _, model -> "future_moe_${model.id}" },
                contentType = { _, _ -> "model_card" }
            ) { _, model ->
                ModelItem(
                    device = device,
                    model = model,
                    isSelected = false,
                    modifier = Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        fadeOutSpec = itemFadeOutSpec,
                        placementSpec = itemPlacementSpec
                    ),
                    isRemoving = mainViewModel.removingModelIds.contains(model.id),
                    isCancelling = mainViewModel.cancellingModelIds.contains(model.id),
                    onOpenPage = model.modelPageUrl?.let { url -> { openUrl(context, url) } },
                    onAction = { securityGate?.request(model) { mainViewModel.startDownload(model.id) } ?: mainViewModel.startDownload(model.id) },
                    onPause = { mainViewModel.pauseDownload(model.id) },
                    onCancel = { mainViewModel.cancelDownload(model.id) },
                    onDelete = null,
                    enableDynamicThemes = enableDynamicThemes,
                    hazeState = hazeState
                )
            }
        }
    }
}
            }

    com.shounak.localmeshai.features.LazyListFastScrollbar(
        state = listState,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .statusBarsPadding()
            .padding(
                top = 68.dp,
                bottom = if (isKeyboardOpen) 24.dp else maxOf(bottomContentInset + 104.dp, 120.dp),
                end = 2.dp
            )
    )

    // Edge-to-edge progressive blur across the status bar as model cards scroll underneath.
    StatusBarProgressiveBlur(
        hazeState = hazeState,
        modifier = Modifier.align(Alignment.TopCenter)
    )

    ModelManagerFloatingTopBar(
        isSearchExpanded = isSearchExpanded,
        searchQuery = searchQuery,
        onSearchQueryChange = { searchQuery = it },
        onOpenSearch = { isSearchExpanded = true },
        onCloseSearch = {
            searchQuery = ""
            isSearchExpanded = false
        },
        onBack = { onGoToChat?.invoke() },
        hazeState = hazeState,
        modifier = Modifier.align(Alignment.TopCenter)
    )

    val animDuration = if (areAnimationsDisabled) 0 else 200
    val addFabShape = RoundedCornerShape(28.dp)
    val addFabInteractionSource = remember { MutableInteractionSource() }
    val isAddFabPressed by addFabInteractionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val addFabScale by animateFloatAsState(
        targetValue = if (isAddFabPressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "add_model_scale"
    )

    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(end = 20.dp, bottom = bottomContentInset + 20.dp)
            .height(56.dp)
            .defaultMinSize(minWidth = 56.dp, minHeight = 56.dp)
            .graphicsLayer {
                scaleX = addFabScale
                scaleY = addFabScale
            }
            .clip(addFabShape)
            .background(
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                addFabShape
            )
            .hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    blurRadius = 26.dp,
                    tints = listOf(
                        HazeTint(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f)),
                        HazeTint(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
                    ),
                    noiseFactor = 0.06f
                )
            )
            .border(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.42f),
                shape = addFabShape
            )
            .animateContentSize(
                animationSpec = if (areAnimationsDisabled) androidx.compose.animation.core.snap()
                else spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .liquidGlassTap(
                interactionSource = addFabInteractionSource,
                shape = addFabShape,
                pressedScale = 0.92f,
                sheenAlpha = 0.15f
            )
            .clickable(
                interactionSource = addFabInteractionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val sessionId = java.util.UUID.randomUUID().toString()
                addModelSheetSessionId = sessionId
                mainViewModel.openImportSheet(sessionId)
                addModelSheetInitialTab = 0
                showAddModelSheet = true
            }
            .semantics {
                contentDescription = "Add model"
                role = Role.Button
            }
            .padding(
                if (isAddModelExpanded) {
                    PaddingValues(start = 16.dp, end = 20.dp)
                } else {
                    PaddingValues(horizontal = 16.dp)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            AnimatedVisibility(
                visible = isAddModelExpanded,
                enter = androidx.compose.animation.fadeIn(
                    animationSpec = if (areAnimationsDisabled) androidx.compose.animation.core.snap()
                    else tween(durationMillis = animDuration)
                ) + androidx.compose.animation.expandHorizontally(
                    animationSpec = if (areAnimationsDisabled) androidx.compose.animation.core.snap()
                    else spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ),
                exit = androidx.compose.animation.fadeOut(
                    animationSpec = if (areAnimationsDisabled) androidx.compose.animation.core.snap()
                    else tween(durationMillis = if (animDuration > 50) animDuration - 50 else 0)
                ) + androidx.compose.animation.shrinkHorizontally(
                    animationSpec = if (areAnimationsDisabled) androidx.compose.animation.core.snap()
                    else spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Add model",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }
        }
    }

    val fallbackAddModelSessionId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    if (showAddModelSheet) {
        val currentSessionId = addModelSheetSessionId ?: fallbackAddModelSessionId.also { addModelSheetSessionId = it }
        AddModelSheet(
            onDismiss = {
                if (addModelSheetSessionId == currentSessionId) {
                    showAddModelSheet = false
                    addModelSheetSessionId = null
                    mainViewModel.consumeCompletionEvent(currentSessionId)
                    mainViewModel.dismissImportSheet(currentSessionId)
                }
            },
            mainViewModel = mainViewModel,
            sheetSessionId = currentSessionId,
            hazeState = hazeState,
            initialTabIndex = addModelSheetInitialTab
        )
    }
    }
}
    }
}

@Composable
private fun ModelManagerFloatingTopBar(
    isSearchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onBack: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isSearchExpanded) {
        if (isSearchExpanded) {
            focusRequester.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    val barShape = RoundedCornerShape(21.dp)
    val glassStyle = HazeStyle(
        backgroundColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.84f),
        tint = HazeTint(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.54f)),
        blurRadius = 24.dp,
        noiseFactor = 0.05f
    )
    val borderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val headerScrimColor = MaterialTheme.colorScheme.background

    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    var isSearchFocused by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(statusBarTop + 74.dp)
                .background(
                    Brush.verticalGradient(
                        0f to headerScrimColor.copy(alpha = 0.94f),
                        0.68f to headerScrimColor.copy(alpha = 0.80f),
                        1f to Color.Transparent
                    )
                )
        )
    androidx.compose.animation.AnimatedContent(
        targetState = isSearchExpanded,
        transitionSpec = {
            if (reduceMotion) {
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.snap()) togetherWith
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.snap())
            } else {
                (androidx.compose.animation.fadeIn(tween(180)) +
                    androidx.compose.animation.scaleIn(
                        initialScale = 0.88f,
                        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)
                    )) togetherWith
                    (androidx.compose.animation.fadeOut(tween(120)) +
                        androidx.compose.animation.scaleOut(targetScale = 0.92f))
            }
        },
        modifier = Modifier.fillMaxWidth(),
        label = "model_manager_search_bar"
    ) { searchOpen ->
        if (searchOpen) {
            val closeInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = statusBarTop + 8.dp, start = 16.dp, end = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .liquidGlassTap(closeInteraction, shape = CircleShape, pressedScale = 0.88f, sheenAlpha = 0.14f)
                        .clip(CircleShape)
                        .hazeEffect(state = hazeState, style = glassStyle)
                        .border(1.dp, borderColor, CircleShape)
                        .clickable(interactionSource = closeInteraction, indication = null, onClick = onCloseSearch),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.ArrowBack,
                        contentDescription = "Close search",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .bouncyFocusPop(isSearchFocused, focusedScale = 1.022f)
                        .clip(barShape)
                        .hazeEffect(state = hazeState, style = glassStyle)
                        .border(
                            1.dp,
                            if (isSearchFocused) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else borderColor,
                            barShape
                        )
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = null,
                        tint = if (isSearchFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search models",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = { keyboardController?.hide() }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onFocusChanged { isSearchFocused = it.isFocused }
                        )
                    }
                    AnimatedVisibility(
                        visible = searchQuery.isNotEmpty(),
                        enter = androidx.compose.animation.fadeIn(tween(120)) +
                            androidx.compose.animation.scaleIn(
                                initialScale = 0.5f,
                                animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
                            ),
                        exit = androidx.compose.animation.fadeOut(tween(100)) +
                            androidx.compose.animation.scaleOut(targetScale = 0.5f)
                    ) {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        } else {
            val backInteraction = remember { MutableInteractionSource() }
            val searchInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = statusBarTop + 8.dp, start = 16.dp, end = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .liquidGlassTap(backInteraction, shape = CircleShape, pressedScale = 0.88f, sheenAlpha = 0.14f)
                        .clip(CircleShape)
                        .hazeEffect(state = hazeState, style = glassStyle)
                        .border(1.dp, borderColor, CircleShape)
                        .clickable(interactionSource = backInteraction, indication = null, onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(barShape)
                        .hazeEffect(state = hazeState, style = glassStyle)
                        .border(1.dp, borderColor, barShape)
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Model Manager",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.3.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .liquidGlassTap(searchInteraction, shape = CircleShape, pressedScale = 0.88f, sheenAlpha = 0.14f)
                        .clip(CircleShape)
                        .hazeEffect(state = hazeState, style = glassStyle)
                        .border(1.dp, borderColor, CircleShape)
                        .clickable(interactionSource = searchInteraction, indication = null, onClick = onOpenSearch),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = "Search models",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun SearchAndFilterRow(
    selectedTier: SizeTier,
    onTierChange: (SizeTier) -> Unit,
    selectedSourceFilter: ModelSourceFilter,
    onSourceFilterChange: (ModelSourceFilter) -> Unit,
    selectedCategoryFilter: ModelCategoryFilter,
    onCategoryFilterChange: (ModelCategoryFilter) -> Unit,
    onOpenSettings: () -> Unit,
    hazeState: HazeState
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlidingGlassTabs(
                tabs = ModelSourceFilter.entries.map { SlidingGlassTab(it.display) },
                selectedIndex = selectedSourceFilter.ordinal,
                onSelect = { onSourceFilterChange(ModelSourceFilter.entries[it]) },
                hazeState = hazeState,
                modifier = Modifier.weight(1f),
                cornerRadius = 12.dp,
                verticalPadding = 8.dp,
                containerTintColor = MaterialTheme.colorScheme.surfaceContainer
            )

            LiquidGlassButton(
                onClick = onOpenSettings,
                hazeState = hazeState,
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(0.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Settings,
                    contentDescription = "Settings",
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        val hasActiveFilters = selectedCategoryFilter != ModelCategoryFilter.All || selectedTier != SizeTier.All
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompactFilterDropdownPill(
                icon = AppIcons.Filter,
                label = if (selectedCategoryFilter == ModelCategoryFilter.All) "Type: All" else selectedCategoryFilter.display,
                isActive = selectedCategoryFilter != ModelCategoryFilter.All,
                options = ModelCategoryFilter.entries,
                selectedOption = selectedCategoryFilter,
                optionLabel = { it.display },
                onSelect = onCategoryFilterChange,
                hazeState = hazeState,
                modifier = Modifier.weight(1f)
            )
            CompactFilterDropdownPill(
                icon = AppIcons.Tune,
                label = if (selectedTier == SizeTier.All) "Size: All" else "Size: ${selectedTier.display}",
                isActive = selectedTier != SizeTier.All,
                options = SizeTier.entries,
                selectedOption = selectedTier,
                optionLabel = { if (it == SizeTier.All) "All sizes" else it.display },
                onSelect = onTierChange,
                hazeState = hazeState,
                modifier = Modifier.weight(1f)
            )
            AnimatedVisibility(
                visible = hasActiveFilters,
                enter = androidx.compose.animation.fadeIn(tween(150)) +
                    androidx.compose.animation.scaleIn(
                        initialScale = 0.7f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    ),
                exit = androidx.compose.animation.fadeOut(tween(120)) +
                    androidx.compose.animation.scaleOut(targetScale = 0.7f)
            ) {
                LiquidGlassButton(
                    onClick = {
                        onCategoryFilterChange(ModelCategoryFilter.All)
                        onTierChange(SizeTier.All)
                    },
                    hazeState = hazeState,
                    modifier = Modifier.size(36.dp),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = "Clear filters",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> CompactFilterDropdownPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    isActive: Boolean,
    options: List<T>,
    selectedOption: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var lastDismissedAtMs by remember { mutableLongStateOf(0L) }
    val colors = MaterialTheme.colorScheme
    Box(modifier = modifier) {
        LiquidGlassButton(
            onClick = {
                val recentlyDismissedByTap = (android.os.SystemClock.uptimeMillis() - lastDismissedAtMs) < 250L
                expanded = if (expanded || recentlyDismissedByTap) false else true
            },
            hazeState = hazeState,
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp),
            shape = RoundedCornerShape(11.dp),
            tintColor = if (isActive) colors.primary.copy(alpha = 0.24f) else colors.surfaceContainer,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = if (isActive) colors.primary else colors.onSurfaceVariant
                )
                Text(
                    text = label,
                    color = if (isActive) colors.primary else colors.onSurface,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = if (isActive) colors.primary else colors.onSurfaceVariant
                )
            }
        }
        com.shounak.localmeshai.utils.GlassDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                lastDismissedAtMs = android.os.SystemClock.uptimeMillis()
                expanded = false
            },
            hazeState = hazeState
        ) {
            options.forEach { option ->
                val isSelected = option == selectedOption
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optionLabel(option),
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) colors.primary else colors.onSurface
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun NoModelsMatchCard(
    searchQuery: String,
    selectedTier: SizeTier,
    selectedSourceFilter: ModelSourceFilter = ModelSourceFilter.All,
    selectedCategoryFilter: ModelCategoryFilter = ModelCategoryFilter.All,
    onClear: () -> Unit,
    hazeState: HazeState
) {
    val tintColor = MaterialTheme.colorScheme.surfaceContainer
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .fluidReveal(
                delayMillis = 90,
                initialScale = 0.91f,
                initialYOffset = 12.dp,
                initialRotationZ = 0.8f
            )
            .glassEffect(hazeState = hazeState, shape = MaterialTheme.shapes.medium, blurRadius = 16.dp, tintColor = tintColor),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "No models match your filter",
                style = MaterialTheme.typography.titleSmall
            )
            val summary = buildString {
                if (selectedSourceFilter != ModelSourceFilter.All) append("source ${selectedSourceFilter.display}")
                if (selectedCategoryFilter != ModelCategoryFilter.All) {
                    if (isNotEmpty()) append(" + ")
                    append("category ${selectedCategoryFilter.display}")
                }
                if (searchQuery.isNotBlank()) {
                    if (isNotEmpty()) append(" + ")
                    append("search \"$searchQuery\"")
                }
                if (selectedTier != SizeTier.All) {
                    if (isNotEmpty()) append(" + ")
                    append("tier ${selectedTier.display}")
                }
            }
            Text(
                "Nothing found for $summary. Try clearing the filter to see all models.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = onClear) {
                Icon(AppIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Clear filter")
            }
        }
    }
}

@Composable
private fun PrivacyCard(hazeState: HazeState) {
    val cardTint = MaterialTheme.colorScheme.surfaceContainerLow
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .fluidReveal(
                delayMillis = 140,
                initialYOffset = 20.dp,
                initialXOffset = (-18).dp,
                initialRotationZ = -0.55f
            )
            .glassEffect(hazeState = hazeState, shape = MaterialTheme.shapes.medium, blurRadius = 16.dp, tintColor = cardTint),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(AppIcons.Lock, contentDescription = null)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Private offline inference", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Downloads use the network once. Chat and image questions run from local files.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)
@Composable
private fun AccessCard(
    token: String,
    onTokenSave: (String) -> Unit,
    onOpenTokenTutorial: () -> Unit,
    hazeState: HazeState
) {
    var tokenDraft by rememberSaveable(token) { mutableStateOf(token) }
    val cardTint = MaterialTheme.colorScheme.surfaceContainerHigh
    val coroutineScope = rememberCoroutineScope()
    val isKeyboardOpen = WindowInsets.isImeVisible
    val tokenBringIntoViewRequester = remember { BringIntoViewRequester() }
    var isTokenFocused by remember { mutableStateOf(false) }

    LaunchedEffect(isKeyboardOpen, isTokenFocused) {
        if (isKeyboardOpen && isTokenFocused) {
            delay(160)
            tokenBringIntoViewRequester.bringIntoView()
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .fluidReveal(
                delayMillis = 180,
                initialYOffset = 20.dp,
                initialXOffset = 18.dp,
                initialRotationZ = 0.55f
            )
            .animatedGlassHalo(shape = MaterialTheme.shapes.medium, alpha = 0.035f, durationMillis = 5_200)
            .glassEffect(hazeState = hazeState, shape = MaterialTheme.shapes.medium, blurRadius = 16.dp, tintColor = cardTint),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .bringIntoViewRequester(tokenBringIntoViewRequester),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Access", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = tokenDraft,
                onValueChange = { tokenDraft = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        isTokenFocused = focusState.isFocused
                        if (focusState.isFocused) {
                            coroutineScope.launch {
                                delay(160)
                                tokenBringIntoViewRequester.bringIntoView()
                            }
                        }
                    },
                singleLine = true,
                label = { Text("Hugging Face read token") },
                leadingIcon = { Icon(AppIcons.Lock, contentDescription = null) },
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = onOpenTokenTutorial) {
                    Icon(AppIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("How to create token")
                }
                Spacer(modifier = Modifier.width(8.dp))
                LiquidGlassButton(
                    onClick = { onTokenSave(tokenDraft) },
                    enabled = tokenDraft.trim() != token,
                    hazeState = hazeState,
                    modifier = Modifier.height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)
                ) {
                    Icon(AppIcons.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Save")
                }
            }
        }
    }
}




@Composable
private fun GlassLabelChip(
    label: String,
    accentColor: Color
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .height(30.dp)
            .background(accentColor.copy(alpha = 0.12f), shape)
            .border(
                width = 1.dp,
                color = accentColor.copy(alpha = 0.32f),
                shape = shape
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(accentColor.copy(alpha = 0.92f), RoundedCornerShape(999.dp))
        )
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun LiquidProgressBar(
    progress: Float
) {
    val shape = RoundedCornerShape(6.dp)
    val targetProgress = progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f),
        label = "liquid_download_progress"
    )
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(shape)
            .background(colors.surfaceContainerHighest)
            .border(
                width = 1.dp,
                color = colors.outlineVariant.copy(alpha = 0.85f),
                shape = shape
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            colors.primary.copy(alpha = 0.82f),
                            colors.primary
                        )
                    )
                )
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelItem(
    model: ModelInfo,
    isSelected: Boolean,
    onOpenPage: (() -> Unit)?,
    onAction: () -> Unit,
    onPause: () -> Unit,
    onCancel: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onUnsafeDownload: (() -> Unit)? = null,
    onUnsafeTry: (() -> Unit)? = null,
    onRelinkBundle: ((LocalModelImporter.ImportResult) -> Result<Unit>)? = null,
    onAttachMmproj: (suspend (Uri) -> Result<String>)? = null,
    onAttachMmprojFile: (suspend (File) -> Result<String>)? = null,
    onDetachMmproj: (suspend () -> Result<Unit>)? = null,
    isHfTokenBlank: Boolean = false,
    onOpenSettings: (() -> Unit)? = null,
    onOpenSettingsWithTarget: ((String) -> Unit)? = null,
    enableDynamicThemes: Boolean = true,
    device: DeviceProfile? = null,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    isRemoving: Boolean = false,
    isCancelling: Boolean = false,
    isUnloading: Boolean = false,
    onUnload: (() -> Unit)? = null
) {
    val isFuturePlaceholder = model.isFuturePlaceholder
    val canTryAnyway = model.status == ModelStatus.Blocked &&
        (model.localPath != null || model.isStorageImport) &&
        model.canTryAnyway &&
        onUnsafeTry != null
    val modelFamilyAccent = remember(model.id, model.name, enableDynamicThemes) {
        if (enableDynamicThemes) ModelTheme.getAccentColor(model.id, model.name) else Color(0xFF3B82F6)
    }
    val targetStatusColor = when (model.status) {
        ModelStatus.Available -> modelFamilyAccent
        ModelStatus.Downloading -> modelFamilyAccent
        ModelStatus.Paused -> MaterialTheme.colorScheme.secondary
        ModelStatus.Failed -> MaterialTheme.colorScheme.error
        ModelStatus.Blocked -> MaterialTheme.colorScheme.error
        ModelStatus.NeedsConversion -> MaterialTheme.colorScheme.outline
        ModelStatus.ComingSoon -> MaterialTheme.colorScheme.outline
        ModelStatus.NotDownloaded -> modelFamilyAccent.copy(alpha = 0.85f)
    }
    val statusColor by animateColorAsState(
        targetValue = targetStatusColor,
        animationSpec = tween(240),
        label = "model_status_color"
    )

    val itemShape = MaterialTheme.shapes.large
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    // The RAM estimate can read model headers from disk; keep it off the main thread.
    val fit = produceState<ModelFit?>(
        initialValue = null,
        keys = arrayOf(device, model.id, model.localPath, model.bundle, model.size, model.fileName, model.status)
    ) {
        value = device?.let { profile -> withContext(Dispatchers.IO) { assessModelFit(model, profile) } }
    }.value
    var showFitDialog by remember { mutableStateOf(false) }
    var relinkError by remember { mutableStateOf<String?>(null) }
    val relinkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty() && onRelinkBundle != null) {
            coroutineScope.launch {
                try {
                    val bundleResult = withContext(Dispatchers.IO) {
                        LocalModelImporter.importFromUris(context, uris)
                    }
                    bundleResult.onSuccess { importResult ->
                        val relinkResult = onRelinkBundle(importResult)
                        relinkResult.onSuccess {
                            relinkError = null
                        }.onFailure { error ->
                            Log.e("ModelItem", "Failed to relink bundle: ${error.message}")
                            relinkError = error.message ?: "Failed to relink model files"
                        }
                    }.onFailure { error ->
                        Log.e("ModelItem", "Failed to relink bundle: ${error.message}")
                        relinkError = error.message ?: "Failed to inspect model files"
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.e("ModelItem", "Exception relinking bundle", e)
                    relinkError = e.message ?: "Failed to relink model files"
                }
            }
        }
    }
    val mmprojPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && onAttachMmproj != null) {
            coroutineScope.launch {
                onAttachMmproj(uri)
                    .onSuccess { projName ->
                        relinkError = null
                        android.widget.Toast.makeText(context, "Paired vision projector: $projName", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { err ->
                        val msg = err.message ?: "Failed to attach mmproj"
                        relinkError = msg
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
            }
        }
    }
    val targetTintColor = if (enableDynamicThemes) {
        if (isSelected) {
            modelFamilyAccent.copy(alpha = 0.24f)
        } else {
            modelFamilyAccent.copy(alpha = 0.09f)
        }
    } else {
        if (isSelected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
    }
    val tintColor by animateColorAsState(
        targetValue = targetTintColor,
        animationSpec = tween(260),
        label = "model_card_tint"
    )
    val borderAlpha by animateFloatAsState(
        targetValue = if (isSelected) 0.68f else if (enableDynamicThemes) 0.36f else 0.24f,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 430f),
        label = "model_card_border"
    )
    val selectionMotion by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.74f,
            stiffness = 400f,
            visibilityThreshold = 0.001f
        ),
        label = "model_card_selection_motion"
    )
    Card(
        modifier = modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = itemShape,
                blurRadius = 16.dp,
                tintColor = tintColor,
                borderAlpha = borderAlpha,
                borderColor = if (enableDynamicThemes) modelFamilyAccent else null
            )
            .animatedGlassHalo(
                enabled = isSelected,
                shape = itemShape,
                alpha = 0.08f,
                durationMillis = 4_400,
                accentColor = if (enableDynamicThemes) modelFamilyAccent else null
            ),
        shape = itemShape,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                androidx.compose.animation.Crossfade(
                    targetState = model.status,
                    animationSpec = tween(210),
                    label = "model_status_icon"
                ) { visibleStatus ->
                    Icon(
                        imageVector = when (visibleStatus) {
                            ModelStatus.Available -> AppIcons.CheckCircle
                            ModelStatus.Blocked -> AppIcons.Info
                            else -> AppIcons.Download
                        },
                        contentDescription = null,
                        modifier = Modifier
                            .size(28.dp)
                            .graphicsLayer {
                                scaleX = 1f + selectionMotion * 0.12f
                                scaleY = 1f + selectionMotion * 0.12f
                                rotationZ = selectionMotion * 8f
                            },
                        tint = statusColor
                    )
                }
                val cleanModelName = remember(model.name) {
                    model.cleanDisplayName
                }
                val renameController = LocalModelRenameController.current
                val workspacePrefs = remember(context) {
                    com.shounak.localmeshai.features.WorkspacePreferences.get(context)
                }
                val prefsRevision by workspacePrefs.revision.collectAsState()
                val hasCustomName = remember(model.id, prefsRevision) {
                    workspacePrefs.hasCustomModelName(model.id)
                }
                var showRenameDialog by remember { mutableStateOf(false) }
                if (showRenameDialog && renameController != null) {
                    var draftName by remember(model.id, model.name) { mutableStateOf(cleanModelName) }
                    val dialogColors = MaterialTheme.colorScheme
                    val valid = draftName.trim().isNotEmpty()
                    com.shounak.localmeshai.ui.components.SolusDialog(
                        onDismissRequest = { showRenameDialog = false },
                        properties = DialogProperties(usePlatformDefaultWidth = false)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .imePadding()
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            GlassDispersionCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrapContentHeight()
                                    .widthIn(max = 520.dp)
                                    .fluidReveal(initialScale = 0.92f, initialYOffset = 14.dp)
                                    .animatedGlassHalo(alpha = 0.08f, durationMillis = 4_800)
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.linearGradient(
                                            listOf(
                                                dialogColors.outline.copy(alpha = 0.52f),
                                                dialogColors.outlineVariant.copy(alpha = 0.28f),
                                                dialogColors.primary.copy(alpha = 0.34f)
                                            )
                                        ),
                                        shape = RoundedCornerShape(24.dp)
                                    ),
                                hazeState = hazeState,
                                cornerRadius = 24.dp,
                                blurRadius = 32.dp,
                                tintColor = dialogColors.surfaceContainerHigh.copy(alpha = 0.72f),
                                borderAlpha = 0.50f,
                                contentPadding = PaddingValues(20.dp),
                                animatedCaustics = true
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            shape = androidx.compose.foundation.shape.CircleShape,
                                            color = dialogColors.primary.copy(alpha = 0.16f),
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = AppIcons.Edit,
                                                    contentDescription = null,
                                                    tint = dialogColors.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "Rename Model",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = dialogColors.onSurface
                                        )
                                    }

                                    Text(
                                        text = "Choose any display name (1–120 characters). Applies across Model Manager, Chat, Telemetry, and Settings.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = dialogColors.onSurfaceVariant
                                    )

                                    OutlinedTextField(
                                        value = draftName,
                                        onValueChange = { if (it.length <= 120) draftName = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        label = { Text("Model name") },
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedContainerColor = dialogColors.surfaceContainerLow.copy(alpha = 0.65f),
                                            unfocusedContainerColor = dialogColors.surfaceContainerLow.copy(alpha = 0.45f),
                                            focusedBorderColor = dialogColors.primary,
                                            unfocusedBorderColor = dialogColors.outline.copy(alpha = 0.45f),
                                            focusedLabelColor = dialogColors.primary,
                                            unfocusedLabelColor = dialogColors.onSurfaceVariant,
                                            focusedTextColor = dialogColors.onSurface,
                                            unfocusedTextColor = dialogColors.onSurface
                                        )
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (hasCustomName) {
                                            LiquidGlassButton(
                                                onClick = {
                                                    renameController.onReset(model)
                                                    showRenameDialog = false
                                                },
                                                hazeState = hazeState,
                                                modifier = Modifier.height(42.dp),
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = dialogColors.surfaceContainerHighest.copy(alpha = 0.42f),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                                            ) {
                                                Text("Reset", color = dialogColors.onSurfaceVariant)
                                            }
                                        }
                                        LiquidGlassButton(
                                            onClick = { showRenameDialog = false },
                                            hazeState = hazeState,
                                            modifier = Modifier.height(42.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            tintColor = dialogColors.surfaceContainerHighest.copy(alpha = 0.55f),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                                        ) {
                                            Text("Cancel", color = dialogColors.onSurface)
                                        }
                                        LiquidGlassButton(
                                            enabled = valid,
                                            onClick = {
                                                renameController.onRename(model, draftName)
                                                showRenameDialog = false
                                            },
                                            hazeState = hazeState,
                                            modifier = Modifier.height(42.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            tintColor = dialogColors.primary.copy(alpha = if (valid) 0.30f else 0.12f),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                                        ) {
                                            Text(
                                                text = "Save",
                                                color = if (valid) dialogColors.primary else dialogColors.onSurface.copy(alpha = 0.45f),
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .then(if (renameController != null) Modifier.clickable { showRenameDialog = true } else Modifier)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            cleanModelName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (renameController != null) {
                            IconButton(
                                onClick = { showRenameDialog = true },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Edit,
                                    contentDescription = "Rename ${cleanModelName}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                    Text(
                        "${model.taskLabel}  •  ${model.displaySize}  •  ${model.displayBackend}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        model.deviceTarget,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassLabelChip(
                    label = if (isSelected) "Selected" else if (model.hasMissingFiles) "Missing files" else model.status.label,
                    accentColor = statusColor
                )
                if (fit != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showFitDialog = true }
                    ) {
                        GlassLabelChip(
                            label = fit.level.label,
                            accentColor = when (fit.level) {
                                FitLevel.Ideal -> Color(0xFF4CAF50)
                                FitLevel.Works -> MaterialTheme.colorScheme.primary
                                FitLevel.Tight -> Color(0xFFFFB300)
                                FitLevel.DoesNotFit -> MaterialTheme.colorScheme.error
                                FitLevel.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                if (model.isRecommended && (fit == null || fit.level !in setOf(FitLevel.DoesNotFit, FitLevel.Tight))) {
                    GlassLabelChip(
                        label = "⭐ Recommended",
                        accentColor = Color(0xFFFFB300)
                    )
                }
                GlassLabelChip(
                    label = model.contextLengthLabel,
                    accentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (model.hasPairedMmproj) {
                    GlassLabelChip(
                        label = "Vision (mmproj)",
                        accentColor = Color(0xFF10B981)
                    )
                }
                if (model.isMultimodal) {
                    GlassLabelChip(
                        label = "Multimodal",
                        accentColor = MaterialTheme.colorScheme.secondary
                    )
                } else if (model.requiresHuggingFaceToken) {
                    GlassLabelChip(
                        label = "Token needed",
                        accentColor = MaterialTheme.colorScheme.secondary
                    )
                } else if (model.isCustom) {
                    GlassLabelChip(
                        label = "Imported",
                        accentColor = MaterialTheme.colorScheme.primary
                    )
                } else if (model.isStorageImport) {
                    GlassLabelChip(
                        label = "Phone Storage",
                        accentColor = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (showFitDialog && fit != null) {
                FitDetailsDialog(
                    hazeState = hazeState,
                    fit = fit,
                    onDismiss = { showFitDialog = false }
                )
            }

            Text(
                model.displayDescription,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (
                model.status == ModelStatus.Downloading ||
                ((model.status == ModelStatus.Paused || model.status == ModelStatus.Failed) && model.downloadedBytes > 0L)
            ) {
                val cardAccent = if (model.status == ModelStatus.Failed) MaterialTheme.colorScheme.error else modelFamilyAccent
                val cardTitle = when {
                    model.hasMissingFiles -> "Missing files"
                    model.status == ModelStatus.Paused -> "Paused — download kept"
                    model.status == ModelStatus.Downloading -> "Downloading Model…"
                    model.status == ModelStatus.Failed -> model.failureLabel
                    else -> "Download Status"
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = cardAccent.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, cardAccent.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Header row with pulse badge & speed
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(cardAccent, RoundedCornerShape(4.dp))
                                )
                                Text(
                                    text = cardTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = cardAccent
                                )
                            }
                            if (model.status == ModelStatus.Downloading && model.bytesPerSecond > 0L) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = modelFamilyAccent.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = "⚡ ${formatBytes(model.bytesPerSecond)}/s",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = modelFamilyAccent
                                    )
                                }
                            }
                        }

                        // Progress bar with glow
                        LiquidProgressBar(progress = model.progress)

                        // Stats footer row: Size + ETA
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (model.totalBytes > 0L) {
                                    "${(model.progress * 100).toInt()}% • ${formatBytes(model.downloadedBytes)} / ${formatBytes(model.totalBytes)}"
                                } else {
                                    "${formatBytes(model.downloadedBytes)} downloaded"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (model.status == ModelStatus.Downloading && model.etaString.isNotBlank()) {
                                Text(
                                    text = "⏱️ ETA: ${model.etaString}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            val displayError = relinkError ?: model.errorMessage?.takeIf { it != "Paused — download kept" }
            displayError?.let { error ->
                val classified = remember(error, model.loadRestriction?.category) {
                    ErrorClassifier.classify(error, model.loadRestriction?.category)
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = classified?.category?.icon ?: AppIcons.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = classified?.headline ?: "Error",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 2
                                )
                            }
                            classified?.category?.categoryName?.let { catName ->
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = catName,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        ClickableUrlText(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.fillMaxWidth(),
                            onOpenUrl = { url -> openUrl(context, url) }
                        )

                        classified?.suggestion?.let { tip ->
                            Text(
                                text = "💡 $tip",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (classified?.isOpenSettingsAction == true && (onOpenSettingsWithTarget != null || onOpenSettings != null)) {
                                com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                    onClick = {
                                        if (onOpenSettingsWithTarget != null) {
                                            onOpenSettingsWithTarget.invoke("PROVIDERS")
                                        } else {
                                            onOpenSettings?.invoke()
                                        }
                                    },
                                    modifier = Modifier.height(34.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                                ) {
                                    Icon(AppIcons.Settings, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open Settings to add token", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (classified?.isSendCrashReportAction == true) {
                                com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                    onClick = {
                                        coroutineScope.launch {
                                            val fullReport = withContext(Dispatchers.IO) {
                                                CrashReportManager.recordModelCrash(
                                                    context = context,
                                                    modelId = model.id,
                                                    modelName = model.name,
                                                    errorMessage = error,
                                                    runtimeInfo = "Status: ${model.status} | File: ${model.fileName} | Size: ${model.size}",
                                                    promptUser = false
                                                )
                                            }
                                            CrashReportManager.sendToGitHub(
                                                context = context,
                                                reportText = fullReport.details,
                                                titleHint = "[Model Crash] ${model.name}"
                                            )
                                        }
                                    },
                                    modifier = Modifier.height(34.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                                ) {
                                    Icon(AppIcons.Bug, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Report Crash to Repo", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }

            if (com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.isBonsaiEntry(model) &&
                model.status == ModelStatus.Available &&
                !model.localPath.isNullOrBlank()
            ) {
                val bonsaiContext = LocalContext.current
                val bonsaiGen = remember(bonsaiContext) {
                    com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator.getInstance(bonsaiContext)
                }
                val hdState by bonsaiGen.hdDownloadState.collectAsState()
                val hdRev by bonsaiGen.hdRevision.collectAsState()
                val bonsaiDir = remember(model.localPath) {
                    java.io.File(model.localPath).let { f -> if (f.isDirectory) f else f.parentFile }
                }
                val is512Ready = remember(bonsaiDir, hdRev) {
                    bonsaiDir != null && com.shounak.localmeshai.ai.image.bonsai.BonsaiCatalog.missing512Files(bonsaiDir).isEmpty()
                }
                if (bonsaiDir != null) {
                    val ramGiB = remember(bonsaiContext) { DeviceUtils.getTotalRamGB(bonsaiContext) }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Optional 512×512 HD Add-on (+2.30 GiB)",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (is512Ready) "Installed" else "256×256 default active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (is512Ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (ramGiB <= 8.5) {
                                Text(
                                    text = "On 8 GB devices (~5.0 GiB peak RAM), 512×512 runs slowly; 256×256 is recommended.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFFB300)
                                )
                            }
                            if (hdState.isDownloading) {
                                LiquidProgressBar(progress = hdState.progress)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(hdState.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                                    com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = { bonsaiGen.cancelHd512Download() }) {
                                        Text("Cancel", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            } else {
                                hdState.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                                    Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    if (is512Ready) {
                                        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                            onClick = { bonsaiGen.deleteHd512Graphs(bonsaiDir) },
                                            accentColor = MaterialTheme.colorScheme.error
                                        ) {
                                            Text("Remove 512×512 HD", style = MaterialTheme.typography.labelSmall)
                                        }
                                    } else {
                                        val token = com.shounak.localmeshai.utils.AppSettings.getInstance(bonsaiContext).settings.collectAsState().value.huggingFaceToken
                                        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                            onClick = { bonsaiGen.startHd512AddonDownload(bonsaiDir, token) }
                                        ) {
                                            Text("Download 512×512 HD", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Delete button — shown for models that have local files, storage imports, custom models, or paused/failed downloads
                val isPaused = model.status == ModelStatus.Paused
                val canDelete = onDelete != null && (
                    model.localPath != null ||
                    model.isStorageImport ||
                    model.isCustom ||
                    isPaused ||
                    (model.status == ModelStatus.Failed && model.downloadedBytes > 0L)
                ) && model.status in listOf(
                    ModelStatus.Available, ModelStatus.Paused, ModelStatus.Failed, ModelStatus.Blocked
                )
                var showDeleteConfirm by remember { mutableStateOf(false) }
                val isCustomWithoutFile = (model.isCustom && model.localPath == null) || isPaused

                if (showDeleteConfirm) {
                    DeleteModelGlassDialog(
                        modelName = model.name,
                        isStorageImport = model.isStorageImport,
                        isCustomWithoutFile = isCustomWithoutFile,
                        isPaused = isPaused,
                        hazeState = hazeState,
                        onDismissRequest = { showDeleteConfirm = false },
                        onConfirm = {
                            showDeleteConfirm = false
                            onDelete?.invoke()
                        }
                    )
                }

                if (isRemoving) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .height(40.dp)
                            .padding(horizontal = 10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Removing…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else if (canDelete) {
                    LiquidGlassButton(
                        onClick = { showDeleteConfirm = true },
                        hazeState = hazeState,
                        modifier = Modifier.height(38.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.25f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isCustomWithoutFile) "Remove" else "Delete", color = MaterialTheme.colorScheme.error.copy(alpha = 0.90f), style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (model.isStorageImport && onRelinkBundle != null) {
                    LiquidGlassButton(
                        onClick = { relinkLauncher.launch(arrayOf("*/*")) },
                        hazeState = hazeState,
                        modifier = Modifier.height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Relink files")
                    }
                }

                val isGgufForMmproj = model.bundle?.isGguf ?: ChatRuntimePolicy.isGgufModel(model.fileName)
                if (model.status == ModelStatus.Available && isGgufForMmproj && (onAttachMmproj != null || onAttachMmprojFile != null || onDetachMmproj != null)) {
                    val repoStatesForCard by com.shounak.localmeshai.utils.RepositoryFileDownloads.states.collectAsState()
                    val savedMmprojFiles = remember(repoStatesForCard, model.fileName) {
                        val basePrefix = com.shounak.localmeshai.utils.GgufBundleInspector.normalizeModelBasePrefix(model.fileName)
                        repoStatesForCard.values
                            .filter { it.isCompleted && !it.localPath.isNullOrBlank() }
                            .mapNotNull { st ->
                                val f = File(st.localPath!!)
                                if (f.isFile && com.shounak.localmeshai.utils.GgufBundleInspector.isLikelyMmprojFileName(f.name)) f to st.repoId else null
                            }
                            .distinctBy { it.first.absolutePath }
                            .sortedByDescending { (f, _) ->
                                val pPrefix = com.shounak.localmeshai.utils.GgufBundleInspector.normalizeModelBasePrefix(f.name)
                                basePrefix.isNotEmpty() && pPrefix.isNotEmpty() &&
                                    (pPrefix.startsWith(basePrefix) || basePrefix.startsWith(pPrefix))
                            }
                    }
                    var showMmprojChooser by remember { mutableStateOf(false) }

                    if (onAttachMmproj != null || onAttachMmprojFile != null) {
                        LiquidGlassButton(
                            onClick = {
                                if (savedMmprojFiles.isNotEmpty() && onAttachMmprojFile != null) {
                                    showMmprojChooser = true
                                } else if (onAttachMmproj != null) {
                                    mmprojPickerLauncher.launch(arrayOf("*/*"))
                                }
                            },
                            hazeState = hazeState,
                            modifier = Modifier.height(38.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = if (model.hasPairedMmproj) Color(0xFF10B981).copy(alpha = 0.18f)
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (model.hasPairedMmproj) "Replace mmproj" else "Attach mmproj",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    if (showMmprojChooser && onAttachMmprojFile != null) {
                        val basePrefix = com.shounak.localmeshai.utils.GgufBundleInspector.normalizeModelBasePrefix(model.fileName)
                        val dialogColors = MaterialTheme.colorScheme
                        com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = { showMmprojChooser = false }) {
                            val cardShape = RoundedCornerShape(24.dp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth(0.92f)
                                    .widthIn(max = 400.dp)
                                    .clip(cardShape)
                                    .background(dialogColors.surfaceContainerHigh.copy(alpha = 0.96f))
                                    .border(1.dp, dialogColors.outlineVariant.copy(alpha = 0.45f), cardShape)
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Attach mmproj", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = dialogColors.onSurface)
                                    Text("Pick a saved vision projector from Repository Files or browse device storage. Pairing persists across app restarts.", style = MaterialTheme.typography.bodySmall, color = dialogColors.onSurfaceVariant)
                                }
                                Column(
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    savedMmprojFiles.forEach { (projFile, repoId) ->
                                        val projPrefix = com.shounak.localmeshai.utils.GgufBundleInspector.normalizeModelBasePrefix(projFile.name)
                                        val isMatch = basePrefix.isNotEmpty() && projPrefix.isNotEmpty() &&
                                            (projPrefix.startsWith(basePrefix) || basePrefix.startsWith(projPrefix))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (isMatch) dialogColors.primary.copy(alpha = 0.14f) else dialogColors.surfaceContainerLow.copy(alpha = 0.72f))
                                                .border(0.8.dp, if (isMatch) dialogColors.primary.copy(alpha = 0.48f) else dialogColors.outlineVariant.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
                                                .clickable {
                                                    showMmprojChooser = false
                                                    coroutineScope.launch {
                                                        onAttachMmprojFile(projFile)
                                                            .onSuccess { projName ->
                                                                relinkError = null
                                                                android.widget.Toast.makeText(context, "Paired vision projector: $projName", android.widget.Toast.LENGTH_SHORT).show()
                                                            }
                                                            .onFailure { err ->
                                                                val msg = err.message ?: "Failed to attach mmproj"
                                                                relinkError = msg
                                                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                                                            }
                                                    }
                                                }
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(AppIcons.Image, contentDescription = null, tint = if (isMatch) dialogColors.primary else dialogColors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(projFile.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = dialogColors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    text = buildString {
                                                        append(formatBytes(projFile.length()))
                                                        if (repoId.isNotBlank()) append(" • $repoId")
                                                        if (isMatch) append(" • Recommended")
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isMatch) dialogColors.primary else dialogColors.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { showMmprojChooser = false }) {
                                        Text("Cancel", color = dialogColors.onSurfaceVariant)
                                    }
                                    if (onAttachMmproj != null) {
                                        LiquidGlassButton(
                                            onClick = {
                                                showMmprojChooser = false
                                                mmprojPickerLauncher.launch(arrayOf("*/*"))
                                            },
                                            hazeState = hazeState,
                                            shape = RoundedCornerShape(14.dp),
                                            tintColor = dialogColors.primary.copy(alpha = 0.22f),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                        ) {
                                            Text("Browse files…", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (model.hasPairedMmproj && onDetachMmproj != null) {
                        LiquidGlassButton(
                            onClick = {
                                coroutineScope.launch {
                                    onDetachMmproj()
                                        .onSuccess {
                                            relinkError = null
                                            android.widget.Toast.makeText(context, "Detached mmproj projector", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                        .onFailure { err ->
                                            val msg = err.message ?: "Failed to detach mmproj"
                                            relinkError = msg
                                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                                        }
                                }
                            },
                            hazeState = hazeState,
                            modifier = Modifier.height(38.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.25f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Icon(AppIcons.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Detach mmproj", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                var showBenchDialog by remember { mutableStateOf(false) }
                var benchAudioInput by remember { mutableStateOf(false) }
                var benchmarkState by remember { mutableStateOf<com.shounak.localmeshai.models.state.ModelBenchmarkState>(com.shounak.localmeshai.models.state.ModelBenchmarkState.Idle) }
                var isRunningBench by remember { mutableStateOf(false) }
                var isStoppingBench by remember { mutableStateOf(false) }
                var benchProgress by remember { mutableStateOf<BenchmarkProgress?>(null) }
                var benchResult by remember { mutableStateOf<BenchmarkResult?>(null) }
                var benchError by remember { mutableStateOf<String?>(null) }
                var benchJob by remember { mutableStateOf<Job?>(null) }
                val benchScope = rememberCoroutineScope()

                if (showBenchDialog) {
                    val colors = MaterialTheme.colorScheme
                    val isGguf = (model.bundle?.isGguf ?: ChatRuntimePolicy.isGgufModel(model.fileName)) && !model.supportsVision && !model.supportsAudio
                    val titleText = if (isGguf) "CPU / GPU Performance Check" else "Performance Benchmark"

                    com.shounak.localmeshai.ui.components.SolusDialog(
                        onDismissRequest = {
                            if (!isRunningBench && !isStoppingBench) {
                                showBenchDialog = false
                            }
                        },
                        properties = DialogProperties(usePlatformDefaultWidth = false)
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
                                    .fluidReveal(initialScale = 0.90f, initialYOffset = 16.dp)
                                    .animatedGlassHalo(alpha = 0.08f, durationMillis = 4_800),
                                hazeState = hazeState,
                                cornerRadius = 24.dp,
                                blurRadius = 32.dp,
                                refractionStrength = 0.18f,
                                dispersionAmount = 0.034f,
                                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.75f),
                                borderAlpha = 0.45f,
                                contentPadding = PaddingValues(20.dp),
                                animatedCaustics = true
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    // Header with Bolt Icon and Title
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = colors.primary.copy(alpha = 0.18f),
                                            modifier = Modifier.size(42.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    AppIcons.Tune,
                                                    contentDescription = null,
                                                    tint = colors.primary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = titleText,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.onSurface
                                            )
                                            Text(
                                                text = model.cleanDisplayName,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.onSurfaceVariant
                                            )
                                            Text(
                                                text = model.displayBackend,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant.copy(alpha = 0.80f)
                                            )
                                        }
                                    }

                                    // Scrollable content area
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 380.dp)
                                            .verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (model.supportsVision && model.supportsAudio && !isRunningBench && !isStoppingBench) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                LiquidGlassButton(
                                                    onClick = { benchAudioInput = false; benchResult = null },
                                                    hazeState = hazeState,
                                                    modifier = Modifier.height(34.dp),
                                                    shape = RoundedCornerShape(10.dp),
                                                    tintColor = if (!benchAudioInput) colors.primary.copy(alpha = 0.30f) else colors.surfaceContainerHighest,
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                                                ) {
                                                    Text(if (!benchAudioInput) "Image ✓" else "Image", style = MaterialTheme.typography.labelMedium)
                                                }
                                                LiquidGlassButton(
                                                    onClick = { benchAudioInput = true; benchResult = null },
                                                    hazeState = hazeState,
                                                    modifier = Modifier.height(34.dp),
                                                    shape = RoundedCornerShape(10.dp),
                                                    tintColor = if (benchAudioInput) colors.primary.copy(alpha = 0.30f) else colors.surfaceContainerHighest,
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                                                ) {
                                                    Text(if (benchAudioInput) "Audio ✓" else "Audio", style = MaterialTheme.typography.labelMedium)
                                                }
                                            }
                                        }

                                        if (isRunningBench || isStoppingBench) {
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = colors.surfaceContainerLow.copy(alpha = 0.60f),
                                                border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.40f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    LinearProgressIndicator(
                                                        progress = {
                                                            val p = benchProgress
                                                            if (p != null && p.totalSteps > 0) p.currentStep.toFloat() / p.totalSteps.toFloat() else 0f
                                                        },
                                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                                                    )
                                                    Text(
                                                        if (isStoppingBench) "Stopping benchmark..." else (benchProgress?.phase ?: "Starting benchmark..."),
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = colors.onSurface
                                                    )
                                                    if (!benchProgress?.detail.isNullOrBlank()) {
                                                        Text(
                                                            benchProgress!!.detail,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = colors.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        } else if (benchError != null) {
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = colors.error.copy(alpha = 0.12f),
                                                border = BorderStroke(0.8.dp, colors.error.copy(alpha = 0.40f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    "❌ Benchmark Error: $benchError",
                                                    color = colors.error,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    modifier = Modifier.padding(12.dp)
                                                )
                                            }
                                        } else if (benchResult != null) {
                                            val r = benchResult!!
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = colors.surfaceContainerLow.copy(alpha = 0.60f),
                                                border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.40f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    val benchNpu = remember(model.id) {
                                                        com.shounak.localmeshai.ai.NpuCapabilityDetector.detect(context, model.id)
                                                    }
                                                    val benchFmt = model.bundle?.format ?: com.shounak.localmeshai.models.ModelFormat.fromFileName(model.fileName)
                                                    val activeBadge = com.shounak.localmeshai.ai.RuntimeExecutionPolicy.selectAcceleratedBackend(
                                                        preferredBackend = "AUTO",
                                                        npuCapable = benchNpu.capabilityForFormat(benchFmt).supported,
                                                        npuBlocked = false,
                                                        gpuQualified = isGguf && r.qualifiesVulkan,
                                                        gpuBlocked = false,
                                                        vendor = benchNpu.vendor
                                                    ).displayLabel
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            if (isGguf) {
                                                                if (r.qualifiesVulkan) "✅ Vulkan Qualified" else "ℹ️ CPU Preferred"
                                                            } else {
                                                                "⚡ Benchmark Completed"
                                                            },
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = if (isGguf && r.qualifiesVulkan) colors.primary else if (!isGguf) colors.primary else colors.tertiary
                                                        )
                                                        Surface(
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = colors.primary.copy(alpha = 0.14f),
                                                            border = BorderStroke(0.7.dp, colors.primary.copy(alpha = 0.45f))
                                                        ) {
                                                            Text(
                                                                text = activeBadge,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = colors.primary,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                            )
                                                        }
                                                    }
                                                    Text(r.summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                                                    if (r.taskLatencyMedianMs != null) {
                                                        Text("• Warm task latency: ${r.taskLatencyMedianMs.toInt()} ms", style = MaterialTheme.typography.bodySmall)
                                                        Text("• Cold load + task: ${r.cpuColdLoadFtMs.toInt()} ms", style = MaterialTheme.typography.bodySmall)
                                                    } else if (isGguf) {
                                                        Text("• Warm TTFT: CPU ${r.cpuWarmTtftMedianMs.toInt()} ms vs GPU ${r.vulkanWarmTtftMedianMs.toInt()} ms (${String.format(Locale.US, "%.1f", r.warmTtftImprovementPercent)}% diff)", style = MaterialTheme.typography.bodySmall)
                                                        Text("• Cold Load + First Token: CPU ${r.cpuColdLoadFtMs.toInt()} ms vs GPU ${r.vulkanColdLoadFtMs.toInt()} ms", style = MaterialTheme.typography.bodySmall)
                                                        Text("• Sustained Decode: CPU ${String.format(Locale.US, "%.1f", r.cpuDecodeTokPerSec)} t/s vs GPU ${String.format(Locale.US, "%.1f", r.vulkanDecodeTokPerSec)} t/s", style = MaterialTheme.typography.bodySmall)
                                                        Text("• Frame Time p95: CPU ${String.format(Locale.US, "%.1f", r.cpuFrameP95Ms)} ms vs GPU ${String.format(Locale.US, "%.1f", r.vulkanFrameP95Ms)} ms", style = MaterialTheme.typography.bodySmall)
                                                    } else {
                                                        Text("• Warm TTFT: ${r.cpuWarmTtftMedianMs.toInt()} ms", style = MaterialTheme.typography.bodySmall)
                                                        Text("• Cold Load + First Token: ${r.cpuColdLoadFtMs.toInt()} ms", style = MaterialTheme.typography.bodySmall)
                                                        Text("• Sustained Decode: ${String.format(Locale.US, "%.1f", r.cpuDecodeTokPerSec)} t/s", style = MaterialTheme.typography.bodySmall)
                                                        if (r.uiFramesMeasured) Text("• Frame Time p95: ${String.format(Locale.US, "%.1f", r.cpuFrameP95Ms)} ms", style = MaterialTheme.typography.bodySmall)
                                                    }
                                                    if (r.uiFramesMeasured) Text("• Max UI Render Stall: ${r.maxRenderStallMs} ms", style = MaterialTheme.typography.bodySmall)
                                                }
                                            }
                                        } else {
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = colors.surfaceContainerLow.copy(alpha = 0.50f),
                                                border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(12.dp)) {
                                                    if (model.supportsVision || model.supportsAudio || model.bundle?.capabilities?.task == com.shounak.localmeshai.models.ModelTask.ImageGeneration) {
                                                        Text("Runs one cold and three warm tasks with synthetic inputs. Measures completion latency, not output quality.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                                    } else if (isGguf && (model.localPath != null || model.bundle != null)) {
                                                        Text(
                                                            "Runs 5 cold samples and 20 warm samples across CPU and Vulkan to verify if Vulkan improves latency by >= 10% without frame stalls or regressions.",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = colors.onSurfaceVariant
                                                        )
                                                    } else if (model.localPath != null || model.bundle != null) {
                                                        Text(
                                                            "Runs cold load and warm prompt evaluations to measure Time to First Token (TTFT), sustained decode throughput (t/s), and UI frame smoothness.",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = colors.onSurfaceVariant
                                                        )
                                                    } else {
                                                        Text(
                                                            "Status: ${model.status}\nContext: ${model.contextWindowTokens ?: 2048} tokens",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = colors.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Action buttons with LiquidGlassButton
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (isRunningBench || isStoppingBench) {
                                            LiquidGlassButton(
                                                enabled = !isStoppingBench,
                                                onClick = {
                                                    isStoppingBench = true
                                                    benchJob?.cancel()
                                                },
                                                hazeState = hazeState,
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = colors.error.copy(alpha = 0.35f),
                                                modifier = Modifier.height(42.dp),
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                                            ) {
                                                Text(if (isStoppingBench) "Stopping..." else "Cancel", style = MaterialTheme.typography.labelLarge)
                                            }
                                        } else {
                                            LiquidGlassButton(
                                                onClick = { showBenchDialog = false },
                                                hazeState = hazeState,
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.40f),
                                                modifier = Modifier
                                                    .height(44.dp)
                                                    .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.30f), RoundedCornerShape(12.dp)),
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                                            ) {
                                                Text("Close", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                                            }

                                            if (benchResult != null) {
                                                LiquidGlassButton(
                                                    onClick = {
                                                        benchResult = null
                                                        benchError = null
                                                        benchmarkState = com.shounak.localmeshai.models.state.ModelBenchmarkState.Idle
                                                    },
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(12.dp),
                                                    tintColor = colors.surfaceContainerHighest,
                                                    modifier = Modifier.height(42.dp),
                                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                                                ) {
                                                    Text("Re-test", style = MaterialTheme.typography.labelLarge)
                                                }
                                            }

                                            if (benchResult == null && (model.localPath != null || model.bundle != null)) {
                                                LiquidGlassButton(
                                                    enabled = !isRunningBench && !isStoppingBench && benchJob?.isActive != true,
                                                    onClick = {
                                                        isRunningBench = true
                                                        benchmarkState = com.shounak.localmeshai.models.state.ModelBenchmarkState.Preparing(model.id, "")
                                                        benchResult = null
                                                        benchError = null
                                                        benchJob = benchScope.launch {
                                                            try {
                                                                benchmarkState = com.shounak.localmeshai.models.state.ModelBenchmarkState.Running(model.id, 0, 1)
                                                                val isGgufBench = (model.bundle?.isGguf ?: ChatRuntimePolicy.isGgufModel(model.fileName)) && !model.supportsVision && !model.supportsAudio
                                                                val res = if (model.supportsVision || model.supportsAudio || model.bundle?.capabilities?.task == com.shounak.localmeshai.models.ModelTask.ImageGeneration) {
                                                                    com.shounak.localmeshai.ai.MediaBenchmarkRunner.run(context, model, { p -> benchProgress = p }, useAudio = benchAudioInput)
                                                                } else if (isGgufBench) {
                                                                    if (model.bundle != null) {
                                                                        GgufBenchmarkRunner.runBenchmark(
                                                                            context = context,
                                                                            bundle = model.bundle,
                                                                            onProgress = { p -> benchProgress = p }
                                                                        )
                                                                    } else {
                                                                        val localPath = model.localPath ?: return@launch
                                                                        val sha = GgufGpuValidator.resolveModelSha256(
                                                                            modelPath = localPath,
                                                                            modelId = model.id,
                                                                            context = context
                                                                        )
                                                                        GgufBenchmarkRunner.runBenchmark(
                                                                            context = context,
                                                                            modelPath = localPath,
                                                                            modelSha256 = sha,
                                                                            onProgress = { p -> benchProgress = p }
                                                                        )
                                                                    }
                                                                } else {
                                                                    NonGgufBenchmarkRunner.runBenchmark(
                                                                        context = context,
                                                                        modelPath = model.localPath ?: model.bundle?.mainArtifacts?.firstOrNull()?.source?.location ?: "",
                                                                        modelId = model.id,
                                                                        onProgress = { p -> benchProgress = p }
                                                                    )
                                                                }
                                                                benchResult = res
                                                                benchmarkState = com.shounak.localmeshai.models.state.ModelBenchmarkState.Completed(
                                                                    modelId = model.id,
                                                                    summary = res.summary
                                                                )
                                                            } catch (t: Throwable) {
                                                                if (t is CancellationException) {
                                                                    benchmarkState = com.shounak.localmeshai.models.state.ModelBenchmarkState.Idle
                                                                    throw t
                                                                }
                                                                Log.e("ModelManagerScreen", "Benchmark failed", t)
                                                                benchError = t.message ?: "Benchmark failed: ${t.javaClass.simpleName}"
                                                                benchmarkState = com.shounak.localmeshai.models.state.ModelBenchmarkState.Failed(
                                                                    modelId = model.id,
                                                                    errorMessage = benchError ?: "Unknown error"
                                                                )
                                                            } finally {
                                                                isRunningBench = false
                                                                isStoppingBench = false
                                                                benchProgress = null
                                                            }
                                                        }
                                                    },
                                                    hazeState = hazeState,
                                                    shape = RoundedCornerShape(12.dp),
                                                    tintColor = colors.primary.copy(alpha = 0.45f),
                                                    modifier = Modifier
                                                        .height(44.dp)
                                                        .border(1.dp, colors.primary.copy(alpha = 0.65f), RoundedCornerShape(12.dp)),
                                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)
                                                ) {
                                                    Icon(
                                                        AppIcons.Play,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        "Run Check",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold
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

                if (model.status == ModelStatus.Available) {
                    LiquidGlassButton(
                        enabled = !isRunningBench && !isStoppingBench,
                        onClick = {
                            benchError = null
                            showBenchDialog = true
                        },
                        hazeState = hazeState,
                        modifier = Modifier.height(38.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Tune, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Bench", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }

                var showGgufDiagDialog by remember { mutableStateOf(false) }
                var isRunningGgufDiag by remember { mutableStateOf(false) }
                var isStoppingGgufDiag by remember { mutableStateOf(false) }
                var ggufDiagReport by remember { mutableStateOf<GgufDiagnosticReport?>(null) }
                var ggufDiagError by remember { mutableStateOf<String?>(null) }
                var ggufDiagJob by remember { mutableStateOf<Job?>(null) }
                val diagScope = rememberCoroutineScope()

                if (showGgufDiagDialog) {
                    GlassContentDialog(
                        onDismissRequest = { if (!isRunningGgufDiag && !isStoppingGgufDiag) showGgufDiagDialog = false },
                        hazeState = hazeState,
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    AppIcons.Bug,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    "GGUF Native Diagnostics",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        },
                        text = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 360.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isRunningGgufDiag || isStoppingGgufDiag) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                        Text(
                                            if (isStoppingGgufDiag) "Stopping native diagnostics..." else "Running native GGUF diagnostics (inspect → load → prompt decode → token generation → free)...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                } else if (ggufDiagError != null) {
                                    Text(
                                        "❌ Diagnostic Error: $ggufDiagError",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                } else if (ggufDiagReport != null) {
                                    val rep = ggufDiagReport!!
                                    Text(
                                        rep.toMarkdown(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                } else {
                                    Text(
                                        "No diagnostic output was recorded.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            if (isRunningGgufDiag || isStoppingGgufDiag) {
                                GlassActionButton(
                                    enabled = !isStoppingGgufDiag,
                                    hazeState = hazeState,
                                    onClick = {
                                        isStoppingGgufDiag = true
                                        ggufDiagJob?.cancel()
                                    }
                                ) {
                                    Text(if (isStoppingGgufDiag) "Stopping..." else "Cancel")
                                }
                            } else {
                                GlassActionButton(
                                    hazeState = hazeState,
                                    onClick = { showGgufDiagDialog = false }
                                ) {
                                    Text("Close")
                                }
                            }
                        },
                        dismissButton = {
                            if (!isRunningGgufDiag && !isStoppingGgufDiag && ggufDiagReport != null) {
                                @Suppress("DEPRECATION")
                                val clipboard = LocalClipboardManager.current
                                GlassActionButton(
                                    hazeState = hazeState,
                                    onClick = {
                                        clipboard.setText(AnnotatedString(ggufDiagReport!!.toMarkdown()))
                                    }
                                ) {
                                    Text("Copy Report")
                                }
                            }
                        }
                    )
                }

                val isGgufForDiag = model.bundle?.isGguf ?: ChatRuntimePolicy.isGgufModel(model.fileName)
                if (model.status == ModelStatus.Available && (model.localPath != null || model.bundle != null) && isGgufForDiag) {
                    LiquidGlassButton(
                        enabled = !isRunningGgufDiag && !isStoppingGgufDiag,
                        onClick = {
                            showGgufDiagDialog = true
                            isRunningGgufDiag = true
                            ggufDiagReport = null
                            ggufDiagError = null
                            ggufDiagJob = diagScope.launch {
                                try {
                                    val rep = com.shounak.localmeshai.ai.BenchmarkAdmission.run(model.id) {
                                        if (model.bundle != null) {
                                            GgufDiagnosticRunner.runDiagnostics(context, model.bundle)
                                        } else {
                                            GgufDiagnosticRunner.runDiagnostics(context, model.localPath!!)
                                        }
                                    }
                                    ggufDiagReport = rep
                                } catch (ce: CancellationException) {
                                    ggufDiagError = "Diagnostics cancelled."
                                    throw ce
                                } catch (t: Throwable) {
                                    Log.e("ModelManagerScreen", "Diagnostics failed", t)
                                    ggufDiagError = t.message ?: "Diagnostic failed: ${t.javaClass.simpleName}"
                                } finally {
                                    isRunningGgufDiag = false
                                    isStoppingGgufDiag = false
                                }
                            }
                        },
                        hazeState = hazeState,
                        modifier = Modifier.height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Bug, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Diag")
                    }
                }

                if (onOpenPage != null) {
                    LiquidGlassButton(
                        onClick = onOpenPage,
                        hazeState = hazeState,
                        modifier = Modifier.height(38.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Link, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Page", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }

                val canCancelDownload = onCancel != null && (
                    model.status == ModelStatus.Downloading ||
                    (
                        model.localPath == null &&
                        !model.isStorageImport &&
                        (
                            model.status == ModelStatus.Failed ||
                            (model.status == ModelStatus.NotDownloaded && !model.errorMessage.isNullOrBlank())
                        )
                    )
                )
                if (canCancelDownload) {
                    var localCancelling by remember(model.id, model.status, model.errorMessage) { mutableStateOf(false) }
                    val activeCancelling = isCancelling || localCancelling
                    LiquidGlassButton(
                        onClick = {
                            localCancelling = true
                            onCancel.invoke()
                        },
                        enabled = !activeCancelling,
                        hazeState = hazeState,
                        modifier = Modifier.height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.22f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                    ) {
                        if (activeCancelling) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancelling…")
                        } else {
                            Icon(AppIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel download")
                        }
                    }
                }

                var showRiskyTryConfirm by remember { mutableStateOf(false) }
                if (showRiskyTryConfirm) {
                    RiskyModelActionDialog(
                        modelName = model.name,
                        title = "Try anyway?",
                        message = "This can crash or close the app during native model initialization. A successful retry clears a previous crash block on this device; another crash keeps it blocked.",
                        confirmLabel = "Try Anyway",
                        hazeState = hazeState,
                        onDismissRequest = { showRiskyTryConfirm = false },
                        onConfirm = {
                            showRiskyTryConfirm = false
                            onUnsafeTry?.invoke()
                        }
                    )
                }

                var showHfTokenPromptDialog by remember { mutableStateOf(false) }
                if (showHfTokenPromptDialog) {
                    HfTokenRequiredDialog(
                        modelName = model.name,
                        hazeState = hazeState,
                        onDismissRequest = { showHfTokenPromptDialog = false },
                        onOpenSettings = {
                            showHfTokenPromptDialog = false
                            if (onOpenSettingsWithTarget != null) {
                                onOpenSettingsWithTarget.invoke("PROVIDERS")
                            } else {
                                onOpenSettings?.invoke()
                            }
                        }
                    )
                }

                    val hasUnsafeTryOrFallback = canTryAnyway ||
                        (model.status == ModelStatus.Blocked &&
                            model.loadRestriction?.category == com.shounak.localmeshai.models.LoadRestrictionCategory.DeviceCompatibility)
                    val isButtonEnabled = when {
                    isUnloading -> false
                    isSelected -> onUnload != null
                    isFuturePlaceholder -> false
                    model.status == ModelStatus.Blocked -> hasUnsafeTryOrFallback
                    else -> true
                }

                LiquidGlassButton(
                    onClick = {
                        val isDeviceCompatWarning = model.status == ModelStatus.Blocked &&
                            model.loadRestriction?.category == com.shounak.localmeshai.models.LoadRestrictionCategory.DeviceCompatibility
                        when {
                            isSelected -> onUnload?.invoke()
                            model.status == ModelStatus.Downloading -> onPause()
                            isDeviceCompatWarning -> onAction()
                            canTryAnyway -> showRiskyTryConfirm = true
                            model.status == ModelStatus.Blocked && hasUnsafeTryOrFallback -> onAction()
                            model.requiresHuggingFaceToken && isHfTokenBlank && model.localPath == null -> showHfTokenPromptDialog = true
                            else -> onAction()
                        }
                    },
                    enabled = isButtonEnabled,
                    hazeState = hazeState,
                    modifier = Modifier.height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    tintColor = if (isSelected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                    },
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)
                ) {
                    Icon(
                        imageVector = when {
                            isUnloading -> AppIcons.HourglassTop
                            isSelected -> AppIcons.Eject
                            model.status == ModelStatus.Available -> AppIcons.Check
                            model.status == ModelStatus.Downloading -> AppIcons.Pause
                            model.status == ModelStatus.Blocked -> if (canTryAnyway) AppIcons.Info else AppIcons.Download
                            else -> AppIcons.Download
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            isUnloading -> "Ejecting…"
                            isSelected -> "Eject"
                            model.status == ModelStatus.Downloading -> "Pause"
                            model.hasMissingFiles -> "Fetch files"
                            model.status == ModelStatus.Paused -> "Resume"
                            model.status == ModelStatus.Available -> "Select"
                            model.status == ModelStatus.Failed -> "Retry"
                            canTryAnyway -> "Try Anyway"
                            model.status == ModelStatus.Blocked && hasUnsafeTryOrFallback -> "Initialise anyway"
                            model.status == ModelStatus.Blocked -> "Blocked"
                            isFuturePlaceholder && model.status == ModelStatus.NeedsConversion -> "Future"
                            isFuturePlaceholder && model.status == ModelStatus.ComingSoon -> "Soon"
                            else -> "Download"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ClickableUrlText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    onOpenUrl: (String) -> Unit
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val annotatedText = remember(text, color, linkColor) {
        buildAnnotatedString {
            var cursor = 0
            UrlRegex.findAll(text).forEach { match ->
                val rawUrl = match.value
                val url = rawUrl.trimEnd('.', ',', ';', '!', '?')
                val trailingText = rawUrl.substring(url.length)
                append(text.substring(cursor, match.range.first))
                pushStringAnnotation(tag = UrlAnnotationTag, annotation = url)
                withStyle(
                    SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append(url)
                }
                pop()
                append(trailingText)
                cursor = match.range.last + 1
            }
            if (cursor < text.length) {
                append(text.substring(cursor))
            }
        }
    }

    ClickableText(
        text = annotatedText,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall.copy(color = color),
        onClick = { offset ->
            annotatedText
                .getStringAnnotations(tag = UrlAnnotationTag, start = offset, end = offset)
                .firstOrNull()
                ?.let { annotation -> onOpenUrl(annotation.item) }
        }
    )
}

@Composable
private fun DeleteModelGlassDialog(
    modelName: String,
    isStorageImport: Boolean = false,
    isCustomWithoutFile: Boolean = false,
    isPaused: Boolean = false,
    hazeState: HazeState,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit
) {
    com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = onDismissRequest) {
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
                    .widthIn(max = 520.dp)
                    .fluidReveal(initialScale = 0.88f, initialYOffset = 16.dp)
                    .animatedGlassHalo(alpha = 0.06f, durationMillis = 4_800),
                hazeState = hazeState,
                cornerRadius = 20.dp,
                blurRadius = 34.dp,
                refractionStrength = 0.18f,
                dispersionAmount = 0.034f,
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                borderAlpha = 0.50f,
                contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 14.dp),
                animatedCaustics = true
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = when {
                            isPaused -> "Remove downloaded data?"
                            isCustomWithoutFile -> "Remove imported model?"
                            isStorageImport -> "Unlink model?"
                            else -> "Delete model?"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = when {
                            isPaused -> "Partial download for \"$modelName\" will be removed. You can start the download again at any time."
                            isCustomWithoutFile -> "\"$modelName\" will be removed from Solus. Original files will not be modified, and you can re-add or download it later."
                            isStorageImport -> "\"$modelName\" will be unlinked from Solus. Original files on your device storage will not be modified or deleted."
                            else -> "\"$modelName\" will be deleted from device storage. You can re-download it later."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidGlassButton(
                            onClick = onDismissRequest,
                            hazeState = hazeState,
                            modifier = Modifier.height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Text("Cancel")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidGlassButton(
                            onClick = onConfirm,
                            hazeState = hazeState,
                            modifier = Modifier.height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.30f),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                when {
                                    isPaused || isCustomWithoutFile -> "Remove"
                                    isStorageImport -> "Unlink"
                                    else -> "Delete"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RiskyModelActionDialog(
    modelName: String,
    title: String,
    message: String,
    confirmLabel: String,
    hazeState: HazeState,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit
) {
    com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = onDismissRequest) {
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
                    .widthIn(max = 540.dp)
                    .fluidReveal(initialScale = 0.88f, initialYOffset = 16.dp)
                    .animatedGlassHalo(alpha = 0.07f, durationMillis = 4_800),
                hazeState = hazeState,
                cornerRadius = 20.dp,
                blurRadius = 34.dp,
                refractionStrength = 0.18f,
                dispersionAmount = 0.034f,
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                borderAlpha = 0.50f,
                contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 14.dp),
                animatedCaustics = true
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "\"$modelName\" is outside the safe device profile.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LiquidGlassButton(
                            onClick = onDismissRequest,
                            hazeState = hazeState,
                            modifier = Modifier.height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Text("Cancel")
                        }
                        LiquidGlassButton(
                            onClick = onConfirm,
                            hazeState = hazeState,
                            modifier = Modifier.height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.30f),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Icon(AppIcons.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(confirmLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HfTokenRequiredDialog(
    modelName: String,
    hazeState: HazeState,
    onDismissRequest: () -> Unit,
    onOpenSettings: () -> Unit
) {
    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassDispersionCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .widthIn(max = 500.dp)
                    .fluidReveal(initialScale = 0.90f, initialYOffset = 16.dp)
                    .animatedGlassHalo(alpha = 0.08f, durationMillis = 4_800),
                hazeState = hazeState,
                cornerRadius = 24.dp,
                blurRadius = 32.dp,
                refractionStrength = 0.20f,
                dispersionAmount = 0.035f,
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                borderAlpha = 0.50f,
                contentPadding = PaddingValues(22.dp),
                animatedCaustics = true
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                    RoundedCornerShape(14.dp)
                                )
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(14.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Token Required",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Hugging Face Access Token needed",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.28f),
                                RoundedCornerShape(14.dp)
                            )
                            .border(
                                width = 0.8.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .padding(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "$modelName requires a Hugging Face Access Token to download.",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Please open Settings → Providers & API to enter your Hugging Face read token.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidGlassButton(
                            onClick = onDismissRequest,
                            hazeState = hazeState,
                            modifier = Modifier.height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        LiquidGlassButton(
                            onClick = {
                                onDismissRequest()
                                onOpenSettings()
                            },
                            hazeState = hazeState,
                            modifier = Modifier.height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Settings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "Open Settings",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun openUrl(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Throwable) {
        android.widget.Toast.makeText(context, "No browser app found to open link", android.widget.Toast.LENGTH_SHORT).show()
    }
}

private val UrlRegex = Regex("""https?://[^\s)>\]]+""")
private const val UrlAnnotationTag = "URL"

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val units = arrayOf("B", "KiB", "MiB", "GiB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return if (unitIndex == 0) {
        "${value.toInt()} ${units[unitIndex]}"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }
}

private const val HF_TOKEN_TUTORIAL_URL = "https://youtu.be/il58zFv0tmU?si=5o_gE8p-JqwWkekY"

@Composable
private fun RepoFileActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    accentColor: Color = MaterialTheme.colorScheme.onSurface,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    val bgColor = if (filled) {
        accentColor.copy(alpha = 0.18f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
    }
    val borderColor = if (filled) {
        accentColor.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
    }
    Surface(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(0.8.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RepositoryFilesExpandableCard(
    hazeState: HazeState,
    onFindOnHf: () -> Unit,
    ggufModels: List<ModelInfo> = emptyList(),
    onPairMmprojFile: (suspend (String, File) -> Result<String>)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val repoScope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            com.shounak.localmeshai.utils.RepositoryFileDownloads.hydrate(context)
        }
    }
    val repoStates by com.shounak.localmeshai.utils.RepositoryFileDownloads.states.collectAsState()
    var previewTarget by remember { mutableStateOf<Pair<java.io.File, String>?>(null) }
    var confirmDeleteKey by remember { mutableStateOf<String?>(null) }
    var pairTargetFile by remember { mutableStateOf<java.io.File?>(null) }

    val visibleRepoDownloads = remember(repoStates) {
        repoStates.entries
            .filter { (_, st) -> st.isActive || st.isCompleted || st.isFailed || st.isInterrupted }
            .sortedWith(
                compareByDescending<Map.Entry<String, com.shounak.localmeshai.utils.RepositoryFileDownloadState>> { it.value.isActive }
                    .thenByDescending { it.value.isFailed || it.value.isInterrupted }
                    .thenByDescending { it.value.updatedAtMs }
            )
    }

    if (visibleRepoDownloads.isNotEmpty()) {
        val activeCount = visibleRepoDownloads.count { it.value.isActive }
        val savedCount = visibleRepoDownloads.count { it.value.isCompleted }
        val totalSavedBytes = visibleRepoDownloads.filter { it.value.isCompleted }.sumOf { it.value.bytesDownloaded.coerceAtLeast(0L) }
        var isExpanded by rememberSaveable { mutableStateOf(activeCount > 0) }
        LaunchedEffect(activeCount) {
            if (activeCount > 0) isExpanded = true
        }

        val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
        val arrowRotation = com.shounak.localmeshai.ui.components.SolusExpandMotion.chevronRotation(
            expanded = isExpanded,
            reduceMotion = reduceMotion,
            label = "repo_files_chevron_rotation"
        )
        val headerInteraction = remember { MutableInteractionSource() }

        val subtitle = when {
            activeCount > 0 -> {
                val firstActive = visibleRepoDownloads.firstOrNull { it.value.isActive }?.value
                val eta = firstActive?.let { com.shounak.localmeshai.utils.DownloadSpeedSmoother.formatEta(it.etaSeconds) }.orEmpty()
                if (eta.isNotBlank()) "Downloading $activeCount file(s) • ~$eta left"
                else "Downloading $activeCount file(s)…"
            }
            savedCount > 0 -> {
                val sizeLabel = if (totalSavedBytes > 0L) " • ${formatBytes(totalSavedBytes)}" else ""
                "$savedCount saved file(s)$sizeLabel • Tap to view or manage"
            }
            else -> "Tap to review failed or interrupted downloads"
        }

        Card(
            modifier = modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(16.dp),
                    blurRadius = 18.dp,
                    tintColor = colors.surfaceContainer.copy(alpha = 0.65f),
                    borderAlpha = 0.35f
                ),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Clickable header matching Model Advisor and Specialized AI Models
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassTap(
                            interactionSource = headerInteraction,
                            shape = RoundedCornerShape(16.dp),
                            pressedScale = 0.98f,
                            sheenAlpha = 0.08f
                        )
                        .clickable(
                            interactionSource = headerInteraction,
                            indication = null,
                            onClick = { isExpanded = !isExpanded }
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.Folder,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Repository Files",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (activeCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = colors.primary.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = "$activeCount active",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.primary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        maxLines = 1
                                    )
                                }
                            } else if (savedCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = colors.surfaceContainerHighest.copy(alpha = 0.7f)
                                ) {
                                    Text(
                                        text = "$savedCount saved",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = AppIcons.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer { rotationZ = arrowRotation }
                    )
                }

                com.shounak.localmeshai.ui.components.SolusExpandableSection(
                    expanded = isExpanded,
                    reduceMotion = reduceMotion
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (activeCount > 1) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                RepoFileActionPill(
                                    label = "Cancel all",
                                    icon = AppIcons.Close,
                                    accentColor = colors.error,
                                    filled = true,
                                    onClick = { com.shounak.localmeshai.utils.RepositoryFileDownloads.cancel(context) }
                                )
                            }
                        }

                        visibleRepoDownloads.forEach { (key, st) ->
                            val progressFraction = if (st.totalBytes > 0L) {
                                (st.bytesDownloaded.toFloat() / st.totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else -1f
                            val displayName = st.filePath.ifBlank { "Repository file" }
                            val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                            val fileIcon = when {
                                ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp") -> AppIcons.Image
                                ext in setOf("json", "jsonl", "jinja", "j2", "yaml", "yml", "toml", "py", "js", "ts", "kt", "java", "c", "cpp", "rs", "sh", "xml", "html") -> AppIcons.Code
                                else -> AppIcons.File
                            }
                            val hfUrl = com.shounak.localmeshai.utils.RepositoryFileDownloads.huggingFaceRepoUrl(st.repoId)
                            val badgeSize = when {
                                st.isCompleted && st.bytesDownloaded > 0L -> formatBytes(st.bytesDownloaded)
                                st.totalBytes > 0L -> formatBytes(st.totalBytes)
                                else -> ""
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surfaceContainerHighest.copy(alpha = 0.28f))
                                    .border(0.7.dp, colors.outlineVariant.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (st.isFailed) colors.error.copy(alpha = 0.14f)
                                                else colors.primary.copy(alpha = 0.14f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = fileIcon,
                                            contentDescription = null,
                                            tint = if (st.isFailed) colors.error else colors.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (hfUrl != null) {
                                            Text(
                                                text = st.repoId,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.primary.copy(alpha = 0.9f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.clickable {
                                                    com.shounak.localmeshai.utils.RepositoryFileDownloads.openHuggingFaceRepo(context, st.repoId)
                                                }
                                            )
                                        } else if (st.repoId.isNotBlank() && st.repoId != "Repository file") {
                                            Text(
                                                text = st.repoId,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (badgeSize.isNotEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = colors.surfaceContainerHigh.copy(alpha = 0.72f)
                                        ) {
                                            Text(
                                                text = badgeSize,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                if (st.isActive && progressFraction >= 0f) {
                                    LiquidProgressBar(progress = progressFraction)
                                }

                                val speedPart = if (st.isActive && st.bytesPerSecond > 0L) " • ${formatBytes(st.bytesPerSecond)}/s" else ""
                                val etaAlreadyShown = st.description.contains("ETA", ignoreCase = true)
                                val etaText = if (st.isActive && !etaAlreadyShown) com.shounak.localmeshai.utils.DownloadSpeedSmoother.formatEta(st.etaSeconds) else ""
                                val etaPart = if (etaText.isNotEmpty()) " • ~$etaText left" else ""
                                val progressPart = if (st.isActive && st.totalBytes > 0L && st.bytesDownloaded > 0L) {
                                    " • ${formatBytes(st.bytesDownloaded)} / ${formatBytes(st.totalBytes)}"
                                } else ""
                                Text(
                                    text = "${st.description}$progressPart$speedPart$etaPart",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (st.isFailed) colors.error else colors.onSurfaceVariant
                                )

                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    when {
                                        st.isActive -> {
                                            RepoFileActionPill(
                                                label = "Cancel",
                                                icon = AppIcons.Close,
                                                accentColor = colors.error,
                                                filled = true,
                                                onClick = { com.shounak.localmeshai.utils.RepositoryFileDownloads.cancelOne(context, key) }
                                            )
                                        }
                                        st.isCompleted -> {
                                            val localFile = java.io.File(st.localPath!!)
                                            val isMmprojFile = com.shounak.localmeshai.utils.GgufBundleInspector.isLikelyMmprojFileName(displayName) &&
                                                localFile.isFile
                                            if (isMmprojFile && onPairMmprojFile != null && ggufModels.isNotEmpty()) {
                                                RepoFileActionPill(
                                                    label = "Pair with model",
                                                    icon = AppIcons.Image,
                                                    accentColor = Color(0xFF10B981),
                                                    filled = true,
                                                    onClick = { pairTargetFile = localFile }
                                                )
                                            }
                                            if (com.shounak.localmeshai.utils.RepositoryFileOpenPolicy.canOpen(displayName)) {
                                                RepoFileActionPill(
                                                    label = "Open",
                                                    icon = AppIcons.Description,
                                                    accentColor = colors.primary,
                                                    filled = !(isMmprojFile && onPairMmprojFile != null && ggufModels.isNotEmpty()),
                                                    onClick = {
                                                        com.shounak.localmeshai.ui.components.InAppFileViewer.openOrLaunchExternal(
                                                            context = context,
                                                            file = localFile,
                                                            onShowInApp = { previewTarget = it to st.repoId }
                                                        )
                                                    }
                                                )
                                            }
                                            RepoFileActionPill(
                                                label = "Delete",
                                                icon = AppIcons.Delete,
                                                accentColor = colors.error,
                                                onClick = { confirmDeleteKey = key }
                                            )
                                        }
                                        else -> {
                                            RepoFileActionPill(
                                                label = "Dismiss",
                                                icon = AppIcons.Close,
                                                onClick = { com.shounak.localmeshai.utils.RepositoryFileDownloads.dismiss(key, context) }
                                            )
                                        }
                                    }
                                    if (hfUrl != null) {
                                        RepoFileActionPill(
                                            label = "Open HF repo",
                                            icon = AppIcons.Link,
                                            accentColor = colors.primary,
                                            onClick = { com.shounak.localmeshai.utils.RepositoryFileDownloads.openHuggingFaceRepo(context, st.repoId) }
                                        )
                                    } else if (st.isCompleted) {
                                        RepoFileActionPill(
                                            label = "Find on HF",
                                            icon = AppIcons.Search,
                                            onClick = onFindOnHf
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

    pairTargetFile?.let { projFile ->
        if (onPairMmprojFile != null) {
            val projPrefix = com.shounak.localmeshai.utils.GgufBundleInspector.normalizeModelBasePrefix(projFile.name)
            val sortedModels = remember(ggufModels, projPrefix) {
                ggufModels.sortedByDescending { m ->
                    val mPrefix = com.shounak.localmeshai.utils.GgufBundleInspector.normalizeModelBasePrefix(m.fileName)
                    projPrefix.isNotEmpty() && mPrefix.isNotEmpty() &&
                        (projPrefix.startsWith(mPrefix) || mPrefix.startsWith(projPrefix))
                }
            }
            com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = { pairTargetFile = null }) {
                val cardShape = RoundedCornerShape(24.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .widthIn(max = 400.dp)
                        .clip(cardShape)
                        .background(colors.surfaceContainerHigh.copy(alpha = 0.96f))
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.45f), cardShape)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Pair vision projector", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.onSurface)
                        Text("Attach ${projFile.name} to a downloaded GGUF model. Pairing stays saved across app restarts.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        sortedModels.forEach { targetModel ->
                            val mPrefix = com.shounak.localmeshai.utils.GgufBundleInspector.normalizeModelBasePrefix(targetModel.fileName)
                            val isMatch = projPrefix.isNotEmpty() && mPrefix.isNotEmpty() &&
                                (projPrefix.startsWith(mPrefix) || mPrefix.startsWith(projPrefix))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isMatch) Color(0xFF10B981).copy(alpha = 0.14f) else colors.surfaceContainerLow.copy(alpha = 0.72f))
                                    .border(0.8.dp, if (isMatch) Color(0xFF10B981).copy(alpha = 0.48f) else colors.outlineVariant.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
                                    .clickable {
                                        pairTargetFile = null
                                        repoScope.launch {
                                            onPairMmprojFile(targetModel.id, projFile)
                                                .onSuccess { projName ->
                                                    android.widget.Toast.makeText(context, "Paired $projName with ${targetModel.cleanDisplayName}", android.widget.Toast.LENGTH_SHORT).show()
                                                }
                                                .onFailure { err ->
                                                    android.widget.Toast.makeText(context, err.message ?: "Failed to pair mmproj", android.widget.Toast.LENGTH_LONG).show()
                                                }
                                        }
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(AppIcons.Memory, contentDescription = null, tint = if (isMatch) Color(0xFF10B981) else colors.primary, modifier = Modifier.size(18.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(targetModel.cleanDisplayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        text = buildString {
                                            append(targetModel.size)
                                            if (targetModel.hasPairedMmproj) append(" • replaces current mmproj")
                                            if (isMatch) append(" • Recommended")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isMatch) Color(0xFF10B981) else colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { pairTargetFile = null }) {
                            Text("Cancel", color = colors.onSurfaceVariant)
                        }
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

    confirmDeleteKey?.let { keyToDelete ->
        val targetState = repoStates[keyToDelete]
        val label = targetState?.filePath?.ifBlank { "this file" } ?: "this file"
        com.shounak.localmeshai.features.GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { confirmDeleteKey = null },
            title = "Delete downloaded file?",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                confirmDeleteKey = null
                repoScope.launch(Dispatchers.IO) {
                    com.shounak.localmeshai.utils.RepositoryFileDownloads.deleteFile(context, keyToDelete)
                }
            }
        ) {
            Text("Remove \"$label\" from Solus repository storage?")
        }
    }
}
