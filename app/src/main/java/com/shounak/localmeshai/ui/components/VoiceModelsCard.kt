package com.shounak.localmeshai.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shounak.localmeshai.ai.hub.HubModelClient
import com.shounak.localmeshai.ai.hub.HubPiperVoice
import com.shounak.localmeshai.ai.hub.HubSttCandidate
import com.shounak.localmeshai.ai.tts.HubMmsVoice
import com.shounak.localmeshai.ai.tts.MmsTtsVoices
import com.shounak.localmeshai.ai.tts.ReadAloudLanguage
import com.shounak.localmeshai.ai.tts.PiperLocalImport
import com.shounak.localmeshai.ai.tts.TinyVocaManager
import com.shounak.localmeshai.ai.tts.TtsEngineSettings
import com.shounak.localmeshai.ai.voice.VoiceModelCatalog
import com.shounak.localmeshai.ai.voice.VoiceModelSpec
import com.shounak.localmeshai.ai.voice.VoiceSttLocalImport
import com.shounak.localmeshai.ai.voice.VoiceSttModels
import com.shounak.localmeshai.features.GlassActionDialog
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.GlassDropdownMenu
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Model Manager card for on-demand offline voice assets:
 * - Silero VAD ONNX (~2.3 MB)
 * - A speech-to-text Whisper model chosen by the user (Tiny EN by default), or one imported
 *   from a folder on the phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceModelsCard(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    /** Model Manager shows the read-aloud picker here; Voice & Speech shows it in its own card. */
    showReadAloud: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val revision by VoiceModelCatalog.revision.collectAsState()
    val downloadStatus by VoiceModelCatalog.downloadStatus.collectAsState()

    val selectedSpec = remember(revision) { VoiceSttModels.selectedSpec(context) }
    val menuSpecs = remember(revision) { VoiceSttModels.allSpecs(context) }
    val installedById = remember(revision) {
        menuSpecs.associate { it.id to VoiceModelCatalog.isInstalled(context, it) }
    }
    val languageCode = remember(revision) { VoiceSttModels.languageCode(context) }
    val ramWarning = remember(revision, selectedSpec.id) { VoiceSttModels.ramWarning(context, selectedSpec) }

    val hasVad = remember(revision) { VoiceModelCatalog.isInstalled(context, VoiceModelCatalog.SILERO_VAD) }
    val hasStt = installedById[selectedSpec.id] == true
    val needsDownload = !hasVad || (!hasStt && selectedSpec.isRemote)

    var sttMenuExpanded by remember { mutableStateOf(false) }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<VoiceModelSpec?>(null) }
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }

    // Hugging Face browser: needs a saved token; the list is built when the dialog opens.
    val hfToken = AppSettings.getInstance(context).settings.collectAsState().value.huggingFaceToken
    val hasHfToken = hfToken.isNotBlank()
    val totalRamGb = remember { DeviceUtils.getTotalRamGB(context) }
    var hubBrowse by remember { mutableStateOf<HubBrowseTarget?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        importError = null
        scope.launch {
            VoiceSttLocalImport.importFromTree(context, uri)
                .onFailure { importError = it.message ?: "Could not import this folder." }
            importing = false
        }
    }

    pendingDelete?.let { target ->
        GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { pendingDelete = null },
            title = "Delete ${VoiceSttModels.menuLabel(target)}?",
            confirmLabel = "Delete",
            destructive = true,
            confirmEnabled = !downloadStatus.isDownloading,
            onConfirm = {
                pendingDelete = null
                VoiceSttModels.delete(context, target)
            }
        ) {
            Text(
                text = if (target.isRemote) {
                    "Removes this model from local storage. You can download it again anytime."
                } else {
                    "Removes this imported model from the app. Your original folder is not touched."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    }

    hubBrowse?.let { target ->
        when (target) {
            HubBrowseTarget.Speech -> HubBrowseDialog(
                hazeState = hazeState,
                title = "Speech models on Hugging Face",
                load = {
                    val spanishOnly = VoiceSttModels.languageCode(context) == VoiceSttModels.LANGUAGE_SPANISH
                    sttBrowseItems(HubModelClient.speechModels(hfToken, spanishOnly), totalRamGb)
                },
                onPick = { item ->
                    hubBrowse = null
                    (item.payload as? HubSttCandidate)?.let { candidate ->
                        val spec = VoiceSttModels.registerHub(context, candidate)
                        VoiceModelCatalog.startDownload(context, listOf(spec), bearerToken = hfToken)
                    }
                },
                onDismiss = { hubBrowse = null }
            )
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = MaterialTheme.shapes.medium,
                blurRadius = 16.dp,
                tintColor = colors.surfaceContainer
            ),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF38BDF8).copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.VoiceWave,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Voice Mode (Silero VAD + Whisper)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "DictionLabs/silero-vad-onnx + your speech-to-text model",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusChip(
                    installed = hasVad,
                    installedText = "VAD: Downloaded",
                    missingText = "VAD: 2.3 MB"
                )
                StatusChip(
                    installed = hasStt,
                    installedText = "Speech: Downloaded",
                    missingText = if (selectedSpec.isRemote) "Speech: ${formatMb(selectedSpec.totalSizeBytes)}" else "Speech: Missing"
                )
            }

            if (downloadStatus.isDownloading) {
                val fraction = downloadStatus.fraction.coerceIn(0.01f, 0.99f)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = Color(0xFF38BDF8),
                        trackColor = Color(0xFF26252F)
                    )
                    Text(
                        text = "Downloading ${downloadStatus.currentModelName}: ${(fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF38BDF8)
                    )
                }
            } else if (!downloadStatus.errorMessage.isNullOrBlank()) {
                Text(
                    text = "Voice download error: ${downloadStatus.errorMessage}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error
                )
            }

            if (showReadAloud) {
                ReadAloudEnginePicker(hazeState = hazeState)
            }

            Text(
                text = "Speech-to-text model",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                SelectorField(
                    text = VoiceSttModels.menuLabel(selectedSpec),
                    subtitle = modelStatusText(selectedSpec, hasStt),
                    onClick = { sttMenuExpanded = true },
                    contentDescription = "Choose speech-to-text model"
                )
                GlassDropdownMenu(
                    expanded = sttMenuExpanded,
                    onDismissRequest = { sttMenuExpanded = false },
                    hazeState = hazeState,
                    modifier = Modifier
                        .widthIn(min = 260.dp, max = 340.dp)
                        .heightIn(max = 360.dp)
                ) {
                    menuSpecs.forEach { spec ->
                        val isSelected = spec.id == selectedSpec.id
                        DropdownMenuItem(
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = VoiceSttModels.menuLabel(spec),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) colors.primary else colors.onSurface
                                    )
                                    Text(
                                        text = modelStatusText(spec, installedById[spec.id] == true),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                sttMenuExpanded = false
                                VoiceSttModels.select(context, spec.id)
                            }
                        )
                    }
                    HubBrowseMenuItem(hasToken = hasHfToken) {
                        sttMenuExpanded = false
                        hubBrowse = HubBrowseTarget.Speech
                    }
                }
            }

            if (VoiceSttModels.isMultilingual(selectedSpec)) {
                Text(
                    text = "Language",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant
                )
                Box(modifier = Modifier.fillMaxWidth()) {
                    SelectorField(
                        text = languageLabel(languageCode),
                        subtitle = "Forces the spoken language instead of auto-detecting it",
                        onClick = { languageMenuExpanded = true },
                        contentDescription = "Choose speech language"
                    )
                    GlassDropdownMenu(
                        expanded = languageMenuExpanded,
                        onDismissRequest = { languageMenuExpanded = false },
                        hazeState = hazeState,
                        modifier = Modifier.widthIn(min = 220.dp, max = 300.dp)
                    ) {
                        VoiceSttModels.LANGUAGE_CODES.forEach { code ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = languageLabel(code),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (code == languageCode) FontWeight.Bold else FontWeight.Medium,
                                        color = if (code == languageCode) colors.primary else colors.onSurface
                                    )
                                },
                                onClick = {
                                    languageMenuExpanded = false
                                    VoiceSttModels.setLanguageCode(context, code)
                                }
                            )
                        }
                    }
                }
            }

            ramWarning?.let { warning ->
                Text(
                    text = warning,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFF59E0B)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (needsDownload && !downloadStatus.isDownloading) {
                    LiquidGlassButton(
                        onClick = {
                            val token = AppSettings.getInstance(context).settings.value.huggingFaceToken
                            val specs = buildList {
                                if (!hasVad) add(VoiceModelCatalog.SILERO_VAD)
                                if (!hasStt && selectedSpec.isRemote) add(selectedSpec)
                            }
                            VoiceModelCatalog.startDownload(context = context,
                                        specs = specs,
                                        bearerToken = token)
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.60f), RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        tintColor = Color(0xFF38BDF8).copy(alpha = 0.25f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                downloadStatus.errorMessage != null -> "Retry Download"
                                !hasStt && selectedSpec.isRemote -> "Download ${formatMb(selectedSpec.totalSizeBytes)}"
                                else -> "Download VAD (2.3 MB)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            softWrap = true
                        )
                    }
                } else if (hasStt) {
                    LiquidGlassButton(
                        onClick = { pendingDelete = selectedSpec },
                        enabled = !downloadStatus.isDownloading,
                        hazeState = hazeState,
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .border(0.8.dp, colors.error.copy(alpha = 0.40f), RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        tintColor = colors.error.copy(alpha = 0.16f),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.error)
                        Spacer(Modifier.width(6.dp))
                        Text("Delete Model", style = MaterialTheme.typography.labelMedium, color = colors.error, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (selectedSpec.isRemote) {
                    LiquidGlassButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/${selectedSpec.repository}"))
                            context.startActivity(intent)
                        },
                        hazeState = hazeState,
                        modifier = Modifier.size(38.dp),
                        shape = RoundedCornerShape(10.dp),
                        tintColor = colors.surfaceContainerHighest,
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(AppIcons.OpenExternal, contentDescription = "View on Hugging Face", modifier = Modifier.size(16.dp))
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassButton(
                    onClick = { importLauncher.launch(null) },
                    enabled = !importing && !downloadStatus.isDownloading,
                    hazeState = hazeState,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.surfaceContainerHighest,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(AppIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (importing) "Importing…" else "Import from folder",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                }
                if (importing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF38BDF8)
                    )
                }
            }

            importError?.let { message ->
                Text(
                    text = "Import failed: $message",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error
                )
            }

            Text(
                text = "Folder import needs encoder .onnx, merged decoder .onnx, tokenizer.json and config.json " +
                    "(generation_config.json is optional). Files are copied into the app.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )

            Text(
                text = "100% offline speech detection (Silero VAD) and speech-to-text for Hands-Free Voice Mode. " +
                    "Tiny EN is English only; the other Whisper models also understand Spanish.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
    }
}

/**
 * Read-aloud engine picker: TinyVoca or a Piper voice (catalog, Hugging Face or an imported
 * folder), with download, delete and import for the selected one. Used by the Voice & Speech
 * settings card and by the Model Manager voice card.
 */
@Composable
fun ReadAloudEnginePicker(
    hazeState: HazeState,
    /** Also show TinyVoca download/delete when TinyVoca is selected (Voice & Speech screen). */
    includeTinyVocaActions: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val revision by VoiceModelCatalog.revision.collectAsState()
    val downloadStatus by VoiceModelCatalog.downloadStatus.collectAsState()
    val ttsManager = remember { TinyVocaManager.getInstance(context) }

    val selectedTts = remember(revision) { TtsEngineSettings.selectedPiperSpec(context) }
    val ttsLanguage = remember(revision) { TtsEngineSettings.selectedLanguage(context) }
    val ttsPiperSpecs = remember(revision, ttsLanguage) {
        TtsEngineSettings.piperSpecs(context).filter { TtsEngineSettings.languageOf(context, it.id) == ttsLanguage }
    }
    val showTinyVoca = ttsLanguage == ReadAloudLanguage.ENGLISH
    var languageMenuExpanded by remember { mutableStateOf(false) }
    val ttsSelectedInstalled = remember(revision) {
        selectedTts?.let { VoiceModelCatalog.isInstalled(context, it) } == true
    }
    val tinyVocaDownloaded by ttsManager.isModelDownloaded.collectAsState()
    val tinyVocaProgress by ttsManager.downloadProgress.collectAsState()
    var ttsMenuExpanded by remember { mutableStateOf(false) }
    var pendingTtsDelete by remember { mutableStateOf<VoiceModelSpec?>(null) }
    var confirmTinyVocaDelete by remember { mutableStateOf(false) }
    var ttsImporting by remember { mutableStateOf(false) }
    var ttsImportError by remember { mutableStateOf<String?>(null) }
    var browsingVoices by remember { mutableStateOf(false) }

    val hfToken = AppSettings.getInstance(context).settings.collectAsState().value.huggingFaceToken
    val hasHfToken = hfToken.isNotBlank()
    val totalRamGb = remember { DeviceUtils.getTotalRamGB(context) }

    val ttsImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        ttsImporting = true
        ttsImportError = null
        scope.launch {
            PiperLocalImport.importFromTree(context, uri)
                .onFailure { ttsImportError = it.message ?: "Could not import this voice folder." }
            ttsImporting = false
        }
    }

    pendingTtsDelete?.let { target ->
        GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { pendingTtsDelete = null },
            title = "Delete ${ttsMenuLabel(target)}?",
            confirmLabel = "Delete",
            destructive = true,
            confirmEnabled = !downloadStatus.isDownloading,
            onConfirm = {
                pendingTtsDelete = null
                TtsEngineSettings.delete(context, target)
            }
        ) {
            Text(
                text = if (target.isRemote) {
                    "Removes this read-aloud voice from local storage. You can download it again anytime."
                } else {
                    "Removes this imported voice from the app. Your original folder is not touched."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    }

    if (confirmTinyVocaDelete) {
        GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { confirmTinyVocaDelete = false },
            title = "Delete TinyVoca?",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                confirmTinyVocaDelete = false
                ttsManager.deleteTinyVocaModel()
                Toast.makeText(context, "TinyVoca model deleted.", Toast.LENGTH_SHORT).show()
            }
        ) {
            Text(
                text = "Removes the TinyVoca voice from local storage. You can download it again anytime.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    }

    if (browsingVoices) {
        HubBrowseDialog(
            hazeState = hazeState,
            title = "Read-aloud voices on Hugging Face · ${ttsLanguage.label}",
            load = {
                coroutineScope {
                    val piper = async {
                        val family = ttsLanguage.piperFamily
                        if (family == null) {
                            emptyList()
                        } else {
                            try {
                                piperBrowseItems(HubModelClient.piperVoicesFor(hfToken, family), totalRamGb)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                emptyList()
                            }
                        }
                    }
                    val mms = async {
                        try {
                            val menuCodes = ReadAloudLanguage.menu.mapNotNull { it.mmsCode }.toSet()
                            val voices = HubModelClient.mmsVoices(hfToken).filter { voice ->
                                val code = MmsTtsVoices.languageFromRepo(voice.repoId)
                                if (ttsLanguage == ReadAloudLanguage.OTHER) code !in menuCodes
                                else ttsLanguage.mmsCode != null && code == ttsLanguage.mmsCode
                            }
                            mmsBrowseItems(voices, totalRamGb)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                    piper.await() + mms.await()
                }
            },
            onPick = { item ->
                browsingVoices = false
                val spec = when (val payload = item.payload) {
                    is HubPiperVoice -> TtsEngineSettings.registerHub(context, payload)
                    is HubMmsVoice -> MmsTtsVoices.registerHub(context, payload)
                    else -> null
                }
                spec?.let { picked ->
                    VoiceModelCatalog.startDownload(context, listOf(picked), bearerToken = hfToken)
                }
            },
            onDismiss = { browsingVoices = false }
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
            Text(
                text = "Language",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                SelectorField(
                    text = ttsLanguage.label,
                    subtitle = run {
                        val count = (if (showTinyVoca) 1 else 0) + ttsPiperSpecs.size
                        if (count == 1) "1 voice available" else "$count voices available"
                    },
                    onClick = { languageMenuExpanded = true },
                    contentDescription = "Choose read-aloud language"
                )
                GlassDropdownMenu(
                    expanded = languageMenuExpanded,
                    onDismissRequest = { languageMenuExpanded = false },
                    hazeState = hazeState,
                    modifier = Modifier
                        .widthIn(min = 220.dp, max = 320.dp)
                        .heightIn(max = 360.dp)
                ) {
                    ReadAloudLanguage.menu.forEach { language ->
                        val isSelected = language == ttsLanguage
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = language.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) colors.primary else colors.onSurface
                                )
                            },
                            onClick = {
                                languageMenuExpanded = false
                                TtsEngineSettings.setLanguage(context, language)
                            }
                        )
                    }
                }
            }

            Text(
                text = "Voice (text-to-speech)",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                SelectorField(
                    text = selectedTts?.let { ttsMenuLabel(it) } ?: "TinyVoca (built-in, English)",
                    subtitle = if (selectedTts == null) {
                        if (tinyVocaDownloaded) "Built-in · Downloaded" else "Built-in · Not downloaded"
                    } else {
                        modelStatusText(selectedTts, ttsSelectedInstalled)
                    },
                    onClick = { ttsMenuExpanded = true },
                    contentDescription = "Choose read-aloud voice"
                )
                GlassDropdownMenu(
                    expanded = ttsMenuExpanded,
                    onDismissRequest = { ttsMenuExpanded = false },
                    hazeState = hazeState,
                    modifier = Modifier
                        .widthIn(min = 260.dp, max = 340.dp)
                        .heightIn(max = 360.dp)
                ) {
                    if (showTinyVoca) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "TinyVoca (built-in, English)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selectedTts == null) FontWeight.Bold else FontWeight.Medium,
                                color = if (selectedTts == null) colors.primary else colors.onSurface
                            )
                        },
                        onClick = {
                            ttsMenuExpanded = false
                            TtsEngineSettings.select(context, TtsEngineSettings.TINYVOCA_ID)
                        }
                    )
                    }
                    if (!showTinyVoca && ttsPiperSpecs.isEmpty()) {
                        DropdownMenuItem(
                            enabled = false,
                            text = {
                                Text(
                                    text = "No built-in voices for this language yet. Browse Hugging Face or import a folder.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant
                                )
                            },
                            onClick = {}
                        )
                    }
                    ttsPiperSpecs.forEach { spec ->
                        val isSelected = spec.id == selectedTts?.id
                        DropdownMenuItem(
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = ttsMenuLabel(spec),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) colors.primary else colors.onSurface
                                    )
                                    Text(
                                        text = modelStatusText(spec, VoiceModelCatalog.isInstalled(context, spec)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                ttsMenuExpanded = false
                                TtsEngineSettings.select(context, spec.id)
                            }
                        )
                    }
                    HubBrowseMenuItem(hasToken = hasHfToken) {
                        ttsMenuExpanded = false
                        browsingVoices = true
                    }
                }
            }

            if (selectedTts == null && includeTinyVocaActions) {
                tinyVocaProgress?.let { progress ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0.01f, 0.99f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = Color(0xFF38BDF8),
                            trackColor = Color(0xFF26252F)
                        )
                        Text(
                            text = "Downloading TinyVoca: ${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF38BDF8)
                        )
                    }
                }
                if (!tinyVocaDownloaded && tinyVocaProgress == null) {
                    LiquidGlassButton(
                        onClick = {
                            ttsManager.downloadTinyVoca(
                                onComplete = {
                                    Toast.makeText(context, "TinyVoca downloaded.", Toast.LENGTH_SHORT).show()
                                },
                                onError = { err ->
                                    Toast.makeText(context, "Failed: $err", Toast.LENGTH_LONG).show()
                                }
                            )
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.60f), RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        tintColor = Color(0xFF38BDF8).copy(alpha = 0.25f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Download TinyVoca (21.4 MB)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                } else if (tinyVocaDownloaded) {
                    LiquidGlassButton(
                        onClick = { confirmTinyVocaDelete = true },
                        hazeState = hazeState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .border(0.8.dp, colors.error.copy(alpha = 0.40f), RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        tintColor = colors.error.copy(alpha = 0.16f),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.error)
                        Spacer(Modifier.width(6.dp))
                        Text("Delete TinyVoca", style = MaterialTheme.typography.labelMedium, color = colors.error, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (selectedTts != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!ttsSelectedInstalled && selectedTts.isRemote && !downloadStatus.isDownloading) {
                        LiquidGlassButton(
                            onClick = {
                                val token = AppSettings.getInstance(context).settings.value.huggingFaceToken
                                VoiceModelCatalog.startDownload(context = context,
                                            specs = listOf(selectedTts),
                                            bearerToken = token)
                            },
                            hazeState = hazeState,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.60f), RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            tintColor = Color(0xFF38BDF8).copy(alpha = 0.25f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Download ${formatMb(selectedTts.totalSizeBytes)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                softWrap = true
                            )
                        }
                    } else if (ttsSelectedInstalled) {
                        LiquidGlassButton(
                            onClick = { pendingTtsDelete = selectedTts },
                            enabled = !downloadStatus.isDownloading,
                            hazeState = hazeState,
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .border(0.8.dp, colors.error.copy(alpha = 0.40f), RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            tintColor = colors.error.copy(alpha = 0.16f),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.error)
                            Spacer(Modifier.width(6.dp))
                            Text("Delete Voice", style = MaterialTheme.typography.labelMedium, color = colors.error, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassButton(
                    onClick = { ttsImportLauncher.launch(null) },
                    enabled = !ttsImporting && !downloadStatus.isDownloading,
                    hazeState = hazeState,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.surfaceContainerHighest,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(AppIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (ttsImporting) "Importing…" else "Import Piper voice from folder",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                }
                if (ttsImporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF38BDF8)
                    )
                }
            }

            ttsImportError?.let { message ->
                Text(
                    text = "Import failed: $message",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error
                )
            }

            Text(
                text = "Pick a language first; the voice menu then lists only that language's voices. " +
                    "English: TinyVoca and MMS by Meta. Español: Piper (México, España, Argentina) and MMS. " +
                    "Português, Français, Deutsch: MMS. Italiano: Piper. Other languages: MMS voices from Hugging Face. " +
                    "Folder import accepts Spanish Piper voices (.onnx + .onnx.json).",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
    }
}

@Composable
private fun StatusChip(installed: Boolean, installedText: String, missingText: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (installed) Color(0xFF10B981).copy(alpha = 0.15f) else colors.outlineVariant.copy(alpha = 0.25f),
        border = BorderStroke(0.8.dp, if (installed) Color(0xFF10B981) else colors.outlineVariant.copy(alpha = 0.40f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (installed) {
                Icon(AppIcons.CheckCircle, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(13.dp))
            }
            Text(
                text = if (installed) installedText else missingText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = if (installed) Color(0xFF10B981) else colors.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun SelectorField(
    text: String,
    subtitle: String,
    onClick: () -> Unit,
    contentDescription: String
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceContainerHighest.copy(alpha = 0.6f),
        border = BorderStroke(0.8.dp, colors.outline.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = AppIcons.Dropdown,
                contentDescription = contentDescription,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** Which picker opened the Hugging Face browser. */
private enum class HubBrowseTarget { Speech }

private fun ttsMenuLabel(spec: VoiceModelSpec): String =
    if (spec.id == VoiceModelCatalog.PIPER_ES_MX_CLAUDE_HIGH_ID) {
        "Piper · Español (México) · claude (${formatMb(spec.totalSizeBytes)})"
    } else {
        spec.displayName
    }

private fun modelStatusText(spec: VoiceModelSpec, installed: Boolean): String = when {
    installed -> "Downloaded"
    spec.isRemote -> "Not downloaded · ${formatMb(spec.totalSizeBytes)}"
    else -> "Missing files · re-import the folder"
}

private fun languageLabel(code: String): String = when (code) {
    VoiceSttModels.LANGUAGE_SPANISH -> "Español"
    VoiceSttModels.LANGUAGE_ENGLISH -> "English"
    else -> "Auto-detect"
}

private fun formatMb(bytes: Long): String = "%.0f MB".format(Locale.US, bytes / 1_000_000.0)
