package com.shounak.localmeshai.utils

/**
 * Pure-Kotlin parser for GitHub release notes and repository Markdown files containing
 * Markdown and/or HTML blocks (headings, paragraphs, nested/ordered/task lists, blockquotes,
 * fenced code blocks, GFM/HTML tables, collapsible <details>/<summary> sections, dividers,
 * inline links/formatting, shields.io badges, SVG banners, and raster images).
 */
internal object ReleaseNotesMarkdownParser {

    enum class TableAlign { LEFT, CENTER, RIGHT }

    data class InlineSpan(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strikethrough: Boolean = false,
        val code: Boolean = false,
        val subscript: Boolean = false,
        val linkUrl: String? = null
    )

    data class ShieldsBadge(
        val label: String,
        val message: String,
        val colorHex: String?
    )

    data class MediaItem(
        val imageUrl: String,
        val alt: String,
        val linkUrl: String? = null,
        val badge: ShieldsBadge? = null,
        val isSvg: Boolean = false
    )

    sealed interface Block {
        data class Heading(val level: Int, val spans: List<InlineSpan>, val centered: Boolean = false) : Block
        data class Paragraph(val spans: List<InlineSpan>, val centered: Boolean = false) : Block
        data class ListItem(
            val spans: List<InlineSpan>,
            val indent: Int = 0,
            val orderedIndex: Int? = null,
            val checked: Boolean? = null
        ) : Block
        data class BlockQuote(val blocks: List<Block>) : Block
        data class Details(
            val summary: List<InlineSpan>,
            val blocks: List<Block>,
            val defaultOpen: Boolean = false
        ) : Block
        data class CodeBlock(val language: String, val code: String) : Block
        data class Table(
            val headers: List<List<InlineSpan>>,
            val rows: List<List<List<InlineSpan>>>,
            val alignments: List<TableAlign>
        ) : Block
        data class MediaRow(val items: List<MediaItem>, val centered: Boolean = false) : Block
        data class ImageBlock(
            val imageUrl: String,
            val alt: String,
            val linkUrl: String? = null,
            val centered: Boolean = false,
            val isSvg: Boolean = false
        ) : Block
        data object Divider : Block
    }

