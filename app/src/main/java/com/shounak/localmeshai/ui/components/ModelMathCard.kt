package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import com.shounak.localmeshai.utils.ModelAnswerFormatter
import com.shounak.localmeshai.utils.ModelAnswerListPart
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState

/**
 * Shows formulas in a draggable horizontal viewport. Common arithmetic uses
 * selectable native text; advanced structures retain native LaTeX rendering
 * and expose a dedicated copy action with the same readable result.
 *
 * The copy button uses [LiquidGlassButton] with the same circular glass style
 * as [MessageToolButton] in ChatScreen to keep the UI consistent.
 */
@Suppress("DEPRECATION")
@Composable
fun ModelMathCard(
    latex: String,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val normalizedLatex = remember(latex) { ModelAnswerFormatter.prepareLatexForRenderer(latex) }
    val readableText = remember(normalizedLatex) { ModelAnswerFormatter.formatMath(normalizedLatex) }
    val usesNativeRenderer = remember(normalizedLatex) {
        ModelAnswerFormatter.requiresNativeMathRenderer(normalizedLatex)
    }
    val clipboardManager = LocalClipboardManager.current
    val scrollState = rememberScrollState()
    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = readableText }
            .glassEffect(
                hazeState = hazeState,
                shape = shape,
                blurRadius = 10.dp,
                tintColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                borderAlpha = 0.28f
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // ── Copy button row ────────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp, top = 4.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                // Same circular glass style as MessageToolButton in ChatScreen:
                // size(34dp), RoundedCornerShape(17dp), tintColor alpha 0.18f, icon 16dp
                LiquidGlassButton(
                    onClick = { clipboardManager.setText(AnnotatedString(readableText)) },
                    hazeState = hazeState,
                    modifier = Modifier.size(34.dp),
                    shape = RoundedCornerShape(17.dp),
                    tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Copy,
                        contentDescription = "Copy equation",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // ── Math content ───────────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .padding(start = 14.dp, end = 18.dp, bottom = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                SelectionContainer {
                    if (usesNativeRenderer) {
                        Latex(
                            latex = normalizedLatex,
                            config = LatexConfig(fontSize = 19.sp, theme = LatexTheme.auto())
                        )
                    } else {
                        androidx.compose.material3.Text(
                            text = readableText,
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/**
 * Keeps a Markdown bullet, inline formula, and explanation in the same flow.
 * This prevents `- \(\frac...\)` from becoming a lone dash followed by a
 * full-width formula card.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineMathListItem(
    parts: List<ModelAnswerListPart>,
    color: Color,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.layout.Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top
    ) {
        androidx.compose.material3.Text(
            text = "•",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            color = color
        )
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            parts.forEach { part ->
                when (part) {
                    is ModelAnswerListPart.Text -> if (part.text.isNotBlank()) {
                        val formatted = remember(part.text, linkColor, context) {
                            formatMarkdownSegmentWithOffsetMap(
                                source = part.text,
                                linkColor = linkColor,
                                onOpenUrl = { url -> openReleaseNotesUrl(context, url) }
                            ).annotatedString
                        }
                        androidx.compose.material3.Text(
                            text = formatted,
                            style = MaterialTheme.typography.bodyLarge,
                            color = color
                        )
                    }
                    is ModelAnswerListPart.Math -> {
                        val preparedLatex = remember(part.latex) {
                            ModelAnswerFormatter.prepareLatexForRenderer(part.latex)
                        }
                        val readableFallback = remember(part.latex) {
                            ModelAnswerFormatter.formatMath(part.latex)
                        }
                        if (preparedLatex.isNotBlank()) {
                            Latex(
                                latex = preparedLatex,
                                config = LatexConfig(fontSize = 18.sp, theme = LatexTheme.auto())
                            )
                        } else if (readableFallback.isNotBlank()) {
                            androidx.compose.material3.Text(
                                text = readableFallback,
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = FontFamily.Monospace,
                                color = color
                            )
                        }
                    }
                    is ModelAnswerListPart.Code -> {
                        androidx.compose.material3.Text(
                            text = part.code,
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            color = color
                        )
                    }
                }
            }
        }
    }
}

/**
 * Renders a parsed GitHub-Flavored Markdown table inside an Aurora Glass horizontally
 * scrollable card, using [HighlightedMessageText] in every cell so bold, italic, code,
 * links, and inline math/subscripts all render consistently.
 */
@Composable
fun ModelMarkdownTable(
    table: com.shounak.localmeshai.utils.ModelAnswerSegment.Table,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    val scrollState = rememberScrollState()
    val columnCount = table.headers.size.coerceAtLeast(1)
    fun widthForColumn(colIdx: Int): androidx.compose.ui.unit.Dp = when {
        columnCount <= 2 -> 175.dp
        colIdx == 0 -> 136.dp
        else -> 196.dp
    }
    val dividerColor = colors.outlineVariant.copy(alpha = 0.42f)
    val headerBg = colors.primary.copy(alpha = 0.16f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = shape,
                blurRadius = 14.dp,
                tintColor = colors.surfaceContainerLow,
                borderAlpha = 0.34f
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
        ) {
            // Header row
            androidx.compose.foundation.layout.Row(
                modifier = Modifier
                    .background(headerBg)
                    .padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                table.headers.forEachIndexed { colIdx, header ->
                    val align = when (table.alignments.getOrNull(colIdx)) {
                        com.shounak.localmeshai.utils.TableAlignment.Center -> androidx.compose.ui.text.style.TextAlign.Center
                        com.shounak.localmeshai.utils.TableAlignment.Right -> androidx.compose.ui.text.style.TextAlign.End
                        else -> androidx.compose.ui.text.style.TextAlign.Start
                    }
                    val formattedHeader = remember(header, colors.primary, context) {
                        formatMarkdownSegmentWithOffsetMap(
                            source = header,
                            linkColor = colors.primary,
                            onOpenUrl = { url -> openReleaseNotesUrl(context, url) }
                        ).annotatedString
                    }
                    androidx.compose.material3.Text(
                        text = formattedHeader,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        textAlign = align,
                        modifier = Modifier
                            .width(widthForColumn(colIdx))
                            .padding(horizontal = 12.dp)
                    )
                }
            }
            androidx.compose.material3.HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

            // Body rows
            table.rows.forEachIndexed { rowIdx, row ->
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier
                        .background(
                            if (rowIdx % 2 == 1) colors.surfaceContainerHigh.copy(alpha = 0.22f)
                            else Color.Transparent
                        )
                        .padding(vertical = 9.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    for (colIdx in 0 until columnCount) {
                        val cell = row.getOrElse(colIdx) { "" }
                        val align = when (table.alignments.getOrNull(colIdx)) {
                            com.shounak.localmeshai.utils.TableAlignment.Center -> androidx.compose.ui.text.style.TextAlign.Center
                            com.shounak.localmeshai.utils.TableAlignment.Right -> androidx.compose.ui.text.style.TextAlign.End
                            else -> androidx.compose.ui.text.style.TextAlign.Start
                        }
                        val formattedCell = remember(cell, colors.primary, context) {
                            formatMarkdownSegmentWithOffsetMap(
                                source = cell,
                                linkColor = colors.primary,
                                onOpenUrl = { url -> openReleaseNotesUrl(context, url) }
                            ).annotatedString
                        }
                        androidx.compose.material3.Text(
                            text = formattedCell,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                            textAlign = align,
                            modifier = Modifier
                                .width(widthForColumn(colIdx))
                                .padding(horizontal = 12.dp)
                        )
                    }
                }
                if (rowIdx < table.rows.lastIndex) {
                    androidx.compose.material3.HorizontalDivider(
                        color = dividerColor.copy(alpha = 0.55f),
                        thickness = 0.5.dp
                    )
                }
            }
        }
    }
}
