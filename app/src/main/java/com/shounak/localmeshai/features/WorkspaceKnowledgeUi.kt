package com.shounak.localmeshai.features

import com.shounak.localmeshai.ui.components.AppIcons

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.models.state.KnowledgeWorkspaceMetadata
import com.shounak.localmeshai.models.state.WorkspaceIndexStatus
import com.shounak.localmeshai.rag.store.RagDocumentSummary
import com.shounak.localmeshai.rag.workspace.PersistentWorkspaceManager
import com.shounak.localmeshai.utils.LiquidGlassButton
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

@Composable
fun WorkspaceKnowledgeTab(
    attachedWorkspaceIds: List<String>,
    onToggleWorkspaceAttachment: ((String) -> Unit)?,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val workspaceManager = remember(context) { PersistentWorkspaceManager.getInstance(context) }
    val uiState by workspaceManager.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        workspaceManager.refreshWorkspaces()
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var targetWorkspaceForFile by remember { mutableStateOf<String?>(null) }
    var targetWorkspaceForText by remember { mutableStateOf<KnowledgeWorkspaceMetadata?>(null) }
    var workspaceToDelete by remember { mutableStateOf<KnowledgeWorkspaceMetadata?>(null) }
    var expandedWorkspaceId by remember { mutableStateOf<String?>(null) }
    val docsByWorkspace = remember { mutableStateMapOf<String, List<RagDocumentSummary>>() }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val wsId = targetWorkspaceForFile ?: return@rememberLauncherForActivityResult
        targetWorkspaceForFile = null
        uri ?: return@rememberLauncherForActivityResult
        val fileName = resolveUriDisplayName(context, uri)
        val mime = context.contentResolver.getType(uri) ?: ""
        scope.launch {
            val res = workspaceManager.ingestDocument(wsId, uri, fileName, mime)
            res.onSuccess { count ->
                docsByWorkspace[wsId] = workspaceManager.listWorkspaceDocuments(wsId)
                Toast.makeText(context, "Added $count chunks to workspace", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "Failed to index file", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Persistent Rust Workspaces",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                    Text(
                        text = "Active embedder: ${uiState.activeEmbedderId} (${uiState.activeDimension}d)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
                LiquidGlassButton(
                    onClick = { showCreateDialog = true },
                    hazeState = hazeState,
                    modifier = Modifier.height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.primary.copy(alpha = 0.24f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(15.dp), tint = colors.primary)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New", style = MaterialTheme.typography.labelMedium, color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (uiState.workspaces.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(AppIcons.Folder, contentDescription = null, modifier = Modifier.size(44.dp), tint = colors.onSurfaceVariant.copy(alpha = 0.45f))
                    Text("No Workspaces yet", style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                    Text(
                        "Create a named Workspace to store documents persistently across all chats with hybrid vector + lexical search.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(uiState.workspaces, key = { it.id }) { ws ->
                    val isAttached = ws.id in attachedWorkspaceIds
                    val isExpanded = expandedWorkspaceId == ws.id
                    val docs = docsByWorkspace[ws.id].orEmpty()

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isAttached) colors.primaryContainer.copy(alpha = 0.22f) else colors.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            when {
                                ws.status == WorkspaceIndexStatus.NEEDS_REINDEX -> Color(0xFFFFB300).copy(alpha = 0.65f)
                                isAttached -> colors.primary.copy(alpha = 0.55f)
                                else -> colors.outlineVariant.copy(alpha = 0.35f)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(AppIcons.Folder, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = ws.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${ws.documentCount} docs · ${ws.chunkCount} chunks · ${ws.embedderId} (${ws.dimension}d)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = {
                                    if (isExpanded) {
                                        expandedWorkspaceId = null
                                    } else {
                                        expandedWorkspaceId = ws.id
                                        scope.launch { docsByWorkspace[ws.id] = workspaceManager.listWorkspaceDocuments(ws.id) }
                                    }
                                }) {
                                    Icon(
                                        imageVector = if (isExpanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                                        contentDescription = "Inspect workspace documents"
                                    )
                                }
                                IconButton(onClick = { workspaceToDelete = ws }) {
                                    Icon(AppIcons.Delete, contentDescription = "Delete workspace", tint = colors.error)
                                }
                            }

                            if (ws.status == WorkspaceIndexStatus.NEEDS_REINDEX) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFFFFB300).copy(alpha = 0.14f),
                                    border = BorderStroke(0.8.dp, Color(0xFFFFB300).copy(alpha = 0.50f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(AppIcons.Warning, contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(18.dp))
                                        Text(
                                            text = ws.statusReason ?: "Embedder mismatch; re-index required.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    workspaceManager.reindexWorkspace(ws.id).onSuccess { count ->
                                                        Toast.makeText(context, "Re-indexed $count chunks for ${ws.name}", Toast.LENGTH_SHORT).show()
                                                    }.onFailure { err ->
                                                        Toast.makeText(context, err.message ?: "Re-index failed", Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                                        ) {
                                            Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Re-index", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (onToggleWorkspaceAttachment != null) {
                                    if (isAttached) {
                                        com.shounak.localmeshai.utils.SolusGlassFilledButton(
                                            onClick = { onToggleWorkspaceAttachment(ws.id) },
                                            modifier = Modifier.weight(1f),
                                            containerColor = colors.primary.copy(alpha = 0.24f),
                                            contentColor = colors.primary,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp)
                                        ) {
                                            Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Attached", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        }
                                    } else {
                                        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                            onClick = { onToggleWorkspaceAttachment(ws.id) },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp)
                                        ) {
                                            Text("Attach", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        }
                                    }
                                }
                                com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                    onClick = {
                                        targetWorkspaceForFile = ws.id
                                        filePicker.launch(arrayOf("*/*"))
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp)
                                ) {
                                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("Add File", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                                com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                                    onClick = { targetWorkspaceForText = ws },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp)
                                ) {
                                    Icon(AppIcons.Description, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("Note", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }

                            if (isExpanded) {
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))
                                if (docs.isEmpty()) {
                                    Text("No documents indexed in this workspace yet.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                } else {
                                    docs.forEach { doc ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(doc.documentName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                Text("${doc.chunkCount} chunks · ${doc.totalChars} chars", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                            }
                                            IconButton(onClick = {
                                                scope.launch {
                                                    workspaceManager.removeDocument(ws.id, doc.documentId)
                                                    docsByWorkspace[ws.id] = workspaceManager.listWorkspaceDocuments(ws.id)
                                                }
                                            }) {
                                                Icon(AppIcons.Delete, contentDescription = "Remove document", tint = colors.error, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var wsName by remember { mutableStateOf("") }
        var wsDesc by remember { mutableStateOf("") }
        GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { showCreateDialog = false },
            title = "Create Workspace",
            confirmLabel = "Create",
            confirmEnabled = wsName.trim().isNotEmpty(),
            onConfirm = {
                val trimmed = wsName.trim()
                if (trimmed.isNotEmpty()) {
                    showCreateDialog = false
                    scope.launch {
                        workspaceManager.createWorkspace(trimmed, wsDesc.trim())
                    }
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = wsName,
                    onValueChange = { wsName = it },
                    singleLine = true,
                    label = { Text("Workspace name (e.g. Research Notes)") }
                )
                OutlinedTextField(
                    value = wsDesc,
                    onValueChange = { wsDesc = it },
                    singleLine = true,
                    label = { Text("Optional description") }
                )
            }
        }
    }

    targetWorkspaceForText?.let { targetWs ->
        var noteTitle by remember { mutableStateOf("") }
        var noteBody by remember { mutableStateOf("") }
        GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { targetWorkspaceForText = null },
            title = "Add Note to ${targetWs.name}",
            confirmLabel = "Index",
            confirmEnabled = noteBody.trim().isNotEmpty(),
            onConfirm = {
                val body = noteBody.trim()
                if (body.isNotEmpty()) {
                    val title = noteTitle.trim().ifEmpty { "Note.txt" }
                    targetWorkspaceForText = null
                    scope.launch {
                        workspaceManager.ingestText(targetWs.id, title, body).onSuccess { count ->
                            docsByWorkspace[targetWs.id] = workspaceManager.listWorkspaceDocuments(targetWs.id)
                            Toast.makeText(context, "Indexed $count chunks into ${targetWs.name}", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Indexing failed", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = noteTitle,
                    onValueChange = { noteTitle = it },
                    singleLine = true,
                    label = { Text("Document title") }
                )
                OutlinedTextField(
                    value = noteBody,
                    onValueChange = { noteBody = it },
                    minLines = 4,
                    maxLines = 8,
                    label = { Text("Note content") }
                )
            }
        }
    }

    workspaceToDelete?.let { ws ->
        GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { workspaceToDelete = null },
            title = "Delete Workspace?",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                workspaceToDelete = null
                scope.launch {
                    workspaceManager.deleteWorkspace(ws.id)
                    if (ws.id in attachedWorkspaceIds) onToggleWorkspaceAttachment?.invoke(ws.id)
                }
            }
        ) {
            Text("Remove '${ws.name}' and all its indexed vector chunks?")
        }
    }
}

private fun resolveUriDisplayName(context: android.content.Context, uri: Uri): String {
    var name: String? = null
    if (uri.scheme == "content") {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = cursor.getString(idx)
            }
        }
    }
    return name ?: uri.path?.substringAfterLast('/') ?: "document"
}
