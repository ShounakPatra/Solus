package com.shounak.localmeshai.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.utils.AttachmentViewerUtils
import com.shounak.localmeshai.utils.RepositoryFileDownloads
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.Locale

internal object InAppFileViewer {
    // Line-virtualized LazyColumn only lays out visible rows, so reading up to 2 MiB / 50k lines stays instant.
    private const val MAX_PREVIEW_BYTES = 2 * 1024 * 1024
    private const val MAX_PREVIEW_LINES = 50_000
    private const val MAX_COPY_CHARS = 512 * 1024
    private const val MAX_IMAGE_DIM = 2048
    // Selection mode displays a bounded slice so native Android SelectionContainer stays silky smooth.
    const val SELECTION_WINDOW_LINES = 200

    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "json", "jsonl", "jinja", "j2", "yaml", "yml",
        "toml", "ini", "cfg", "conf", "log", "csv", "tsv", "xml", "html", "htm",
        "py", "js", "ts", "kt", "kts", "java", "c", "cpp", "h", "hpp", "rs",
        "sh", "bat", "gitattributes", "gitignore", "license", "readme", "chat_template"
    )
    private val MONOSPACE_EXTENSIONS = setOf(
        "json", "jsonl", "jinja", "j2", "yaml", "yml", "toml", "ini", "cfg", "conf",
        "csv", "tsv", "xml", "html", "htm", "py", "js", "ts", "kt", "kts", "java",
        "c", "cpp", "h", "hpp", "rs", "sh", "bat", "gitattributes", "gitignore", "txt", "log"
    )
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    fun isTextPreviewable(file: File): Boolean {
        val name = file.name.lowercase(Locale.ROOT)
        if (name in setOf("readme", "license", "notice", "makefile", "dockerfile")) return true
        val ext = file.extension.lowercase(Locale.ROOT)
        return ext in TEXT_EXTENSIONS
    }

    fun isImagePreviewable(file: File): Boolean =
        file.extension.lowercase(Locale.ROOT) in IMAGE_EXTENSIONS

    fun isMarkdownPreviewable(file: File): Boolean {
        val ext = file.extension.lowercase(Locale.ROOT)
        val name = file.name.lowercase(Locale.ROOT)
        return ext == "md" || ext == "markdown" || name == "readme"
    }

    internal data class MarkdownDocument(
        val frontMatter: List<Pair<String, List<String>>>,
        val body: String
    )

    internal fun splitMarkdownFrontMatter(raw: String): MarkdownDocument {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.lines()
        if (lines.size < 3 || lines[0].trim() != "---") {
            return MarkdownDocument(emptyList(), normalized)
        }
        val closingIdx = (1 until lines.size).firstOrNull { lines[it].trim() == "---" }
            ?: return MarkdownDocument(emptyList(), normalized)
        val entries = mutableListOf<Pair<String, List<String>>>()
        var currentKey: String? = null
        val currentValues = mutableListOf<String>()
        fun flush() {
            val k = currentKey
            if (k != null && currentValues.isNotEmpty()) {
                entries.add(k to currentValues.toList())
            }
            currentKey = null
            currentValues.clear()
        }
        for (i in 1 until closingIdx) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (trimmed.startsWith("- ") && currentKey != null) {
                currentValues.add(trimmed.removePrefix("- ").trim().trim('"', '\''))
            } else {
                val colon = line.indexOf(':')
                if (colon > 0 && !line.startsWith(" ") && !line.startsWith("\t")) {
                    flush()
                    currentKey = line.substring(0, colon).trim()
                    val v = line.substring(colon + 1).trim().trim('"', '\'')
                    if (v.isNotEmpty() && !v.equals("|", ignoreCase = true) && !v.equals(">", ignoreCase = true)) {
                        currentValues.add(v)
                    }
                }
            }
        }
        flush()
        val body = lines.subList(closingIdx + 1, lines.size).joinToString("\n").trimStart('\n')
        return MarkdownDocument(entries, body)
    }

    fun isMonospace(file: File): Boolean =
        file.extension.lowercase(Locale.ROOT) in MONOSPACE_EXTENSIONS

    fun canPreview(file: File): Boolean = isTextPreviewable(file) || isImagePreviewable(file)

    /** Opens supported text/image files inside Solus; delegates unsupported binary formats to Android's external chooser. */
    fun openOrLaunchExternal(
        context: android.content.Context,
        file: File,
        onShowInApp: (File) -> Unit
    ) {
        if (!file.isFile) {
            Toast.makeText(context, "File is no longer available on device.", Toast.LENGTH_SHORT).show()
            return
        }
        if (canPreview(file)) {
            onShowInApp(file)
        } else {
            AttachmentViewerUtils.openFileInExternalViewer(context, file)
        }
    }

    internal sealed interface PreviewContent {
        data object Loading : PreviewContent
        data class TextContent(
            val lines: List<String>,
            val truncated: Boolean,
            val totalBytes: Long
        ) : PreviewContent
        data class ImageContent(val bitmap: Bitmap) : PreviewContent
        data class Error(val message: String) : PreviewContent
    }

    internal fun loadPreview(file: File): PreviewContent {
        if (!file.isFile) return PreviewContent.Error("File no longer exists on device.")
        return runCatching {
            if (isImagePreviewable(file)) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > MAX_IMAGE_DIM || bounds.outHeight / sample > MAX_IMAGE_DIM) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                    ?: return@runCatching PreviewContent.Error("Could not decode image file.")
                PreviewContent.ImageContent(bmp)
            } else {
                val total = file.length()
                val lines = ArrayList<String>(256)
                var bytesRead = 0L
                var truncated = false
                BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 32 * 1024).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        bytesRead += line.length + 1L
                        lines.add(line)
                        if (lines.size >= MAX_PREVIEW_LINES || bytesRead >= MAX_PREVIEW_BYTES) {
                            truncated = reader.read() != -1
                            break
                        }
                    }
                }
                PreviewContent.TextContent(
                    lines = lines,
                    truncated = truncated || total > MAX_PREVIEW_BYTES && bytesRead >= MAX_PREVIEW_BYTES,
                    totalBytes = total
                )
            }
        }.getOrElse { PreviewContent.Error(it.message ?: "Failed to read file.") }
    }

    internal fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MiB", bytes / (1024.0 * 1024.0))
    }

    internal fun buildCopyText(lines: List<String>): String {
        val sb = StringBuilder(minOf(MAX_COPY_CHARS, lines.size * 16))
        for (i in lines.indices) {
            if (i > 0) sb.append('\n')
            if (sb.length + lines[i].length > MAX_COPY_CHARS) {
                val remaining = (MAX_COPY_CHARS - sb.length).coerceAtLeast(0)
                if (remaining > 0) sb.append(lines[i], 0, remaining)
                break
            }
            sb.append(lines[i])
        }
        return sb.toString()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun InAppFileViewerDialog(
    file: File,
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState,
    repoId: String = "",
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val preview by produceState<InAppFileViewer.PreviewContent>(
        initialValue = InAppFileViewer.PreviewContent.Loading,
        key1 = file.absolutePath
    ) {
        value = withContext(Dispatchers.IO) { InAppFileViewer.loadPreview(file) }
    }
    val textContent = preview as? InAppFileViewer.PreviewContent.TextContent
    val hfUrl = RepositoryFileDownloads.huggingFaceRepoUrl(repoId)
    val mono = InAppFileViewer.isMonospace(file)
    val isMarkdown = remember(file.absolutePath) { InAppFileViewer.isMarkdownPreviewable(file) }
    var renderMarkdown by remember(file.absolutePath) { mutableStateOf(isMarkdown) }
    var enteredSelectFromMarkdown by remember(file.absolutePath) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // Non-null start index enters smooth bounded multi-line SelectionContainer mode.
    var selectionStartLine by remember(file.absolutePath) { mutableStateOf<Int?>(null) }

    fun exitSelectionMode() {
        selectionStartLine = null
        if (enteredSelectFromMarkdown) {
            renderMarkdown = true
            enteredSelectFromMarkdown = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler {
            if (selectionStartLine != null) exitSelectionMode() else onDismiss()
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Full-screen top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f))
                            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), CircleShape)
                            .clickable {
                                if (selectionStartLine != null) exitSelectionMode() else onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sizeText = InAppFileViewer.formatSize(file.length())
                        val detail = when {
                            selectionStartLine != null && textContent != null -> {
                                val start = selectionStartLine!!.coerceIn(0, (textContent.lines.size - 1).coerceAtLeast(0))
                                val end = (start + InAppFileViewer.SELECTION_WINDOW_LINES).coerceAtMost(textContent.lines.size)
                                "Select mode • Lines ${start + 1}–$end of ${textContent.lines.size}"
                            }
                            isMarkdown && renderMarkdown && textContent != null ->
                                "Markdown preview • $sizeText"
                            textContent != null && textContent.truncated ->
                                "${textContent.lines.size} lines shown • $sizeText (truncated)"
                            textContent != null ->
                                "${textContent.lines.size} lines • $sizeText • Long-press to select"
                            else -> sizeText
                        }
                        Text(
                            text = if (hfUrl != null && selectionStartLine == null) "$repoId • $detail" else detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selectionStartLine != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isMarkdown && textContent != null) {
                        ViewerPillButton(
                            label = if (renderMarkdown) "Raw" else "Preview",
                            accentColor = MaterialTheme.colorScheme.primary,
                            filled = renderMarkdown,
                            compact = true,
                            onClick = {
                                selectionStartLine = null
                                enteredSelectFromMarkdown = false
                                renderMarkdown = !renderMarkdown
                            }
                        )
                    }
                    if (hfUrl != null) {
                        ViewerPillButton(
                            label = "HF Repo",
                            icon = AppIcons.Link,
                            accentColor = MaterialTheme.colorScheme.primary,
                            compact = true,
                            onClick = { RepositoryFileDownloads.openHuggingFaceRepo(context, repoId) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f), thickness = 0.7.dp)

                // Main content area — virtualized LazyColumn keeps opening instant; long-tap opens smooth multi-line selection.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.65f))
                ) {
                    when (val content = preview) {
                        InAppFileViewer.PreviewContent.Loading -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 2.5.dp)
                                Text(
                                    text = "Opening ${file.name}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        is InAppFileViewer.PreviewContent.Error -> {
                            Text(
                                text = content.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp)
                            )
                        }
                        is InAppFileViewer.PreviewContent.ImageContent -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = content.bitmap.asImageBitmap(),
                                    contentDescription = file.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(14.dp))
                                )
                            }
                        }
                        is InAppFileViewer.PreviewContent.TextContent -> {
                            val activeSelStart = selectionStartLine
                            if (content.lines.isEmpty()) {
                                Text(
                                    text = "(Empty file)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            } else if (isMarkdown && renderMarkdown && activeSelStart == null) {
                                val doc = remember(content.lines) {
                                    InAppFileViewer.splitMarkdownFrontMatter(content.lines.joinToString("\n"))
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (doc.frontMatter.isNotEmpty()) {
                                        MarkdownFrontMatterCard(
                                            entries = doc.frontMatter,
                                            onOpenUrl = { url -> openReleaseNotesUrl(context, url) }
                                        )
                                    }
                                    ReleaseNotesMarkdownView(
                                        rawMarkdown = doc.body.ifBlank { content.lines.joinToString("\n") },
                                        hazeState = hazeState
                                    )
                                    if (content.truncated) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                                            border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Preview limited to first ${content.lines.size} lines (${InAppFileViewer.formatSize(content.totalBytes)} total).",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(12.dp)
                                            )
                                        }
                                    }
                                }
                            } else if (activeSelStart != null) {
                                val start = activeSelStart.coerceIn(0, (content.lines.size - 1).coerceAtLeast(0))
                                val end = (start + InAppFileViewer.SELECTION_WINDOW_LINES).coerceAtMost(content.lines.size)
                                val sliceText = remember(content.lines, start, end) {
                                    content.lines.subList(start, end).joinToString("\n")
                                }
                                val vScroll = rememberScrollState()
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Long-press & drag to select",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (start > 0) {
                                            ViewerPillButton(
                                                label = "Prev",
                                                compact = true,
                                                onClick = { selectionStartLine = (start - InAppFileViewer.SELECTION_WINDOW_LINES).coerceAtLeast(0) }
                                            )
                                        }
                                        if (end < content.lines.size) {
                                            ViewerPillButton(
                                                label = "Next",
                                                compact = true,
                                                onClick = { selectionStartLine = end }
                                            )
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), thickness = 0.6.dp)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .verticalScroll(vScroll)
                                            .padding(horizontal = 14.dp, vertical = 12.dp)
                                    ) {
                                        SelectionContainer {
                                            Text(
                                                text = sliceText,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                                                    fontSize = if (mono) 13.sp else 14.sp,
                                                    lineHeight = if (mono) 20.sp else 22.sp
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            } else {
                                val gutterWidth = when {
                                    content.lines.size >= 10_000 -> 50.dp
                                    content.lines.size >= 1_000 -> 42.dp
                                    else -> 32.dp
                                }
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                ) {
                                    itemsIndexed(
                                        items = content.lines,
                                        key = { index, _ -> index }
                                    ) { index, line ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .combinedClickable(
                                                    onClick = {
                                                        if (line.isNotEmpty()) {
                                                            clipboard.setText(AnnotatedString(line))
                                                            Toast.makeText(context, "Copied line ${index + 1}", Toast.LENGTH_SHORT).show()
                                                        }
                                                    },
                                                    onLongClick = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        selectionStartLine = (index - 10).coerceAtLeast(0)
                                                    }
                                                )
                                                .padding(vertical = 1.5.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Text(
                                                text = (index + 1).toString(),
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                                modifier = Modifier.width(gutterWidth)
                                            )
                                            Text(
                                                text = line,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                                                    fontSize = if (mono) 12.5.sp else 13.5.sp,
                                                    lineHeight = if (mono) 18.sp else 20.sp
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    if (content.truncated) {
                                        item(key = "truncation_footer") {
                                            Spacer(Modifier.height(10.dp))
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                                                border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 4.dp, vertical = 6.dp)
                                            ) {
                                                Text(
                                                    text = "Preview limited to first ${content.lines.size} lines (${InAppFileViewer.formatSize(content.totalBytes)} total) for smooth scrolling. Tap \"Open with\" to inspect the full file.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(12.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f), thickness = 0.7.dp)

                // Uniform bottom action bar (all buttons same height and Aurora Glass pill styling)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (textContent != null && textContent.lines.isNotEmpty()) {
                        ViewerPillButton(
                            label = if (selectionStartLine != null) "Done" else "Select",
                            icon = if (selectionStartLine != null) AppIcons.Check else AppIcons.Description,
                            accentColor = if (selectionStartLine != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            filled = selectionStartLine != null,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (selectionStartLine != null) {
                                    exitSelectionMode()
                                } else {
                                    enteredSelectFromMarkdown = isMarkdown && renderMarkdown
                                    renderMarkdown = false
                                    selectionStartLine = listState.firstVisibleItemIndex
                                }
                            }
                        )
                        ViewerPillButton(
                            label = "Copy",
                            icon = AppIcons.Copy,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val copied = InAppFileViewer.buildCopyText(textContent.lines)
                                clipboard.setText(AnnotatedString(copied))
                                val note = if (textContent.truncated || copied.length >= 512 * 1024) {
                                    "Copied first ${InAppFileViewer.formatSize(copied.length.toLong())}"
                                } else {
                                    "Copied file text"
                                }
                                Toast.makeText(context, note, Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    ViewerPillButton(
                        label = "Open with",
                        icon = AppIcons.File,
                        modifier = Modifier.weight(1f),
                        onClick = { AttachmentViewerUtils.openFileInExternalViewer(context, file) }
                    )
                    if (selectionStartLine == null) {
                        ViewerPillButton(
                            label = "Close",
                            icon = AppIcons.Close,
                            accentColor = MaterialTheme.colorScheme.primary,
                            filled = true,
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MarkdownFrontMatterCard(
    entries: List<Pair<String, List<String>>>,
    onOpenUrl: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var expanded by remember(entries) { mutableStateOf(false) }
    val summaryParts = remember(entries) {
        buildList {
            entries.firstOrNull { it.first.equals("library_name", true) }?.second?.firstOrNull()?.let(::add)
            entries.firstOrNull { it.first.equals("license_name", true) || it.first.equals("license", true) }?.second?.firstOrNull()?.let(::add)
            val tagCount = entries.firstOrNull { it.first.equals("tags", true) }?.second?.size ?: 0
            if (tagCount > 0) add("$tagCount tags")
        }.joinToString(" · ")
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerHigh.copy(alpha = 0.50f),
        border = BorderStroke(0.8.dp, colors.primary.copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Model Card Metadata",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.primary
                )
                if (summaryParts.isNotBlank() && !expanded) {
                    Text(
                        text = summaryParts,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Icon(
                    imageVector = AppIcons.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
            androidx.compose.animation.AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(thickness = 0.6.dp, color = colors.outlineVariant.copy(alpha = 0.30f))
                    entries.forEach { (key, values) ->
                        val prettyKey = key.replace('_', ' ').replaceFirstChar { it.uppercase() }
                        val isTags = key.equals("tags", true)
                        val isBaseModels = key.equals("base_model", true)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = prettyKey,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.onSurfaceVariant
                            )
                            if (isTags || values.size > 1) {
                                androidx.compose.foundation.layout.FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    values.forEach { value ->
                                        val hfRepoUrl = if (isBaseModels && value.count { it == '/' } == 1 && !value.contains(' ')) {
                                            "https://huggingface.co/$value"
                                        } else null
                                        val url = hfRepoUrl ?: value.takeIf { com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.isSafeLinkUrl(it) }
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (url != null) colors.primary.copy(alpha = 0.14f) else colors.surfaceContainerHighest.copy(alpha = 0.55f),
                                            border = BorderStroke(0.6.dp, if (url != null) colors.primary.copy(alpha = 0.40f) else colors.outlineVariant.copy(alpha = 0.35f)),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .then(if (url != null) Modifier.clickable { onOpenUrl(url) } else Modifier)
                                        ) {
                                            Text(
                                                text = value,
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                                color = if (url != null) colors.primary else colors.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            } else {
                                val value = values.firstOrNull().orEmpty()
                                val isLink = com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.isSafeLinkUrl(value)
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        textDecoration = if (isLink) androidx.compose.ui.text.style.TextDecoration.Underline else null
                                    ),
                                    color = if (isLink) colors.primary else colors.onSurface,
                                    modifier = if (isLink) Modifier.clickable { onOpenUrl(value) } else Modifier
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerPillButton(
    label: String,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.onSurface,
    filled: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    val bgColor = if (filled) {
        accentColor.copy(alpha = 0.22f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
    }
    val borderColor = if (filled) {
        accentColor.copy(alpha = 0.52f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
    }
    Surface(
        modifier = modifier
            .height(if (compact) 34.dp else 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(0.9.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 10.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(if (compact) 14.dp else 16.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = if (compact) 12.sp else 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
