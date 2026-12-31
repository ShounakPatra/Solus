package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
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

@Immutable
data class FindInChatHighlight(
    val query: String = "",
    val focusedMessageId: String? = null
)

val LocalFindInChatHighlight = compositionLocalOf { FindInChatHighlight() }
val LocalCurrentBubbleMessageId = compositionLocalOf { "" }

/**
 * Returns every non-overlapping case-insensitive `[start, end)` substring match of [query] in [text].
 */
fun findSubstringRangesIgnoreCase(text: String, query: String): List<IntRange> {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty() || text.isEmpty()) return emptyList()
    val ranges = ArrayList<IntRange>()
    var index = text.indexOf(cleanQuery, startIndex = 0, ignoreCase = true)
    while (index >= 0) {
        val end = (index + cleanQuery.length).coerceAtMost(text.length)
        ranges.add(index until end)
        index = text.indexOf(cleanQuery, startIndex = index + cleanQuery.length, ignoreCase = true)
    }
    return ranges
}

fun applyFindInChatHighlights(
    base: AnnotatedString,
    query: String,
    isFocusedMessage: Boolean
): AnnotatedString {
    val matches = findSubstringRangesIgnoreCase(base.text, query)
    if (matches.isEmpty()) return base
    val bgColor = if (isFocusedMessage) {
        com.shounak.localmeshai.ui.theme.AccentBlue
    } else {
        com.shounak.localmeshai.ui.theme.AccentBlue.copy(alpha = 0.34f)
    }
    val fgColor = if (isFocusedMessage) {
        Color(0xFF002B3B)
    } else {
        Color.Unspecified
    }
    return buildAnnotatedString {
        append(base)
        for (range in matches) {
            addStyle(
                style = SpanStyle(
                    background = bgColor,
                    color = fgColor,
                    fontWeight = FontWeight.SemiBold
                ),
                start = range.first,
                end = range.last + 1
            )
        }
    }
}

fun applyFindInChatHighlights(
    text: String,
    query: String,
    isFocusedMessage: Boolean
): AnnotatedString = applyFindInChatHighlights(AnnotatedString(text), query, isFocusedMessage)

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
            is ModelAnswerSegment.Table -> {
                var pos = cursor
                while (pos < displayText.length) {
                    val nl = displayText.indexOf('\n', startIndex = pos).let { if (it < 0) displayText.length else it }
                    val line = displayText.substring(pos, nl)
                    if (line.isBlank() || !line.contains('|')) break
                    pos = if (nl < displayText.length) nl + 1 else displayText.length
                }
                cursor = pos
                ranges.add(IntRange.EMPTY)
            }
        }
    }
    return ranges
}

/**
 * Parses Markdown styling (`***bold italic***`, `**bold**`, `*italic*`, `_italic_`, `` `code` ``,
 * `[links](url)`, bare URLs, and bare domains such as `example.com` or `` `example.com` ``)
 * while recording exact character-level offsets from raw Markdown to the rendered [AnnotatedString].
 */
