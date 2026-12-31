@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shounak.localmeshai.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser
import com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.Block
import com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.InlineSpan
import com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.MediaItem
import com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.TableAlign
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

private object ReleaseNotesImageCache {
    private const val MAX_CACHE_BYTES = 16 * 1024 * 1024
    private const val MAX_DOWNLOAD_BYTES = 5 * 1024 * 1024
    private const val MAX_DIMENSION_PX = 1600

    private val cache = object : LruCache<String, ImageBitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width.toLong() * value.height.toLong() * 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    suspend fun load(url: String): ImageBitmap? {
        if (!ReleaseNotesMarkdownParser.isSafeImageUrl(url)) return null
        if (ReleaseNotesMarkdownParser.isSvgUrl(url)) return null
        synchronized(cache) { cache.get(url) }?.let { return it }

        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Solus-Android-App")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    if (resp.request.url.scheme != "https") return@withContext null
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("svg") || (contentType.isNotBlank() && !contentType.startsWith("image/"))) {
                        return@withContext null
                    }
                    val bytes = resp.body.byteStream().use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_DOWNLOAD_BYTES) return@withContext null
                            out.write(buf, 0, read)
                        }
                        out.toByteArray()
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                    var sample = 1
                    while (bounds.outWidth / sample > MAX_DIMENSION_PX || bounds.outHeight / sample > MAX_DIMENSION_PX) {
                        sample *= 2
                    }
                    val decoded = BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    ) ?: return@withContext null
                    decoded.asImageBitmap().also { bmp ->
                        synchronized(cache) { cache.put(url, bmp) }
                    }
                }
            } catch (_: Throwable) {
                null
            }
        }
    }
}

internal fun openReleaseNotesUrl(context: Context, url: String) {
    if (!ReleaseNotesMarkdownParser.isSafeLinkUrl(url)) return
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    } catch (_: Throwable) {
        Toast.makeText(context, "No browser found to open link", Toast.LENGTH_SHORT).show()
    }
}

/** Shared inline Markdown formatter usable by ChatScreen, ImageGenScreen, and dialogs. */
internal fun formatInlineMarkdown(
    raw: String,
    primaryColor: Color,
    defaultColor: Color,
    onOpenUrl: (String) -> Unit
): AnnotatedString {
    val spans = ReleaseNotesMarkdownParser.parseInline(raw)
    return buildInlineAnnotatedString(spans, primaryColor, defaultColor, onOpenUrl)
}

