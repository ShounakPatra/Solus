@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shounak.localmeshai.features

import com.shounak.localmeshai.ui.components.AppIcons

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.shounak.localmeshai.utils.GlassDropdownMenu
import com.shounak.localmeshai.utils.glassEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.ui.components.GlassActionButton
import com.shounak.localmeshai.ui.components.GlassContentDialog
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.shounak.localmeshai.rag.RagManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
fun TemporaryChatToggle(temporary: Boolean, busy: Boolean, hazeState: HazeState, onTemporaryChange: (Boolean) -> Unit) {
    val accent = if (temporary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(24.dp)
    Row(modifier = Modifier.heightIn(min = 48.dp)
        .clip(shape)
        .hazeEffect(state = hazeState, style = HazeStyle(
            backgroundColor = MaterialTheme.colorScheme.surface,
            blurRadius = 24.dp,
            tint = HazeTint(MaterialTheme.colorScheme.primary.copy(alpha = if (temporary) 0.18f else 0.07f)),
            noiseFactor = 0.04f))
        .border(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.42f), shape)
        .clickable(enabled = !busy, role = Role.Switch) { onTemporaryChange(!temporary) }
        .semantics { stateDescription = if (temporary) "On" else "Off" }
        .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        Icon(AppIcons.HistoryToggleOff, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (temporary) "Temporary chat on" else "Temporary chat off", color = accent, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun ContextUsageIndicator(budget: ContextBudget, hazeState: HazeState = remember { HazeState() }) {
    var showDetails by remember { mutableStateOf(false) }
    val limitLabel = if (budget.limit >= 1024) "${budget.limit / 1024}k" else "${budget.limit}"
    Text(
        text = "${budget.estimatedTokens} / $limitLabel",
        modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Show estimated context usage") { showDetails = true },
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        color = if (budget.warning) MaterialTheme.colorScheme.error else Color(0xFF94A3B8)
    )
    if (showDetails) GlassContentDialog(
        onDismissRequest = { showDetails = false },
        hazeState = hazeState,
        title = { Text("Estimated context usage") },
        text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("~${budget.estimatedTokens} / ${budget.limit} tokens")
            Text("Includes the displayed conversation, draft and custom instructions. Attachments, memory, retrieved passages and generated answers consume additional context. This is an estimate; runtime limits can reduce the configured context.", style = MaterialTheme.typography.bodySmall)
            if (budget.omittedMessages > 0) Text("When history is rebuilt, ${budget.omittedMessages} older messages are omitted. Stateful runtimes can retain more history until reset.", style = MaterialTheme.typography.bodySmall)
            if (budget.warning) Text("Estimated usage is near or above 80% of the configured limit.", color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { GlassActionButton(onClick = { showDetails = false }, hazeState = hazeState) { Text("Close") } }
    )
}

@Immutable
data class ChatDetailsMetadata(
    val sessionId: String,
    val typeLabel: String,
    val updatedAt: Long,
    val messageCount: Int,
    val userMessageCount: Int,
    val assistantMessageCount: Int,
    val attachmentSummary: String? = null,
    val estimatedTokens: Int = 0
)

@Composable
fun HistoryEntryActions(
    kind: String,
    id: String,
    defaultTitle: String,
    expanded: Boolean,
    onDismissMenu: () -> Unit,
    hazeState: HazeState,
    details: ChatDetailsMetadata? = null,
    onShare: (() -> Unit)? = null,
    onDelete: () -> Unit
) {
    val preferences = WorkspacePreferences.get(LocalContext.current)
    val revision by preferences.revision.collectAsState()
    var rename by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val pinned = remember(revision) { preferences.pinned(kind, id) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    Box {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissMenu,
            modifier = Modifier
                .widthIn(min = 190.dp)
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(16.dp),
                    tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.80f),
                    borderAlpha = 0.45f
                ),
            shape = RoundedCornerShape(16.dp),
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            DropdownMenuItem(
                leadingIcon = { Icon(AppIcons.Pin, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                text = { Text(if (pinned) "Unpin" else "Pin") },
                onClick = { onDismissMenu(); preferences.togglePin(kind, id) }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(AppIcons.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                text = { Text("Rename") },
                onClick = {
                    onDismissMenu()
                    title = preferences.title(kind, id, defaultTitle)
                    error = null
                    rename = true
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(AppIcons.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                text = { Text("Chat Details") },
                onClick = { onDismissMenu(); showDetails = true }
            )
            onShare?.let { shareAction ->
                DropdownMenuItem(
                    leadingIcon = { Icon(AppIcons.Share, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    text = { Text("Share link") },
                    onClick = { onDismissMenu(); shareAction() }
                )
            }
            DropdownMenuItem(
                leadingIcon = { Icon(AppIcons.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                onClick = { onDismissMenu(); confirmDelete = true }
            )
        }
    }
    if (showDetails) {
        ChatDetailsDialog(
            title = preferences.title(kind, id, defaultTitle).ifBlank { "Untitled session" },
            kind = kind,
            sessionId = id,
            pinned = pinned,
            details = details,
            hazeState = hazeState,
            onDismiss = { showDetails = false }
        )
    }
    if (confirmDelete) GlassActionDialog(hazeState = hazeState,
        onDismiss = { confirmDelete = false }, title = "Delete conversation?", confirmLabel = "Delete", destructive = true,
        onConfirm = { confirmDelete = false; onDelete() }) {
        Text(preferences.title(kind, id, defaultTitle))
    }
    if (rename) GlassActionDialog(hazeState = hazeState,
        onDismiss = { rename = false }, title = "Rename conversation", confirmLabel = "Save",
        onConfirm = {
            try { preferences.rename(kind, id, title); rename = false } catch (problem: Exception) { error = problem.message }
        }) {
        Column { OutlinedTextField(title, { title = it }, label = { Text("Conversation title") }, modifier = Modifier.fillMaxWidth(), supportingText = { Text("${title.length}/120") })
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) } }
    }
}

@Composable
fun ChatDetailsDialog(
    title: String,
    kind: String,
    sessionId: String,
    pinned: Boolean,
    details: ChatDetailsMetadata?,
    hazeState: HazeState,
    onDismiss: () -> Unit
) {
    val formattedUpdatedAt = details?.updatedAt?.takeIf { it > 0L }?.let { ts ->
        java.text.DateFormat.getDateTimeInstance(
            java.text.DateFormat.MEDIUM,
            java.text.DateFormat.SHORT
        ).format(java.util.Date(ts))
    } ?: "Just now"
    com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GlassDispersionCard(
            hazeState = hazeState,
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(0.90f),
            cornerRadius = 24.dp,
            blurRadius = 34.dp,
            tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderAlpha = 0.50f,
            contentPadding = PaddingValues(20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text("Chat Details", style = MaterialTheme.typography.headlineSmall)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ChatDetailRow(label = "Title", value = title)
                ChatDetailRow(
                    label = "Type",
                    value = details?.typeLabel ?: if (kind == "vision") "Vision & Audio Chat" else "Text Chat"
                )
                ChatDetailRow(label = "Pinned", value = if (pinned) "Pinned" else "No")
                ChatDetailRow(label = "Last Updated", value = formattedUpdatedAt)
                if (details != null) {
                    ChatDetailRow(
                        label = "Messages",
                        value = "${details.messageCount} total (${details.userMessageCount} sent, ${details.assistantMessageCount} replies)"
                    )
                    if (details.estimatedTokens > 0) {
                        ChatDetailRow(label = "Estimated Context", value = "~${details.estimatedTokens} tokens")
                    }
                    if (!details.attachmentSummary.isNullOrBlank()) {
                        ChatDetailRow(label = "Attachments", value = details.attachmentSummary)
                    }
                }
                ChatDetailRow(label = "Session ID", value = details?.sessionId ?: sessionId, selectable = true)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    LiquidGlassButton(
                        onClick = onDismiss,
                        hazeState = hazeState,
                        modifier = Modifier.heightIn(min = 44.dp),
                        tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
                    ) {
                        Text("Close", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatDetailRow(
    label: String,
    value: String,
    selectable: Boolean = false
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
        if (selectable) {
            SelectionContainer {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        } else {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun GlassActionDialog(
    hazeState: HazeState,
    onDismiss: () -> Unit,
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.8f).dp
    com.shounak.localmeshai.ui.components.SolusDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GlassDispersionCard(
            hazeState = hazeState,
            modifier = Modifier.widthIn(max = 540.dp).fillMaxWidth(0.92f),
            cornerRadius = 24.dp, blurRadius = 34.dp,
            tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderAlpha = 0.50f, contentPadding = PaddingValues(20.dp)
        ) {
            Column(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                content()
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LiquidGlassButton(onClick = onDismiss, hazeState = hazeState, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Cancel", color = MaterialTheme.colorScheme.primary)
                    }
                    LiquidGlassButton(onClick = onConfirm, enabled = confirmEnabled, hazeState = hazeState, modifier = Modifier.heightIn(min = 48.dp),
                        tintColor = (if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary).copy(alpha = 0.20f)) {
                        Text(confirmLabel, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
fun UserMessageActionRow(
    text: String,
    visible: Boolean,
    hazeState: HazeState,
    onEdit: ((String) -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    var edited by remember { mutableStateOf(text) }

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp)
        ) {
            LiquidGlassButton(
                onClick = {
                    edited = text
                    dialog = true
                },
                enabled = onEdit != null,
                hazeState = hazeState,
                modifier = Modifier.height(34.dp),
                shape = RoundedCornerShape(17.dp),
                tintColor = MaterialTheme.colorScheme.primary.copy(alpha = if (onEdit != null) 0.18f else 0.08f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Edit,
                    contentDescription = "Edit message",
                    tint = if (onEdit != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Edit",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (onEdit != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )
            }

            LiquidGlassButton(
                onClick = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("message", text))
                    android.widget.Toast.makeText(context, "Copied to clipboard", android.widget.Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
                hazeState = hazeState,
                modifier = Modifier.height(34.dp),
                shape = RoundedCornerShape(17.dp),
                tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Copy,
                    contentDescription = "Copy message",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Copy",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    if (dialog && onEdit != null) {
        GlassContentDialog(
            hazeState = hazeState,
            onDismissRequest = { dialog = false },
            title = { Text("Edit prompt") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("This replaces responses and messages after this prompt in the current conversation. Earlier messages remain.")
                    OutlinedTextField(
                        value = edited,
                        onValueChange = { edited = it },
                        label = { Text("Prompt") },
                        modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                GlassActionButton(
                    hazeState = hazeState,
                    enabled = edited.isNotBlank(),
                    onClick = {
                        dialog = false
                        onDismiss()
                        onEdit(edited)
                    }
                ) { Text("Save & Update") }
            },
            dismissButton = {
                GlassActionButton(hazeState = hazeState, onClick = { dialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun MessageRevisionActions(text: String, onEdit: ((String) -> Unit)?, onRegenerate: (() -> Unit)?, hazeState: HazeState) {
    var dialog by remember { mutableStateOf(false) }
    var edited by remember { mutableStateOf(text) }
    if (onEdit == null && onRegenerate == null) return
    LiquidGlassButton(onClick = { edited = text; dialog = true }, hazeState = hazeState,
        modifier = Modifier.size(34.dp), shape = RoundedCornerShape(17.dp),
        tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), contentPadding = PaddingValues(0.dp)) {
        Icon(if (onEdit != null) AppIcons.Edit else AppIcons.Refresh,
            contentDescription = if (onEdit != null) "Edit prompt and regenerate" else "Regenerate answer",
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
    }
    if (dialog) GlassContentDialog(hazeState = hazeState, onDismissRequest = { dialog = false },
        title = { Text(if (onEdit != null) "Edit prompt" else "Regenerate answer?") },
        text = { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("This replaces responses and messages after this prompt in the current conversation. Earlier messages remain.")
            if (onEdit != null) OutlinedTextField(edited, { edited = it }, label = { Text("Prompt") }, modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp), minLines = 3)
        } },
        confirmButton = { GlassActionButton(hazeState = hazeState, enabled = onEdit == null || edited.isNotBlank(), onClick = { dialog = false; if (onEdit != null) onEdit(edited) else onRegenerate?.invoke() }) { Text("Regenerate") } },
        dismissButton = { GlassActionButton(hazeState = hazeState, onClick = { dialog = false }) { Text("Cancel") } })
}

/**
 * Compact model badge button beside message actions that reveals the full model name
 * used to generate the message in a small dropdown menu.
 */
@Composable
fun MessageModelInfoButton(
    modelName: String?,
    hazeState: HazeState
) {
    var expanded by remember { mutableStateOf(false) }
    var lastDismissTime by remember { mutableLongStateOf(0L) }
    val resolvedName = modelName?.trim()?.takeIf { it.isNotBlank() } ?: "Model not recorded"
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Box {
        LiquidGlassButton(
            onClick = {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastDismissTime > 250L) {
                    expanded = !expanded
                }
            },
            hazeState = hazeState,
            modifier = Modifier.size(34.dp),
            shape = RoundedCornerShape(17.dp),
            tintColor = colors.primary.copy(alpha = 0.18f),
            contentPadding = PaddingValues(0.dp)
        ) {
            Icon(
                imageVector = AppIcons.SmartToy,
                contentDescription = "Model details",
                tint = colors.primary,
                modifier = Modifier.size(16.dp)
            )
        }
        GlassDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                lastDismissTime = android.os.SystemClock.uptimeMillis()
            },
            hazeState = hazeState,
            transformOrigin = TransformOrigin(0.5f, 0f),
            properties = PopupProperties(focusable = false),
            centerUnderAnchor = true,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Row(
                modifier = Modifier
                    .clickable {
                        expanded = false
                        if (!modelName.isNullOrBlank()) {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("model_name", resolvedName))
                            android.widget.Toast.makeText(context, "Copied model name", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Memory,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Generated by",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = resolvedName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
fun SourcePassagesButton(passages: List<RagPassage>, hazeState: HazeState) {
    if (passages.isEmpty()) return
    var show by remember { mutableStateOf(false) }
    var selectedDocument by remember { mutableStateOf<String?>(null) }
    var fullText by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val manager = RagManager.getInstance(context)
    val scope = rememberCoroutineScope()
    var openingDocument by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectedDocument) {
        fullText = null
        selectedDocument?.let { id ->
            fullText = try { withContext(Dispatchers.IO) {
                val chunks = manager.vectorStore.getChunksForDocument(id, limit = 200).sortedBy { it.chunkIndex }
                val text = chunks.joinToString("\n\n") { it.text }
                text.take(500_000).ifBlank { "This document is no longer indexed. The original retrieved passages are still available." } +
                    if (chunks.size >= 200 || text.length > 500_000) "\n\nPreview limited for this large document." else ""
            } } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { "Could not open the indexed document: ${error.message}" }
        }
    }
    GlassActionButton(hazeState = hazeState, onClick = { selectedDocument = null; previewError = null; show = true }) { Text("Sources (${passages.map { it.documentId }.distinct().size})") }
    if (show) GlassContentDialog(hazeState = hazeState, onDismissRequest = { show = false },
        title = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (selectedDocument == null) "Answer sources" else "Indexed document")
            Text(if (selectedDocument == null) "${passages.size} retrieved passages" else passages.firstOrNull { it.documentId == selectedDocument }?.documentName.orEmpty(),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        text = { key(selectedDocument) { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Retrieved passages provide context; they do not verify every claim in the answer.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            previewError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (selectedDocument != null) {
                fullText?.let { SelectionContainer { Text(it) } } ?: CircularProgressIndicator()
            } else passages.forEach { passage ->
                Column(Modifier.fillMaxWidth().glassEffect(hazeState, RoundedCornerShape(16.dp),
                    tintColor = MaterialTheme.colorScheme.surfaceContainerHigh, borderAlpha = 0.25f).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(passage.documentName, style = MaterialTheme.typography.titleSmall)
                val metaParts = buildList {
                    add("Passage ${passage.chunkIndex + 1}")
                    passage.pageIdx?.let { add("Page ${it + 1}") }
                    if (passage.blockType != "text" && passage.blockType.isNotBlank()) {
                        add(passage.blockType.replaceFirstChar { ch -> ch.uppercaseChar() })
                    }
                    passage.sectionHeading?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
                Text(
                    metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                passage.mediaPath?.takeIf { it.isNotBlank() }?.let { path ->
                    var thumbnail by remember(path) { mutableStateOf<ImageBitmap?>(null) }
                    LaunchedEffect(path) {
                        thumbnail = withContext(Dispatchers.IO) {
                            runCatching {
                                val file = java.io.File(path)
                                if (!file.isFile) return@runCatching null
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeFile(file.absolutePath, bounds)
                                val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                                var sample = 1
                                while (maxDim / sample > 512) sample *= 2
                                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                                BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
                            }.getOrNull()
                        }
                    }
                    thumbnail?.let { img ->
                        Image(
                            bitmap = img,
                            contentDescription = "Retrieved figure from ${passage.documentName}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 96.dp, max = 200.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    }
                }
                SelectionContainer { Text(passage.text, style = MaterialTheme.typography.bodyMedium) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassActionButton(hazeState = hazeState, enabled = !openingDocument, onClick = {
                        openingDocument = true
                        previewError = null
                        scope.launch {
                            try {
                                val original = withContext(Dispatchers.IO) {
                                    manager.originalDocumentFile(passage.documentId) ?: run {
                                        val repository = com.shounak.localmeshai.data.ChatSessionRepository.getInstance(context)
                                        val text = repository.loadChatSessions().filter { it.documentId == passage.documentId }
                                            .flatMap { it.messages }.firstOrNull { it.isUser && it.documentName == passage.documentName && it.documentPath?.let { path -> java.io.File(path).isFile } == true }?.documentPath
                                        val vision = if (text == null) repository.loadVisionSessions().filter { it.documentId == passage.documentId }
                                            .flatMap { it.messages }.firstOrNull { it.isUser && it.documentName == passage.documentName && it.documentPath?.let { path -> java.io.File(path).isFile } == true }?.documentPath else null
                                        (text ?: vision)?.let { java.io.File(it) }
                                    }
                                }
                                if (original != null) com.shounak.localmeshai.utils.AttachmentViewerUtils.openFileInExternalViewer(context, original)
                                else previewError = "The original upload was not retained for this older index. Upload it again to open the file, or read its indexed text below."
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { previewError = "Could not open the original file. You can still read its indexed text." }
                            finally { openingDocument = false }
                        }
                    }) { Text(if (openingDocument) "Opening…" else "Preview document") }
                    GlassActionButton(hazeState = hazeState, onClick = { selectedDocument = passage.documentId }) { Text("Read indexed text") }
                }
                }
            }
        } } }, confirmButton = { GlassActionButton(hazeState = hazeState, onClick = { show = false }) { Text("Close") } },
        dismissButton = { if (selectedDocument != null) GlassActionButton(hazeState = hazeState, onClick = { selectedDocument = null }) { Text("Back to passages") } })
}

/**
 * Interactive vertical fast-scrollbar for LazyColumn lists (chat sidebar & model manager).
 * Displays scroll position and supports smooth dragging or tapping along the track.
 */
@Composable
fun LazyListFastScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }

    val layoutInfo by remember { derivedStateOf { state.layoutInfo } }
    val totalItems = layoutInfo.totalItemsCount
    val visibleItems = layoutInfo.visibleItemsInfo
    if (totalItems == 0 || visibleItems.isEmpty()) return

    val firstVisible = visibleItems.first()
    val firstSize = firstVisible.size.coerceAtLeast(1)
    val firstFraction = (firstVisible.index + (-firstVisible.offset.toFloat() / firstSize)).coerceIn(0f, totalItems.toFloat())
    val visibleSpan = visibleItems.size.toFloat().coerceAtLeast(1f)
    if (visibleSpan >= totalItems.toFloat()) return

    val scrollProgress = (firstFraction / (totalItems - visibleSpan).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val alpha by animateFloatAsState(
        targetValue = if (state.isScrollInProgress || isDragging) 0.92f else 0.40f,
        animationSpec = tween(durationMillis = 220),
        label = "scrollbar_alpha"
    )
    val colors = MaterialTheme.colorScheme

    fun jumpToOffsetY(yPx: Float) {
        if (trackHeightPx <= 0 || totalItems <= 0) return
        val fraction = (yPx / trackHeightPx.toFloat()).coerceIn(0f, 1f)
        val targetIndex = (fraction * (totalItems - 1)).toInt().coerceIn(0, totalItems - 1)
        scope.launch { state.scrollToItem(targetIndex) }
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(20.dp)
            .onSizeChanged { trackHeightPx = it.height }
            .pointerInput(totalItems) {
                detectTapGestures { offset -> jumpToOffsetY(offset.y) }
            }
            .pointerInput(totalItems) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        jumpToOffsetY(offset.y)
                    },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        jumpToOffsetY(change.position.y)
                    }
                )
            }
    ) {
        if (trackHeightPx > 0) {
            val thumbFraction = (visibleSpan / totalItems.toFloat()).coerceIn(0.09f, 0.45f)
            val thumbHeightPx = (trackHeightPx * thumbFraction).toInt().coerceAtLeast(48)
            val maxThumbOffset = (trackHeightPx - thumbHeightPx).coerceAtLeast(0)
            val thumbOffsetY = (maxThumbOffset * scrollProgress).toInt()
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, thumbOffsetY) }
                    .padding(end = 3.dp)
                    .width(if (isDragging) 6.dp else 4.dp)
                    .height(with(androidx.compose.ui.platform.LocalDensity.current) { thumbHeightPx.toDp() })
                    .graphicsLayer { this.alpha = alpha }
                    .clip(CircleShape)
                    .background(if (isDragging) colors.primary else colors.onSurfaceVariant)
            )
        }
    }
}