internal fun formatMarkdownSegmentWithOffsetMap(
    source: String,
    linkColor: Color,
    onOpenUrl: ((String) -> Unit)? = null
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

    fun addClickableLink(url: String, start: Int, end: Int, style: SpanStyle) {
        if (onOpenUrl != null) {
            builder.addLink(
                androidx.compose.ui.text.LinkAnnotation.Clickable(
                    tag = url,
                    styles = androidx.compose.ui.text.TextLinkStyles(style = style),
                    linkInteractionListener = { onOpenUrl(url) }
                ),
                start,
                end
            )
        } else {
            builder.addStyle(style, start, end)
            builder.addLink(
                androidx.compose.ui.text.LinkAnnotation.Url(url),
                start,
                end
            )
        }
    }

    var i = 0
    val n = source.length
    var headingLevel = 0
    var headingOutStart = -1
    var headingContentEndSrc = -1
    var isBlockquoteLine = false
    var blockquoteOutStart = -1

    fun flushLineBlockStyles(lineEndSrc: Int) {
        if (headingLevel > 0 && headingOutStart >= 0) {
            val headingStyle = when (headingLevel) {
                1 -> SpanStyle(
                    fontWeight = FontWeight.Bold,
                    fontSize = androidx.compose.ui.unit.TextUnit(21f, androidx.compose.ui.unit.TextUnitType.Sp),
                    letterSpacing = androidx.compose.ui.unit.TextUnit(-0.3f, androidx.compose.ui.unit.TextUnitType.Sp)
                )
                2 -> SpanStyle(
                    fontWeight = FontWeight.Bold,
                    fontSize = androidx.compose.ui.unit.TextUnit(19f, androidx.compose.ui.unit.TextUnitType.Sp),
                    letterSpacing = androidx.compose.ui.unit.TextUnit(-0.2f, androidx.compose.ui.unit.TextUnitType.Sp)
                )
                3 -> SpanStyle(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = androidx.compose.ui.unit.TextUnit(17.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                    letterSpacing = androidx.compose.ui.unit.TextUnit(-0.15f, androidx.compose.ui.unit.TextUnitType.Sp)
                )
                else -> SpanStyle(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = androidx.compose.ui.unit.TextUnit(16.5f, androidx.compose.ui.unit.TextUnitType.Sp)
                )
            }
            if (outLen > headingOutStart) {
                builder.addStyle(headingStyle, headingOutStart, outLen)
            }
            headingLevel = 0
            headingOutStart = -1
            headingContentEndSrc = -1
        }
        if (isBlockquoteLine && blockquoteOutStart >= 0 && outLen > blockquoteOutStart) {
            builder.addStyle(SpanStyle(fontStyle = FontStyle.Italic), blockquoteOutStart, outLen)
            isBlockquoteLine = false
            blockquoteOutStart = -1
        }
        @Suppress("UNUSED_EXPRESSION") lineEndSrc
    }

    val maxInlineDepth = 8

    fun renderInlineRange(from: Int, until: Int, allowLinks: Boolean, depth: Int) {
        var idx = from
        while (idx < until) {
            val ch = source[idx]
            if (ch == '\n') {
                emitChar(idx, '\n')
                idx++
                continue
            }

            // Inline code: `...` (also clickable when the whole span is a URL or domain like `example.com`)
            if (ch == '`') {
                val end = source.indexOf('`', startIndex = idx + 1)
                if (end in (idx + 1) until until) {
                    val contentStart = idx + 1
                    val content = source.substring(contentStart, end)
                    if (content.isBlank()) {
                        emitChar(idx, '`')
                        for (k in contentStart until end) emitChar(k, source[k])
                        emitChar(end, '`')
                    } else {
                        map[idx] = outLen
                        val annStart = outLen
                        for (k in contentStart until end) {
                            emitChar(k, source[k])
                        }
                        val annEnd = outLen
                        map[end] = outLen
                        val inlineLinkUrl = if (allowLinks) {
                            com.shounak.localmeshai.utils.ChatLinkDetector.standaloneDomainUrl(content)
                        } else {
                            null
                        }
                        if (inlineLinkUrl != null) {
                            addClickableLink(
                                url = inlineLinkUrl,
                                start = annStart,
                                end = annEnd,
                                style = SpanStyle(
                                    color = linkColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium,
                                    textDecoration = TextDecoration.Underline,
                                    background = linkColor.copy(alpha = 0.11f)
                                )
                            )
                        } else {
                            builder.addStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium,
                                    background = linkColor.copy(alpha = 0.11f)
                                ),
                                annStart,
                                annEnd
                            )
                        }
                    }
                    idx = end + 1
                    continue
                }
            }

            if (allowLinks) {
                // Angle-bracket autolink: <https://...> or <http://...>
                if (ch == '<' && (source.startsWith("<https://", idx, ignoreCase = true) ||
                        source.startsWith("<http://", idx, ignoreCase = true))
                ) {
                    val close = source.indexOf('>', startIndex = idx + 1)
                    if (close in (idx + 2) until until) {
                        val rawUrl = source.substring(idx + 1, close).trim()
                        val safeUrl = com.shounak.localmeshai.utils.ChatLinkDetector.normalizeLinkUrl(rawUrl)
                        if (safeUrl != null) {
                            map[idx] = outLen
                            val annStart = outLen
                            for (k in (idx + 1) until close) emitChar(k, source[k])
                            val annEnd = outLen
                            map[close] = outLen
                            addClickableLink(
                                url = safeUrl,
                                start = annStart,
                                end = annEnd,
                                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                            )
                            idx = close + 1
                            continue
                        }
                    }
                }

                // Markdown link: [anchor](url)
                if (ch == '[') {
                    val closeBracket = findClosingCharOnLine(source, idx + 1, ']', until)
                    if (closeBracket > idx && closeBracket + 1 < until && source[closeBracket + 1] == '(') {
                        val closeParen = findClosingCharOnLine(source, closeBracket + 2, ')', until)
                        if (closeParen > closeBracket + 1) {
                            val rawUrl = source.substring(closeBracket + 2, closeParen).trim().substringBefore(' ')
                            val normalizedUrl = com.shounak.localmeshai.utils.ChatLinkDetector.normalizeLinkUrl(rawUrl)
                            val linkStyle = SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline
                            )
                            map[idx] = outLen
                            val annStart = outLen
                            if (depth < maxInlineDepth) {
                                renderInlineRange(idx + 1, closeBracket, allowLinks = false, depth = depth + 1)
                            } else {
                                for (k in (idx + 1) until closeBracket) emitChar(k, source[k])
                            }
                            val annEnd = outLen
                            skipRange(closeBracket, closeParen + 1)
                            if (annEnd > annStart) {
                                if (normalizedUrl != null) {
                                    addClickableLink(normalizedUrl, annStart, annEnd, linkStyle)
                                } else {
                                    builder.addStyle(linkStyle, annStart, annEnd)
                                }
                            }
                            idx = closeParen + 1
                            continue
                        }
                    }
                }

                // Bare URL, www.domain, or domain name (e.g. example.com, github.com/user/repo)
                val detectedLink = com.shounak.localmeshai.utils.ChatLinkDetector.detectLinkAt(source, idx)
                if (detectedLink != null && detectedLink.endExclusive in (idx + 1)..until) {
                    val annStart = outLen
                    for (k in idx until detectedLink.endExclusive) {
                        emitChar(k, source[k])
                    }
                    val annEnd = outLen
                    addClickableLink(
                        url = detectedLink.url,
                        start = annStart,
                        end = annEnd,
                        style = SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                    idx = detectedLink.endExclusive
                    continue
                }
            }

            // Strikethrough: ~~text~~
            if (ch == '~' && idx + 2 < until && source.startsWith("~~", idx)) {
                val contentStart = idx + 2
                val end = source.indexOf("~~", startIndex = contentStart)
                if (end in (contentStart + 1)..(until - 2) && !source.substring(contentStart, end).contains('\n')) {
                    skipRange(idx, contentStart)
                    val annStart = outLen
                    if (depth < maxInlineDepth) {
                        renderInlineRange(contentStart, end, allowLinks = allowLinks, depth = depth + 1)
                    } else {
                        for (k in contentStart until end) emitChar(k, source[k])
                    }
                    val annEnd = outLen
                    skipRange(end, end + 2)
                    if (annEnd > annStart) {
                        builder.addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), annStart, annEnd)
                    }
                    idx = end + 2
                    continue
                }
            }

            // Bold / Italic emphasis: ***, **, __, *, _ (recursive + delimiter-run aware)
            val isUnderscoreOpen = ch == '_' &&
                com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.isUnderscoreOpeningEdge(source, idx)
            if (ch == '*' || isUnderscoreOpen) {
                val marker = when {
                    ch == '*' && idx + 3 <= until && source.startsWith("***", idx) -> "***"
                    ch == '*' && idx + 2 <= until && source.startsWith("**", idx) -> "**"
                    ch == '*' -> "*"
                    idx + 2 <= until && source.startsWith("__", idx) -> "__"
                    else -> "_"
                }
                val contentStart = idx + marker.length
                if (contentStart < until && source[contentStart] != ' ' && source[contentStart] != '\t') {
                    val end = findMatchingEmphasisClose(source, marker, contentStart, until)
                    if (end > contentStart) {
                        skipRange(idx, contentStart)
                        val annStart = outLen
                        if (depth < maxInlineDepth) {
                            renderInlineRange(contentStart, end, allowLinks = allowLinks, depth = depth + 1)
                        } else {
                            for (k in contentStart until end) emitChar(k, source[k])
                        }
                        val annEnd = outLen
                        skipRange(end, end + marker.length)
                        if (annEnd > annStart) {
                            val style = when (marker) {
                                "***" -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                                "**", "__" -> SpanStyle(fontWeight = FontWeight.Bold)
                                else -> SpanStyle(fontStyle = FontStyle.Italic)
                            }
                            builder.addStyle(style, annStart, annEnd)
                        }
                        idx = end + marker.length
                        continue
                    }
                }
            }

            // Native typographic subscripts/superscripts for math fallback forms:
            // e.g. n_(incident), e^(iπ), and Greek-base θ_c (never touches snake_case identifiers).
            if ((ch == '_' || ch == '^') && idx + 1 < until) {
                val isSuper = ch == '^'
                val nextCh = source[idx + 1]
                if (nextCh == '(') {
                    val close = findClosingCharOnLine(source, idx + 2, ')', until)
                    if (close > idx + 2) {
                        skipRange(idx, idx + 2)
                        val annStart = outLen
                        for (k in (idx + 2) until close) emitChar(k, source[k])
                        val annEnd = outLen
                        skipRange(close, close + 1)
                        if (annEnd > annStart) {
                            builder.addStyle(
                                SpanStyle(
                                    baselineShift = if (isSuper) androidx.compose.ui.text.style.BaselineShift.Superscript
                                        else androidx.compose.ui.text.style.BaselineShift.Subscript,
                                    fontSize = androidx.compose.ui.unit.TextUnit(11.5f, androidx.compose.ui.unit.TextUnitType.Sp)
                                ),
                                annStart,
                                annEnd
                            )
                        }
                        idx = close + 1
                        continue
                    }
                } else if (!isSuper && idx > 0 && isGreekLetter(source[idx - 1]) &&
                    (nextCh in 'a'..'z' || nextCh in '0'..'9') &&
                    (idx + 2 >= until || !source[idx + 2].isLetter())
                ) {
                    skipRange(idx, idx + 1)
                    val annStart = outLen
                    emitChar(idx + 1, nextCh)
                    val annEnd = outLen
                    builder.addStyle(
                        SpanStyle(
                            baselineShift = androidx.compose.ui.text.style.BaselineShift.Subscript,
                            fontSize = androidx.compose.ui.unit.TextUnit(11.5f, androidx.compose.ui.unit.TextUnitType.Sp)
                        ),
                        annStart,
                        annEnd
                    )
                    idx += 2
                    continue
                }
            }

            emitChar(idx, ch)
            idx++
        }
    }

    while (i < n) {
        val atLineStart = i == 0 || source[i - 1] == '\n'

        if (atLineStart) {
            // Optional up to 3 leading spaces for ATX headings / horizontal rules / blockquotes
            var p = i
            while (p < n && p - i < 3 && source[p] == ' ') p++
            if (p < n && source[p] == '#') {
                var hashesEnd = p
                while (hashesEnd < n && source[hashesEnd] == '#') hashesEnd++
                val level = hashesEnd - p
                if (level in 1..6 && hashesEnd < n && (source[hashesEnd] == ' ' || source[hashesEnd] == '\t')) {
                    var contentStart = hashesEnd
                    while (contentStart < n && (source[contentStart] == ' ' || source[contentStart] == '\t')) contentStart++
                    val lineEnd = findLineEnd(source, contentStart)
                    if (lineEnd > contentStart) {
                        var trimEnd = lineEnd
                        while (trimEnd > contentStart && (source[trimEnd - 1] == ' ' || source[trimEnd - 1] == '\t')) trimEnd--
                        var stripHashStart = trimEnd
                        while (stripHashStart > contentStart && source[stripHashStart - 1] == '#') stripHashStart--
                        val hasClosingHashes = stripHashStart < trimEnd &&
                            (stripHashStart == contentStart || source[stripHashStart - 1] == ' ' || source[stripHashStart - 1] == '\t')
                        headingContentEndSrc = if (hasClosingHashes) {
                            var cEnd = stripHashStart
                            while (cEnd > contentStart && (source[cEnd - 1] == ' ' || source[cEnd - 1] == '\t')) cEnd--
                            cEnd
                        } else {
                            trimEnd
                        }
                        skipRange(i, contentStart)
                        headingLevel = level
                        headingOutStart = outLen
                        i = contentStart
                        continue
                    }
                }
            }
            // Horizontal rule: ---, ***, ___, * * *
            if (p < n && (source[p] == '-' || source[p] == '*' || source[p] == '_')) {
                val lineEnd = findLineEnd(source, p)
                if (isMarkdownHorizontalRule(source, p, lineEnd)) {
                    skipRange(i, lineEnd)
                    val ruleStart = outLen
                    val rule = "────────────────"
                    builder.append(rule)
                    outLen += rule.length
                    builder.addStyle(
                        SpanStyle(color = linkColor.copy(alpha = 0.28f)),
                        ruleStart,
                        outLen
                    )
                    i = lineEnd
                    continue
                }
            }
            // Blockquote: > text
            if (p < n && source[p] == '>' && (p + 1 < n && (source[p + 1] == ' ' || source[p + 1] == '\t'))) {
                skipRange(i, p)
                val barStart = outLen
                emitChar(p, '│')
                builder.addStyle(SpanStyle(color = linkColor.copy(alpha = 0.72f), fontWeight = FontWeight.Bold), barStart, outLen)
                emitChar(p + 1, ' ')
                var after = p + 2
                while (after < n && (source[after] == ' ' || source[after] == '\t')) {
                    map[after] = outLen
                    after++
                }
                isBlockquoteLine = true
                blockquoteOutStart = outLen
                i = after
                continue
            }
        }

        val lineEnd = findLineEnd(source, i)
        val segmentLimit = if (headingLevel > 0 && headingContentEndSrc in i..lineEnd) {
            headingContentEndSrc
        } else {
            lineEnd
        }
        if (segmentLimit > i) {
            renderInlineRange(i, segmentLimit, allowLinks = true, depth = 0)
            i = segmentLimit
        }
        if (headingLevel > 0 && headingContentEndSrc >= 0 && i == headingContentEndSrc) {
            skipRange(i, lineEnd)
            flushLineBlockStyles(lineEnd)
            i = lineEnd
        }
        if (i < n && (source[i] == '\n' || source[i] == '\r')) {
            flushLineBlockStyles(i)
            emitChar(i, source[i])
            i++
        }
    }
    flushLineBlockStyles(n)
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
    val context = androidx.compose.ui.platform.LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion
    val findHighlight = LocalFindInChatHighlight.current
    val currentMessageId = LocalCurrentBubbleMessageId.current
    val isFocusedMatch = findHighlight.query.isNotBlank() &&
        currentMessageId.isNotEmpty() &&
        findHighlight.focusedMessageId == currentMessageId

    val formatted = remember(text, linkColor, context) {
        formatMarkdownSegmentWithOffsetMap(
            source = text,
            linkColor = linkColor,
            onOpenUrl = { url -> openReleaseNotesUrl(context, url) }
        )
    }

    val speechAnnotated = remember(formatted, segmentRangeInDisplayText, highlightState, reduceMotion) {
        applyAuroraSpeechHighlight(
            formatted = formatted,
            segmentRangeInDisplayText = segmentRangeInDisplayText,
            highlightState = highlightState,
            reduceMotion = reduceMotion
        )
    }

    val annotatedText = remember(speechAnnotated, findHighlight.query, isFocusedMatch) {
        applyFindInChatHighlights(
            base = speechAnnotated,
            query = findHighlight.query,
            isFocusedMessage = isFocusedMatch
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

val LocalOnTextSelectionActive = compositionLocalOf<((Boolean) -> Unit)?> { null }

/**
 * Keeps [androidx.compose.foundation.text.selection.SelectionContainer] usable even while a model is
 * actively streaming tokens. Normal streaming renders live updates with zero delay; as soon as
 * the user presses the message or Android's Copy/Select toolbar is open, the rendered text snapshot
 * holds steady so Compose does not cancel the long-press or clear selection handles.
 */
@Composable
fun StreamingSelectableContent(
    isStreaming: Boolean,
    displayText: String,
    segments: List<ModelAnswerSegment>,
    modifier: Modifier = Modifier,
    content: @Composable (displayText: String, segments: List<ModelAnswerSegment>) -> Unit
) {
    val onSelectionActiveChange = LocalOnTextSelectionActive.current
    val textToolbar = androidx.compose.ui.platform.LocalTextToolbar.current
    var isPointerDown by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var isToolbarShown by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(isStreaming, isPointerDown, textToolbar) {
        if (!isStreaming && !isToolbarShown) {
            isToolbarShown = false
            return@LaunchedEffect
        }
        while (true) {
            val shown = textToolbar.status == androidx.compose.ui.platform.TextToolbarStatus.Shown
            if (isToolbarShown != shown) {
                isToolbarShown = shown
            }
            if (!isStreaming && !isPointerDown && !shown) break
            kotlinx.coroutines.delay(80L)
        }
    }

    androidx.compose.runtime.LaunchedEffect(isToolbarShown, onSelectionActiveChange) {
        onSelectionActiveChange?.invoke(isToolbarShown)
    }
    androidx.compose.runtime.DisposableEffect(onSelectionActiveChange) {
        onDispose { onSelectionActiveChange?.invoke(false) }
    }

    val freezeUpdates = isStreaming && (isPointerDown || isToolbarShown)
    var renderedText by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(displayText) }
    var renderedSegments by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(segments) }
    if (!freezeUpdates) {
        renderedText = displayText
        renderedSegments = segments
    }

    androidx.compose.foundation.layout.Box(
        modifier = modifier.pointerInput(isStreaming) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val pressed = event.changes.any { it.pressed }
                    if (isPointerDown != pressed) {
                        isPointerDown = pressed
                    }
                    if (!pressed && textToolbar.status == androidx.compose.ui.platform.TextToolbarStatus.Shown) {
                        isToolbarShown = true
                    }
                }
            }
        }
    ) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            content(renderedText, renderedSegments)
        }
    }
}

