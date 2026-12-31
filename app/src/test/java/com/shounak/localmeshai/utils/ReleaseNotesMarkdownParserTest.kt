package com.shounak.localmeshai.utils

import com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.Block
import com.shounak.localmeshai.utils.ReleaseNotesMarkdownParser.TableAlign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseNotesMarkdownParserTest {

    @Test
    fun parsesHtmlReleaseHeaderBadgesLinkedSvgAndTable() {
        val raw = """
            <div align="center">
              <h1>Solus <strong>v7.2.0</strong></h1>
              <p>
                <a href="https://github.com/ShounakPatra/Solus/releases/download/v7.2.0/app-release.apk">
                  <img src="https://raw.githubusercontent.com/ShounakPatra/Solus/main/docs/assets/download-solus-apk.svg?v=7.2.0" alt="Download Solus APK — v7.2.0">
                </a>
              </p>
              <p>
                <img src="https://img.shields.io/badge/version-v7.2.0-0EA5E9?style=for-the-badge" alt="Version">
                <img src="https://img.shields.io/badge/ABI-arm64--v8a-22C55E" alt="ARM64">
              </p>
            </div>
            <table>
              <thead><tr><th>Property</th><th>Value</th></tr></thead>
              <tbody><tr><td>Package ID</td><td><code>com.shounak.localmeshai</code></td></tr></tbody>
            </table>
        """.trimIndent()

        val blocks = ReleaseNotesMarkdownParser.parse(raw)
        val heading = blocks.filterIsInstance<Block.Heading>().first()
        assertEquals(1, heading.level)
        assertTrue(heading.centered)
        assertTrue(heading.spans.any { it.text.contains("v7.2.0") && it.bold })

        val mediaRows = blocks.filterIsInstance<Block.MediaRow>()
        assertTrue(mediaRows.isNotEmpty())
        val svgItem = mediaRows.flatMap { it.items }.first { it.isSvg && it.badge == null }
        assertEquals("Download Solus APK — v7.2.0", svgItem.alt)
        assertEquals("https://github.com/ShounakPatra/Solus/releases/download/v7.2.0/app-release.apk", svgItem.linkUrl)

        val badges = mediaRows.flatMap { it.items }.mapNotNull { it.badge }
        assertEquals(2, badges.size)
        assertEquals("version", badges[0].label)
        assertEquals("v7.2.0", badges[0].message)
        assertEquals("0EA5E9", badges[0].colorHex)
        assertEquals("arm64-v8a", badges[1].message)

        val table = blocks.filterIsInstance<Block.Table>().single()
        assertEquals(2, table.headers.size)
        assertEquals(1, table.rows.size)
        assertTrue(table.rows[0][1].any { it.text == "com.shounak.localmeshai" && it.code })
    }

    @Test
    fun parsesMarkdownListsChecklistsBlockquotesCodeBlocksImagesAndLinks() {
        val raw = """
            ## Changes
            - **Fast** loading with `DNDEBUG` and *smooth* UI
              - Nested ~~old~~ item
            - [x] Fixed update menu
            - [ ] Optional follow-up

            1. First step
            2. Second step with [GitHub](https://github.com/ShounakPatra/Solus)

            > Quoted note with https://x.com/shounakpatra

            ![Screenshot](https://example.com/screen.png)

            ```kotlin
            val ok = true
            ```

            | Col A | Col B |
            | :--- | ---: |
            | left | right |
        """.trimIndent()

        val blocks = ReleaseNotesMarkdownParser.parse(raw)
        assertTrue(blocks.any { it is Block.Heading && it.level == 2 })

        val listItems = blocks.filterIsInstance<Block.ListItem>()
        assertEquals(6, listItems.size)
        assertTrue(listItems[0].spans.any { it.text == "Fast" && it.bold })
        assertTrue(listItems[0].spans.any { it.text == "DNDEBUG" && it.code })
        assertTrue(listItems[0].spans.any { it.text == "smooth" && it.italic })
        assertEquals(1, listItems[1].indent)
        assertTrue(listItems[1].spans.any { it.text == "old" && it.strikethrough })
        assertEquals(true, listItems[2].checked)
        assertEquals(false, listItems[3].checked)
        assertEquals(1, listItems[4].orderedIndex)
        assertTrue(listItems[5].spans.any { it.text == "GitHub" && it.linkUrl == "https://github.com/ShounakPatra/Solus" })

        val quote = blocks.filterIsInstance<Block.BlockQuote>().single()
        val quotePara = quote.blocks.filterIsInstance<Block.Paragraph>().single()
        assertTrue(quotePara.spans.any { it.linkUrl == "https://x.com/shounakpatra" })

        val image = blocks.filterIsInstance<Block.ImageBlock>().single()
        assertEquals("https://example.com/screen.png", image.imageUrl)
        assertEquals("Screenshot", image.alt)

        val code = blocks.filterIsInstance<Block.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val ok = true", code.code)

        val table = blocks.filterIsInstance<Block.Table>().single()
        assertEquals(listOf(TableAlign.LEFT, TableAlign.RIGHT), table.alignments)
    }

    @Test
    fun rejectsUnsafeSchemesForImagesAndLinks() {
        assertFalse(ReleaseNotesMarkdownParser.isSafeLinkUrl("javascript:alert(1)"))
        assertFalse(ReleaseNotesMarkdownParser.isSafeImageUrl("http://insecure.example/img.png"))
        assertTrue(ReleaseNotesMarkdownParser.isSafeImageUrl("https://raw.githubusercontent.com/ShounakPatra/Solus/main/img.png"))
        assertNotNull(ReleaseNotesMarkdownParser.parseShieldsBadge("https://img.shields.io/badge/Android-11%2B-3DDC84"))
    }

    @Test
    fun preservesQuantNamesAndLinksWithUnderscores() {
        val line = "- 4B mmproj Q8_0 (0.37 GB): [↓ Official](https://huggingface.co/mradermacher/DeepSeek-V4-Pro-Qwen3.5-4B-GGUF/resolve/main/DeepSeek-V4-Pro-Qwen3.5-4B.mmproj-Q8_0.gguf) and 9B Q3_K_M / Q4_K_M / UD-Q2_K_XL"
        val item = ReleaseNotesMarkdownParser.parse(line).filterIsInstance<Block.ListItem>().single()
        assertFalse("Underscores inside quant names must not become italic", item.spans.any { it.italic })
        val linkSpan = item.spans.firstOrNull { it.linkUrl != null }
        assertNotNull("Expected clickable link span", linkSpan)
        assertEquals("↓ Official", linkSpan!!.text)
        assertEquals(
            "https://huggingface.co/mradermacher/DeepSeek-V4-Pro-Qwen3.5-4B-GGUF/resolve/main/DeepSeek-V4-Pro-Qwen3.5-4B.mmproj-Q8_0.gguf",
            linkSpan.linkUrl
        )
        val joined = item.spans.joinToString("") { it.text }
        assertTrue(joined.contains("Q8_0"))
        assertTrue(joined.contains("Q3_K_M"))
        assertTrue(joined.contains("Q4_K_M"))
        assertTrue(joined.contains("UD-Q2_K_XL"))
    }

    @Test
    fun parsesDetailsSummaryBlocksAsCollapsibleSections() {
        val raw = """
            <details>
            <summary><strong>How to run</strong></summary>

            - Phone: import the GGUF
            </details>
        """.trimIndent()
        val details = ReleaseNotesMarkdownParser.parse(raw).filterIsInstance<Block.Details>().single()
        assertFalse(details.defaultOpen)
        assertTrue(details.summary.any { it.text == "How to run" && it.bold })
        assertTrue(details.blocks.any { it is Block.ListItem })
    }
}
