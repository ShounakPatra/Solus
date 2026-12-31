package com.shounak.localmeshai.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.utils.CodeSyntaxHighlighter
import com.shounak.localmeshai.utils.CodeSyntaxHighlighter.TokenKind
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.fluidReveal
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay

/** Builds a syntax-highlighted [AnnotatedString] with optional Find-in-Chat overlay. */
internal fun highlightCodeBlock(
    code: String,
    language: CodeSyntaxHighlighter.CodeLanguage,
    isDarkTheme: Boolean,
    findQuery: String = "",
    isFocusedMatch: Boolean = false
): AnnotatedString {
    val tokens = CodeSyntaxHighlighter.tokenize(code, language)
    val base = if (tokens.isEmpty()) {
        AnnotatedString(code)
    } else {
        buildAnnotatedString {
            append(code)
            tokens.forEach { token ->
                val start = token.start.coerceIn(0, code.length)
                val end = token.end.coerceIn(start, code.length)
                if (end <= start) return@forEach
                val style = spanStyleForToken(token.kind, isDarkTheme)
                addStyle(style, start, end)
            }
        }
    }
    return applyFindInChatHighlights(
        base = base,
        query = findQuery,
        isFocusedMessage = isFocusedMatch
    )
}

private fun spanStyleForToken(kind: TokenKind, isDark: Boolean): SpanStyle = when (kind) {
    TokenKind.Comment -> SpanStyle(
        color = if (isDark) Color(0xFF7C8CA4) else Color(0xFF64748B),
        fontStyle = FontStyle.Italic
    )
    TokenKind.StringLiteral -> SpanStyle(
        color = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    )
    TokenKind.Keyword -> SpanStyle(
        color = if (isDark) Color(0xFFC084FC) else Color(0xFF7C3AED),
        fontWeight = FontWeight.SemiBold
    )
    TokenKind.FunctionOrCommand -> SpanStyle(
        color = if (isDark) Color(0xFF38BDF8) else Color(0xFF0369A1),
        fontWeight = FontWeight.Medium
    )
    TokenKind.TypeOrTag -> SpanStyle(
        color = if (isDark) Color(0xFF2DD4BF) else Color(0xFF0F766E)
    )
    TokenKind.Number -> SpanStyle(
        color = if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309)
    )
    TokenKind.FlagOrVariable -> SpanStyle(
        color = if (isDark) Color(0xFFFB7185) else Color(0xFFBE123C)
    )
    TokenKind.OperatorOrMacro -> SpanStyle(
        color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
    )
    TokenKind.DiffAdded -> SpanStyle(
        color = if (isDark) Color(0xFF86EFAC) else Color(0xFF166534),
        background = if (isDark) Color(0xFF14532D).copy(alpha = 0.45f) else Color(0xFFDCFCE7)
    )
    TokenKind.DiffRemoved -> SpanStyle(
        color = if (isDark) Color(0xFFFCA5A5) else Color(0xFF991B1B),
        background = if (isDark) Color(0xFF7F1D1D).copy(alpha = 0.45f) else Color(0xFFFEE2E2)
    )
    TokenKind.DiffHeader -> SpanStyle(
        color = if (isDark) Color(0xFF67E8F9) else Color(0xFF0E7490),
        fontWeight = FontWeight.SemiBold
    )
}

/**
 * Shared Aurora Glass code block with automatic language identification,
 * syntax highlighting, horizontal scroll, copy feedback, and Find-in-Chat support.
 */
@Composable
fun SolusCodeBlock(
    code: String,
    language: String,
    context: Context,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }

    val resolved = remember(language, code) {
        CodeSyntaxHighlighter.resolve(language, code)
    }
    val accentColor = remember(resolved.language) {
        Color(resolved.language.accentArgb)
    }
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val findHighlight = LocalFindInChatHighlight.current
    val currentMessageId = LocalCurrentBubbleMessageId.current
    val isFocusedMatch = findHighlight.query.isNotBlank() &&
        currentMessageId.isNotEmpty() &&
        findHighlight.focusedMessageId == currentMessageId

    val highlightedText = remember(code, resolved.language, isDarkTheme, findHighlight.query, isFocusedMatch) {
        highlightCodeBlock(
            code = code,
            language = resolved.language,
            isDarkTheme = isDarkTheme,
            findQuery = findHighlight.query,
            isFocusedMatch = isFocusedMatch
        )
    }

    val codeTint = MaterialTheme.colorScheme.surfaceContainerLowest
    Box(
        modifier = modifier
            .fillMaxWidth()
            .fluidReveal(initialScale = 0.96f, initialYOffset = 8.dp)
            .glassEffect(hazeState = hazeState, shape = RoundedCornerShape(12.dp), blurRadius = 10.dp, tintColor = codeTint)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Text(
                        text = resolved.displayLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LiquidGlassButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("code", code))
                        copied = true
                    },
                    hazeState = hazeState,
                    modifier = Modifier.height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    if (copied) {
                        Text(
                            "Copied!",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            AppIcons.Copy,
                            contentDescription = "Copy code",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(
                    text = highlightedText,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = TextUnit(11.5f, TextUnitType.Sp),
                        lineHeight = TextUnit(18f, TextUnitType.Sp)
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    softWrap = false
                )
            }
        }
    }
}
