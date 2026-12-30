package com.shounak.localmeshai.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import com.shounak.localmeshai.utils.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindInChatAndReleaseNotesTest {

    @Test
    fun `findSubstringRangesIgnoreCase finds case-insensitive partial and multiple matches`() {
        val text = "Hello shell, hello world!"
        val ranges = findSubstringRangesIgnoreCase(text, "hel")
        assertEquals(listOf(0..2, 7..9, 13..15), ranges)
        assertEquals(listOf("Hel", "hel", "hel"), ranges.map { text.substring(it) })
    }

    @Test
    fun `findSubstringRangesIgnoreCase returns empty list when query is blank or absent`() {
        assertTrue(findSubstringRangesIgnoreCase("Hello Solus", "").isEmpty())
        assertTrue(findSubstringRangesIgnoreCase("Hello Solus", "   ").isEmpty())
        assertTrue(findSubstringRangesIgnoreCase("Hello Solus", "xyz").isEmpty())
    }

    @Test
    fun `applyFindInChatHighlights adds span styles for all matches and distinguishes focused message`() {
        val base = AnnotatedString("First match and second MATCH here")
        val unfocused = applyFindInChatHighlights(base, query = "match", isFocusedMessage = false)
        val focused = applyFindInChatHighlights(base, query = "match", isFocusedMessage = true)

        assertEquals(2, unfocused.spanStyles.size)
        assertEquals(2, focused.spanStyles.size)
        assertEquals(6, unfocused.spanStyles[0].start)
        assertEquals(11, unfocused.spanStyles[0].end)
        assertEquals(23, unfocused.spanStyles[1].start)
        assertEquals(28, unfocused.spanStyles[1].end)
        assertEquals(com.shounak.localmeshai.ui.theme.AccentBlue, focused.spanStyles[0].item.background)
        assertTrue(unfocused.spanStyles[0].item.background != focused.spanStyles[0].item.background)
    }

    @Test
    fun `applyFindInChatHighlights returns unchanged text on 0 matches`() {
        val base = AnnotatedString("Offline chat response")
        val highlighted = applyFindInChatHighlights(base, query = "missing", isFocusedMessage = true)
        assertEquals(base.text, highlighted.text)
        assertEquals(0, highlighted.spanStyles.size)
    }

    @Test
    fun `formatReleaseNotes strips GitHub HTML badges tags and decodes entities cleanly`() {
        val raw = """
            <div align="center">
              <h1>Solus <strong>v7.0.7</strong></h1>
              <p><a href="https://github.com/ShounakPatra/Solus"><img src="https://img.shields.io/badge/Android-30+-green" alt="Android" /></a></p>
              <p>Offline AI &amp; private inference&nbsp;on mobile</p>
            </div>
            <h2>What&#39;s Changed</h2>
            <ul>
              <li>Fixed Find in chat highlighting &amp; buttons</li>
              <li>Added <b>offline</b> Stable Diffusion GGUF support</li>
            </ul>
        """.trimIndent()

        val cleaned = AppUpdateManager.formatReleaseNotes(raw)
        assertFalse("Cleaned release notes must not contain raw HTML tags: $cleaned", cleaned.contains('<'))
        assertFalse(cleaned.contains('>'))
        assertTrue(cleaned.contains("Solus v7.0.7"))
        assertTrue(cleaned.contains("Offline AI & private inference on mobile"))
        assertTrue(cleaned.contains("What's Changed"))
        assertTrue(cleaned.contains("• Fixed Find in chat highlighting & buttons"))
        assertTrue(cleaned.contains("• Added offline Stable Diffusion GGUF support"))
    }

    @Test
    fun `formatMarkdownSegmentWithOffsetMap renders ATX headings rules and blockquotes with exact offsets`() {
        val source = "### Analysis of Example 20\n### 2. Where does **Refraction** vs. TIR occur?\n> Key note\n---"
        val formatted = formatMarkdownSegmentWithOffsetMap(source, Color.Cyan)
        val rendered = formatted.annotatedString.text

        assertFalse("Must not leak raw ### markers: $rendered", rendered.contains("###"))
        assertTrue(rendered.contains("Analysis of Example 20"))
        assertTrue(rendered.contains("2. Where does Refraction vs. TIR occur?"))
        assertTrue(rendered.contains("│ Key note"))
        assertTrue(rendered.contains("────────────────"))

        // Heading text must carry bold/semibold + scaled font size spans
        assertTrue(formatted.annotatedString.spanStyles.any {
            it.start == 0 && it.end == "Analysis of Example 20".length && it.item.fontSize.value >= 17f
        })
        // Offset map must stay strictly in-bounds and map "Analysis" to index 0
        val analysisRawIdx = source.indexOf("Analysis")
        assertEquals(0, formatted.rawToAnnotatedOffsets[analysisRawIdx])
        assertEquals(rendered.length, formatted.rawToAnnotatedOffsets[source.length])
    }

    @Test
    fun `formatMarkdownSegmentWithOffsetMap styles math subscripts and preserves snake_case`() {
        val source = "Critical angle (θ_c), media (n_(incident) > n_(transmitted)), user_id."
        val formatted = formatMarkdownSegmentWithOffsetMap(source, Color.Cyan)
        val rendered = formatted.annotatedString.text

        assertTrue(rendered.contains("(θc)"))
        assertTrue(rendered.contains("(nincident > ntransmitted)"))
        assertTrue(rendered.contains("user_id"))
        assertTrue(formatted.annotatedString.spanStyles.any {
            it.item.baselineShift == androidx.compose.ui.text.style.BaselineShift.Subscript
        })
    }

    @Test
    fun `formatMarkdownSegmentWithOffsetMap parses nested bold and italic without leaking raw stars`() {
        val source = "**How are *you* doing today?**\n**bold *italic***\n*italic with **bold** inside*\n**use `a * b` here**\n2 * 3 = 6"
        val formatted = formatMarkdownSegmentWithOffsetMap(source, Color.Cyan)
        val rendered = formatted.annotatedString.text

        assertEquals(
            "How are you doing today?\nbold italic\nitalic with bold inside\nuse a * b here\n2 * 3 = 6",
            rendered
        )

        val youStart = rendered.indexOf("you")
        val youEnd = youStart + 3
        assertTrue(formatted.annotatedString.spanStyles.any {
            it.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold &&
                it.start <= youStart && it.end >= youEnd
        })
        assertTrue(formatted.annotatedString.spanStyles.any {
            it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic &&
                it.start == youStart && it.end == youEnd
        })

        // Nested bold inside italic
        val innerBoldStart = rendered.indexOf("bold", startIndex = rendered.indexOf("italic with"))
        val innerBoldEnd = innerBoldStart + 4
        assertTrue(formatted.annotatedString.spanStyles.any {
            it.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold &&
                it.start == innerBoldStart && it.end == innerBoldEnd
        })

        // Exact offset map for "you"
        assertEquals(youStart, formatted.rawToAnnotatedOffsets[source.indexOf("you")])
        assertEquals(rendered.length, formatted.rawToAnnotatedOffsets[source.length])
    }
}
