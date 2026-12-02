package com.shounak.localmeshai.rag.parsing

/**
 * Deterministically removes repeated running page headers, footers, and standalone page numbers
 * across consecutive PDF pages so layout boilerplate never pollutes embeddings or chunks.
 */
object HeaderFooterStripper {

    private val DIGIT_RUN = Regex("""\d+""")
    private val MULTI_SPACE = Regex("""\s+""")
    private val PAGE_NUMBER_ONLY = Regex(
        """^\s*(?:page\s*)?\d+(?:\s*(?:/|of)\s*\d+)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val DASHED_PAGE_NUMBER = Regex("""^\s*[-–—|•·]+\s*\d+\s*[-–—|•·]+\s*$""")
    private val BRACKETED_PAGE_NUMBER = Regex("""^\s*[\[\(]\s*\d+\s*[\]\)]\s*$""")
    private val ROMAN_PAGE_NUMBER = Regex("""^\s*[ivxlcdm]{1,6}\s*$""", RegexOption.IGNORE_CASE)

    /**
     * Strips repeated header/footer lines and edge page numbers from each page's extracted text.
     */
    fun strip(pages: List<String>): List<String> {
        if (pages.isEmpty()) return emptyList()

        val splitPages = pages.map { raw ->
            raw.replace("\r\n", "\n")
                .replace('\r', '\n')
                .lines()
                .map { it.trimEnd() }
        }

        val repeatedTop = mutableSetOf<String>()
        val repeatedBottom = mutableSetOf<String>()

        if (splitPages.size >= 2) {
            val topCounts = linkedMapOf<String, Int>()
            val bottomCounts = linkedMapOf<String, Int>()

            for (lines in splitPages) {
                val nonBlank = lines.map { it.trim() }.filter { it.isNotEmpty() }
                if (nonBlank.isEmpty()) continue

                val topSeenOnPage = hashSetOf<String>()
                for (line in nonBlank.take(2)) {
                    val norm = normalizeEdgeCandidate(line)
                    if (isEdgeBoilerplateCandidate(norm) && topSeenOnPage.add(norm)) {
                        topCounts[norm] = (topCounts[norm] ?: 0) + 1
                    }
                }

                val bottomSeenOnPage = hashSetOf<String>()
                for (line in nonBlank.takeLast(2)) {
                    val norm = normalizeEdgeCandidate(line)
                    if (isEdgeBoilerplateCandidate(norm) && bottomSeenOnPage.add(norm)) {
                        bottomCounts[norm] = (bottomCounts[norm] ?: 0) + 1
                    }
                }
            }

            // Require recurrence across at least half the pages (min 2) for 4+ page PDFs,
            // or >= 2 pages on short 2-3 page PDFs.
            val threshold = if (splitPages.size <= 3) 2 else maxOf(2, (splitPages.size + 1) / 2)
            topCounts.forEach { (norm, count) ->
                if (count >= threshold) repeatedTop.add(norm)
            }
            bottomCounts.forEach { (norm, count) ->
                if (count >= threshold) repeatedBottom.add(norm)
            }
        }

        return splitPages.map { lines ->
            val trimmed = lines.toMutableList()

            // Trim leading blank lines
            while (trimmed.isNotEmpty() && trimmed.first().isBlank()) trimmed.removeAt(0)
            // Trim trailing blank lines
            while (trimmed.isNotEmpty() && trimmed.last().isBlank()) trimmed.removeAt(trimmed.lastIndex)

            // Check top edge lines (up to 2 non-blank lines)
            var topChecked = 0
            while (trimmed.isNotEmpty() && topChecked < 2) {
                val line = trimmed.first().trim()
                if (line.isEmpty()) {
                    trimmed.removeAt(0)
                    continue
                }
                val norm = normalizeEdgeCandidate(line)
                if (norm in repeatedTop || isStandalonePageNumber(line, isStrictEdge = topChecked == 0)) {
                    trimmed.removeAt(0)
                    topChecked++
                } else {
                    break
                }
            }

            // Check bottom edge lines (up to 2 non-blank lines)
            var bottomChecked = 0
            while (trimmed.isNotEmpty() && bottomChecked < 2) {
                val line = trimmed.last().trim()
                if (line.isEmpty()) {
                    trimmed.removeAt(trimmed.lastIndex)
                    continue
                }
                val norm = normalizeEdgeCandidate(line)
                if (norm in repeatedBottom || isStandalonePageNumber(line, isStrictEdge = bottomChecked == 0)) {
                    trimmed.removeAt(trimmed.lastIndex)
                    bottomChecked++
                } else {
                    break
                }
            }

            trimmed.joinToString("\n").trim()
        }
    }

    internal fun normalizeEdgeCandidate(line: String): String =
        line.trim()
            .lowercase()
            .replace(DIGIT_RUN, "#")
            .replace(MULTI_SPACE, " ")

    private fun isEdgeBoilerplateCandidate(normalized: String): Boolean {
        if (normalized.isEmpty() || normalized.length > 140) return false
        // Skip markdown headings cleanly so identical section titles don't disappear accidentally
        if (normalized.startsWith("#")) return false
        return true
    }

    private fun isStandalonePageNumber(line: String, isStrictEdge: Boolean): Boolean {
        val trimmed = line.trim()
        if (PAGE_NUMBER_ONLY.matches(trimmed)) return true
        if (DASHED_PAGE_NUMBER.matches(trimmed)) return true
        if (BRACKETED_PAGE_NUMBER.matches(trimmed)) return true
        if (isStrictEdge && ROMAN_PAGE_NUMBER.matches(trimmed)) return true
        return false
    }
}
