package com.shounak.localmeshai.rag.parsing

import java.io.File

/**
 * Deterministic structure analyzer that converts page-cleaned PDF text or Markdown documents
 * into typed [MultimodalContentBlock]s without invoking any LLM or external runtime.
 */
object StructuredContentAnalyzer {

    private val MD_HEADING = Regex("""^\s{0,3}(#{1,6})\s+(.+?)\s*#*\s*$""")
    private val NUMBERED_HEADING = Regex("""^\s*(\d+(?:\.\d+){0,3})\.?\s+([A-Z][^\n]{2,80})\s*$""")
    private val MARKDOWN_IMAGE = Regex("""!\[([^\]]*)\]\(([^)\s]+)(?:\s+"([^"]*)")?\)""")
    private val CAPTION_LINE = Regex(
        """^\s*(?:Fig(?:ure|\.)?|Table|Chart|Diagram|Exhibit)\s*\d*[A-Za-z]?[:.\-–—]?\s*.+$""",
        RegexOption.IGNORE_CASE
    )
    private val FIGURE_CAPTION = Regex(
        """^\s*(?:Fig(?:ure|\.)?|Chart|Diagram|Plot|Exhibit)\s*\d*[A-Za-z]?[:.\-–—]\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val GFM_SEPARATOR = Regex("""^\s*\|?(?:\s*:?-{2,}:?\s*\|)+\s*:?-{2,}:?\s*\|?\s*$""")
    private val COLUMN_GAP = Regex("""\t+|\s{3,}""")
    private val MATH_HINT_CHARS = charArrayOf('∑', '∫', '∏', '√', '±', '≈', '≠', '≤', '≥', '∂', '∇', '∞', '∈', '∉', '⊂', '⊆', '∪', '∩', 'α', 'β', 'γ', 'δ', 'θ', 'λ', 'μ', 'σ', 'π', 'φ', 'ω', 'Δ', 'Σ', 'Π', 'Ω')
    private val LATEX_COMMANDS = Regex("""\\(?:frac|sum|int|prod|sqrt|partial|nabla|alpha|beta|gamma|theta|lambda|sigma|cdot|times|leq|geq|approx|neq|mathrm|mathbf)\b""")
    private val EQUATION_NUMBER_SUFFIX = Regex(""".+\s+\(\d+(?:\.\d+)?\)\s*$""")

    data class ParseContext(
        val initialSectionHeading: String? = null,
        val baseDir: File? = null,
        val mediaOutputDir: File? = null,
        val imageCopier: ((source: File, outDir: File, fileName: String) -> File?)? = null
    )

    /**
     * Parses Markdown or structured plain text into typed [MultimodalContentBlock]s.
     * Maintains running section headings across lines.
     */
    fun parseLines(
        text: String,
        pageIdx: Int = 0,
        context: ParseContext = ParseContext()
    ): Pair<List<MultimodalContentBlock>, String?> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        val blocks = mutableListOf<MultimodalContentBlock>()
        var currentHeading = context.initialSectionHeading
        val proseBuffer = mutableListOf<String>()
        var imageOrdinal = 0

        fun flushProse() {
            if (proseBuffer.isEmpty()) return
            val merged = proseBuffer.joinToString("\n").trim()
            proseBuffer.clear()
            if (merged.isNotEmpty()) {
                // Split very large single prose segments on blank lines into manageable text blocks
                if (merged.length <= 1_400) {
                    blocks.add(
                        MultimodalContentBlock.TextBlock(
                            text = merged,
                            pageIdx = pageIdx,
                            sectionHeading = currentHeading
                        )
                    )
                } else {
                    val parts = merged.split(Regex("""\n{2,}"""))
                    val acc = StringBuilder()
                    for (part in parts) {
                        val p = part.trim()
                        if (p.isEmpty()) continue
                        if (acc.isNotEmpty() && acc.length + p.length + 2 > 1_200) {
                            blocks.add(
                                MultimodalContentBlock.TextBlock(
                                    text = acc.toString().trim(),
                                    pageIdx = pageIdx,
                                    sectionHeading = currentHeading
                                )
                            )
                            acc.clear()
                        }
                        if (acc.isNotEmpty()) acc.append("\n\n")
                        acc.append(p)
                    }
                    if (acc.isNotEmpty()) {
                        blocks.add(
                            MultimodalContentBlock.TextBlock(
                                text = acc.toString().trim(),
                                pageIdx = pageIdx,
                                sectionHeading = currentHeading
                            )
                        )
                    }
                }
            }
        }

        fun previousContextLines(): String =
            proseBuffer.takeLast(2).joinToString(" ").trim()
                .ifBlank {
                    blocks.lastOrNull()?.let { prev ->
                        when (prev) {
                            is MultimodalContentBlock.TextBlock -> prev.text.takeLast(180)
                            else -> ""
                        }
                    }.orEmpty()
                }

        fun consumeFollowingContext(startIdx: Int): String {
            for (k in startIdx until minOf(lines.size, startIdx + 3)) {
                val cand = lines[k].trim()
                if (cand.isNotEmpty() && !MD_HEADING.matches(cand)) {
                    return cand.take(200)
                }
            }
            return ""
        }

        var i = 0
        while (i < lines.size) {
            val rawLine = lines[i]
            val trimmed = rawLine.trim()

            if (trimmed.isEmpty()) {
                if (proseBuffer.isNotEmpty() && proseBuffer.last().isNotEmpty()) {
                    proseBuffer.add("")
                }
                i++
                continue
            }

            // 1. Display LaTeX equation block: $$...$$, \[...\], or \begin{equation}...\end{equation}
            if (trimmed.startsWith("$$") || trimmed.startsWith("\\[") ||
                trimmed.startsWith("\\begin{equation") || trimmed.startsWith("\\begin{align")
            ) {
                flushProse()
                val eqLines = mutableListOf<String>()
                val singleLineClosed = (trimmed.startsWith("$$") && trimmed.length > 4 && trimmed.endsWith("$$")) ||
                    (trimmed.startsWith("\\[") && trimmed.endsWith("\\]"))
                eqLines.add(trimmed)
                var endIdx = i
                if (!singleLineClosed) {
                    val closingToken = when {
                        trimmed.startsWith("$$") -> "$$"
                        trimmed.startsWith("\\[") -> "\\]"
                        trimmed.startsWith("\\begin{align") -> "\\end{align"
                        else -> "\\end{equation"
                    }
                    var j = i + 1
                    while (j < lines.size && j - i < 24) {
                        val candidate = lines[j].trim()
                        eqLines.add(candidate)
                        endIdx = j
                        if (candidate.contains(closingToken)) break
                        j++
                    }
                }
                val eqText = eqLines.joinToString("\n").trim()
                val surrounding = listOf(previousContextLines(), consumeFollowingContext(endIdx + 1))
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                blocks.add(
                    MultimodalContentBlock.EquationBlock(
                        latex = eqText,
                        surroundingText = surrounding,
                        pageIdx = pageIdx,
                        sectionHeading = currentHeading
                    )
                )
                i = endIdx + 1
                continue
            }

            // 2. Markdown GFM pipe table
            if (trimmed.contains('|') && i + 1 < lines.size && GFM_SEPARATOR.matches(lines[i + 1].trim())) {
                flushProse()
                val tableLines = mutableListOf(trimmed, lines[i + 1].trim())
                var j = i + 2
                while (j < lines.size) {
                    val row = lines[j].trim()
                    if (row.isEmpty() || !row.contains('|')) break
                    tableLines.add(row)
                    j++
                }
                val caption = findAdjacentTableCaption(blocks, proseBuffer, lines, i, j)
                blocks.add(
                    MultimodalContentBlock.TableBlock(
                        markdownTable = normalizePipeTable(tableLines),
                        caption = caption,
                        pageIdx = pageIdx,
                        sectionHeading = currentHeading
                    )
                )
                i = j
                continue
            }

            // 3. Space-aligned multi-column table (common in PDFs; >= 3 consecutive rows with >= 2 col gaps)
            val cols = splitAlignedColumns(rawLine)
            if (cols.size >= 3) {
                var j = i + 1
                val alignedRows = mutableListOf(cols)
                while (j < lines.size) {
                    val nextTrimmed = lines[j].trim()
                    if (nextTrimmed.isEmpty()) break
                    val nextCols = splitAlignedColumns(lines[j])
                    if (nextCols.size < 2 || kotlin.math.abs(nextCols.size - cols.size) > 1) break
                    alignedRows.add(nextCols)
                    j++
                }
                if (alignedRows.size >= 3) {
                    flushProse()
                    val caption = findAdjacentTableCaption(blocks, proseBuffer, lines, i, j)
                    blocks.add(
                        MultimodalContentBlock.TableBlock(
                            markdownTable = rowsToMarkdownTable(alignedRows),
                            caption = caption,
                            pageIdx = pageIdx,
                            sectionHeading = currentHeading
                        )
                    )
                    i = j
                    continue
                }
            }

            // 4. Local Markdown image references: ![alt](path)
            val imgMatch = MARKDOWN_IMAGE.find(trimmed)
            if (imgMatch != null && !imgMatch.groupValues[2].startsWith("http://", ignoreCase = true) &&
                !imgMatch.groupValues[2].startsWith("https://", ignoreCase = true)
            ) {
                val alt = imgMatch.groupValues[1].trim()
                val rawRef = imgMatch.groupValues[2].trim()
                val title = imgMatch.groupValues[3].trim()
                val caption = listOf(alt, title).firstOrNull { it.isNotBlank() }
                val resolvedPath = resolveLocalMarkdownImage(rawRef, context, pageIdx, ++imageOrdinal)
                val surrounding = listOf(previousContextLines(), consumeFollowingContext(i + 1))
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                if (resolvedPath != null) {
                    flushProse()
                    blocks.add(
                        MultimodalContentBlock.ImageBlock(
                            localImgPath = resolvedPath,
                            caption = caption,
                            surroundingText = surrounding,
                            pageIdx = pageIdx,
                            sectionHeading = currentHeading
                        )
                    )
                    val remainder = trimmed.replace(imgMatch.value, "").trim()
                    if (remainder.isNotBlank()) {
                        proseBuffer.add(remainder)
                    }
                    i++
                    continue
                }
            }

            // 5. Section headings (Markdown # or numbered/all-caps headings)
            val heading = detectSectionHeading(trimmed)
            if (heading != null) {
                flushProse()
                currentHeading = heading
                proseBuffer.add(heading)
                i++
                continue
            }

            // 6. Standalone formula/equation line in prose
            if (looksLikeStandaloneEquation(trimmed)) {
                flushProse()
                val surrounding = listOf(previousContextLines(), consumeFollowingContext(i + 1))
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                blocks.add(
                    MultimodalContentBlock.EquationBlock(
                        latex = trimmed,
                        surroundingText = surrounding,
                        pageIdx = pageIdx,
                        sectionHeading = currentHeading
                    )
                )
                i++
                continue
            }

            proseBuffer.add(trimmed)
            i++
        }

        flushProse()
        return blocks to currentHeading
    }

    internal fun detectSectionHeading(line: String): String? {
        val md = MD_HEADING.matchEntire(line)
        if (md != null) {
            return md.groupValues[2].trim().take(120)
        }
        if (CAPTION_LINE.matches(line)) return null
        val numbered = NUMBERED_HEADING.matchEntire(line)
        if (numbered != null && !line.endsWith(".") && !line.endsWith(",")) {
            return line.take(120)
        }
        // Short ALL-CAPS headings (e.g. "1. INTRODUCTION" or "EXPERIMENTAL SETUP")
        if (line.length in 4..70 && !line.endsWith(".") && !line.endsWith(",") && !line.contains('|')) {
            val letters = line.count { it.isLetter() }
            val uppers = line.count { it.isUpperCase() }
            if (letters >= 4 && uppers.toFloat() / letters >= 0.85f && !line.contains('=')) {
                return line.take(120)
            }
        }
        return null
    }

    internal fun extractFigureCaptions(pageText: String): List<String> =
        pageText.lines().mapNotNull { raw ->
            val trimmed = raw.trim()
            if (FIGURE_CAPTION.matches(trimmed)) trimmed else null
        }

    private fun resolveLocalMarkdownImage(
        rawRef: String,
        context: ParseContext,
        pageIdx: Int,
        imageOrdinal: Int
    ): String? {
        val cleaned = rawRef.removePrefix("file://")
        val sourceFile = when {
            File(cleaned).isAbsolute -> File(cleaned)
            context.baseDir != null -> File(context.baseDir, cleaned)
            else -> File(cleaned)
        }
        if (!sourceFile.isFile) return null
        val outDir = context.mediaOutputDir ?: return sourceFile.absolutePath
        outDir.mkdirs()
        val ext = sourceFile.extension.lowercase().ifBlank { "jpg" }
        val targetName = "md_p${pageIdx + 1}_img_${imageOrdinal}.$ext"
        val customCopied = context.imageCopier?.invoke(sourceFile, outDir, targetName)
        if (customCopied != null && customCopied.isFile) return customCopied.absolutePath
        val destFile = File(outDir, targetName)
        sourceFile.copyTo(destFile, overwrite = true)
        return destFile.absolutePath
    }

    private fun findAdjacentTableCaption(
        blocks: List<MultimodalContentBlock>,
        proseBuffer: List<String>,
        lines: List<String>,
        startIdx: Int,
        endIdx: Int
    ): String? {
        val recentLine = proseBuffer.lastOrNull { it.isNotBlank() }?.trim()
            ?: (blocks.lastOrNull() as? MultimodalContentBlock.TextBlock)?.text?.lines()?.lastOrNull { it.isNotBlank() }?.trim()
        if (recentLine != null && recentLine.startsWith("Table", ignoreCase = true) && CAPTION_LINE.matches(recentLine)) {
            return recentLine
        }
        if (startIdx > 0) {
            val above = lines[startIdx - 1].trim()
            if (above.startsWith("Table", ignoreCase = true) && CAPTION_LINE.matches(above)) {
                return above
            }
        }
        if (endIdx < lines.size) {
            val below = lines[endIdx].trim()
            if (below.startsWith("Table", ignoreCase = true) && CAPTION_LINE.matches(below)) {
                return below
            }
        }
        return null
    }

    private fun splitAlignedColumns(line: String): List<String> {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return emptyList()
        return trimmed.split(COLUMN_GAP).map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun normalizePipeTable(rows: List<String>): String =
        rows.joinToString("\n") { row ->
            val t = row.trim()
            val inner = t.trim('|').split('|').joinToString(" | ") { it.trim() }
            "| $inner |"
        }

    private fun rowsToMarkdownTable(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val colCount = rows.maxOf { it.size }.coerceAtLeast(2)
        val normalizedRows = rows.map { row ->
            List(colCount) { idx -> row.getOrNull(idx).orEmpty().replace("|", "\\|") }
        }
        return buildString {
            append("| ").append(normalizedRows.first().joinToString(" | ")).append(" |\n")
            append("| ").append(List(colCount) { "---" }.joinToString(" | ")).append(" |")
            for (r in 1 until normalizedRows.size) {
                append("\n| ").append(normalizedRows[r].joinToString(" | ")).append(" |")
            }
        }
    }

    internal fun looksLikeStandaloneEquation(line: String): Boolean {
        if (line.length !in 4..180) return false
        if (CAPTION_LINE.matches(line)) return false
        if (LATEX_COMMANDS.containsMatchIn(line)) return true
        val hasMathSymbol = line.any { it in MATH_HINT_CHARS }
        val hasEquals = line.contains('=')
        if (hasMathSymbol && (hasEquals || line.count { it.isLetter() } < line.length * 0.65)) {
            return true
        }
        if (hasEquals && EQUATION_NUMBER_SUFFIX.matches(line) && !line.contains("http", ignoreCase = true)) {
            return true
        }
        return false
    }
}
