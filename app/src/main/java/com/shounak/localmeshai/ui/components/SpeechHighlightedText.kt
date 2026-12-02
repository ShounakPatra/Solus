package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import com.shounak.localmeshai.ai.tts.SpeechHighlightState
import com.shounak.localmeshai.features.LocalWorkspaceVisuals
import com.shounak.localmeshai.utils.ModelAnswerSegment

internal data class FormattedSegmentWithMap(
    val annotatedString: AnnotatedString,
    val rawToAnnotatedOffsets: IntArray
)

private val AURORA_CYAN = Color(0xFF38BDF8)

/**
 * Computes `[start, end)` character offsets within [displayText] for each [ModelAnswerSegment]
 * so sample-exact [SpeechHighlightState] offsets map directly onto rendered segments.
 */
fun computeSegmentRangesInDisplayText(
    displayText: String,
    segments: List<ModelAnswerSegment>
): List<IntRange> {
    if (displayText.isEmpty() || segments.isEmpty()) return List(segments.size) { IntRange.EMPTY }
    val ranges = ArrayList<IntRange>(segments.size)
    var cursor = 0
    for (segIdx in segments.indices) {
        val segment = segments[segIdx]
        when (segment) {
            is ModelAnswerSegment.Text -> {
                val trimmed = segment.text.trim('\n')
                if (trimmed.isEmpty()) {
                    ranges.add(IntRange.EMPTY)
                } else {
                    val found = displayText.indexOf(trimmed, startIndex = cursor)
                    if (found >= 0) {
                        val end = (found + trimmed.length).coerceAtMost(displayText.length)
                        ranges.add(found until end)
                        cursor = end
                    } else {
                        val approxStart = findApproximateStart(displayText, trimmed, cursor)
                        val nextBoundary = findNextStructuralBoundary(
                            displayText = displayText,
                            segments = segments,
                            nextIndex = segIdx + 1,
                            searchFrom = approxStart
                        )
                        val approxEnd = findApproximateEnd(
                            displayText = displayText,
                            trimmed = trimmed,
                            approxStart = approxStart,
                            nextBoundary = nextBoundary,
                            isLastSegment = segIdx == segments.lastIndex
                        )
                        ranges.add(approxStart until approxEnd)
                        cursor = approxEnd
                    }
                }
            }
            is ModelAnswerSegment.Code -> {
                val fenceEnd = displayText.indexOf("```", startIndex = cursor)
                if (fenceEnd >= 0) {
                    val close = displayText.indexOf("```", startIndex = fenceEnd + 3)
                    if (close >= 0) cursor = close + 3
                }
                ranges.add(IntRange.EMPTY)
            }
            is ModelAnswerSegment.DisplayMath -> {
                val mathStart = displayText.indexOf("$$", startIndex = cursor)
                if (mathStart >= 0) {
                    val close = displayText.indexOf("$$", startIndex = mathStart + 2)
                    if (close >= 0) cursor = close + 2
                }
                ranges.add(IntRange.EMPTY)
            }
            is ModelAnswerSegment.InlineMathListItem -> {
                val nl = displayText.indexOf('\n', startIndex = cursor)
                cursor = if (nl >= 0) nl + 1 else displayText.length
                ranges.add(IntRange.EMPTY)
            }
        }
    }
    return ranges
}

/**
 * Parses Markdown styling (`***bold italic***`, `**bold**`, `*italic*`, `_italic_`, `` `code` ``,
 * `[links](url)`) while recording exact character-level offsets from raw Markdown to the
 * rendered [AnnotatedString].
 */
