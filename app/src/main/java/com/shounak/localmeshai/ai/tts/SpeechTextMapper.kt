package com.shounak.localmeshai.ai.tts

/**
 * A single spoken word token together with both its character range in [PreparedSpeechText.cleanText]
 * and its exact character range `[displayStart, displayEnd)` in the original displayed Markdown text.
 */
data class MappedSpokenWord(
    val wordIndex: Int,
    val word: String,
    val displayStart: Int,
    val displayEnd: Int,
    val cleanStart: Int,
    val cleanEnd: Int,
    val trailingPunctuation: String,
    val sentenceIndex: Int,
    val hasSentenceEnd: Boolean = false,
    val hasClauseEnd: Boolean = false,
    val hasLineBreak: Boolean = false
) {
    val hasDisplaySpan: Boolean
        get() = displayStart >= 0 && displayEnd > displayStart
}

/**
 * A sentence-level grouping of [MappedSpokenWord]s bounded by `[displayStart, displayEnd)`
 * in the displayed message text.
 */
data class MappedSentence(
    val sentenceIndex: Int,
    val cleanText: String,
    val displayStart: Int,
    val displayEnd: Int,
    val words: List<MappedSpokenWord>
) {
    val displayRange: IntRange
        get() = if (displayStart >= 0 && displayEnd > displayStart) displayStart until displayEnd else IntRange.EMPTY
}

/**
 * Result of mapping displayed Markdown/assistant text into speakable plain text while
 * preserving exact `[displayStart, displayEnd)` offsets back to the UI message.
 */
data class PreparedSpeechText(
    val displayText: String,
    val cleanText: String,
    val words: List<MappedSpokenWord>,
    val sentences: List<MappedSentence>
)

/**
 * Deterministically strips Markdown/LaTeX/think syntax from displayed assistant text while
 * tracking per-character origin offsets so every spoken word maps back to its exact
 * `[displayStart, displayEnd)` span in the original UI message.
 */
object SpeechTextMapper {
    private val THINK_CLOSE_REGEX = Regex("""</think>""", RegexOption.IGNORE_CASE)
    private val THINK_OPEN_REGEX = Regex("""<think>""", RegexOption.IGNORE_CASE)

    private const val DOTTED_ABBREVS_PATTERN =
        """(?:[A-Za-z]\.){2,}[A-Za-z]?\.?|\b(?:mr|mrs|ms|dr|prof|sr|jr|st|vs|etc|approx|fig|est|inc|ltd|co|no)\."""
    private const val MONTH_DAY_ABBREVS_PATTERN =
        """\b(?:jan|feb|mar|apr|jun|jul|aug|sept|sep|oct|nov|dec|mon|tue|tues|wed|thu|thur|thurs|fri|sat|sun)\."""
    private const val CURRENCY_CODES_PATTERN = """(?:USD|EUR|GBP|JPY|INR|CHF|CAD|AUD|CNY)"""

    val WORD_REGEX = Regex(
        """(?:https?://|www\.)[^\s,;!?)]+""" +
            """|[\w.+-]+@[\w-]+(?:\.[\w-]+)+""" +
            """|(?:(?<![\p{L}\p{N}])-)?(?:[${'$'}£€¥₹]\s?-?\d+(?:[.,]\d+)*(?:[kKmMbBtT]\b)?|$CURRENCY_CODES_PATTERN\s?-?\d+(?:[.,]\d+)*(?:[kKmMbBtT]\b)?)""" +
            """|\d+(?:[.,]\d+)*\s?(?:[${'$'}£€¥₹]|¢|$CURRENCY_CODES_PATTERN\b)""" +
            """|$DOTTED_ABBREVS_PATTERN""" +
            """|$MONTH_DAY_ABBREVS_PATTERN""" +
            """|\d{4}[-/]\d{1,2}[-/]\d{1,2}""" +
            """|\d{1,2}[./-]\d{1,2}[./-]\d{2,4}""" +
            """|\d{1,3}:[0-5]\d(?::[0-5]\d)?""" +
            """|[vV]?\d+(?:\.\d+)+(?:-\d+)?""" +
            """|\d+/\d+""" +
            """|\d*[½⅓⅔¼¾⅕⅖⅗⅘⅙⅚⅐⅛⅜⅝⅞⅑⅒]+""" +
            """|\d{1,3}(?:,\d{3})+(?:\.\d+)?(?:%|°[CFKcfk]?|[\p{L}²³]+)?""" +
            """|\d+(?:\.\d+)?(?:%|°[CFKcfk]?|[\p{L}²³]+)?""" +
            """|'?[\p{L}\p{N}]+(?:['’-][\p{L}\p{N}]+)*(?:'s|'|[²³])?""",
        RegexOption.IGNORE_CASE
    )

