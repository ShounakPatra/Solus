package com.shounak.localmeshai.features

import com.shounak.localmeshai.ui.components.AppIcons

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.shounak.localmeshai.data.ChatShareCodec
import com.shounak.localmeshai.data.ShareEncodeResult
import com.shounak.localmeshai.data.SharedChatMessage
import com.shounak.localmeshai.data.SharedChatPayload
import com.shounak.localmeshai.ui.components.GlassActionButton
import com.shounak.localmeshai.ui.components.GlassContentDialog
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import java.io.File

data class ShareableChatSnapshot(
    val sessionId: String,
    val title: String,
    val modelName: String? = null,
    val messages: List<SharedChatMessage>,
    val hasMediaOrAttachments: Boolean = false
)

@Composable
fun ChatShareDialog(
    snapshot: ShareableChatSnapshot,
    hazeState: HazeState,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val encodeResult = remember(snapshot) {
        if (snapshot.messages.none { it.text.isNotBlank() }) {
            ShareEncodeResult.TooLargeForUrl(0, "This conversation has no text messages to share yet.")
        } else {
            ChatShareCodec.encodeToUrl(
                sessionId = snapshot.sessionId,
                title = snapshot.title,
                model = snapshot.modelName,
                messages = snapshot.messages,
                hasMediaOrAttachments = snapshot.hasMediaOrAttachments
            )
        }
    }

    val nonEmptyCount = remember(snapshot) { snapshot.messages.count { it.text.isNotBlank() } }

    GlassContentDialog(
        hazeState = hazeState,
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Share link", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "${snapshot.title.ifBlank { "Untitled chat" }} · $nonEmptyCount messages",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Zero-server link — chat data stays inside the link fragment.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                when (encodeResult) {
                    is ShareEncodeResult.UrlReady -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 140.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = encodeResult.url,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Text(
                                    text = "${encodeResult.url.length} / ${ChatShareCodec.MAX_URL_LENGTH} chars",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassActionButton(
                                hazeState = hazeState,
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("Solus shared chat", encodeResult.url))
                                    Toast.makeText(context, "Share link copied", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Icon(AppIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy link")
                            }
                            GlassActionButton(
                                hazeState = hazeState,
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, snapshot.title.ifBlank { "Shared Solus Chat" })
                                        putExtra(Intent.EXTRA_TEXT, encodeResult.url)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Solus chat link"))
                                    onDismiss()
                                }
                            ) {
                                Icon(AppIcons.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share link")
                            }
                            GlassActionButton(
                                hazeState = hazeState,
                                onClick = {
                                    shareAsSolusChatFile(context, snapshot)
                                    onDismiss()
                                }
                            ) {
                                Icon(AppIcons.File, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(".soluschat")
                            }
                        }
                    }

                    is ShareEncodeResult.TooLargeForUrl -> {
                        Text(
                            text = encodeResult.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (nonEmptyCount > 0) {
                            GlassActionButton(
                                hazeState = hazeState,
                                onClick = {
                                    shareAsSolusChatFile(context, snapshot)
                                    onDismiss()
                                }
                            ) {
                                Icon(AppIcons.File, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share as .soluschat file")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            GlassActionButton(hazeState = hazeState, onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
fun SharedChatImportDialog(
    payload: SharedChatPayload,
    hazeState: HazeState,
    onImport: () -> Unit,
    onCancel: () -> Unit
) {
    GlassContentDialog(
        hazeState = hazeState,
        onDismissRequest = onCancel,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Import shared chat?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val subtitleParts = buildList {
                    add("${payload.messages.size} messages")
                    payload.model?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
                Text(
                    subtitleParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = payload.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Zero-server import — saved locally on your device.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                payload.messages.take(12).forEach { msg ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassEffect(
                                hazeState = hazeState,
                                shape = RoundedCornerShape(14.dp),
                                tintColor = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                                borderAlpha = 0.25f
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (msg.isUser) "User" else "Solus",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (msg.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = msg.text.take(600) + if (msg.text.length > 600) "…" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                if (payload.messages.size > 12) {
                    Text(
                        text = "+ ${payload.messages.size - 12} more messages in full import",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            GlassActionButton(
                hazeState = hazeState,
                onClick = onImport
            ) {
                Text("Import shared chat")
            }
        },
        dismissButton = {
            GlassActionButton(hazeState = hazeState, onClick = onCancel) {
                Text("Cancel")
            }
        }
    )
}

private fun shareAsSolusChatFile(context: Context, snapshot: ShareableChatSnapshot) {
    val payload = SharedChatPayload(
        sid = snapshot.sessionId,
        title = snapshot.title.ifBlank { "Shared Solus Chat" },
        model = snapshot.modelName,
        messages = snapshot.messages.filter { it.text.isNotBlank() }
    )
    if (payload.messages.isEmpty()) {
        Toast.makeText(context, "No messages to export", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val exportDir = File(context.cacheDir, "shared_exports").apply { mkdirs() }
        val safeTitle = payload.title.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').take(48).ifEmpty { "solus_chat" }
        val outFile = File(exportDir, "$safeTitle.soluschat")
        outFile.writeBytes(ChatShareCodec.encodeToSolusChatBytes(payload))
        val uri = FileProvider.getUriForFile(context, "${com.shounak.localmeshai.BuildConfig.APPLICATION_ID}.fileprovider", outFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, payload.title)
            clipData = ClipData.newRawUri(payload.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share .soluschat file"))
    }.onFailure { err ->
        Toast.makeText(context, "Failed to share chat file: ${err.message}", Toast.LENGTH_LONG).show()
    }
}