internal fun formatMarkdownSegmentWithOffsetMap(
    source: String,
    linkColor: Color
): FormattedSegmentWithMap {
    val map = IntArray(source.length + 1)
    if (source.isEmpty()) {
        return FormattedSegmentWithMap(AnnotatedString(""), map)
    }

    val builder = AnnotatedString.Builder(source.length)
    var outLen = 0

    fun emitChar(srcIdx: Int, ch: Char) {
        map[srcIdx] = outLen
        builder.append(ch)
        outLen++
    }

    fun skipRange(from: Int, until: Int) {
        for (k in from until until) {
            map[k] = outLen
        }
    }

    var i = 0
    val n = source.length
    while (i < n) {
        val ch = source[i]

        // Inline code: `...`
        if (ch == '`') {
            val end = source.indexOf('`', startIndex = i + 1)
            if (end > i) {
                val contentStart = i + 1
                val content = source.substring(contentStart, end)
                if (content.isBlank()) {
                    emitChar(i, '`')
                    for (k in contentStart until end) emitChar(k, source[k])
                    emitChar(end, '`')
                } else {
                    map[i] = outLen
                    val annStart = outLen
                    for (k in contentStart until end) {
                        emitChar(k, source[k])
                    }
                    val annEnd = outLen
                    map[end] = outLen
                    builder.addStyle(
                        SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
                        annStart,
                        annEnd
                    )
                }
                i = end + 1
                continue
            }
        }

        // Markdown link: [anchor](url)
        if (ch == '[') {
            val closeBracket = findClosingCharOnLine(source, i + 1, ']')
            if (closeBracket > i && closeBracket + 1 < n && source[closeBracket + 1] == '(') {
                val closeParen = findClosingCharOnLine(source, closeBracket + 2, ')')
                if (closeParen > closeBracket + 1) {
                    map[i] = outLen
                    val annStart = outLen
                    var k = i + 1
                    while (k < closeBracket) {
                        emitChar(k, source[k])
                        k++
                    }
                    val annEnd = outLen
                    skipRange(closeBracket, closeParen + 1)
                    if (annEnd > annStart) {
                        builder.addStyle(
                            SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline
                            ),
                            annStart,
                            annEnd
                        )
                    }
                    i = closeParen + 1
                    continue
                }
            }
        }

        // Bold / Italic emphasis: ***, **, *, _
        if (ch == '*' || (ch == '_' && isUnderscoreEmphasisEdge(source, i))) {
            val marker = when {
                ch == '*' && source.startsWith("***", i) -> "***"
                ch == '*' && source.startsWith("**", i) -> "**"
                ch == '*' -> "*"
                else -> "_"
            }
            val contentStart = i + marker.length
            val end = source.indexOf(marker, startIndex = contentStart)
            if (end > contentStart &&
                !source.substring(contentStart, end).contains('\n') &&
                (marker != "_" || isUnderscoreEmphasisEdge(source, end))
            ) {
                skipRange(i, contentStart)
                val annStart = outLen
                var k = contentStart
                while (k < end) {
                    emitChar(k, source[k])
                    k++
                }
                val annEnd = outLen
                skipRange(end, end + marker.length)
                if (annEnd > annStart) {
                    val style = when (marker) {
                        "***" -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                        "**" -> SpanStyle(fontWeight = FontWeight.Bold)
                        else -> SpanStyle(fontStyle = FontStyle.Italic)
                    }
                    builder.addStyle(style, annStart, annEnd)
                }
                i = end + marker.length
                continue
            }
        }

        emitChar(i, ch)
        i++
    }
    map[n] = outLen

    return FormattedSegmentWithMap(
        annotatedString = builder.toAnnotatedString(),
        rawToAnnotatedOffsets = map
    )
}

internal fun applyAuroraSpeechHighlight(
    formatted: FormattedSegmentWithMap,
    segmentRangeInDisplayText: IntRange,
    highlightState: SpeechHighlightState?,
    reduceMotion: Boolean
): AnnotatedString {
    val base = formatted.annotatedString
    if (highlightState == null || segmentRangeInDisplayText.isEmpty() || base.text.isEmpty()) {
        return base
    }
    val segStart = segmentRangeInDisplayText.first
    val segEnd = segmentRangeInDisplayText.last + 1
    val segLen = segEnd - segStart
    val offsets = formatted.rawToAnnotatedOffsets
    val maxMapIdx = offsets.size - 1

    val sentRange = highlightState.activeSentenceRange
    val hasSentenceOverlap = !sentRange.isEmpty() &&
        sentRange.last >= segStart &&
        sentRange.first < segEnd

    val wStart = highlightState.activeWordStart
    val wEnd = highlightState.activeWordEnd
    val hasWordOverlap = wEnd > wStart && wEnd > segStart && wStart < segEnd

    if (!hasSentenceOverlap && !hasWordOverlap) {
        return base
    }

    return buildAnnotatedString {
        append(base)
        if (hasSentenceOverlap) {
            val localSentStart = (sentRange.first - segStart).coerceIn(0, minOf(segLen, maxMapIdx))
            val localSentEnd = ((sentRange.last + 1) - segStart).coerceIn(localSentStart, minOf(segLen, maxMapIdx))
            val annSentStart = offsets[localSentStart].coerceIn(0, base.length)
            val annSentEnd = offsets[localSentEnd].coerceIn(annSentStart, base.length)
            if (annSentEnd > annSentStart) {
                addStyle(
                    style = SpanStyle(background = AURORA_CYAN.copy(alpha = 0.08f)),
                    start = annSentStart,
                    end = annSentEnd
                )
            }
        }
        if (hasWordOverlap) {
            val localWordStart = (wStart - segStart).coerceIn(0, minOf(segLen, maxMapIdx))
            val localWordEnd = (wEnd - segStart).coerceIn(localWordStart, minOf(segLen, maxMapIdx))
            val annWordStart = offsets[localWordStart].coerceIn(0, base.length)
            val annWordEnd = offsets[localWordEnd].coerceIn(annWordStart, base.length)
            if (annWordEnd > annWordStart) {
                addStyle(
                    style = SpanStyle(
                        background = AURORA_CYAN.copy(alpha = if (reduceMotion) 0.24f else 0.28f),
                        color = Color.White
                    ),
                    start = annWordStart,
                    end = annWordEnd
                )
            }
        }
    }
}