    private val ABBREVIATIONS = Regex(
        """(?:\b(?:mr|mrs|ms|dr|prof|sr|jr|st|vs|etc|no|inc|ltd|co|approx|fig|est|min|max|e\.g|i\.e|a\.m|p\.m)|\b[A-Z])\.$""",
        RegexOption.IGNORE_CASE
    )
    private val NON_BREAKING_ABBREV_WITH_DOT = Regex(
        """^(?:e\.g\.|i\.e\.|mr\.|mrs\.|ms\.|dr\.|prof\.|sr\.|jr\.|vs\.|no\.|fig\.|approx\.)$""",
        RegexOption.IGNORE_CASE
    )
    private val BREAK_CANDIDATE_STARTERS = setOf(
        "the", "he", "she", "it", "i", "we", "they", "this", "that", "there",
        "but", "and", "in", "on", "at", "a", "an", "if", "when", "what",
        "why", "how", "who", "my", "our", "you", "then", "so", "now",
        "after", "before", "however", "tomorrow", "yesterday", "today"
    )

    fun map(rawDisplayText: String): PreparedSpeechText {
        if (rawDisplayText.isEmpty()) {
            return PreparedSpeechText(rawDisplayText, "", emptyList(), emptyList())
        }

        val cleanBuilder = StringBuilder(rawDisplayText.length)
        val sourceIndices = ArrayList<Int>(rawDisplayText.length)

        fun emitChar(ch: Char, srcIdx: Int) {
            if (ch.isWhitespace()) {
                if (cleanBuilder.isNotEmpty() && !cleanBuilder.last().isWhitespace()) {
                    cleanBuilder.append(' ')
                    sourceIndices.add(-1)
                }
            } else {
                cleanBuilder.append(ch)
                sourceIndices.add(srcIdx)
            }
        }

        fun emitSynthetic(text: String) {
            for (ch in text) {
                emitChar(ch, -1)
            }
        }

        fun emitSpaceBoundary() {
            if (cleanBuilder.isNotEmpty() && !cleanBuilder.last().isWhitespace()) {
                cleanBuilder.append(' ')
                sourceIndices.add(-1)
            }
        }

        val n = rawDisplayText.length
        var i = 0
        var atLineStart = true
        var inInlineCode = false
        var activeInlineMathClose = -1

        while (i < n) {
            val ch = rawDisplayText[i]

            if (activeInlineMathClose in 0 until i) {
                activeInlineMathClose = -1
            }

            // 1. Strip <think>...</think> blocks cleanly.
            if (ch == '<' && THINK_OPEN_REGEX.matchAt(rawDisplayText, i) != null) {
                val close = THINK_CLOSE_REGEX.find(rawDisplayText, i + 7)
                i = if (close != null) close.range.last + 1 else n
                activeInlineMathClose = -1
                emitSpaceBoundary()
                atLineStart = true
                continue
            }

            // 2. Skip fenced code blocks ```...``` without advancing word offsets into prose.
            if (rawDisplayText.startsWith("```", i)) {
                val endFence = rawDisplayText.indexOf("```", i + 3)
                emitSynthetic(" Code block omitted. ")
                i = if (endFence >= 0) endFence + 3 else n
                activeInlineMathClose = -1
                atLineStart = false
                continue
            }

            // 3. Skip display math $$...$$.
            if (rawDisplayText.startsWith("$$", i)) {
                val endMath = rawDisplayText.indexOf("$$", i + 2)
                if (endMath >= 0) {
                    emitSpaceBoundary()
                    i = endMath + 2
                    activeInlineMathClose = -1
                    atLineStart = false
                    continue
                }
            }

            // 4. Inline math delimiter $...$ -> strip delimiters only when it is true LaTeX math,
            // preserving currency amounts like "$5 and $10" intact with exact character offsets.
            if (!inInlineCode && ch == '$') {
                if (i == activeInlineMathClose) {
                    activeInlineMathClose = -1
                    i++
                    continue
                }
                if (activeInlineMathClose < 0) {
                    val endMath = findInlineMathCloseIndex(rawDisplayText, i)
                    if (endMath > i + 1) {
                        activeInlineMathClose = endMath
                        i++
                        continue
                    }
                }
            }

            // 5. Line-leading Markdown prefixes (# headings, > quotes, -/*/1. bullets).
            if (atLineStart) {
                if (ch == ' ' || ch == '\t') {
                    i++
                    continue
                }
                if (ch == '#' || ch == '>') {
                    while (i < n && (rawDisplayText[i] == '#' || rawDisplayText[i] == '>' || rawDisplayText[i] == ' ')) {
                        i++
                    }
                    emitSpaceBoundary()
                    atLineStart = false
                    continue
                }
                if ((ch == '-' || ch == '*' || ch == '+') && i + 1 < n && rawDisplayText[i + 1] == ' ') {
                    // Only treat standalone bullet marker '- ' or '* ' (not **bold**) as bullet syntax.
                    if (ch != '*' || !rawDisplayText.startsWith("**", i)) {
                        i += 2
                        emitSpaceBoundary()
                        atLineStart = false
                        continue
                    }
                }
            }

            // 6. Bare URLs http:// or https:// -> strip completely from speech.
            if (!inInlineCode && (rawDisplayText.startsWith("https://", i) || rawDisplayText.startsWith("http://", i))) {
                while (i < n && !rawDisplayText[i].isWhitespace() && rawDisplayText[i] != ')') {
                    i++
                }
                emitSpaceBoundary()
                atLineStart = false
                continue
            }

            // 7. Markdown links [anchor](url) -> speak anchor with exact offsets, skip brackets and (url).
            if (!inInlineCode && ch == '[') {
                val closeBracket = findClosingBracketOnLine(rawDisplayText, i + 1)
                if (closeBracket > i && closeBracket + 1 < n && rawDisplayText[closeBracket + 1] == '(') {
                    val closeParen = findClosingParenOnLine(rawDisplayText, closeBracket + 2)
                    if (closeParen > closeBracket + 1) {
                        var inner = i + 1
                        while (inner < closeBracket) {
                            val cInner = rawDisplayText[inner]
                            if (cInner == '*' || cInner == '`' || cInner == '~' ||
                                (cInner == '_' && isUnderscoreMarkdownMarker(rawDisplayText, inner))
                            ) {
                                inner++
                            } else {
                                emitChar(cInner, inner)
                                inner++
                            }
                        }
                        i = closeParen + 1
                        atLineStart = false
                        continue
                    }
                }
            }

            // 8. Inline code backticks `...`
            if (ch == '`') {
                inInlineCode = !inInlineCode
                i++
                atLineStart = false
                continue
            }

            // 9. Inline markdown formatting tokens (*, **, ***, ~~, _)
            if (ch == '*' || ch == '~') {
                i++
                atLineStart = false
                continue
            }
            if (ch == '_') {
                if (inInlineCode) {
                    // Split snake_case identifiers cleanly for speech while keeping original positions around '_'.
                    emitSpaceBoundary()
                    i++
                    atLineStart = false
                    continue
                }
                if (isUnderscoreMarkdownMarker(rawDisplayText, i)) {
                    i++
                    atLineStart = false
                    continue
                } else {
                    emitSpaceBoundary()
                    i++
                    atLineStart = false
                    continue
                }
            }

            // 10. Regular characters
            if (ch == '\n' || ch == '\r') {
                emitSpaceBoundary()
                i++
                atLineStart = true
                continue
            }

            emitChar(ch, i)
            atLineStart = false
            i++
        }

        // Trim leading/trailing spaces consistently from cleanBuilder + sourceIndices
        while (cleanBuilder.isNotEmpty() && cleanBuilder.last().isWhitespace()) {
            val lastIdx = cleanBuilder.length - 1
            cleanBuilder.deleteCharAt(lastIdx)
            sourceIndices.removeAt(lastIdx)
        }
        val cleanText = cleanBuilder.toString()
        if (cleanText.isBlank()) {
            return PreparedSpeechText(rawDisplayText, "", emptyList(), emptyList())
        }

        val rawMatches = WORD_REGEX.findAll(cleanText).toList()
        if (rawMatches.isEmpty()) {
            return PreparedSpeechText(rawDisplayText, cleanText, emptyList(), emptyList())
        }

        val sentenceSplitStarts = computeSentenceStartWordIndices(cleanText, rawMatches)

        val mappedWords = ArrayList<MappedSpokenWord>(rawMatches.size)
        var currentSentenceIdx = 0
        for (idx in rawMatches.indices) {
            if (currentSentenceIdx + 1 < sentenceSplitStarts.size && idx >= sentenceSplitStarts[currentSentenceIdx + 1]) {
                currentSentenceIdx++
            }
            val match = rawMatches[idx]
            val cleanStart = match.range.first
            val cleanEnd = match.range.last + 1
            val nextCleanStart = if (idx + 1 < rawMatches.size) rawMatches[idx + 1].range.first else cleanText.length
            val trailing = if (cleanEnd <= nextCleanStart) cleanText.substring(cleanEnd, nextCleanStart).trim() else ""

            var minSrc = Int.MAX_VALUE
            var maxSrc = -1
            for (k in cleanStart until cleanEnd) {
                val s = sourceIndices[k]
                if (s >= 0) {
                    if (s < minSrc) minSrc = s
                    if (s > maxSrc) maxSrc = s
                }
            }
            val dispStart = if (minSrc != Int.MAX_VALUE) minSrc else -1
            val dispEnd = if (maxSrc >= 0) maxSrc + 1 else -1

            mappedWords.add(
                MappedSpokenWord(
                    wordIndex = idx,
                    word = match.value,
                    displayStart = dispStart,
                    displayEnd = dispEnd,
                    cleanStart = cleanStart,
                    cleanEnd = cleanEnd,
                    trailingPunctuation = trailing,
                    sentenceIndex = currentSentenceIdx,
                    hasSentenceEnd = trailing.any { it == '.' || it == '?' || it == '!' || it == '…' } ||
                        (match.value.endsWith('.') && idx == rawMatches.lastIndex) ||
                        (idx + 1 < sentenceSplitStarts.size && idx + 1 == sentenceSplitStarts[currentSentenceIdx + 1]),
                    hasClauseEnd = trailing.any { it == ',' || it == ';' || it == ':' || it == '—' || it == '-' }
                )
            )
        }

        val sentences = ArrayList<MappedSentence>()
        val grouped = mappedWords.groupBy { it.sentenceIndex }
        for ((sentIdx, sentWords) in grouped.entries.sortedBy { it.key }) {
            val firstWord = sentWords.first()
            val lastWord = sentWords.last()
            val cleanSliceEnd = (lastWord.cleanEnd + lastWord.trailingPunctuation.length).coerceAtMost(cleanText.length)
            val sentClean = cleanText.substring(firstWord.cleanStart, cleanSliceEnd).trim()
            val validDisplayWords = sentWords.filter { it.hasDisplaySpan }
            val sentDispStart = validDisplayWords.minOfOrNull { it.displayStart } ?: -1
            var sentDispEnd = validDisplayWords.maxOfOrNull { it.displayEnd } ?: -1
            if (sentDispEnd in 0 until n) {
                val nextCh = rawDisplayText[sentDispEnd]
                if (nextCh == '.' || nextCh == '?' || nextCh == '!' || nextCh == '…') {
                    sentDispEnd++
                }
            }
            sentences.add(
                MappedSentence(
                    sentenceIndex = sentIdx,
                    cleanText = sentClean,
                    displayStart = sentDispStart,
                    displayEnd = sentDispEnd,
                    words = sentWords
                )
            )
        }

        return PreparedSpeechText(
            displayText = rawDisplayText,
            cleanText = cleanText,
            words = mappedWords,
            sentences = sentences
        )
    }

