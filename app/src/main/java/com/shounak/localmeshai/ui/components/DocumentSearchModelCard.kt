package com.shounak.localmeshai.ui.components

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shounak.localmeshai.ai.hub.HubEmbedderCandidate
import com.shounak.localmeshai.ai.hub.HubModelClient
import com.shounak.localmeshai.rag.EmbeddingModelStatus
import com.shounak.localmeshai.rag.RagManager
import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.GlassDropdownMenu
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val CyanAccent = Color(0xFF00E5FF)
private val DarkControlBg = Color(0xFF1B242C)
private val WarningAmber = Color(0xFFF59E0B)

/** Models above this size get the RAM warning. */
private const val LARGE_MODEL_BYTES = 200_000_000L

/** Decimal megabytes, as the picker and warnings show them. */
private fun megabytesLabel(bytes: Long): String = "${(bytes + 500_000L) / 1_000_000L} MB"

private fun menuLabel(spec: EmbeddingModels.Spec): String =
    "${spec.displayName} (${megabytesLabel(spec.downloadBytes)}, ${spec.languageNote})"

/**
 * Model Manager card for the neural document-search embedder. The user picks one of the catalog
 * models or a folder they imported; the chosen model is downloaded or used and re-indexes documents.
 */
@Composable
fun DocumentSearchModelCard(hazeState: HazeState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ragManager = remember { RagManager.getInstance(context) }
    val appSettings = remember { AppSettings.getInstance(context) }
    val settings by appSettings.settings.collectAsState()
    val status by ragManager.embeddingStatus.collectAsState()
    val filesRevision by ragManager.embeddingFilesRevision.collectAsState()
    val colors = MaterialTheme.colorScheme
    val busy = status is EmbeddingModelStatus.Downloading || status is EmbeddingModelStatus.Reindexing

    var selectedId by remember { mutableStateOf(EmbeddingModels.selectedOrDefault(context).id) }
    // Imports and deletions bump filesRevision, and an import also changes selectedId.
    val options = remember(filesRevision, settings.ragEmbeddingModel, selectedId) { EmbeddingModels.options(context) }
    val activeId = ragManager.embeddingEngine.algorithmId
    val spec = options.firstOrNull { it.id == selectedId } ?: EmbeddingModels.POTION_BASE_2M
    val installed = remember(filesRevision, status, settings.ragEmbeddingModel, spec.id) {
        EmbeddingModels.isInstalled(context, spec)
    }
    val isActive = activeId == spec.id
    val sizeLabel = megabytesLabel(spec.downloadBytes)

    var confirmDelete by remember { mutableStateOf(false) }
    var browsingHub by remember { mutableStateOf(false) }
    val hubToken = settings.huggingFaceToken
    val totalRamGb = remember { DeviceUtils.getTotalRamGB(context) }
    var localError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var menuDismissedAtMs by remember { mutableLongStateOf(0L) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                importing = true
                localError = null
                try {
                    selectedId = EmbeddingModels.importFolder(context, uri).id
                    EmbeddingModels.setPreferred(context, selectedId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    localError = e.message ?: "Import failed"
                } finally {
                    importing = false
                }
            }
        }
    }

    if (browsingHub) {
        HubBrowseDialog(
            hazeState = hazeState,
            title = "Embedding models on Hugging Face",
            load = { embedderBrowseItems(HubModelClient.embedders(hubToken), totalRamGb) },
            onPick = { item ->
                browsingHub = false
                (item.payload as? HubEmbedderCandidate)?.let { candidate ->
                    val registered = EmbeddingModels.registerHub(context, candidate)
                    selectedId = registered.id
                    EmbeddingModels.setPreferred(context, registered.id)
                    appSettings.updateSettings { it.copy(embeddingModelPromptSkipped = false) }
                    ragManager.requestEmbeddingModel(registered.id)
                }
            },
            onDismiss = { browsingHub = false }
        )
    }

    if (confirmDelete) {
        com.shounak.localmeshai.features.GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { confirmDelete = false },
            title = "Delete ${spec.displayName}?",
            confirmLabel = "Delete model",
            destructive = true,
            confirmEnabled = !busy,
            onConfirm = {
                confirmDelete = false
                if (isActive) appSettings.updateSettings { it.copy(embeddingModelPromptSkipped = true) }
                ragManager.requestRemoveEmbeddingModel(spec.id)
            }
        ) {
            Text(
                if (isActive) {
                    "This removes ${spec.displayName} ($sizeLabel). Search switches back to built-in keyword search and your documents are re-indexed. Documents stay in the knowledge base."
                } else {
                    "This removes ${spec.displayName} ($sizeLabel) from this phone. Documents stay in the knowledge base."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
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
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CyanAccent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = null,
                        tint = CyanAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Document Search Model",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (spec.isRemote) {
                            "${spec.repository} • $sizeLabel • ${spec.dimension}-D"
                        } else {
                            "Imported folder • $sizeLabel • ${spec.dimension}-D"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Model picker
            Text(
                text = "Search model",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                LiquidGlassButton(
                    onClick = {
                        val recentlyDismissedByTap = (SystemClock.uptimeMillis() - menuDismissedAtMs) < 250L
                        menuOpen = if (menuOpen || recentlyDismissedByTap) false else true
                    },
                    hazeState = hazeState,
                    enabled = !busy && !importing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(11.dp),
                    tintColor = colors.surfaceContainer,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = menuLabel(spec),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (menuOpen) AppIcons.ExpandLess else AppIcons.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = colors.onSurfaceVariant
                        )
                    }
                }
                GlassDropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = {
                        menuDismissedAtMs = SystemClock.uptimeMillis()
                        menuOpen = false
                    },
                    hazeState = hazeState
                ) {
                    options.forEach { option ->
                        val isSelected = option.id == spec.id
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = menuLabel(option),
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
                                menuOpen = false
                                selectedId = option.id
                                EmbeddingModels.setPreferred(context, option.id)
                            }
                        )
                    }
                    HubBrowseMenuItem(hasToken = hubToken.isNotBlank()) {
                        menuOpen = false
                        browsingHub = true
                    }
                }
            }

            // Status Pills in FlowRow below the picker
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (installed) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF10B981).copy(alpha = 0.15f),
                        border = BorderStroke(0.8.dp, Color(0xFF10B981))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(AppIcons.CheckCircle, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(13.dp))
                            Text(
                                text = if (isActive) "In use" else "Installed",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = Color(0xFF10B981),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = colors.outlineVariant.copy(alpha = 0.25f)
                    ) {
                        Text(
                            text = "Not downloaded",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceContainerHighest.copy(alpha = 0.50f),
                    border = BorderStroke(0.6.dp, colors.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "Static ${spec.dimension}-D",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceContainerHighest.copy(alpha = 0.50f),
                    border = BorderStroke(0.6.dp, colors.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "Offline RAG",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = "Language: ${spec.languageNote}. Finds passages by meaning, fully offline. Changing the model re-indexes your documents.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )

            Text(
                text = if (activeId == EmbeddingModels.LEXICAL_ID) {
                    "Active search: built-in keyword search."
                } else {
                    "Active search model: ${options.firstOrNull { it.id == activeId }?.displayName ?: activeId}."
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )

            if (spec.downloadBytes > LARGE_MODEL_BYTES) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = WarningAmber.copy(alpha = 0.12f),
                    border = BorderStroke(0.8.dp, WarningAmber.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = "Large model: $sizeLabel of fp32 weights. While it is in use it needs about this much free RAM on top of your chat model. Solus unloads it after a minute idle.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            // Download or Reindex Progress Bar
            when (val s = status) {
                is EmbeddingModelStatus.Downloading -> {
                    val fraction = (s.bytesDone.toFloat() / s.bytesTotal.coerceAtLeast(1L)).coerceIn(0.01f, 0.99f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = CyanAccent,
                            trackColor = DarkControlBg
                        )
                        Text(
                            "Downloading ${spec.displayName}: ${(fraction * 100).toInt()}% of $sizeLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanAccent
                        )
                    }
                }
                is EmbeddingModelStatus.Reindexing -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = CyanAccent,
                            trackColor = DarkControlBg
                        )
                        Text(
                            "Re-indexing documents… ${s.chunksDone}/${s.chunksTotal} chunks",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanAccent
                        )
                    }
                }
                is EmbeddingModelStatus.Failed -> {
                    Text(
                        "Document search setup failed: ${s.message}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.error
                    )
                }
                else -> Unit
            }

            localError?.let { message ->
                Text(
                    "Could not import: $message",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error
                )
            }

            // Primary action for the selected model
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!installed && spec.isRemote && !busy) {
                    LiquidGlassButton(
                        onClick = {
                            appSettings.updateSettings { it.copy(embeddingModelPromptSkipped = false) }
                            ragManager.requestEmbeddingModel(spec.id)
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .border(1.dp, CyanAccent.copy(alpha = 0.60f), RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        tintColor = CyanAccent.copy(alpha = 0.30f),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (status is EmbeddingModelStatus.Failed) "Retry Download ($sizeLabel)" else "Download & Use ($sizeLabel)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                } else if (installed && !isActive && !busy) {
                    LiquidGlassButton(
                        onClick = {
                            appSettings.updateSettings { it.copy(embeddingModelPromptSkipped = false) }
                            ragManager.requestEmbeddingModel(spec.id)
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .border(1.dp, CyanAccent.copy(alpha = 0.60f), RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        tintColor = CyanAccent.copy(alpha = 0.30f),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(AppIcons.Check, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Use this model",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                // Hugging Face link, for catalog models only
                if (spec.isRemote) {
                    LiquidGlassButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/${spec.repository}"))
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

            // Import and delete
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassButton(
                    onClick = {
                        localError = null
                        folderPicker.launch(null)
                    },
                    enabled = !busy && !importing,
                    hazeState = hazeState,
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f), RoundedCornerShape(10.dp)),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.surfaceContainerHighest.copy(alpha = 0.50f),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(AppIcons.Folder, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurface)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (importing) "Importing…" else "Import from folder",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (installed) {
                    LiquidGlassButton(
                        onClick = { confirmDelete = true },
                        enabled = !busy,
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
            }
        }
    }
}

/**
 * Model picker embedded in the Knowledge Base settings card, under the Neural Semantic Search
 * switch. It only chooses the model; the switch and the Download/Delete row of that card act on it.
 */
@Composable
fun SearchModelChooser(
    hazeState: HazeState,
    selected: EmbeddingModels.Spec,
    enabled: Boolean,
    onChoose: (EmbeddingModels.Spec) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ragManager = remember { RagManager.getInstance(context) }
    val settings by AppSettings.getInstance(context).settings.collectAsState()
    val filesRevision by ragManager.embeddingFilesRevision.collectAsState()
    val colors = MaterialTheme.colorScheme
    val options = remember(filesRevision, settings.ragEmbeddingModel, selected.id) { EmbeddingModels.options(context) }
    val hubToken = settings.huggingFaceToken
    val totalRamGb = remember { DeviceUtils.getTotalRamGB(context) }
    var menuOpen by remember { mutableStateOf(false) }
    var menuDismissedAtMs by remember { mutableLongStateOf(0L) }
    var browsingHub by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                importing = true
                localError = null
                try {
                    onChoose(EmbeddingModels.importFolder(context, uri))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    localError = e.message ?: "Import failed"
                } finally {
                    importing = false
                }
            }
        }
    }

    if (browsingHub) {
        HubBrowseDialog(
            hazeState = hazeState,
            title = "Embedding models on Hugging Face",
            load = { embedderBrowseItems(HubModelClient.embedders(hubToken), totalRamGb) },
            onPick = { item ->
                browsingHub = false
                (item.payload as? HubEmbedderCandidate)?.let { candidate ->
                    onChoose(EmbeddingModels.registerHub(context, candidate))
                }
            },
            onDismiss = { browsingHub = false }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Search model",
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            LiquidGlassButton(
                onClick = {
                    val recentlyDismissedByTap = (SystemClock.uptimeMillis() - menuDismissedAtMs) < 250L
                    menuOpen = if (menuOpen || recentlyDismissedByTap) false else true
                },
                hazeState = hazeState,
                enabled = enabled && !importing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                shape = RoundedCornerShape(11.dp),
                tintColor = colors.surfaceContainer,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = menuLabel(selected),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (menuOpen) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        contentDescription = "Choose search model",
                        modifier = Modifier.size(18.dp),
                        tint = colors.onSurfaceVariant
                    )
                }
            }
            GlassDropdownMenu(
                expanded = menuOpen,
                onDismissRequest = {
                    menuDismissedAtMs = SystemClock.uptimeMillis()
                    menuOpen = false
                },
                hazeState = hazeState
            ) {
                options.forEach { option ->
                    val isSelected = option.id == selected.id
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = menuLabel(option),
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
                            menuOpen = false
                            if (!isSelected) onChoose(option)
                        }
                    )
                }
                HubBrowseMenuItem(hasToken = hubToken.isNotBlank()) {
                    menuOpen = false
                    browsingHub = true
                }
            }
        }

        Text(
            text = "Language: ${selected.languageNote}. Changing the model re-indexes your documents.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )

        if (selected.downloadBytes > LARGE_MODEL_BYTES) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = WarningAmber.copy(alpha = 0.12f),
                border = BorderStroke(0.8.dp, WarningAmber.copy(alpha = 0.55f))
            ) {
                Text(
                    text = "Large model: ${megabytesLabel(selected.downloadBytes)} of fp32 weights. While it is in use it needs about this much free RAM on top of your chat model. Solus unloads it after a minute idle.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }

        LiquidGlassButton(
            onClick = {
                localError = null
                folderPicker.launch(null)
            },
            enabled = enabled && !importing,
            hazeState = hazeState,
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.50f), RoundedCornerShape(10.dp)),
            shape = RoundedCornerShape(10.dp),
            tintColor = colors.surfaceContainerHighest.copy(alpha = 0.50f),
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) {
            Icon(AppIcons.Folder, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurface)
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (importing) "Importing…" else "Import model from folder",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold
            )
        }

        localError?.let { message ->
            Text(
                "Could not import: $message",
                style = MaterialTheme.typography.labelSmall,
                color = colors.error
            )
        }
    }
}