@Composable
fun HighlightedMessageText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    segmentRangeInDisplayText: IntRange = IntRange.EMPTY,
    highlightState: SpeechHighlightState? = null
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion

    val formatted = remember(text, linkColor) {
        formatMarkdownSegmentWithOffsetMap(text, linkColor)
    }

    val annotatedText = remember(formatted, segmentRangeInDisplayText, highlightState, reduceMotion) {
        applyAuroraSpeechHighlight(
            formatted = formatted,
            segmentRangeInDisplayText = segmentRangeInDisplayText,
            highlightState = highlightState,
            reduceMotion = reduceMotion
        )
    }

    if (annotatedText.text.isNotEmpty()) {
        Text(
            text = annotatedText,
            color = color,
            modifier = modifier.fillMaxWidth(),
            textAlign = TextAlign.Start
        )
    }
}

private fun findClosingCharOnLine(text: String, start: Int, target: Char): Int {
    var i = start
    while (i < text.length) {
        val c = text[i]
        if (c == '\n' || c == '\r') return -1
        if (c == target) return i
        i++
    }
    return -1
}

private fun findApproximateStart(
    displayText: String,
    trimmed: String,
    cursor: Int
): Int {
    val firstLine = trimmed.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    if (firstLine.isNotEmpty()) {
        val candidates = listOfNotNull(
            firstLine.take(24).takeIf { it.isNotEmpty() },
            firstLine.take(12).takeIf { it.isNotEmpty() },
            firstLine.split(Regex("""\s+""")).firstOrNull { it.length >= 2 }
        )
        for (candidate in candidates) {
            val idx = displayText.indexOf(candidate, startIndex = cursor)
            if (idx >= 0) return idx
        }
    }
    var idx = cursor
    while (idx < displayText.length && (displayText[idx] == '\n' || displayText[idx] == '\r')) {
        idx++
    }
    return idx.coerceIn(cursor, displayText.length)
}

private fun findNextStructuralBoundary(
    displayText: String,
    segments: List<ModelAnswerSegment>,
    nextIndex: Int,
    searchFrom: Int
): Int {
    for (idx in nextIndex until segments.size) {
        when (val seg = segments[idx]) {
            is ModelAnswerSegment.Code -> {
                val fenceIdx = displayText.indexOf("```", startIndex = searchFrom)
                if (fenceIdx >= searchFrom) return fenceIdx
            }
            is ModelAnswerSegment.DisplayMath -> {
                val mathIdx = displayText.indexOf("$$", startIndex = searchFrom)
                if (mathIdx >= searchFrom) return mathIdx
            }
            is ModelAnswerSegment.Text -> {
                val firstLine = seg.text.trim('\n').lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                val token = firstLine.take(16).takeIf { it.isNotEmpty() }
                if (token != null) {
                    val found = displayText.indexOf(token, startIndex = searchFrom)
                    if (found > searchFrom) return found
                }
            }
            is ModelAnswerSegment.InlineMathListItem -> Unit
        }
    }
    return displayText.length
}

private fun findApproximateEnd(
    displayText: String,
    trimmed: String,
    approxStart: Int,
    nextBoundary: Int,
    isLastSegment: Boolean
): Int {
    val bound = nextBoundary.coerceIn(approxStart, displayText.length)
    val lastLine = trimmed.lineSequence().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
    if (lastLine.isNotEmpty() && bound > approxStart) {
        val candidates = listOfNotNull(
            lastLine.takeLast(minOf(24, lastLine.length)).takeIf { it.isNotEmpty() },
            lastLine.takeLast(minOf(12, lastLine.length)).takeIf { it.isNotEmpty() },
            lastLine.split(Regex("""\s+""")).lastOrNull { it.length >= 2 }
        )
        val region = displayText.substring(approxStart, bound)
        for (candidate in candidates) {
            val relIdx = region.lastIndexOf(candidate)
            if (relIdx >= 0) {
                var endIdx = approxStart + relIdx + candidate.length
                while (endIdx < bound && displayText[endIdx] != '\n' && displayText[endIdx] != '\r' && !displayText[endIdx].isWhitespace()) {
                    endIdx++
                }
                return endIdx.coerceIn(approxStart, bound)
            }
        }
    }
    var trimmedBound = bound
    while (trimmedBound > approxStart && (displayText[trimmedBound - 1] == '\n' || displayText[trimmedBound - 1] == '\r')) {
        trimmedBound--
    }
    return if (trimmedBound > approxStart || isLastSegment) {
        trimmedBound.coerceIn(approxStart, displayText.length)
    } else {
        (approxStart + trimmed.length).coerceIn(approxStart, bound)
    }
}

private fun isUnderscoreEmphasisEdge(text: String, index: Int): Boolean {
    val prev = if (index > 0) text[index - 1] else ' '
    val next = if (index + 1 < text.length) text[index + 1] else ' '
    return !prev.isLetterOrDigit() || !next.isLetterOrDigit()
}