    private fun computeSentenceStartWordIndices(cleanText: String, matches: List<MatchResult>): List<Int> {
        val starts = mutableListOf(0)
        for (idx in 0 until matches.size - 1) {
            val match = matches[idx]
            val end = match.range.last + 1
            val nextStart = matches[idx + 1].range.first
            val gap = cleanText.substring(end, nextStart)
            if (gap.any { it == '.' || it == '?' || it == '!' || it == '…' }) {
                val wordWithDot = if (match.value.endsWith('.')) match.value else "${match.value}."
                val isAbbrev = gap.trimStart().startsWith('.') && ABBREVIATIONS.containsMatchIn(wordWithDot)
                val isDecimal = gap.startsWith('.') && match.value.all { it.isDigit() } && matches[idx + 1].value.all { it.isDigit() }
                if (!isAbbrev && !isDecimal) {
                    starts.add(idx + 1)
                }
            } else if (match.value.endsWith('.')) {
                val nextVal = matches[idx + 1].value
                val nextCap = nextVal.isNotEmpty() && nextVal[0].isUpperCase()
                if (nextCap && !NON_BREAKING_ABBREV_WITH_DOT.matches(match.value) &&
                    nextVal.lowercase() in BREAK_CANDIDATE_STARTERS
                ) {
                    starts.add(idx + 1)
                }
            }
        }
        return starts
    }