@Composable
internal fun ReleaseNotesMarkdownView(
    rawMarkdown: String,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {
    val blocks = remember(rawMarkdown) { ReleaseNotesMarkdownParser.parse(rawMarkdown) }
    val context = LocalContext.current
    var previewImage by remember { mutableStateOf<Pair<ImageBitmap, String>?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        blocks.forEach { block ->
            RenderReleaseNotesBlock(
                block = block,
                hazeState = hazeState,
                onOpenUrl = { url -> openReleaseNotesUrl(context, url) },
                onPreviewImage = { bmp, alt -> previewImage = bmp to alt }
            )
        }
    }

    previewImage?.let { (bmp, alt) ->
        SolusDialog(
            onDismissRequest = { previewImage = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .clip(RoundedCornerShape(22.dp))
                    .let { mod ->
                        if (hazeState != null) {
                            mod.glassEffect(
                                hazeState = hazeState,
                                shape = RoundedCornerShape(22.dp),
                                blurRadius = 24.dp,
                                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                                borderAlpha = 0.45f
                            )
                        } else {
                            mod.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(22.dp))
                        }
                    }
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = alt.ifBlank { "Image preview" },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidGlassButton(
                            onClick = { previewImage = null },
                            hazeState = hazeState ?: remember { HazeState() },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.size(34.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(AppIcons.Close, contentDescription = "Close preview", modifier = Modifier.size(16.dp))
                        }
                    }
                    Image(
                        bitmap = bmp,
                        contentDescription = alt.ifBlank { "Release image" },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderReleaseNotesBlock(
    block: Block,
    hazeState: HazeState?,
    onOpenUrl: (String) -> Unit,
    onPreviewImage: (ImageBitmap, String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    when (block) {
        is Block.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold, lineHeight = 29.sp)
                2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, lineHeight = 23.sp)
                3 -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
                else -> MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            }
            val color = if (block.level <= 2) colors.onSurface else colors.primary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = when (block.level) { 1 -> 4.dp; 2 -> 10.dp; else -> 4.dp }),
                horizontalAlignment = if (block.centered) Alignment.CenterHorizontally else Alignment.Start
            ) {
                Text(
                    text = buildInlineAnnotatedString(block.spans, colors.primary, color, onOpenUrl),
                    style = style,
                    color = color,
                    textAlign = if (block.centered) TextAlign.Center else TextAlign.Start
                )
                if (block.level == 2) {
                    Spacer(modifier = Modifier.height(5.dp))
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = colors.primary.copy(alpha = 0.25f)
                    )
                }
            }
        }

        is Block.Paragraph -> {
            Text(
                text = buildInlineAnnotatedString(block.spans, colors.primary, colors.onSurfaceVariant, onOpenUrl),
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                textAlign = if (block.centered) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.fillMaxWidth()
            )
        }

        is Block.ListItem -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (block.indent * 14).dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    block.checked != null -> {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (block.checked) colors.primary.copy(alpha = 0.22f) else Color.Transparent,
                            border = BorderStroke(1.dp, if (block.checked) colors.primary else colors.outline.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .padding(top = 3.dp)
                                .size(15.dp)
                        ) {
                            if (block.checked) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        AppIcons.Check,
                                        contentDescription = "Checked",
                                        tint = colors.primary,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }
                        }
                    }
                    block.orderedIndex != null -> {
                        Text(
                            text = "${block.orderedIndex}.",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.primary,
                            modifier = Modifier.padding(top = 1.dp)
                        )
                    }
                    else -> {
                        Text(
                            text = if (block.indent == 0) "•" else "◦",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.primary,
                            modifier = Modifier.padding(top = 1.dp)
                        )
                    }
                }
                Text(
                    text = buildInlineAnnotatedString(block.spans, colors.primary, colors.onSurfaceVariant, onOpenUrl),
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        is Block.BlockQuote -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.primary.copy(alpha = 0.08f))
                    .border(1.dp, colors.primary.copy(alpha = 0.20f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .heightIn(min = 20.dp)
                        .background(colors.primary.copy(alpha = 0.78f), RoundedCornerShape(2.dp))
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    block.blocks.forEach { inner ->
                        RenderReleaseNotesBlock(inner, hazeState, onOpenUrl, onPreviewImage)
                    }
                }
            }
        }

        is Block.Details -> {
            var expanded by remember(block.summary, block.defaultOpen) { mutableStateOf(block.defaultOpen) }
            val chevronRotation by animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                animationSpec = tween(220),
                label = "md_details_chevron"
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceContainerHigh.copy(alpha = 0.42f))
                    .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.42f), RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = buildInlineAnnotatedString(block.summary, colors.primary, colors.onSurface, onOpenUrl),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        AppIcons.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = colors.primary,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(chevronRotation)
                    )
                }
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(expandFrom = Alignment.Top, animationSpec = tween(220)) + fadeIn(tween(180)),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top, animationSpec = tween(180)) + fadeOut(tween(140))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clipToBounds()
                    ) {
                        HorizontalDivider(thickness = 0.7.dp, color = colors.outlineVariant.copy(alpha = 0.30f))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            block.blocks.forEach { inner ->
                                RenderReleaseNotesBlock(inner, hazeState, onOpenUrl, onPreviewImage)
                            }
                        }
                    }
                }
            }
        }

        is Block.CodeBlock -> {
            @Suppress("DEPRECATION")
            val clipboard = LocalClipboardManager.current
            var copied by remember { mutableStateOf(false) }
            LaunchedEffect(copied) {
                if (copied) {
                    delay(1600L)
                    copied = false
                }
            }
            val resolved = remember(block.language, block.code) {
                com.shounak.localmeshai.utils.CodeSyntaxHighlighter.resolve(block.language, block.code)
            }
            val accentColor = remember(resolved.language) { Color(resolved.language.accentArgb) }
            val highlighted = remember(block.code, resolved.language) {
                highlightCodeBlock(
                    code = block.code,
                    language = resolved.language,
                    isDarkTheme = true
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.38f))
                    .border(1.dp, colors.outlineVariant.copy(alpha = 0.42f), RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(accentColor)
                        )
                        Text(
                            text = resolved.displayLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.primary
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                clipboard.setText(AnnotatedString(block.code))
                                copied = true
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            if (copied) AppIcons.Check else AppIcons.Copy,
                            contentDescription = "Copy code",
                            tint = if (copied) colors.primary else colors.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (copied) colors.primary else colors.onSurfaceVariant
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = highlighted,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 16.5.sp
                        ),
                        color = colors.onSurface,
                        softWrap = false
                    )
                }
            }
        }

        is Block.Table -> {
            val colCount = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0)
            if (colCount > 0) {
                val colWidths: List<Dp> = remember(block) {
                    List(colCount) { c ->
                        val headerLen = block.headers.getOrNull(c)?.sumOf { it.text.length } ?: 0
                        val maxRowLen = block.rows.maxOfOrNull { row ->
                            row.getOrNull(c)?.sumOf { it.text.length } ?: 0
                        } ?: 0
                        val maxLen = maxOf(headerLen, maxRowLen)
                        (maxLen * 7.4f + 22f).coerceIn(88f, 210f).dp
                    }
                }
                val totalWidth = remember(colWidths) {
                    colWidths.fold(0.dp) { acc, w -> acc + w } + (colCount - 1).coerceAtLeast(0).dp
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceContainerHighest.copy(alpha = 0.28f))
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .horizontalScroll(rememberScrollState())
                ) {
                    Column(modifier = Modifier.width(totalWidth)) {
                        if (block.headers.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .width(totalWidth)
                                    .height(IntrinsicSize.Min)
                                    .background(colors.primary.copy(alpha = 0.16f))
                            ) {
                                for (c in 0 until colCount) {
                                    val cell = block.headers.getOrNull(c).orEmpty()
                                    val align = when (block.alignments.getOrNull(c)) {
                                        TableAlign.CENTER -> TextAlign.Center
                                        TableAlign.RIGHT -> TextAlign.End
                                        else -> TextAlign.Start
                                    }
                                    Text(
                                        text = buildInlineAnnotatedString(cell, colors.primary, colors.onSurface, onOpenUrl),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.5.sp),
                                        textAlign = align,
                                        modifier = Modifier
                                            .width(colWidths[c])
                                            .padding(horizontal = 10.dp, vertical = 9.dp)
                                    )
                                    if (c < colCount - 1) {
                                        Box(
                                            modifier = Modifier
                                                .width(0.6.dp)
                                                .fillMaxHeight()
                                                .background(colors.outlineVariant.copy(alpha = 0.28f))
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = colors.primary.copy(alpha = 0.30f),
                                modifier = Modifier.width(totalWidth)
                            )
                        }
                        block.rows.forEachIndexed { rIdx, row ->
                            Row(
                                modifier = Modifier
                                    .width(totalWidth)
                                    .height(IntrinsicSize.Min)
                                    .background(if (rIdx % 2 == 1) Color.White.copy(alpha = 0.035f) else Color.Transparent)
                            ) {
                                for (c in 0 until colCount) {
                                    val cell = row.getOrNull(c).orEmpty()
                                    val align = when (block.alignments.getOrNull(c)) {
                                        TableAlign.CENTER -> TextAlign.Center
                                        TableAlign.RIGHT -> TextAlign.End
                                        else -> TextAlign.Start
                                    }
                                    Text(
                                        text = buildInlineAnnotatedString(cell, colors.primary, colors.onSurfaceVariant, onOpenUrl),
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 16.sp),
                                        textAlign = align,
                                        modifier = Modifier
                                            .width(colWidths[c])
                                            .padding(horizontal = 10.dp, vertical = 8.dp)
                                    )
                                    if (c < colCount - 1) {
                                        Box(
                                            modifier = Modifier
                                                .width(0.6.dp)
                                                .fillMaxHeight()
                                                .background(colors.outlineVariant.copy(alpha = 0.22f))
                                        )
                                    }
                                }
                            }
                            if (rIdx < block.rows.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.6.dp,
                                    color = colors.outlineVariant.copy(alpha = 0.28f),
                                    modifier = Modifier.width(totalWidth)
                                )
                            }
                        }
                    }
                }
            }
        }

        is Block.MediaRow -> {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(
                    6.dp,
                    if (block.centered) Alignment.CenterHorizontally else Alignment.Start
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                block.items.forEach { item ->
                    RenderMediaItem(item, onOpenUrl, onPreviewImage)
                }
            }
        }

        is Block.ImageBlock -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = if (block.centered) Alignment.CenterHorizontally else Alignment.Start
            ) {
                RemoteReleaseImage(
                    imageUrl = block.imageUrl,
                    alt = block.alt,
                    linkUrl = block.linkUrl,
                    onOpenUrl = onOpenUrl,
                    onPreviewImage = onPreviewImage
                )
            }
        }

        Block.Divider -> {
            HorizontalDivider(
                thickness = 1.dp,
                color = colors.outlineVariant.copy(alpha = 0.36f),
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun RenderMediaItem(
    item: MediaItem,
    onOpenUrl: (String) -> Unit,
    onPreviewImage: (ImageBitmap, String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    when {
        item.badge != null -> {
            val badge = item.badge
            val badgeColor = parseHexColorOrNull(badge.colorHex) ?: colors.primary
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(badgeColor.copy(alpha = 0.16f))
                    .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                    .then(
                        if (item.linkUrl != null) Modifier.clickable { onOpenUrl(item.linkUrl) }
                        else Modifier
                    )
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (badge.label.isNotBlank()) {
                    Text(
                        text = badge.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.onSurfaceVariant
                    )
                }
                if (badge.message.isNotBlank()) {
                    Text(
                        text = badge.message,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        color = badgeColor
                    )
                }
            }
        }

        item.isSvg -> {
            val label = item.alt.ifBlank { item.linkUrl?.substringAfterLast('/') ?: "View badge" }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.primary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.42f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .then(
                        if (item.linkUrl != null) Modifier.clickable { onOpenUrl(item.linkUrl) }
                        else Modifier
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (item.linkUrl?.endsWith(".apk", ignoreCase = true) == true) AppIcons.Download else AppIcons.Link,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        else -> {
            RemoteReleaseImage(
                imageUrl = item.imageUrl,
                alt = item.alt,
                linkUrl = item.linkUrl,
                onOpenUrl = onOpenUrl,
                onPreviewImage = onPreviewImage
            )
        }
    }
}

@Composable
private fun RemoteReleaseImage(
    imageUrl: String,
    alt: String,
    linkUrl: String?,
    onOpenUrl: (String) -> Unit,
    onPreviewImage: (ImageBitmap, String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var bitmap by remember(imageUrl) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(imageUrl) { mutableStateOf(false) }

    LaunchedEffect(imageUrl) {
        failed = false
        val loaded = ReleaseNotesImageCache.load(imageUrl)
        if (loaded != null) {
            bitmap = loaded
        } else {
            failed = true
        }
    }

    val shape = RoundedCornerShape(14.dp)
    val currentBmp = bitmap
    when {
        currentBmp != null -> {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    bitmap = currentBmp,
                    contentDescription = alt.ifBlank { "Release image" },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(shape)
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.40f), shape)
                        .clickable {
                            if (linkUrl != null) onOpenUrl(linkUrl)
                            else onPreviewImage(currentBmp, alt)
                        }
                )
                if (alt.isNotBlank()) {
                    Text(
                        text = alt,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        !failed -> {
            Surface(
                shape = shape,
                color = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.30f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
                    Text(
                        text = alt.ifBlank { "Loading image…" },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        else -> {
            if (alt.isNotBlank() || linkUrl != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceContainerHighest.copy(alpha = 0.25f),
                    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.30f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .then(if (linkUrl != null) Modifier.clickable { onOpenUrl(linkUrl) } else Modifier)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(AppIcons.Image, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(
                            text = alt.ifBlank { "Open image" },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (linkUrl != null) colors.primary else colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun parseHexColorOrNull(raw: String?): Color? {
    val clean = raw?.trim()?.removePrefix("#") ?: return null
    val expanded = when (clean.length) {
        3 -> clean.map { "$it$it" }.joinToString("")
        6 -> clean
        else -> return null
    }
    return try {
        Color(android.graphics.Color.parseColor("#$expanded"))
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun buildInlineAnnotatedString(
    spans: List<InlineSpan>,
    primaryColor: Color,
    defaultColor: Color,
    onOpenUrl: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    spans.forEach { span ->
        val style = SpanStyle(
            color = when {
                span.linkUrl != null -> primaryColor
                span.code -> primaryColor.copy(alpha = 0.95f)
                else -> defaultColor
            },
            fontWeight = if (span.bold) FontWeight.Bold else null,
            fontStyle = if (span.italic) FontStyle.Italic else null,
            fontFamily = if (span.code) FontFamily.Monospace else null,
            fontSize = when {
                span.subscript -> 11.sp
                span.code -> 11.5.sp
                else -> androidx.compose.ui.unit.TextUnit.Unspecified
            },
            textDecoration = when {
                span.strikethrough && span.linkUrl != null -> TextDecoration.combine(
                    listOf(TextDecoration.LineThrough, TextDecoration.Underline)
                )
                span.strikethrough -> TextDecoration.LineThrough
                span.linkUrl != null -> TextDecoration.Underline
                else -> null
            },
            background = if (span.code) primaryColor.copy(alpha = 0.11f) else Color.Unspecified
        )
        val url = span.linkUrl
        if (url != null) {
            withLink(
                LinkAnnotation.Clickable(
                    tag = url,
                    styles = TextLinkStyles(style = style),
                    linkInteractionListener = { onOpenUrl(url) }
                )
            ) {
                append(span.text)
            }
        } else {
            withStyle(style) {
                append(span.text)
            }
        }
    }
}
