package com.shounak.localmeshai.utils

enum class TableAlignment { Left, Center, Right }

/** Structured pieces of a model answer that need different native UI treatment. */
sealed interface ModelAnswerSegment {
    data class Text(val text: String) : ModelAnswerSegment
    data class Code(val code: String, val language: String) : ModelAnswerSegment
    data class DisplayMath(val latex: String) : ModelAnswerSegment
    /** A Markdown bullet with text, code, and formula fragments kept in one flow. */
    data class InlineMathListItem(val parts: List<ModelAnswerListPart>) : ModelAnswerSegment
    /** A GitHub-Flavored Markdown table with parsed header, body rows, and column alignment. */
    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
        val alignments: List<TableAlignment> = emptyList()
    ) : ModelAnswerSegment
}

sealed interface ModelAnswerListPart {
    data class Text(val text: String) : ModelAnswerListPart
    data class Math(val latex: String) : ModelAnswerListPart
    data class Code(val code: String) : ModelAnswerListPart
}

/**
 * Splits model answers into prose, code, and LaTeX without regular expressions.
 * Android's ICU regex implementation differs from the desktop JVM for several
 * valid Kotlin patterns, so deterministic string parsing prevents chat/history
 * rendering from ever failing during class initialization.
 */
object ModelAnswerFormatter {
    private val commandReplacements = linkedMapOf(
        "\\Longleftrightarrow" to "⟺", "\\Leftrightarrow" to "⇔",
        "\\longrightarrow" to "⟶", "\\longleftarrow" to "⟵",
        "\\rightarrow" to "→", "\\leftarrow" to "←", "\\implies" to "⇒",
        "\\because" to "∵", "\\therefore" to "∴", "\\approx" to "≈",
        "\\equiv" to "≡", "\\neq" to "≠", "\\ne" to "≠", "\\leq" to "≤",
        "\\geq" to "≥", "\\le" to "≤", "\\ge" to "≥", "\\times" to "×",
        "\\div" to "÷", "\\cdot" to "·", "\\pm" to "±", "\\mp" to "∓",
        "\\degree" to "°", "\\circ" to "°", "\\to" to "→", "\\gets" to "←",
        "\\propto" to "∝", "\\simeq" to "≃", "\\cong" to "≅", "\\sim" to "∼",
        "\\angle" to "∠", "\\perp" to "⊥", "\\parallel" to "∥",
        "\\triangle" to "△", "\\dots" to "…", "\\cdots" to "…", "\\ldots" to "…",
        "\\notin" to "∉", "\\in" to "∈", "\\subseteq" to "⊆", "\\subset" to "⊂",
        "\\cup" to "∪", "\\cap" to "∩", "\\forall" to "∀", "\\exists" to "∃",
        "\\sin" to "sin", "\\cos" to "cos", "\\tan" to "tan",
        "\\cot" to "cot", "\\sec" to "sec", "\\csc" to "csc",
        "\\log" to "log", "\\ln" to "ln", "\\exp" to "exp",
        "\\infty" to "∞", "\\sum" to "∑", "\\prod" to "∏", "\\int" to "∫",
        "\\partial" to "∂", "\\nabla" to "∇", "\\alpha" to "α", "\\beta" to "β",
        "\\gamma" to "γ", "\\delta" to "δ", "\\varepsilon" to "ε", "\\epsilon" to "ε",
        "\\theta" to "θ", "\\lambda" to "λ", "\\mu" to "μ", "\\nu" to "ν",
        "\\pi" to "π", "\\rho" to "ρ", "\\sigma" to "σ", "\\tau" to "τ",
        "\\varphi" to "φ", "\\phi" to "φ", "\\omega" to "ω", "\\eta" to "η",
        "\\kappa" to "κ", "\\zeta" to "ζ", "\\psi" to "ψ", "\\chi" to "χ",
        "\\xi" to "ξ", "\\Delta" to "Δ", "\\Theta" to "Θ", "\\Lambda" to "Λ",
        "\\Pi" to "Π", "\\Sigma" to "Σ", "\\Phi" to "Φ", "\\Omega" to "Ω"
    )
    private val structuralCommands = listOf(
        "\\begin", "\\frac", "\\dfrac", "\\tfrac", "\\sqrt", "\\binom", "\\sum",
        "\\prod", "\\int", "\\iint", "\\iiint", "\\oint", "\\lim", "\\cases",
        "\\matrix", "\\pmatrix", "\\bmatrix", "\\vmatrix", "\\aligned", "\\align",
        "\\gather", "\\overset", "\\underset", "\\overbrace", "\\underbrace", "\\cancel",
        "\\color", "\\textcolor", "\\ce", "\\chemfig", "\\boxed", "\\fbox", "\\left",
        "\\right", "\\substack", "\\stackrel", "\\operatorname"
    )
    private val superscriptCharacters = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵',
        '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹', '+' to '⁺', '-' to '⁻',
        '=' to '⁼', '(' to '⁽', ')' to '⁾', 'n' to 'ⁿ', 'i' to 'ⁱ'
    )
    private val subscriptCharacters = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅',
        '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉', '+' to '₊', '-' to '₋',
        '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ',
        'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ', 'p' to 'ₚ', 'r' to 'ᵣ',
        's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ', 'v' to 'ᵥ', 'x' to 'ₓ'
    )

    fun parse(
        text: String,
        isStreaming: Boolean = false,
        preserveBoldMarkers: Boolean = false
    ): List<ModelAnswerSegment> {
        val normalizedText = normalizeEscapedModelText(text)
        val result = mutableListOf<ModelAnswerSegment>()
        var cursor = 0
        while (cursor < normalizedText.length) {
            val fence = findNextCodeFence(normalizedText, cursor)
            if (fence == null) {
                appendRichText(normalizedText.substring(cursor), result, isStreaming, preserveBoldMarkers)
                break
            }
            appendRichText(normalizedText.substring(cursor, fence.start), result, isStreaming, preserveBoldMarkers)
            val headerEnd = normalizedText.indexOf('\n', fence.markerEnd)
            if (headerEnd < 0) {
                appendRawText(normalizedText.substring(fence.start), result)
                break
            }
            val closing = findClosingCodeFence(normalizedText, headerEnd + 1, fence.char, fence.length)
            if (closing == null) {
                appendRawText(normalizedText.substring(fence.start), result)
                break
            }
            result += ModelAnswerSegment.Code(
                code = normalizedText.substring(headerEnd + 1, closing.start).trimEnd(),
                language = normalizedText.substring(fence.markerEnd, headerEnd).trim()
            )
            cursor = closing.end
        }
        return result.ifEmpty { listOf(ModelAnswerSegment.Text(formatInlineMath(normalizedText))) }
    }

    private data class FenceMatch(val start: Int, val markerEnd: Int, val char: Char, val length: Int)
    private data class FenceClose(val start: Int, val end: Int)

    private fun findNextCodeFence(source: String, from: Int): FenceMatch? {
        var i = from
        val n = source.length
        while (i < n) {
            val ch = source[i]
            if (ch == '`' || ch == '~') {
                var end = i
                while (end < n && source[end] == ch) end++
                val runLen = end - i
                if (runLen >= 3) {
                    val isAtLineStart = runOnlySpacesSinceNewline(source, i)
                    val isValidTilde = ch == '~' && isAtLineStart
                    // Allow triple-backtick fences inline too (models occasionally omit a newline before ```).
                    if (ch == '`' || isValidTilde) {
                        val headerEnd = source.indexOf('\n', end).let { if (it < 0) n else it }
                        val infoString = source.substring(end, headerEnd)
                        if (!infoString.contains(ch)) {
                            return FenceMatch(i, end, ch, runLen)
                        }
                    }
                }
                i = end
                continue
            }
            i++
        }
        return null
    }

    private fun findClosingCodeFence(source: String, from: Int, fenceChar: Char, minLength: Int): FenceClose? {
        var i = from
        val n = source.length
        while (i < n) {
            val idx = source.indexOf(fenceChar, i)
            if (idx < 0) return null
            var end = idx
            while (end < n && source[end] == fenceChar) end++
            if (end - idx >= minLength) {
                val lineEnd = source.indexOf('\n', end).let { if (it < 0) n else it }
                val trailing = source.substring(end, lineEnd)
                if (trailing.all { it == ' ' || it == '\t' || it == '\r' } ||
                    runOnlySpacesSinceNewline(source, idx)
                ) {
                    return FenceClose(idx, end)
                }
            }
            i = end
        }
        return null
    }

    private fun runOnlySpacesSinceNewline(source: String, index: Int): Boolean {
        var j = index - 1
        var spaces = 0
        while (j >= 0 && source[j] != '\n' && source[j] != '\r') {
            if (source[j] != ' ' && source[j] != '\t') return false
            spaces++
            if (spaces > 3) return false
            j--
        }
        return true
    }

    /** Never allows malformed model formatting to crash composition. */
    fun parseSafely(
        text: String,
        isStreaming: Boolean = false,
        preserveBoldMarkers: Boolean = false
    ): List<ModelAnswerSegment> =
        runCatching { parse(text, isStreaming, preserveBoldMarkers) }.getOrElse { listOf(ModelAnswerSegment.Text(text)) }

    /** Decodes only unambiguous escaped line breaks and double-escaped LaTeX. */
    fun normalizeEscapedModelText(text: String): String {
        val output = StringBuilder()
        var cursor = 0
        while (cursor < text.length) {
            // Literal escapes in code examples are data, not answer layout.
            if (text[cursor] == '`') {
                val markerEnd = (cursor until text.length).firstOrNull { text[it] != '`' } ?: text.length
                val marker = text.substring(cursor, markerEnd)
                val close = text.indexOf(marker, markerEnd)
                val end = if (close < 0) text.length else close + marker.length
                output.append(text.substring(cursor, end))
                cursor = end
                continue
            }
            if (text.startsWith("\\r\\n", cursor)) {
                output.append('\n')
                cursor += 4
                continue
            }
            if (text.startsWith("\\n", cursor) && isEscapedLineBreak(text, cursor + 2)) {
                output.append('\n')
                cursor += 2
                continue
            }
            if (text.startsWith("\\\\", cursor) && isDoubleEscapedLatexStart(text, cursor + 2)) {
                output.append('\\')
                cursor += 2
                continue
            }
            output.append(text[cursor++])
        }
        return repairMalformedInlineDelimiters(output.toString())
    }

    /** True for expressions that need the native renderer instead of selectable text. */
    fun requiresNativeMathRenderer(latex: String): Boolean =
        requiresNativeRenderer(prepareLatexForRenderer(latex))

    /**
     * Replaces unsupported invisible layout commands with standard TeX spacing.
     * This preserves a generic fraction/root shape without rendering a literal
     * question mark or producing an empty formula card.
     */
    fun prepareLatexForRenderer(latex: String): String =
        replaceInvisibleLayoutCommands(normalizeEscapedModelText(latex), replacement = "\\square")

    fun formatInlineMath(text: String): String {
        val output = StringBuilder()
        var cursor = 0
        while (cursor < text.length) {
            if (text.startsWith("\\(", cursor)) {
                val end = text.indexOf("\\)", cursor + 2)
                if (end >= 0) {
                    output.append(formatMath(text.substring(cursor + 2, end)))
                    cursor = end + 2
                    continue
                }
            }
            output.append(text[cursor++])
        }
        return formatCommands(output.toString(), decorateBoxes = true)
    }

    fun formatMath(latex: String): String =
        collapseWhitespace(
            formatCommands(
                replaceInvisibleLayoutCommands(
                    normalizeEscapedModelText(latex),
                    // □ (U+25A1) is universally readable — shows clearly as an empty slot
                    // e.g. \frac{\phantom{0}}{\phantom{0}} → (□⁄□)
                    replacement = "□"
                ).trim().removePrefix("\\(").removeSuffix("\\)")
                    .removePrefix("\\[").removeSuffix("\\]"),
                decorateBoxes = true
            ).replace("{", "").replace("}", "")
        )

    fun boxedContent(latex: String): String? {
        val value = latex.trim().removeSuffix(".").trim()
        if (!value.startsWith("\\boxed{")) return null
        val open = value.indexOf('{')
        val close = matchingBrace(value, open)
        if (close < 0 || close != value.lastIndex) return null
        return formatMath(value.substring(open + 1, close))
    }

    private fun appendRichText(
        source: String,
        result: MutableList<ModelAnswerSegment>,
        isStreaming: Boolean,
        preserveBoldMarkers: Boolean = false
    ) {
        val prose = StringBuilder()
        var cursor = 0
        fun flushProse() {
            if (prose.isNotEmpty()) {
                appendText(prose.toString(), result, preserveBoldMarkers)
                prose.clear()
            }
        }
        while (cursor < source.length) {
            // Do not strip commands from the unfinished formula at the end of a
            // streaming snapshot. Earlier complete formulas can already render.
            if (isStreaming && startsMath(source, cursor) && readMathAt(source, cursor) == null) {
                flushProse()
                appendRawText(source.substring(cursor), result)
                break
            }
            val table = readMarkdownTableAt(source, cursor, preserveBoldMarkers)
            if (table != null) {
                flushProse()
                result += table.segment
                cursor = table.endExclusive
                continue
            }
            val listItem = readInlineMathListItemAt(source, cursor, isStreaming, preserveBoldMarkers)
            if (listItem != null) {
                flushProse()
                result += ModelAnswerSegment.InlineMathListItem(listItem.parts)
                cursor = listItem.endExclusive
                continue
            }
            val markerEnd = markdownBulletEnd(source, cursor)
            if (markerEnd != null) {
                prose.append("• ")
                cursor = markerEnd
                continue
            }
            // A model may show the LaTeX source as an inline-code example, for
            // example `\\begin{bmatrix}...\\end{bmatrix}`.  That is documentation,
            // not a formula to render.  Keep it verbatim so it cannot be split
            // into empty/partial formula cards.
            if (source[cursor] == '`') {
                val end = source.indexOf('`', cursor + 1)
                if (end > cursor + 1) {
                    flushProse()
                    appendRawText(source.substring(cursor, end + 1), result)
                    cursor = end + 1
                    continue
                }
            }
            val math = readMathAt(source, cursor)
            if (math == null) {
                prose.append(source[cursor++])
                continue
            }
            // Streaming small models sometimes close a math delimiter before
            // they have produced the required arguments for \frac or \sqrt.
            // Rendering that fragment natively creates a misleading empty card
            // (or a lone radical).  Present a readable text fallback until the
            // model emits a complete expression instead.
            val renderInlineDisplay = !math.isInline &&
                !requiresNativeRenderer(math.latex) &&
                isEmbeddedInlineDisplayMath(source, cursor, math)
            if (!isRenderableMath(math.latex)) {
                prose.append(readableMalformedMath(math.latex))
            } else if ((math.isInline && !requiresNativeRenderer(math.latex)) || renderInlineDisplay) {
                prose.append(formatMath(math.latex))
            } else {
                flushProse()
                result += ModelAnswerSegment.DisplayMath(math.latex.trim())
            }
            cursor = math.endExclusive
        }
        flushProse()
    }

    private data class ParsedTable(val segment: ModelAnswerSegment.Table, val endExclusive: Int)

    private fun readMarkdownTableAt(
        source: String,
        start: Int,
        preserveBoldMarkers: Boolean
    ): ParsedTable? {
        if (start > 0 && source[start - 1] != '\n' && source[start - 1] != '\r') return null
        val headerLineEnd = source.indexOf('\n', start).let { if (it < 0) source.length else it }
        val headerLine = source.substring(start, headerLineEnd).trimEnd('\r')
        if (!headerLine.contains('|')) return null
        if (headerLineEnd >= source.length) return null
        val delimStart = headerLineEnd + 1
        val delimLineEnd = source.indexOf('\n', delimStart).let { if (it < 0) source.length else it }
        val delimLine = source.substring(delimStart, delimLineEnd).trimEnd('\r')
        if (!delimLine.contains('|') || !delimLine.contains('-')) return null

        val rawHeaders = splitMarkdownTableRow(headerLine)
        val rawDelims = splitMarkdownTableRow(delimLine)
        if (rawHeaders.size < 2 || rawDelims.size != rawHeaders.size) return null
        val alignments = rawDelims.map { parseTableAlignment(it) ?: return null }

        val headers = rawHeaders.map { formatTableCell(it, preserveBoldMarkers) }
        val rows = mutableListOf<List<String>>()
        var cursor = if (delimLineEnd < source.length) delimLineEnd + 1 else source.length
        while (cursor < source.length) {
            val rowEnd = source.indexOf('\n', cursor).let { if (it < 0) source.length else it }
            val rowLine = source.substring(cursor, rowEnd).trimEnd('\r')
            if (rowLine.isBlank() || !rowLine.contains('|')) break
            val rawCells = splitMarkdownTableRow(rowLine)
            if (rawCells.isEmpty()) break
            val normalized = MutableList(headers.size) { col ->
                rawCells.getOrNull(col)?.let { formatTableCell(it, preserveBoldMarkers) }.orEmpty()
            }
            rows += normalized
            cursor = if (rowEnd < source.length) rowEnd + 1 else source.length
        }
        // Keep trailing newline boundary clean so surrounding prose doesn't get glued to the table card.
        val endExclusive = if (cursor > delimLineEnd + 1 && cursor <= source.length && source[cursor - 1] == '\n') {
            cursor - 1
        } else {
            cursor
        }
        return ParsedTable(
            segment = ModelAnswerSegment.Table(headers = headers, rows = rows, alignments = alignments),
            endExclusive = endExclusive
        )
    }

    private fun splitMarkdownTableRow(line: String): List<String> {
        val trimmed = line.trim()
        val innerStart = if (trimmed.startsWith('|')) 1 else 0
        val innerEnd = if (trimmed.endsWith('|') && !trimmed.endsWith("\\|") && trimmed.length > innerStart) {
            trimmed.length - 1
        } else {
            trimmed.length
        }
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var inCode = false
        var i = innerStart
        while (i < innerEnd) {
            val ch = trimmed[i]
            if (ch == '\\' && i + 1 < innerEnd && trimmed[i + 1] == '|') {
                current.append('|')
                i += 2
                continue
            }
            if (ch == '`') {
                inCode = !inCode
                current.append(ch)
                i++
                continue
            }
            if (ch == '|' && !inCode) {
                cells += current.toString().trim()
                current.clear()
                i++
                continue
            }
            current.append(ch)
            i++
        }
        cells += current.toString().trim()
        return cells
    }

    private fun parseTableAlignment(cell: String): TableAlignment? {
        val c = cell.trim()
        if (c.isEmpty()) return null
        val leftColon = c.startsWith(':')
        val rightColon = c.endsWith(':')
        val dashPart = c.substring(if (leftColon) 1 else 0, if (rightColon && c.length > 1) c.length - 1 else c.length)
        if (dashPart.isEmpty() || !dashPart.all { it == '-' }) return null
        return when {
            leftColon && rightColon -> TableAlignment.Center
            rightColon -> TableAlignment.Right
            else -> TableAlignment.Left
        }
    }

    private fun formatTableCell(raw: String, preserveBoldMarkers: Boolean): String {
        val out = StringBuilder(raw.length)
        var cursor = 0
        while (cursor < raw.length) {
            if (raw[cursor] == '`') {
                val end = raw.indexOf('`', cursor + 1)
                if (end > cursor + 1) {
                    out.append(raw.substring(cursor, end + 1))
                    cursor = end + 1
                    continue
                }
            }
            val math = readMathAt(raw, cursor)
            if (math != null) {
                out.append(formatMath(math.latex))
                cursor = math.endExclusive
                continue
            }
            out.append(raw[cursor++])
        }
        val formatted = formatInlineMath(out.toString())
        return if (preserveBoldMarkers) stripUnpairedBoldMarkers(formatted) else stripMarkdownEmphasis(formatted)
    }

    /**
     * Small models sometimes emit `$$n_1 \to n_2$$` inside a sentence or parentheses.
     * Keep short single-line non-structural formulas inline instead of ripping them out
     * into a full-width card between `(` and `)`.
     */
    private fun isEmbeddedInlineDisplayMath(source: String, start: Int, math: ParsedMath): Boolean {
        val trimmed = math.latex.trim()
        if (trimmed.isEmpty() || trimmed.length > 48 || trimmed.contains('\n')) return false
        var left = start - 1
        while (left >= 0 && (source[left] == ' ' || source[left] == '\t')) left--
        val hasInlineLeft = left >= 0 && source[left] != '\n' && source[left] != '\r'
        var right = math.endExclusive
        while (right < source.length && (source[right] == ' ' || source[right] == '\t')) right++
        val hasInlineRight = right < source.length && source[right] != '\n' && source[right] != '\r'
        return hasInlineLeft || hasInlineRight
    }

    private fun startsMath(source: String, start: Int): Boolean =
        source[start] == '$' || source.startsWith("\\[", start) ||
            source.startsWith("\\(", start) || source.startsWith("\\begin{", start) ||
            source.startsWith("\\boxed{", start)

    private fun readMathAt(source: String, start: Int): ParsedMath? {
        fun bounded(prefix: String, suffix: String, inline: Boolean): ParsedMath? {
            if (!source.startsWith(prefix, start)) return null
            val end = source.indexOf(suffix, start + prefix.length)
            return if (end >= 0) {
                ParsedMath(source.substring(start + prefix.length, end), end + suffix.length, inline)
            } else null
        }
        bounded("\\[", "\\]", inline = false)?.let { return it }
        bounded("$$", "$$", inline = false)?.let { return it }
        bounded("\\(", "\\)", inline = true)?.let { return it }
        if (source[start] == '$' && !source.startsWith("$$", start) &&
            (start == 0 || source[start - 1] != '$')
        ) {
            var end = start + 1
            while (end < source.length) {
                if (source[end] == '$' && (end + 1 == source.length || source[end + 1] != '$')) {
                    return ParsedMath(source.substring(start + 1, end), end + 1, isInline = true)
                }
                end++
            }
        }
        if (source.startsWith("\\begin{", start)) {
            val nameEnd = source.indexOf('}', start + 7)
            if (nameEnd >= 0) {
                val name = source.substring(start + 7, nameEnd)
                val closing = "\\end{$name}"
                val end = source.indexOf(closing, nameEnd + 1)
                if (end >= 0) return ParsedMath(source.substring(start, end + closing.length), end + closing.length, false)
            }
        }
        // Models commonly put a final boxed answer after a sentence rather than
        // on a line of its own. Keep it as a real math segment in both cases.
        if (source.startsWith("\\boxed{", start)) {
            val open = source.indexOf('{', start)
            val close = matchingBrace(source, open)
            if (close >= 0) return ParsedMath(source.substring(start, close + 1), close + 1, false)
        }
        return null
    }

    private fun readInlineMathListItemAt(
        source: String,
        start: Int,
        isStreaming: Boolean,
        preserveBoldMarkers: Boolean = false
    ): ParsedListItem? {
        val markerEnd = markdownBulletEnd(source, start) ?: return null
        val lineEnd = source.indexOf('\n', markerEnd).let { if (it < 0) source.length else it }
        val parts = parseListParts(source.substring(markerEnd, lineEnd), isStreaming, preserveBoldMarkers)
        // Only split into InlineMathListItem when the bullet truly needs inline code or a native
        // LaTeX renderer (\frac, \sqrt, etc.). Simple inline math (θ_c = 42°, n₁ → n₂, θᵢ > θ_c)
        // stays right inside prose so bullets, bold/italic, and inline math never wrap onto broken lines.
        val needsDedicatedLayout = parts.any {
            it is ModelAnswerListPart.Code ||
                (it is ModelAnswerListPart.Math && requiresNativeRenderer(it.latex))
        }
        return if (needsDedicatedLayout) {
            ParsedListItem(parts = parts, endExclusive = lineEnd)
        } else null
    }

    private fun parseListParts(
        source: String,
        isStreaming: Boolean,
        preserveBoldMarkers: Boolean = false
    ): List<ModelAnswerListPart> {
        val result = mutableListOf<ModelAnswerListPart>()
        val prose = StringBuilder()
        var cursor = 0
        fun flushProse() {
            val formatted = displayText(prose.toString(), preserveBoldMarkers)
            if (formatted.isNotBlank()) result += ModelAnswerListPart.Text(formatted)
            prose.clear()
        }
        while (cursor < source.length) {
            if (source[cursor] == '`') {
                val end = source.indexOf('`', cursor + 1)
                if (end > cursor + 1) {
                    flushProse()
                    result += ModelAnswerListPart.Code(source.substring(cursor + 1, end))
                    cursor = end + 1
                    continue
                }
            }
            val math = readMathAt(source, cursor)
            if (isStreaming && startsMath(source, cursor) && math == null) {
                flushProse()
                result += ModelAnswerListPart.Text(source.substring(cursor))
                return result
            }
            if (math != null) {
                if (isRenderableMath(math.latex)) {
                    flushProse()
                    result += ModelAnswerListPart.Math(math.latex.trim())
                } else {
                    prose.append(readableMalformedMath(math.latex))
                }
                cursor = math.endExclusive
                continue
            }
            prose.append(source[cursor++])
        }
        flushProse()
        return result
    }

    private fun appendText(
        source: String,
        result: MutableList<ModelAnswerSegment>,
        preserveBoldMarkers: Boolean = false
    ) {
        if (source.isEmpty()) return
        val formatted = displayText(source, preserveBoldMarkers)
        if (formatted.isEmpty()) return
        val previous = result.lastOrNull()
        if (previous is ModelAnswerSegment.Text) {
            result[result.lastIndex] = ModelAnswerSegment.Text(previous.text + formatted)
        } else result += ModelAnswerSegment.Text(formatted)
    }

    /** Adds inline code without processing its backslashes as LaTeX commands. */
    private fun appendRawText(source: String, result: MutableList<ModelAnswerSegment>) {
        if (source.isEmpty()) return
        val previous = result.lastOrNull()
        if (previous is ModelAnswerSegment.Text) {
            result[result.lastIndex] = ModelAnswerSegment.Text(previous.text + source)
        } else {
            result += ModelAnswerSegment.Text(source)
        }
    }

    private fun displayText(source: String, preserveBoldMarkers: Boolean = false): String {
        val inline = formatInlineMath(source)
        return if (preserveBoldMarkers) stripUnpairedBoldMarkers(inline) else stripMarkdownEmphasis(inline)
    }

    /**
     * Identifies actual Markdown list markers (`- `, `* `, `+ `) without interpreting
     * leading mathematical negatives/positives such as `-x`, `- cos(x)`, or `-4` as bullets,
     * and without mistaking `*italic*` or `* * *` horizontal rules for bullets.
     */
    private fun markdownBulletEnd(source: String, start: Int): Int? {
        val marker = source.getOrNull(start) ?: return null
        if (marker != '-' && marker != '*' && marker != '+') return null
        if (start > 0 && source[start - 1] != '\n' && source[start - 1] != '\r') return null
        var cursor = start + 1
        if (source.getOrNull(cursor) != ' ' && source.getOrNull(cursor) != '\t') return null
        while (source.getOrNull(cursor) == ' ' || source.getOrNull(cursor) == '\t') cursor++
        val lineEnd = source.indexOf('\n', cursor).let { if (it < 0) source.length else it }
        if (cursor >= lineEnd) return null
        if (marker == '*') {
            // Leave horizontal rules like "* * *" untouched for the Markdown renderer.
            val rest = source.substring(cursor, lineEnd)
            val onlyRuleChars = rest.all { it == '*' || it == ' ' || it == '\t' || it == '\r' }
            if (onlyRuleChars && rest.count { it == '*' } >= 2) return null
            return cursor
        }
        var contentStart = cursor
        while (source.startsWith("**", contentStart) || source.startsWith("__", contentStart)) contentStart += 2
        val firstContent = source.getOrNull(contentStart) ?: return null
        val startsInlineCode = firstContent == '`'
        val startsDelimitedMath = source.startsWith("\\(", contentStart) ||
            source.startsWith("\\[", contentStart) || source.startsWith("$", contentStart)
        return if (firstContent.isUpperCase() || startsInlineCode || startsDelimitedMath) cursor else null
    }

    /** Returns true for standalone Markdown horizontal rules such as `---`, `***`, `___`, or `* * *`. */
    private fun isHorizontalRuleLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 3) return false
        val marker = trimmed[0]
        if (marker != '-' && marker != '*' && marker != '_') return false
        var count = 0
        for (ch in trimmed) {
            when {
                ch == marker -> count++
                ch == ' ' || ch == '\t' -> Unit
                else -> return false
            }
        }
        return count >= 3
    }

    /** Removes Markdown bold/underline markers after code sections are isolated, keeping horizontal rules intact. */
    private fun stripMarkdownEmphasis(value: String): String =
        value.split('\n').joinToString("\n") { line ->
            if (isHorizontalRuleLine(line)) line else line.replace("**", "").replace("__", "")
        }

    /**
     * Preserves properly paired `**bold**` / `__bold__` spans and horizontal rules (`***`, `___`)
     * on each line so [HighlightedMessageText] renders real bold typography and dividers, while
     * stripping orphan markers left behind when a `DisplayMath` formula splits a line.
     */
    private fun stripUnpairedBoldMarkers(value: String): String =
        value.split('\n').joinToString("\n") { line ->
            if (isHorizontalRuleLine(line)) line
            else stripUnpairedMarkerOnLine(stripUnpairedMarkerOnLine(line, "**"), "__")
        }

    private fun stripUnpairedMarkerOnLine(line: String, marker: String): String {
        val positions = mutableListOf<Int>()
        var idx = line.indexOf(marker, 0)
        while (idx >= 0) {
            positions += idx
            idx = line.indexOf(marker, idx + marker.length)
        }
        if (positions.isEmpty() || positions.size % 2 == 0) return line
        // Drop the trailing unpaired marker (Wait: if leading is unpaired like "**: **foo**",
        // check whether pairing from the right leaves a clean non-empty span).
        val dropPos = if (positions.size >= 3 &&
            positions[0] + marker.length < line.length &&
            line[positions[0] + marker.length] in ".,:;!? "
        ) {
            positions.first()
        } else {
            positions.last()
        }
        return line.removeRange(dropPos, dropPos + marker.length)
    }

    private fun replaceInvisibleLayoutCommands(source: String, replacement: String): String {
        val commands = listOf("\\phantom", "\\hphantom", "\\vphantom")
        val output = StringBuilder()
        var cursor = 0
        while (cursor < source.length) {
            val command = commands.firstOrNull { source.startsWith("$it{", cursor) }
            if (command == null) {
                output.append(source[cursor++])
                continue
            }
            val open = cursor + command.length
            val close = matchingBrace(source, open)
            if (close < 0) {
                output.append(source[cursor++])
                continue
            }
            output.append(replacement)
            cursor = close + 1
        }
        return output.toString()
    }

    /** Recovers a common small-model typo: `\(:` is punctuation, not math. */
    private fun repairMalformedInlineDelimiters(source: String): String {
        val output = StringBuilder(source.length)
        var cursor = 0
        while (cursor < source.length) {
            if (source.startsWith("\\(", cursor)) {
                val next = source.getOrNull(cursor + 2)
                val afterEscape = source.getOrNull(cursor + 3)
                val escapedPunctuation = next == '\\' && afterEscape != null && afterEscape in ":;,"
                if ((next != null && next in ":;,") || escapedPunctuation) {
                    cursor += 2
                    continue
                }
            }
            output.append(source[cursor++])
        }
        return output.toString()
    }

    private fun requiresNativeRenderer(latex: String): Boolean {
        if (latex.contains("\\\\") || structuralCommands.any { latex.contains(it) }) return true
        var unwrapped = latex
        repeat(2) {
            unwrapped = replaceOneArgumentCommands(
                unwrapped,
                listOf("\\text", "\\textbf", "\\mathrm", "\\mathbf", "\\mathit")
            ) { it }
        }
        return unwrapped.count { it == '{' } > 2
    }

    /**
     * Only hand structurally complete TeX to the native renderer.  It is much
     * more useful to show "fraction" than a black card containing only "-".
     */
    private fun isRenderableMath(latex: String): Boolean {
        // Pre-process phantoms with \square — the same replacement prepareLatexForRenderer
        // uses — so this check validates exactly what the native renderer will receive.
        val value = replaceInvisibleLayoutCommands(
            normalizeEscapedModelText(latex).trim(),
            replacement = "\\square"
        )
        if (value.isBlank() || value.all { it.isWhitespace() || it in "-–—:;,." }) return false

        if (!allCommandsHaveArguments(value, listOf("\\dfrac", "\\tfrac", "\\frac"), 2)) return false
        if (!allCommandsHaveArguments(value, listOf("\\sqrt"), 1)) return false
        if (!allCommandsHaveArguments(value, listOf("\\boxed"), 1)) return false

        var begin = value.indexOf("\\begin{")
        while (begin >= 0) {
            val nameEnd = value.indexOf('}', begin + 7)
            if (nameEnd < 0) return false
            val name = value.substring(begin + 7, nameEnd)
            if (name.isBlank() || value.indexOf("\\end{$name}", nameEnd + 1) < 0) return false
            begin = value.indexOf("\\begin{", nameEnd + 1)
        }
        return true
    }

    private fun allCommandsHaveArguments(value: String, commands: List<String>, argumentCount: Int): Boolean {
        var index = 0
        while (index < value.length) {
            val command = commands.firstOrNull { value.startsWith(it, index) }
            if (command == null) {
                index++
                continue
            }
            var argumentStart = index + command.length
            repeat(argumentCount) {
                if (argumentStart !in value.indices || value[argumentStart] != '{') return false
                val argumentEnd = matchingBrace(value, argumentStart)
                if (argumentEnd <= argumentStart + 1) return false
                argumentStart = argumentEnd + 1
            }
            index = argumentStart
        }
        return true
    }

    private fun readableMalformedMath(latex: String): String {
        val readable = latex
            .replace("\\dfrac", "fraction")
            .replace("\\tfrac", "fraction")
            .replace("\\frac", "fraction")
            .replace("\\sqrt", "square root")
            .replace("\\boxed", "boxed")
        return formatMath(readable)
    }

    private fun isEscapedLineBreak(value: String, nextIndex: Int): Boolean {
        if (nextIndex >= value.length) return true
        val next = value[nextIndex]
        return next == '\\' || next.isWhitespace() || next.isUpperCase() ||
            next in ".,;:!?)]}*_#>-`$"
    }

    private fun isDoubleEscapedLatexStart(value: String, nextIndex: Int): Boolean {
        if (nextIndex >= value.length) return false
        if (value[nextIndex] in "[]()") return true
        var end = nextIndex
        while (end < value.length && value[end].isLetter()) end++
        if (end == nextIndex) return false
        val command = "\\" + value.substring(nextIndex, end)
        return command in commandReplacements || command in structuralCommands ||
            command in setOf("\\boxed", "\\sqrt", "\\text", "\\textbf", "\\mathrm", "\\mathbf", "\\mathit")
    }

    private fun formatCommands(source: String, decorateBoxes: Boolean): String {
        var value = source
        repeat(4) {
            value = replaceTwoArgumentCommands(value, listOf("\\dfrac", "\\tfrac", "\\frac")) { top, bottom ->
                "(${formatCommands(top, false)}⁄${formatCommands(bottom, false)})"
            }
            value = replaceOneArgumentCommands(value, listOf("\\sqrt")) { content ->
                "√(${formatCommands(content, false)})"
            }
            value = replaceOneArgumentCommands(value, listOf("\\text", "\\textbf", "\\mathrm", "\\mathbf", "\\mathit", "\\operatorname")) { it }
        }
        value = replaceOneArgumentCommands(value, listOf("\\boxed")) { content ->
            val readable = formatCommands(content, false)
            if (decorateBoxes) "⟦ $readable ⟧" else readable
        }
        value = replaceLatexCommands(value)
        value = normalizeDegreeMarkers(value)
        value = value.replace("\\left", "").replace("\\right", "")
            .replace("\\qquad", "   ").replace("\\quad", "  ")
            .replace("\\,", " ").replace("\\;", " ").replace("\\:", " ")
            .replace("\\!", "").replace("\\%", "%").replace("\\ ", " ")
        return stripUnknownCommands(convertScripts(value))
    }

    /**
     * Replaces known `\command` tokens using TeX word-boundary rules so short commands
     * like `\in`, `\to`, `\le`, `\ge`, `\ne` never corrupt longer ones like `\int`, `\top`,
     * `\left`, `\geq`, or `\neq`.
     */
    private fun replaceLatexCommands(input: String): String {
        val output = StringBuilder(input.length)
        var cursor = 0
        while (cursor < input.length) {
            if (input[cursor] == '\\' && cursor + 1 < input.length && input[cursor + 1].isLetter()) {
                var end = cursor + 1
                while (end < input.length && input[end].isLetter()) end++
                val cmd = input.substring(cursor, end)
                val replacement = commandReplacements[cmd]
                if (replacement != null) {
                    output.append(replacement)
                    // Keep trailing whitespace intact for readable formulas like "sin i" or "a × b".
                    cursor = end
                    continue
                }
                output.append(cmd)
                cursor = end
                continue
            }
            output.append(input[cursor++])
        }
        return output.toString()
    }

    /** Normalizes `^{°}`, `^°`, `^{circ}`, and bare `^circ` (when not a word prefix) to `°`. */
    private fun normalizeDegreeMarkers(input: String): String {
        val output = StringBuilder(input.length)
        var cursor = 0
        while (cursor < input.length) {
            if (input[cursor] == '^') {
                when {
                    input.startsWith("^{°}", cursor) -> {
                        output.append('°')
                        cursor += 4
                        continue
                    }
                    input.startsWith("^°", cursor) -> {
                        output.append('°')
                        cursor += 2
                        continue
                    }
                    input.startsWith("^{circ}", cursor) -> {
                        output.append('°')
                        cursor += 7
                        continue
                    }
                    input.startsWith("^circ", cursor) &&
                        (cursor + 5 >= input.length || !input[cursor + 5].isLetter()) -> {
                        output.append('°')
                        cursor += 5
                        continue
                    }
                }
            }
            output.append(input[cursor++])
        }
        return output.toString()
    }

    private fun replaceOneArgumentCommands(
        input: String,
        commands: List<String>,
        transform: (String) -> String
    ): String {
        val output = StringBuilder()
        var cursor = 0
        while (cursor < input.length) {
            val command = commands.firstOrNull { input.startsWith("$it{", cursor) }
            if (command == null) {
                output.append(input[cursor++])
                continue
            }
            val open = cursor + command.length
            val close = matchingBrace(input, open)
            if (close < 0) {
                output.append(input[cursor++])
                continue
            }
            output.append(transform(input.substring(open + 1, close)))
            cursor = close + 1
        }
        return output.toString()
    }

    private fun replaceTwoArgumentCommands(
        input: String,
        commands: List<String>,
        transform: (String, String) -> String
    ): String {
        val output = StringBuilder()
        var cursor = 0
        while (cursor < input.length) {
            val command = commands.firstOrNull { input.startsWith("$it{", cursor) }
            if (command == null) {
                output.append(input[cursor++])
                continue
            }
            val firstOpen = cursor + command.length
            val firstClose = matchingBrace(input, firstOpen)
            val secondOpen = firstClose + 1
            if (firstClose < 0 || secondOpen !in input.indices || input[secondOpen] != '{') {
                output.append(input[cursor++])
                continue
            }
            val secondClose = matchingBrace(input, secondOpen)
            if (secondClose < 0) {
                output.append(input[cursor++])
                continue
            }
            output.append(transform(input.substring(firstOpen + 1, firstClose), input.substring(secondOpen + 1, secondClose)))
            cursor = secondClose + 1
        }
        return output.toString()
    }

    private fun convertScripts(value: String): String {
        val output = StringBuilder()
        var cursor = 0
        while (cursor < value.length) {
            val marker = value[cursor]
            if (marker != '^' && marker != '_') {
                output.append(marker)
                cursor++
                continue
            }
            val isSuper = marker == '^'
            val contentStart = cursor + 1
            if (contentStart >= value.length) {
                output.append(marker)
                cursor++
                continue
            }
            val isBraced = value[contentStart] == '{'
            val (rawContent, next) = if (isBraced) {
                val close = matchingBrace(value, contentStart)
                if (close < 0) {
                    output.append(marker)
                    cursor++
                    continue
                }
                value.substring(contentStart + 1, close) to close + 1
            } else if (value[contentStart] == '(') {
                val close = matchingParen(value, contentStart)
                if (close < 0) {
                    output.append(marker)
                    cursor++
                    continue
                }
                value.substring(contentStart + 1, close) to close + 1
            } else {
                var end = contentStart
                while (end < value.length && value[end] in "+-=0123456789") end++
                if (end == contentStart && value[contentStart].isLetter()) {
                    // Guard snake_case identifiers like my_var_name / user_id from subscript conversion:
                    // only treat an unbraced letter after `_` as a math subscript when it stands alone
                    // after a single-character / Greek / non-ASCII-word base.
                    val prev = value.getOrNull(cursor - 1)
                    val prevPrev = value.getOrNull(cursor - 2)
                    val partOfAsciiWord = !isSuper &&
                        prev != null && prev.isAsciiLetter() &&
                        prevPrev != null && prevPrev.isAsciiLetter()
                    val followedByAsciiLetter = value.getOrNull(contentStart + 1)?.isAsciiLetter() == true
                    if (partOfAsciiWord || (!isSuper && followedByAsciiLetter)) {
                        output.append(marker)
                        cursor++
                        continue
                    }
                    // Consume a single math script letter (e.g. \theta_i, n_r, x^n) without swallowing ')'
                    val ch = value[contentStart]
                    val allowedSingle = if (isSuper) ch in superscriptCharacters else (ch in subscriptCharacters || ch == 'c')
                    if (!allowedSingle) {
                        output.append(marker)
                        cursor++
                        continue
                    }
                    end = contentStart + 1
                }
                if (end == contentStart) {
                    output.append(marker)
                    cursor++
                    continue
                }
                value.substring(contentStart, end) to end
            }
            val content = unwrapRedundantOuterParens(rawContent)
            val mapping = if (isSuper) superscriptCharacters else subscriptCharacters
            val converted = content.map { mapping[it] }
            when {
                content.isEmpty() -> output.append(marker)
                converted.all { it != null } -> output.append(converted.joinToString(""))
                content.length == 1 && content[0].isLetterOrDigit() -> output.append(marker).append(content)
                else -> output.append(if (isSuper) "^($content)" else "_($content)")
            }
            cursor = next
        }
        return output.toString()
    }

    private fun Char.isAsciiLetter(): Boolean = (this in 'a'..'z') || (this in 'A'..'Z')

    private fun unwrapRedundantOuterParens(raw: String): String {
        var s = raw
        while (s.length >= 2 && s.first() == '(' && matchingParen(s, 0) == s.lastIndex) {
            s = s.substring(1, s.lastIndex)
        }
        return s
    }

    private fun matchingParen(value: String, open: Int): Int {
        if (open !in value.indices || value[open] != '(') return -1
        var depth = 0
        for (index in open until value.length) {
            when (value[index]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return index
            }
        }
        return -1
    }

    private fun stripUnknownCommands(value: String): String {
        val output = StringBuilder()
        var cursor = 0
        while (cursor < value.length) {
            if (value[cursor] != '\\' || cursor + 1 >= value.length) {
                output.append(value[cursor++])
                continue
            }
            if (value[cursor + 1] == '\\') {
                output.append('\n')
                cursor += 2
                continue
            }
            var end = cursor + 1
            while (end < value.length && value[end].isLetter()) end++
            if (end == cursor + 1) {
                output.append(value[cursor++])
            } else {
                output.append(value.substring(cursor + 1, end))
                cursor = end
            }
        }
        return output.toString()
    }

    private fun matchingBrace(value: String, open: Int): Int {
        if (open !in value.indices || value[open] != '{') return -1
        var depth = 0
        for (index in open until value.length) {
            when (value[index]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return index
            }
        }
        return -1
    }

    private fun collapseWhitespace(value: String): String = value.lineSequence().joinToString("\n") { line ->
        val output = StringBuilder()
        var pendingSpace = false
        line.trim().forEach { character ->
            if (character == ' ' || character == '\t') {
                pendingSpace = output.isNotEmpty()
            } else {
                if (pendingSpace) output.append(' ')
                output.append(character)
                pendingSpace = false
            }
        }
        output.toString()
    }.trim()

    private data class ParsedMath(val latex: String, val endExclusive: Int, val isInline: Boolean)
    private data class ParsedListItem(val parts: List<ModelAnswerListPart>, val endExclusive: Int)
}