    private fun findClosingBracketOnLine(text: String, start: Int): Int {
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') return -1
            if (c == ']') return i
            i++
        }
        return -1
    }

    private fun findClosingParenOnLine(text: String, start: Int): Int {
        var depth = 1
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') return -1
            when (c) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun isUnderscoreMarkdownMarker(text: String, index: Int): Boolean {
        val prev = if (index > 0) text[index - 1] else ' '
        val next = if (index + 1 < text.length) text[index + 1] else ' '
        return !prev.isLetterOrDigit() || !next.isLetterOrDigit()
    }

    private fun findInlineMathCloseIndex(text: String, openDollarIdx: Int): Int {
        val endMath = text.indexOf('$', openDollarIdx + 1)
        if (endMath <= openDollarIdx + 1 || endMath + 1 <= openDollarIdx + 1) return -1
        if (openDollarIdx > 0 && text[openDollarIdx - 1] == '\\') return -1
        if (text[endMath - 1] == '\\') return -1
        if (endMath + 1 < text.length && text[endMath + 1] == '$') return -1

        val first = text[openDollarIdx + 1]
        val last = text[endMath - 1]
        // Currency or invalid inline math guards:
        // - opening '$' followed by whitespace, digit, comma, or period (e.g. "$5", "$10.50", "$ x")
        // - closing '$' preceded by whitespace (e.g. "$5 and $10")
        // - closing '$' immediately followed by a digit (e.g. "$5-$10")
        if (first.isWhitespace() || first.isDigit() || first == ',' || first == '.') return -1
        if (last.isWhitespace()) return -1
        if (endMath + 1 < text.length && text[endMath + 1].isDigit()) return -1

        for (idx in (openDollarIdx + 1) until endMath) {
            val c = text[idx]
            if (c == '\n' || c == '\r') return -1
        }
        return endMath
    }
}