private fun findClosingCharOnLine(
    text: String,
    start: Int,
    target: Char,
    limit: Int = text.length
): Int {
    var i = start
    val end = limit.coerceAtMost(text.length)
    while (i < end) {
        val c = text[i]
        if (c == '\n' || c == '\r') return -1
        if (c == target) return i
        i++
    }
    return -1
}

private fun findMatchingEmphasisClose(
    source: String,
    marker: String,
    contentStart: Int,
    limit: Int
): Int {
    val ch = marker[0]
    val mLen = marker.length
    var pos = contentStart
    while (pos < limit) {
        val c = source[pos]
        if (c == '\n' || c == '\r') return -1
        if (c == '`') {
            val codeEnd = source.indexOf('`', startIndex = pos + 1)
            if (codeEnd in (pos + 1) until limit && !source.substring(pos + 1, codeEnd).contains('\n')) {
                pos = codeEnd + 1
                continue
            }
        }
        if (c == ch) {
            var runEnd = pos
            while (runEnd < limit && source[runEnd] == ch) runEnd++
            val runLen = runEnd - pos
            val candidate = when (mLen) {
                3 -> if (runLen >= 3) pos else -1
                2 -> when {
                    runLen == 2 -> pos
                    runLen == 3 -> runEnd - 2
                    runLen > 3 -> pos
                    else -> -1
                }
                else -> when {
                    runLen == 1 -> pos
                    runLen >= 3 -> pos
                    else -> -1
                }
            }
            if (candidate > contentStart &&
                source[candidate - 1] != ' ' &&
                source[candidate - 1] != '\t' &&
                (ch != '_' || com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.isUnderscoreClosingEdge(source, candidate + mLen - 1))
            ) {
                return candidate
            }
            pos = runEnd
            continue
        }
        pos++
    }
    return -1
}

private fun findLineEnd(text: String, start: Int): Int {
    var i = start
    while (i < text.length && text[i] != '\n' && text[i] != '\r') i++
    return i
}

private fun isMarkdownHorizontalRule(text: String, start: Int, endExclusive: Int): Boolean {
    if (start >= endExclusive) return false
    val marker = text[start]
    if (marker != '-' && marker != '*' && marker != '_') return false
    var count = 0
    for (k in start until endExclusive) {
        val ch = text[k]
        when {
            ch == marker -> count++
            ch == ' ' || ch == '\t' -> Unit
            else -> return false
        }
    }
    return count >= 3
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

private fun isGreekLetter(ch: Char): Boolean =
    ch in '\u0370'..'\u03FF' || ch in '\u1F00'..'\u1FFF'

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
            is ModelAnswerSegment.Table -> {
                val pipeIdx = displayText.indexOf('|', startIndex = searchFrom)
                if (pipeIdx >= searchFrom) return pipeIdx
            }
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
