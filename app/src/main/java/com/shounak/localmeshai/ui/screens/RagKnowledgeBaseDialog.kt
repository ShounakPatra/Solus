package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.ui.components.AppIcons

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.rag.RagManager
import com.shounak.localmeshai.rag.store.RagDocumentSummary
import com.shounak.localmeshai.ui.components.GlassContentDialog
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.LiquidGlassButton
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RagKnowledgeBaseDialog(
    ragManager: RagManager,
    onDismissRequest: () -> Unit,
    onDocumentSelected: ((String) -> Unit)? = null,
    attachedWorkspaceIds: List<String> = emptyList(),
    onToggleWorkspaceAttachment: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appSettings = remember { AppSettings.getInstance(context) }
    val settingsData by appSettings.settings.collectAsState()
    val colors = MaterialTheme.colorScheme
    val hazeState = remember { HazeState() }

    var documents by remember { mutableStateOf(ragManager.indexedDocuments) }
    var totalChunks by remember { mutableIntStateOf(ragManager.totalIndexedChunks) }
    var ingestionState by remember { mutableStateOf<com.shounak.localmeshai.models.state.RagIngestionState>(com.shounak.localmeshai.models.state.RagIngestionState.Idle) }
    var isIngesting by remember { mutableStateOf(false) }
    var ingestingDocName by remember { mutableStateOf("") }
    var showAddTextDialog by remember { mutableStateOf(false) }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var docToDelete by remember { mutableStateOf<RagDocumentSummary?>(null) }
    var showSettingsSection by remember { mutableStateOf(false) }
    var selectedKbTab by remember { mutableIntStateOf(if (onToggleWorkspaceAttachment != null) 0 else 1) }
    val indexNeedsRecovery by ragManager.indexNeedsRecovery.collectAsState()

    fun refresh() {
        documents = ragManager.indexedDocuments
        totalChunks = ragManager.totalIndexedChunks
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val fileName = getFileNameFromUri(context, uri) ?: "document"
        val mimeType = context.contentResolver.getType(uri) ?: ""
        isIngesting = true
        ingestingDocName = fileName
        ingestionState = com.shounak.localmeshai.models.state.RagIngestionState.Reading(fileName)
        scope.launch {
            try {
                val result = ragManager.ingestDocument(uri, fileName, mimeType)
                refresh()
                if (result.success) {
                    ingestionState = com.shounak.localmeshai.models.state.RagIngestionState.Success(fileName, result.chunkCount)
                    Toast.makeText(context, "Indexed ${result.chunkCount} chunks into RAG", Toast.LENGTH_SHORT).show()
                } else {
                    ingestionState = com.shounak.localmeshai.models.state.RagIngestionState.Failed(fileName, result.message)
                    Toast.makeText(context, "Indexing failed: ${result.message}", Toast.LENGTH_LONG).show()
                }
            } catch (t: Throwable) {
                ingestionState = com.shounak.localmeshai.models.state.RagIngestionState.Failed(fileName, t.message ?: "Unknown error")
                Toast.makeText(context, "Error: ${t.message}", Toast.LENGTH_SHORT).show()
            } finally {
                isIngesting = false
                ingestingDocName = ""
                ingestionState = com.shounak.localmeshai.models.state.RagIngestionState.Idle
            }
        }
    }

    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        val dialogShape = RoundedCornerShape(24.dp)
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(vertical = 8.dp)
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f)
                .glassEffect(
                    hazeState = hazeState,
                    shape = dialogShape,
                    blurRadius = 20.dp,
                    tintColor = colors.surfaceContainer,
                    borderAlpha = 0.35f
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header with prominent glass close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "📚 RAG Knowledge Base",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        )
                        Text(
                            text = "Semantically indexed documents available to chat models",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                    LiquidGlassButton(
                        onClick = onDismissRequest,
                        hazeState = hazeState,
                        modifier = Modifier.size(38.dp),
                        shape = CircleShape,
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.50f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = "Close RAG menu",
                            tint = colors.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Switch between Cross-Chat Workspaces & Single Library Docs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (selectedKbTab == 0) {
                        com.shounak.localmeshai.utils.SolusGlassFilledButton(
                            onClick = { selectedKbTab = 0 },
                            modifier = Modifier.weight(1f),
                            containerColor = colors.primaryContainer.copy(alpha = 0.55f),
                            contentColor = colors.primary
                        ) {
                            Text("Workspaces", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                            onClick = { selectedKbTab = 0 },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Workspaces", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (selectedKbTab == 1) {
                        com.shounak.localmeshai.utils.SolusGlassFilledButton(
                            onClick = { selectedKbTab = 1 },
                            modifier = Modifier.weight(1f),
                            containerColor = colors.primaryContainer.copy(alpha = 0.55f),
                            contentColor = colors.primary
                        ) {
                            Text("Library Docs", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                            onClick = { selectedKbTab = 1 },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Library Docs", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (selectedKbTab == 0) {
                    com.shounak.localmeshai.features.WorkspaceKnowledgeTab(
                        attachedWorkspaceIds = attachedWorkspaceIds,
                        onToggleWorkspaceAttachment = onToggleWorkspaceAttachment,
                        hazeState = hazeState,
                        modifier = Modifier.weight(1f)
                    )
                } else {

                // Stats Chips and Tune Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SuggestionChip(
                            onClick = {},
                            label = { Text("${documents.size} docs", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) },
                            shape = RoundedCornerShape(10.dp),
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = colors.primaryContainer.copy(alpha = 0.40f),
                                labelColor = colors.primary
                            ),
                            border = SuggestionChipDefaults.suggestionChipBorder(
                                enabled = true,
                                borderColor = colors.primary.copy(alpha = 0.35f),
                                borderWidth = 0.8.dp
                            )
                        )
                        SuggestionChip(
                            onClick = {},
                            label = { Text("$totalChunks chunks", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) },
                            shape = RoundedCornerShape(10.dp),
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = colors.surfaceContainerHighest,
                                labelColor = colors.onSurfaceVariant
                            ),
                            border = SuggestionChipDefaults.suggestionChipBorder(
                                enabled = true,
                                borderColor = colors.outlineVariant.copy(alpha = 0.40f),
                                borderWidth = 0.8.dp
                            )
                        )
                    }
                    LiquidGlassButton(
                        onClick = { showSettingsSection = !showSettingsSection },
                        hazeState = hazeState,
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(18.dp),
                        tintColor = if (showSettingsSection) colors.primary.copy(alpha = 0.20f) else colors.surfaceContainerHighest.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Tune,
                            contentDescription = "RAG Tuning Settings",
                            tint = if (showSettingsSection) colors.primary else colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Tuning Settings Panel (Collapsible)
                if (showSettingsSection) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surfaceContainerLow,
                        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.40f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Retrieval Parameters",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface
                            )
                            // Top-K Slider
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Top Chunks (Top-K):", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    Text("${settingsData.ragTopK} chunks", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colors.primary)
                                }
                                Slider(
                                    value = settingsData.ragTopK.toFloat(),
                                    onValueChange = { appSettings.updateSettings { s -> s.copy(ragTopK = it.toInt()) } },
                                    valueRange = 1f..5f,
                                    steps = 3,
                                    modifier = Modifier.fillMaxWidth().height(28.dp)
                                )
                            }
                            // Min Similarity Slider
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Min Relevance Threshold:", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    Text("${(settingsData.ragMinSimilarity * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colors.primary)
                                }
                                Slider(
                                    value = settingsData.ragMinSimilarity.coerceIn(0.25f, 0.65f),
                                    onValueChange = { appSettings.updateSettings { s -> s.copy(ragMinSimilarity = it) } },
                                    valueRange = 0.25f..0.65f,
                                    steps = 7,
                                    modifier = Modifier.fillMaxWidth().height(28.dp)
                                )
                            }
                        }
                    }
                }

                // Ingestion Loading Bar
                if (isIngesting) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.primaryContainer.copy(alpha = 0.40f),
                        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = colors.primary
                            )
                            val statusDescription = when (val state = ingestionState) {
                                is com.shounak.localmeshai.models.state.RagIngestionState.Reading -> "Reading \"${state.fileName}\"..."
                                is com.shounak.localmeshai.models.state.RagIngestionState.Chunking -> "Chunking \"${state.fileName}\"..."
                                is com.shounak.localmeshai.models.state.RagIngestionState.GeneratingEmbeddings -> "Embedding \"${state.fileName}\" (${state.completedChunks}/${state.totalChunks})..."
                                is com.shounak.localmeshai.models.state.RagIngestionState.Storing -> "Storing \"${state.fileName}\" in vector store..."
                                else -> "Indexing \"$ingestingDocName\" into vector store..."
                            }
                            Text(
                                text = statusDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onPrimaryContainer
                            )
                        }
                    }
                }

                // Action Buttons: Index File, Add Text
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiquidGlassButton(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        enabled = !isIngesting,
                        hazeState = hazeState,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .border(
                                width = 1.dp,
                                color = if (!isIngesting) colors.primary.copy(alpha = 0.60f) else colors.outlineVariant.copy(alpha = 0.30f),
                                shape = RoundedCornerShape(12.dp)
                            ),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = if (!isIngesting) colors.primary.copy(alpha = 0.25f) else colors.surfaceContainerHighest.copy(alpha = 0.20f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Index File", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
                    }
                    LiquidGlassButton(
                        onClick = { showAddTextDialog = true },
                        enabled = !isIngesting,
                        hazeState = hazeState,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .border(
                                width = 0.8.dp,
                                color = colors.outlineVariant.copy(alpha = 0.50f),
                                shape = RoundedCornerShape(12.dp)
                            ),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Description, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Text / Note", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                }

                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.30f))

                // Documents List
                if (documents.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.File,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = colors.onSurfaceVariant.copy(alpha = 0.40f)
                            )
                            Text(
                                text = if (indexNeedsRecovery) "Document index needs recovery" else "No documents indexed",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (indexNeedsRecovery) colors.error else colors.onSurfaceVariant
                            )
                            Text(
                                text = if (indexNeedsRecovery) RagManager.INDEX_RECOVERY_MESSAGE
                                    else "Index PDFs, DOCX, TXT, or notes to give chat models\naccurate context grounded in your files.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(documents, key = { it.documentId }) { doc ->
                            RagDocumentRow(
                                document = doc,
                                onDelete = { docToDelete = doc },
                                hazeState = hazeState,
                                onUse = onDocumentSelected?.let { select -> { select(doc.documentId) } }
                            )
                        }
                    }
                }

                // Footer: Clear All
                if (documents.isNotEmpty()) {
                    LiquidGlassButton(
                        onClick = { showClearConfirmation = true },
                        hazeState = hazeState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .border(
                                width = 0.9.dp,
                                color = colors.error.copy(alpha = 0.50f),
                                shape = RoundedCornerShape(12.dp)
                            ),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.error.copy(alpha = 0.22f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                    ) {
                        Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.error)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Clear All Documents",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.error
                        )
                    }
                }
                }
            }
        }
    }

    // Add Raw Text Dialog
    if (showAddTextDialog) {
        var textTitle by remember { mutableStateOf("") }
        var textContent by remember { mutableStateOf("") }
        GlassContentDialog(
            onDismissRequest = { showAddTextDialog = false },
            hazeState = hazeState,
            title = { Text("Add Document / Note to RAG") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = textTitle,
                        onValueChange = { textTitle = it },
                        label = { Text("Title / Name") },
                        placeholder = { Text("e.g. Project Specifications.txt") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = textContent,
                        onValueChange = { textContent = it },
                        label = { Text("Document Content") },
                        placeholder = { Text("Paste document text, notes, guidelines, or code...") },
                        modifier = Modifier.fillMaxWidth().height(160.dp)
                    )
                }
            },
            confirmButton = {
                LiquidGlassButton(
                    onClick = {
                        val name = textTitle.ifBlank { "Untitled Note.txt" }
                        val content = textContent.trim()
                        if (content.isNotBlank()) {
                            scope.launch {
                                isIngesting = true
                                ingestingDocName = name
                                try {
                                    val res = ragManager.ingestText(name, content)
                                    refresh()
                                    if (res.success) {
                                        Toast.makeText(context, "Indexed ${res.chunkCount} chunks", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Failed: ${res.message}", Toast.LENGTH_SHORT).show()
                                    }
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    Toast.makeText(context, "Failed: ${t.message ?: "unexpected error"}", Toast.LENGTH_SHORT).show()
                                } finally {
                                    isIngesting = false
                                    ingestingDocName = ""
                                }
                            }
                        }
                        showAddTextDialog = false
                    },
                    enabled = textContent.isNotBlank(),
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 1.dp,
                            color = if (textContent.isNotBlank()) colors.primary.copy(alpha = 0.60f) else colors.outlineVariant.copy(alpha = 0.30f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = if (textContent.isNotBlank()) colors.primary.copy(alpha = 0.25f) else colors.surfaceContainerHighest.copy(alpha = 0.20f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                ) {
                    Text(
                        "Index Text",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (textContent.isNotBlank()) colors.primary else colors.onSurfaceVariant
                    )
                }
            },
            dismissButton = {
                LiquidGlassButton(
                    onClick = { showAddTextDialog = false },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 0.8.dp,
                            color = colors.outlineVariant.copy(alpha = 0.50f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                ) {
                    Text("Cancel", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        )
    }

    // Delete Single Document Confirmation
    docToDelete?.let { doc ->
        GlassContentDialog(
            onDismissRequest = { docToDelete = null },
            hazeState = hazeState,
            title = { Text("Delete Document?") },
            text = { Text("Remove \"${doc.documentName}\" and its ${doc.chunkCount} indexed vector chunks from the knowledge base?") },
            confirmButton = {
                LiquidGlassButton(
                    onClick = {
                        docToDelete = null
                        scope.launch {
                            try {
                                val removal = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    ragManager.removeDocument(doc.documentId)
                                }
                                refresh()
                                if (!removal.success) {
                                    Toast.makeText(context, removal.message ?: "Could not change documents", Toast.LENGTH_LONG).show()
                                }
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                Toast.makeText(context, "Could not delete document: ${error.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 0.9.dp,
                            color = colors.error.copy(alpha = 0.50f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.error.copy(alpha = 0.25f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                ) {
                    Text("Delete", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.error)
                }
            },
            dismissButton = {
                LiquidGlassButton(
                    onClick = { docToDelete = null },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 0.8.dp,
                            color = colors.outlineVariant.copy(alpha = 0.50f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                ) {
                    Text("Cancel", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        )
    }

    // Clear All Confirmation
    if (showClearConfirmation) {
        GlassContentDialog(
            onDismissRequest = { showClearConfirmation = false },
            hazeState = hazeState,
            title = { Text("Clear RAG Knowledge Base?") },
            text = { Text("This will permanently remove all ${documents.size} documents and $totalChunks vector chunks from the on-device knowledge base.") },
            confirmButton = {
                LiquidGlassButton(
                    onClick = {
                        scope.launch {
                            try {
                                val removal = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    ragManager.clearKnowledgeBase()
                                }
                                refresh()
                                if (!removal.success) {
                                    Toast.makeText(context, removal.message ?: "Could not change documents", Toast.LENGTH_LONG).show()
                                }
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                Toast.makeText(context, "Could not clear documents: ${error.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                        showClearConfirmation = false
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 0.9.dp,
                            color = colors.error.copy(alpha = 0.50f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.error.copy(alpha = 0.25f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                ) {
                    Text("Clear All", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.error)
                }
            },
            dismissButton = {
                LiquidGlassButton(
                    onClick = { showClearConfirmation = false },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 0.8.dp,
                            color = colors.outlineVariant.copy(alpha = 0.50f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                ) {
                    Text("Cancel", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        )
    }
}

@Composable
private fun RagDocumentRow(
    document: RagDocumentSummary,
    onDelete: () -> Unit,
    hazeState: HazeState,
    onUse: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val dateStr = remember(document.addedAt) {
        try {
            SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault()).format(Date(document.addedAt))
        } catch (_: Throwable) {
            ""
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.40f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.primaryContainer.copy(alpha = 0.50f),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.File,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = document.documentName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        maxLines = 2
                    )
                    Text(
                        text = "${document.chunkCount} chunks • ${document.totalChars} chars" + if (dateStr.isNotBlank()) " • $dateStr" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.80f),
                        maxLines = 2
                    )
                }
            }
            if (onUse != null) {
                LiquidGlassButton(onClick = onUse, hazeState = hazeState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                    Text("Use in chat", style = MaterialTheme.typography.labelMedium)
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Delete,
                    contentDescription = "Delete document",
                    tint = colors.error.copy(alpha = 0.75f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private fun getFileNameFromUri(context: android.content.Context, uri: Uri): String? {
    var name: String? = null
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIndex != -1) {
                    name = it.getString(nameIndex)
                }
            }
        }
    }
    return name ?: uri.lastPathSegment
}