    private val HTML_COMMENT = Regex("""<!--[\s\S]*?-->""")
    private val HTML_SCRIPT_STYLE = Regex("""<(script|style)\b[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE)
    private val HTML_TAG_ATTR = Regex("""([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")
    private val HTML_DETAILS = Regex("""<details\b([^>]*)>\s*(?:<summary\b[^>]*>([\s\S]*?)</summary>)?([\s\S]*?)</details>""", RegexOption.IGNORE_CASE)
    private val HTML_TABLE = Regex("""<table\b[^>]*>[\s\S]*?</table>""", RegexOption.IGNORE_CASE)
    private val HTML_TR = Regex("""<tr\b[^>]*>([\s\S]*?)</tr>""", RegexOption.IGNORE_CASE)
    private val HTML_CELL = Regex("""<(th|td)\b([^>]*)>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE)
    private val HTML_HEADING = Regex("""<h([1-6])\b([^>]*)>([\s\S]*?)</h\1>""", RegexOption.IGNORE_CASE)
    private val HTML_LI = Regex("""<li\b[^>]*>([\s\S]*?)</li>""", RegexOption.IGNORE_CASE)
    private val HTML_BLOCKQUOTE = Regex("""<blockquote\b[^>]*>([\s\S]*?)</blockquote>""", RegexOption.IGNORE_CASE)
    private val HTML_PRE_CODE = Regex("""<pre\b[^>]*>\s*(?:<code\b([^>]*)>)?([\s\S]*?)(?:</code>)?\s*</pre>""", RegexOption.IGNORE_CASE)
    private val HTML_P_OR_DIV_OPEN = Regex("""^<(p|div)\b([^>]*)>$""", RegexOption.IGNORE_CASE)
    private val HTML_P_OR_DIV_CLOSE = Regex("""^</(p|div)>$""", RegexOption.IGNORE_CASE)
    private val HTML_LINKED_IMG = Regex("""<a\b([^>]*)>\s*<img\b([^>]*)>\s*</a>""", RegexOption.IGNORE_CASE)
    private val HTML_IMG = Regex("""<img\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val HTML_HR = Regex("""<hr\s*/?>""", RegexOption.IGNORE_CASE)
    private val HTML_BR = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val MD_LINKED_IMG = Regex("""\[!\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)\]\(([^)\s]+)(?:\s+"[^"]*")?\)""")
    private val MD_IMG = Regex("""!\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)""")
    private val MD_HEADING = Regex("""^\s{0,3}(#{1,6})\s+(.*)$""")
    private val MD_DIVIDER = Regex("""^\s*(?:[-*_]\s*){3,}$""")
    private val MD_FENCE = Regex("""^\s*(`{3,}|~{3,})\s*([^\s`~]*)\s*$""")
    private val MD_TASK_ITEM = Regex("""^(\s*)[-*+]\s+\[([ xX])\]\s+(.*)$""")
    private val MD_BULLET_ITEM = Regex("""^(\s*)[-*+•]\s+(.*)$""")
    private val MD_ORDERED_ITEM = Regex("""^(\s*)(\d+)\.\s+(.*)$""")
    private val MD_BLOCKQUOTE = Regex("""^\s*>\s?(.*)$""")
    private val MD_TABLE_SEP = Regex("""^\s*\|?(?:\s*:?-{2,}:?\s*\|)+\s*:?-{2,}:?\s*\|?\s*$""")
    private val NUMERIC_ENTITY = Regex("""&#(x?[0-9a-fA-F]+);""")
    private val SHIELDS_PATH = Regex("""^/badge/([^?]+)""", RegexOption.IGNORE_CASE)
    private val HTML_INLINE_OPEN = Regex("""^<(a|strong|b|em|i|del|s|code|sub|sup)\b([^>]*)>""", RegexOption.IGNORE_CASE)

    fun isSafeLinkUrl(url: String?): Boolean {
        val u = url?.trim().orEmpty()
        return u.startsWith("https://", ignoreCase = true) ||
            u.startsWith("http://", ignoreCase = true) ||
            u.startsWith("mailto:", ignoreCase = true)
    }

    fun isSafeImageUrl(url: String?): Boolean {
        return url?.trim().orEmpty().startsWith("https://", ignoreCase = true)
    }

    fun isSvgUrl(url: String): Boolean {
        val clean = url.substringBefore('?').substringBefore('#').lowercase()
        return clean.endsWith(".svg") || url.contains("img.shields.io/", ignoreCase = true)
    }

    fun parseShieldsBadge(url: String, alt: String = ""): ShieldsBadge? {
        if (!url.contains("img.shields.io/", ignoreCase = true)) return null
        val withoutScheme = url.substringAfter("://", "")
        val pathAndQuery = withoutScheme.substringAfter('/', "")
        val path = "/" + pathAndQuery.substringBefore('?')
        val query = pathAndQuery.substringAfter('?', "")
        val queryMap = query.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null else urlDecode(pair.substring(0, idx)).lowercase() to urlDecode(pair.substring(idx + 1))
        }.toMap()

        SHIELDS_PATH.find(path)?.let { match ->
            val raw = match.groupValues[1]
            val sentinel = "\u0000"
            val parts = raw.replace("--", sentinel).split('-')
            if (parts.size >= 3) {
                val label = urlDecode(parts[0].replace(sentinel, "-").replace('_', ' ')).trim()
                val color = parts.last().trim().removePrefix("#").takeIf { isHexColor(it) }
                val message = urlDecode(parts.subList(1, parts.size - 1).joinToString("-").replace(sentinel, "-").replace('_', ' ')).trim()
                if (label.isNotBlank() || message.isNotBlank()) {
                    return ShieldsBadge(label = label, message = message, colorHex = color)
                }
            } else if (parts.size == 2) {
                val label = urlDecode(parts[0].replace(sentinel, "-").replace('_', ' ')).trim()
                val color = parts.last().trim().removePrefix("#").takeIf { isHexColor(it) }
                if (label.isNotBlank()) {
                    return ShieldsBadge(label = "", message = label, colorHex = color)
                }
            }
        }
        val label = queryMap["label"].orEmpty()
        val color = queryMap["color"]?.removePrefix("#")?.takeIf { isHexColor(it) }
        val message = alt.trim().ifBlank { path.substringAfterLast('/').replace('-', ' ').replace('_', ' ') }
        return if (message.isNotBlank() || label.isNotBlank()) ShieldsBadge(label, message, color) else null
    }

    private fun isHexColor(s: String): Boolean =
        (s.length == 3 || s.length == 6) && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    private fun urlDecode(value: String): String = try {
        java.net.URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    fun decodeHtmlEntities(input: String): String {
        var out = input
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'")
            .replace("&apos;", "'", ignoreCase = true)
            .replace("&middot;", "·", ignoreCase = true)
            .replace("&bull;", "•", ignoreCase = true)
            .replace("&mdash;", "—", ignoreCase = true)
            .replace("&ndash;", "–", ignoreCase = true)
            .replace("&copy;", "©", ignoreCase = true)
            .replace("&reg;", "®", ignoreCase = true)
            .replace("&trade;", "™", ignoreCase = true)
        out = NUMERIC_ENTITY.replace(out) { m ->
            val token = m.groupValues[1]
            val codePoint = if (token.startsWith("x", ignoreCase = true)) {
                token.substring(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (codePoint != null && codePoint in 1..0x10FFFF) {
                String(Character.toChars(codePoint))
            } else {
                m.value
            }
        }
        return out
    }

    fun parse(raw: String): List<Block> {
        if (raw.isBlank()) return emptyList()
        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        text = HTML_COMMENT.replace(text, "")
        text = HTML_SCRIPT_STYLE.replace(text, "")

        val blocks = mutableListOf<Block>()
        val tokenMap = mutableMapOf<String, Block>()
        var tokenIndex = 0
        fun storeToken(block: Block): String {
            val key = "\uE000SOLUS_BLK_${tokenIndex++}\uE001"
            tokenMap[key] = block
            return "\n$key\n"
        }

        // Preserve <details><summary>...</summary>...</details> as collapsible accordion blocks.
        text = HTML_DETAILS.replace(text) { m ->
            val attrs = m.groupValues[1]
            val defaultOpen = Regex("""\bopen\b""", RegexOption.IGNORE_CASE).containsMatchIn(attrs)
            val summaryRaw = m.groupValues[2].trim().ifBlank { "Details" }
            val bodyRaw = m.groupValues[3]
            val innerBlocks = parse(bodyRaw)
            if (innerBlocks.isEmpty()) "\n"
            else storeToken(Block.Details(parseInline(summaryRaw), innerBlocks, defaultOpen))
        }
        text = HTML_PRE_CODE.replace(text) { m ->
            val langAttr = parseAttr(m.groupValues[1], "class").orEmpty()
            val lang = Regex("""language-([a-zA-Z0-9_+-]+)""").find(langAttr)?.groupValues?.get(1).orEmpty()
            val code = decodeHtmlEntities(m.groupValues[2]).trim('\n')
            storeToken(Block.CodeBlock(lang, code))
        }
        text = HTML_TABLE.replace(text) { m ->
            parseHtmlTable(m.value)?.let(::storeToken) ?: "\n"
        }
        text = HTML_BLOCKQUOTE.replace(text) { m ->
            val inner = parse(m.groupValues[1])
            if (inner.isEmpty()) "\n" else storeToken(Block.BlockQuote(inner))
        }
        text = HTML_HEADING.replace(text) { m ->
            val level = m.groupValues[1].toIntOrNull()?.coerceIn(1, 6) ?: 2
            val centered = m.groupValues[2].contains("center", ignoreCase = true)
            val spans = parseInline(m.groupValues[3])
            if (spans.isEmpty()) "\n" else storeToken(Block.Heading(level, spans, centered))
        }
        text = HTML_LI.replace(text) { m ->
            "\n- " + m.groupValues[1].replace("\n", " ").trim() + "\n"
        }
        text = Regex("""</?(?:ul|ol)\b[^>]*>""", RegexOption.IGNORE_CASE).replace(text, "\n")
        text = HTML_HR.replace(text, "\n---\n")
        text = HTML_BR.replace(text, "\n")
        text = Regex("""</?(?:thead|tbody|tfoot|section|header|footer|article|main)\b[^>]*>""", RegexOption.IGNORE_CASE).replace(text, "\n")

        val alignStack = ArrayDeque<Boolean>()
        fun isCentered() = alignStack.any { it }

        val lines = text.lines()
        var i = 0
        val paragraphBuf = mutableListOf<String>()
        val mediaBuf = mutableListOf<MediaItem>()

        fun flushParagraph() {
            if (paragraphBuf.isEmpty()) return
            val joined = paragraphBuf.joinToString("\n").trim()
            paragraphBuf.clear()
            if (joined.isNotEmpty()) {
                val spans = parseInline(joined)
                if (spans.isNotEmpty()) {
                    blocks.add(Block.Paragraph(spans, centered = isCentered()))
                }
            }
        }

        fun flushMedia() {
            if (mediaBuf.isEmpty()) return
            val items = mediaBuf.toList()
            mediaBuf.clear()
            if (items.size == 1 && items[0].badge == null && !items[0].isSvg) {
                blocks.add(
                    Block.ImageBlock(
                        imageUrl = items[0].imageUrl,
                        alt = items[0].alt,
                        linkUrl = items[0].linkUrl,
                        centered = isCentered(),
                        isSvg = false
                    )
                )
            } else {
                blocks.add(Block.MediaRow(items, centered = isCentered()))
            }
        }

        while (i < lines.size) {
            val rawLine = lines[i]
            val trimmed = rawLine.trim()

            val tokenBlock = tokenMap[trimmed]
            if (tokenBlock != null) {
                flushParagraph()
                flushMedia()
                val adjusted = when (tokenBlock) {
                    is Block.Heading -> if (isCentered() && !tokenBlock.centered) tokenBlock.copy(centered = true) else tokenBlock
                    else -> tokenBlock
                }
                blocks.add(adjusted)
                i++
                continue
            }

            val openMatch = HTML_P_OR_DIV_OPEN.find(trimmed)
            if (openMatch != null) {
                flushParagraph()
                flushMedia()
                val centered = openMatch.groupValues[2].contains("center", ignoreCase = true)
                alignStack.addLast(centered)
                i++
                continue
            }
            if (HTML_P_OR_DIV_CLOSE.matches(trimmed)) {
                flushParagraph()
                flushMedia()
                if (alignStack.isNotEmpty()) alignStack.removeLast()
                i++
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                flushMedia()
                i++
                continue
            }

            val fenceMatch = MD_FENCE.find(rawLine)
            if (fenceMatch != null) {
                flushParagraph()
                flushMedia()
                val marker = fenceMatch.groupValues[1]
                val lang = fenceMatch.groupValues[2]
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(marker)) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++
                blocks.add(Block.CodeBlock(lang, codeLines.joinToString("\n")))
                continue
            }

            val mediaItems = extractStandaloneMedia(trimmed)
            if (mediaItems != null && mediaItems.isNotEmpty()) {
                flushParagraph()
                mediaBuf.addAll(mediaItems)
                i++
                continue
            }

            flushMedia()

            if (MD_DIVIDER.matches(trimmed)) {
                flushParagraph()
                blocks.add(Block.Divider)
                i++
                continue
            }

            if (i + 1 < lines.size && rawLine.contains('|') && MD_TABLE_SEP.matches(lines[i + 1])) {
                flushParagraph()
                val headerCells = splitTableRow(rawLine).map { parseInline(it) }
                val alignments = splitTableRow(lines[i + 1]).map { sep ->
                    val s = sep.trim()
                    when {
                        s.startsWith(':') && s.endsWith(':') -> TableAlign.CENTER
                        s.endsWith(':') -> TableAlign.RIGHT
                        else -> TableAlign.LEFT
                    }
                }
                i += 2
                val rows = mutableListOf<List<List<InlineSpan>>>()
                while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                    rows.add(splitTableRow(lines[i]).map { parseInline(it) })
                    i++
                }
                blocks.add(Block.Table(headerCells, rows, alignments))
                continue
            }

            val headingMatch = MD_HEADING.find(rawLine)
            if (headingMatch != null) {
                flushParagraph()
                val level = headingMatch.groupValues[1].length.coerceIn(1, 6)
                blocks.add(Block.Heading(level, parseInline(headingMatch.groupValues[2].trim()), centered = isCentered()))
                i++
                continue
            }

            val quoteMatch = MD_BLOCKQUOTE.find(rawLine)
            if (quoteMatch != null) {
                flushParagraph()
                val quoteLines = mutableListOf<String>()
                while (i < lines.size) {
                    val qm = MD_BLOCKQUOTE.find(lines[i]) ?: break
                    quoteLines.add(qm.groupValues[1])
                    i++
                }
                blocks.add(Block.BlockQuote(parse(quoteLines.joinToString("\n"))))
                continue
            }

            val taskMatch = MD_TASK_ITEM.find(rawLine)
            if (taskMatch != null) {
                flushParagraph()
                val indent = (taskMatch.groupValues[1].replace("\t", "  ").length / 2).coerceIn(0, 4)
                val checked = taskMatch.groupValues[2].equals("x", ignoreCase = true)
                blocks.add(Block.ListItem(parseInline(taskMatch.groupValues[3].trim()), indent = indent, checked = checked))
                i++
                continue
            }

            val bulletMatch = MD_BULLET_ITEM.find(rawLine)
            if (bulletMatch != null) {
                flushParagraph()
                val indent = (bulletMatch.groupValues[1].replace("\t", "  ").length / 2).coerceIn(0, 4)
                blocks.add(Block.ListItem(parseInline(bulletMatch.groupValues[2].trim()), indent = indent))
                i++
                continue
            }

            val orderedMatch = MD_ORDERED_ITEM.find(rawLine)
            if (orderedMatch != null) {
                flushParagraph()
                val indent = (orderedMatch.groupValues[1].replace("\t", "  ").length / 2).coerceIn(0, 4)
                val num = orderedMatch.groupValues[2].toIntOrNull() ?: 1
                blocks.add(Block.ListItem(parseInline(orderedMatch.groupValues[3].trim()), indent = indent, orderedIndex = num))
                i++
                continue
            }

            if (Regex("""^</?[a-zA-Z][a-zA-Z0-9]*\b[^>]*>$""").matches(trimmed)) {
                i++
                continue
            }

            paragraphBuf.add(trimmed)
            i++
        }

        flushParagraph()
        flushMedia()
        return blocks
    }

    private fun parseHtmlTable(tableHtml: String): Block.Table? {
        val headers = mutableListOf<List<InlineSpan>>()
        val rows = mutableListOf<List<List<InlineSpan>>>()
        val alignments = mutableListOf<TableAlign>()
        for (trMatch in HTML_TR.findAll(tableHtml)) {
            val cells = HTML_CELL.findAll(trMatch.groupValues[1]).toList()
            if (cells.isEmpty()) continue
            val isHeaderRow = cells.all { it.groupValues[1].equals("th", ignoreCase = true) } && headers.isEmpty()
            val parsedCells = cells.map { parseInline(it.groupValues[3].replace("\n", " ").trim()) }
            if (isHeaderRow) {
                headers.addAll(parsedCells)
                cells.forEach { cell ->
                    val attrs = cell.groupValues[2].lowercase()
                    alignments.add(
                        when {
                            attrs.contains("center") -> TableAlign.CENTER
                            attrs.contains("right") -> TableAlign.RIGHT
                            else -> TableAlign.LEFT
                        }
                    )
                }
            } else {
                rows.add(parsedCells)
            }
        }
        return if (headers.isEmpty() && rows.isEmpty()) null else Block.Table(headers, rows, alignments)
    }

    private fun extractStandaloneMedia(trimmed: String): List<MediaItem>? {
        val items = mutableListOf<MediaItem>()
        var remainder = trimmed

        remainder = HTML_LINKED_IMG.replace(remainder) { m ->
            val linkUrl = parseAttr(m.groupValues[1], "href")?.let(::decodeHtmlEntities)?.takeIf(::isSafeLinkUrl)
            val imgAttrs = m.groupValues[2]
            val src = parseAttr(imgAttrs, "src")?.let(::decodeHtmlEntities).orEmpty()
            val alt = parseAttr(imgAttrs, "alt")?.let(::decodeHtmlEntities).orEmpty()
            if (isSafeImageUrl(src)) {
                items.add(
                    MediaItem(
                        imageUrl = src,
                        alt = alt.ifBlank { parseAttr(m.groupValues[1], "title")?.let(::decodeHtmlEntities).orEmpty() },
                        linkUrl = linkUrl,
                        badge = parseShieldsBadge(src, alt),
                        isSvg = isSvgUrl(src)
                    )
                )
            }
            " "
        }

        remainder = HTML_IMG.replace(remainder) { m ->
            val imgAttrs = m.groupValues[1]
            val src = parseAttr(imgAttrs, "src")?.let(::decodeHtmlEntities).orEmpty()
            val alt = parseAttr(imgAttrs, "alt")?.let(::decodeHtmlEntities).orEmpty()
            if (isSafeImageUrl(src)) {
                items.add(
                    MediaItem(
                        imageUrl = src,
                        alt = alt,
                        linkUrl = null,
                        badge = parseShieldsBadge(src, alt),
                        isSvg = isSvgUrl(src)
                    )
                )
            }
            " "
        }

        remainder = MD_LINKED_IMG.replace(remainder) { m ->
            val alt = decodeHtmlEntities(m.groupValues[1])
            val src = decodeHtmlEntities(m.groupValues[2])
            val linkUrl = decodeHtmlEntities(m.groupValues[3]).takeIf(::isSafeLinkUrl)
            if (isSafeImageUrl(src)) {
                items.add(
                    MediaItem(
                        imageUrl = src,
                        alt = alt,
                        linkUrl = linkUrl,
                        badge = parseShieldsBadge(src, alt),
                        isSvg = isSvgUrl(src)
                    )
                )
            }
            " "
        }

        remainder = MD_IMG.replace(remainder) { m ->
            val alt = decodeHtmlEntities(m.groupValues[1])
            val src = decodeHtmlEntities(m.groupValues[2])
            if (isSafeImageUrl(src)) {
                items.add(
                    MediaItem(
                        imageUrl = src,
                        alt = alt,
                        linkUrl = null,
                        badge = parseShieldsBadge(src, alt),
                        isSvg = isSvgUrl(src)
                    )
                )
            }
            " "
        }

        val cleaned = remainder.replace(Regex("""</?(?:a|p|div|span|center)\b[^>]*>""", RegexOption.IGNORE_CASE), "").trim()
        return if (items.isNotEmpty() && cleaned.isEmpty()) items else null
    }

    private fun parseAttr(attrs: String, name: String): String? {
        for (match in HTML_TAG_ATTR.findAll(attrs)) {
            if (match.groupValues[1].equals(name, ignoreCase = true)) {
                return match.groupValues[2].ifEmpty {
                    match.groupValues[3].ifEmpty { match.groupValues[4] }
                }
            }
        }
        return null
    }

    private fun splitTableRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith('|')) s = s.substring(1)
        if (s.endsWith('|')) s = s.substring(0, s.length - 1)
        // Avoid splitting escaped pipes \| inside cells.
        val cells = mutableListOf<String>()
        val buf = StringBuilder()
        var idx = 0
        while (idx < s.length) {
            if (s[idx] == '\\' && idx + 1 < s.length && s[idx + 1] == '|') {
                buf.append('|')
                idx += 2
            } else if (s[idx] == '|') {
                cells.add(buf.toString().trim())
                buf.setLength(0)
                idx++
            } else {
                buf.append(s[idx])
                idx++
            }
        }
        cells.add(buf.toString().trim())
        return cells
    }

    /** Strict CommonMark word-boundary helper so Q3_K_M, Q8_0, snake_case, and URLs never become italic. */
    internal fun isUnderscoreOpeningEdge(text: String, index: Int): Boolean {
        val prev = if (index > 0) text[index - 1] else ' '
        val next = if (index + 1 < text.length) text[index + 1] else ' '
        return !prev.isLetterOrDigit() && prev != '_' && !next.isWhitespace()
    }

    internal fun isUnderscoreClosingEdge(text: String, index: Int): Boolean {
        val prev = if (index > 0) text[index - 1] else ' '
        val next = if (index + 1 < text.length) text[index + 1] else ' '
        return !prev.isWhitespace() && !next.isLetterOrDigit() && next != '_'
    }

    private fun findBalancedParenClose(text: String, startIndex: Int): Int {
        var depth = 0
        for (idx in startIndex until text.length) {
            when (text[idx]) {
                '(' -> depth++
                ')' -> if (depth == 0) return idx else depth--
                ' ', '\t', '\n' -> return -1
            }
        }
        return -1
    }

    /**
     * Single-pass scanner for inline Markdown & HTML. Properly ignores intraword underscores
     * (`Q3_K_M`, `mmproj-Q8_0.gguf`, `UD-Q2_K_XL`), preserves URLs with underscores/parens,
     * and handles nested emphasis/code inside links and headings.
     */
    fun parseInline(
        input: String,
        bold: Boolean = false,
        italic: Boolean = false,
        strikethrough: Boolean = false,
        code: Boolean = false,
        subscript: Boolean = false,
        linkUrl: String? = null
    ): List<InlineSpan> {
        if (input.isEmpty()) return emptyList()
        val out = mutableListOf<InlineSpan>()
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                val decoded = decodeHtmlEntities(plain.toString())
                plain.setLength(0)
                if (decoded.isNotEmpty()) {
                    out.add(InlineSpan(decoded, bold, italic, strikethrough, code, subscript, linkUrl))
                }
            }
        }

        val n = input.length
        var i = 0
        while (i < n) {
            val ch = input[i]

            // 1. Inline code: `...`
            if (ch == '`') {
                val end = input.indexOf('`', startIndex = i + 1)
                if (end > i + 1) {
                    flushPlain()
                    val inner = decodeHtmlEntities(input.substring(i + 1, end))
                    out.add(InlineSpan(inner, bold, italic, strikethrough, code = true, subscript = subscript, linkUrl = linkUrl))
                    i = end + 1
                    continue
                }
            }

            // 2. HTML inline tags (<a>, <strong>, <b>, <em>, <i>, <del>, <s>, <code>, <sub>, <sup>)
            if (ch == '<') {
                // Angle-bracket autolink <https://...>
                if (input.startsWith("<http://", i, ignoreCase = true) ||
                    input.startsWith("<https://", i, ignoreCase = true)
                ) {
                    val close = input.indexOf('>', startIndex = i + 1)
                    if (close > i + 1) {
                        val rawUrl = decodeHtmlEntities(input.substring(i + 1, close))
                        if (!rawUrl.any(Char::isWhitespace) && isSafeLinkUrl(rawUrl)) {
                            flushPlain()
                            out.add(InlineSpan(rawUrl, bold, italic, strikethrough, code, subscript, rawUrl))
                            i = close + 1
                            continue
                        }
                    }
                }
                val openTag = HTML_INLINE_OPEN.find(input.substring(i))
                if (openTag != null) {
                    val tagName = openTag.groupValues[1].lowercase()
                    val attrs = openTag.groupValues[2]
                    val closeMarker = "</$tagName>"
                    val bodyStart = i + openTag.value.length
                    val closeIdx = input.indexOf(closeMarker, startIndex = bodyStart, ignoreCase = true)
                    if (closeIdx >= bodyStart) {
                        flushPlain()
                        val body = input.substring(bodyStart, closeIdx)
                        when (tagName) {
                            "a" -> {
                                val href = parseAttr(attrs, "href")?.let(::decodeHtmlEntities)?.takeIf(::isSafeLinkUrl)
                                out.addAll(parseInline(body, bold, italic, strikethrough, code, subscript, href ?: linkUrl))
                            }
                            "strong", "b" -> out.addAll(parseInline(body, true, italic, strikethrough, code, subscript, linkUrl))
                            "em", "i" -> out.addAll(parseInline(body, bold, true, strikethrough, code, subscript, linkUrl))
                            "del", "s" -> out.addAll(parseInline(body, bold, italic, true, code, subscript, linkUrl))
                            "code" -> out.add(InlineSpan(decodeHtmlEntities(body.replace(Regex("""<[^>]+>"""), "")), bold, italic, strikethrough, code = true, subscript = subscript, linkUrl = linkUrl))
                            "sub", "sup" -> out.addAll(parseInline(body, bold, italic, strikethrough, code, subscript = true, linkUrl = linkUrl))
                        }
                        i = closeIdx + closeMarker.length
                        continue
                    }
                }
                // Strip stray harmless inline HTML tags like <span>, </span>, <wbr>
                if (i + 1 < n && (input[i + 1].isLetter() || input[i + 1] == '/')) {
                    val close = input.indexOf('>', startIndex = i + 1)
                    if (close > i + 1 && close - i < 80) {
                        val tagInner = input.substring(i + 1, close)
                        if (tagInner.matches(Regex("""/?[a-zA-Z][a-zA-Z0-9]*(\s+[^<>]*)?"""))) {
                            i = close + 1
                            continue
                        }
                    }
                }
            }

            // 3. Markdown link: [label](url) (supports nested brackets/parens inside URLs)
            if (ch == '[') {
                val closeBracket = input.indexOf(']', startIndex = i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < n && input[closeBracket + 1] == '(') {
                    val closeParen = findBalancedParenClose(input, closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = input.substring(i + 1, closeBracket)
                        val rawUrlPart = input.substring(closeBracket + 2, closeParen).trim()
                        val rawUrl = rawUrlPart.substringBefore(' ').trim()
                        val safeUrl = decodeHtmlEntities(rawUrl).takeIf(::isSafeLinkUrl)
                        flushPlain()
                        out.addAll(parseInline(label, bold, italic, strikethrough, code, subscript, safeUrl ?: linkUrl))
                        i = closeParen + 1
                        continue
                    }
                }
            }

            // 4. Bare autolink: https://... or http://...
            if ((ch == 'h' || ch == 'H') &&
                (input.startsWith("https://", i, ignoreCase = true) || input.startsWith("http://", i, ignoreCase = true))
            ) {
                var end = i
                while (end < n && !input[end].isWhitespace() && input[end] !in "<>") {
                    end++
                }
                var urlStr = input.substring(i, end)
                while (urlStr.isNotEmpty() && urlStr.last() in ".,;:!?'\"") {
                    urlStr = urlStr.dropLast(1)
                }
                // Trim unmatched trailing ')' from parenthesized prose like (https://example.com)
                while (urlStr.endsWith(')') && urlStr.count { it == ')' } > urlStr.count { it == '(' }) {
                    urlStr = urlStr.dropLast(1)
                }
                val safeUrl = decodeHtmlEntities(urlStr).takeIf(::isSafeLinkUrl)
                if (safeUrl != null && urlStr.length > 8) {
                    flushPlain()
                    out.add(InlineSpan(safeUrl, bold, italic, strikethrough, code, subscript, safeUrl))
                    i += urlStr.length
                    continue
                }
            }

            // 5. Bold / italic / bold-italic with `*`
            if (ch == '*') {
                val marker = when {
                    input.startsWith("***", i) -> "***"
                    input.startsWith("**", i) -> "**"
                    else -> "*"
                }
                val contentStart = i + marker.length
                val end = input.indexOf(marker, startIndex = contentStart)
                if (end > contentStart && !input.substring(contentStart, end).contains('\n')) {
                    val body = input.substring(contentStart, end)
                    if (body.isNotBlank() && !body.startsWith(' ')) {
                        flushPlain()
                        when (marker) {
                            "***" -> out.addAll(parseInline(body, bold = true, italic = true, strikethrough, code, subscript, linkUrl))
                            "**" -> out.addAll(parseInline(body, bold = true, italic = italic, strikethrough, code, subscript, linkUrl))
                            else -> out.addAll(parseInline(body, bold = bold, italic = true, strikethrough, code, subscript, linkUrl))
                        }
                        i = end + marker.length
                        continue
                    }
                }
            }

            // 6. Bold `__...__` / italic `_..._` ONLY at strict word boundaries (never inside Q3_K_M / filenames / URLs)
            if (ch == '_' && isUnderscoreOpeningEdge(input, i)) {
                val marker = if (input.startsWith("__", i)) "__" else "_"
                val contentStart = i + marker.length
                var searchFrom = contentStart
                var foundEnd = -1
                while (searchFrom < n) {
                    val candidate = input.indexOf(marker, startIndex = searchFrom)
                    if (candidate < 0) break
                    if (input.substring(contentStart, candidate).contains('\n')) break
                    val closingEdgeIdx = candidate + marker.length - 1
                    if (candidate > contentStart && isUnderscoreClosingEdge(input, closingEdgeIdx)) {
                        foundEnd = candidate
                        break
                    }
                    searchFrom = candidate + 1
                }
                if (foundEnd > contentStart) {
                    flushPlain()
                    val body = input.substring(contentStart, foundEnd)
                    if (marker == "__") {
                        out.addAll(parseInline(body, bold = true, italic = italic, strikethrough, code, subscript, linkUrl))
                    } else {
                        out.addAll(parseInline(body, bold = bold, italic = true, strikethrough, code, subscript, linkUrl))
                    }
                    i = foundEnd + marker.length
                    continue
                }
            }

            // 7. Strikethrough: ~~...~~
            if (ch == '~' && input.startsWith("~~", i)) {
                val contentStart = i + 2
                val end = input.indexOf("~~", startIndex = contentStart)
                if (end > contentStart && !input.substring(contentStart, end).contains('\n')) {
                    flushPlain()
                    out.addAll(parseInline(input.substring(contentStart, end), bold, italic, strikethrough = true, code, subscript, linkUrl))
                    i = end + 2
                    continue
                }
            }

            // 8. Escaped markdown punctuation like \* \_ \| \[ \]
            if (ch == '\\' && i + 1 < n && input[i + 1] in "\\`*_{}[]()#+-.!|~") {
                plain.append(input[i + 1])
                i += 2
                continue
            }

            plain.append(ch)
            i++
        }

        flushPlain()
        return out
    }
}
