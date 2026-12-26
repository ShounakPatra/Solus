package com.shounak.localmeshai.utils

import com.shounak.localmeshai.utils.CodeSyntaxHighlighter.CodeLanguage
import com.shounak.localmeshai.utils.CodeSyntaxHighlighter.TokenKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatLinkAndCodeHighlightTest {

    @Test
    fun detectsBareDomainsWwwAndUrlsWithoutFalsePositives() {
        val bare = ChatLinkDetector.detectLinkAt("Visit example.com.", 6)
        assertNotNull(bare)
        assertEquals("example.com", bare!!.displayText)
        assertEquals("https://example.com", bare.url)

        val www = ChatLinkDetector.detectLinkAt("Open www.example.com/docs today", 5)
        assertNotNull(www)
        assertEquals("www.example.com/docs", www!!.displayText)
        assertEquals("https://www.example.com/docs", www.url)

        val full = ChatLinkDetector.detectLinkAt("See (https://github.com/ShounakPatra/Solus)", 5)
        assertNotNull(full)
        assertEquals("https://github.com/ShounakPatra/Solus", full!!.url)

        assertEquals("https://example.com", ChatLinkDetector.standaloneDomainUrl("example.com"))
        assertEquals("https://example.com", ChatLinkDetector.normalizeLinkUrl("example.com"))

        assertNull(ChatLinkDetector.normalizeLinkUrl("javascript:alert(1)"))
        assertNull(ChatLinkDetector.standaloneDomainUrl("/path/to/passwords.txt"))
        assertNull(ChatLinkDetector.standaloneDomainUrl("model-Q4_K_M.gguf"))
        assertNull(ChatLinkDetector.standaloneDomainUrl("java.io"))
        assertNull(ChatLinkDetector.detectLinkAt("email user@example.com", 11))
        assertNull(ChatLinkDetector.detectLinkAt("call console.log()", 5))
    }

    @Test
    fun releaseNotesParserLinksInlineCodeAndBareDomains() {
        val spans = ReleaseNotesMarkdownParser.parseInline("Replace `example.com` or visit docs.rust-lang.org/book.")
        val inlineDomain = spans.first { it.text == "example.com" }
        assertTrue(inlineDomain.code)
        assertEquals("https://example.com", inlineDomain.linkUrl)

        val bareDomain = spans.first { it.text == "docs.rust-lang.org/book" }
        assertEquals("https://docs.rust-lang.org/book", bareDomain.linkUrl)

        val pathSpans = ReleaseNotesMarkdownParser.parseInline("Edit `/path/to/passwords.txt` now.")
        val pathSpan = pathSpans.first { it.text == "/path/to/passwords.txt" }
        assertTrue(pathSpan.code)
        assertNull(pathSpan.linkUrl)
    }

    @Test
    fun resolvesAliasesAndInfoStringsProperly() {
        assertEquals(CodeLanguage.JavaScript, CodeSyntaxHighlighter.resolve("js", "").language)
        assertEquals("JavaScript", CodeSyntaxHighlighter.resolve("javascript title=\"app.js\"", "").displayLabel)
        assertEquals(CodeLanguage.Bash, CodeSyntaxHighlighter.resolve("bash", "").language)
        assertEquals(CodeLanguage.Shell, CodeSyntaxHighlighter.resolve("sh", "").language)
        assertEquals(CodeLanguage.Cmd, CodeSyntaxHighlighter.resolve("bat", "").language)
        assertEquals("CMD", CodeSyntaxHighlighter.resolve("cmd", "").displayLabel)
        assertEquals(CodeLanguage.PowerShell, CodeSyntaxHighlighter.resolve("ps1", "").language)
        assertEquals("PowerShell", CodeSyntaxHighlighter.resolve("pwsh", "").displayLabel)
        assertEquals(CodeLanguage.Rust, CodeSyntaxHighlighter.resolve("rs", "").language)
        assertEquals("Rust", CodeSyntaxHighlighter.resolve("rust", "").displayLabel)
    }

    @Test
    fun autoDetectsUntaggedCodeBlocks() {
        assertEquals(
            CodeLanguage.Bash,
            CodeSyntaxHighlighter.resolve("", "hydra -L /path/to/passwords.txt -P /path/to/possible.txt example.com ssh").language
        )
        assertEquals(
            CodeLanguage.PowerShell,
            CodeSyntaxHighlighter.resolve("", "Get-Process | Where-Object { \$_.CPU -gt 10 }").language
        )
        assertEquals(
            CodeLanguage.Cmd,
            CodeSyntaxHighlighter.resolve("", "@echo off\nsetlocal\necho %ERRORLEVEL%").language
        )
        assertEquals(
            CodeLanguage.Rust,
            CodeSyntaxHighlighter.resolve("", "pub fn greet(name: &str) -> String {\n    println!(\"{}\", name);\n    name.to_string()\n}").language
        )
        assertEquals(
            CodeLanguage.JavaScript,
            CodeSyntaxHighlighter.resolve("", "const greet = (name) => {\n  console.log(`Hi \${name}`);\n};").language
        )
    }

    @Test
    fun tokenizesShellCmdPowerShellJavaScriptAndRust() {
        val shTokens = CodeSyntaxHighlighter.tokenize("hydra -L /tmp/u.txt -P /tmp/p.txt", CodeLanguage.Shell)
        assertTrue(shTokens.any { it.kind == TokenKind.FunctionOrCommand })
        assertTrue(shTokens.any { it.kind == TokenKind.FlagOrVariable })

        val cmdTokens = CodeSyntaxHighlighter.tokenize("REM comment\n@echo %PATH% /s", CodeLanguage.Cmd)
        assertTrue(cmdTokens.any { it.kind == TokenKind.Comment })
        assertTrue(cmdTokens.any { it.kind == TokenKind.FlagOrVariable })

        val psTokens = CodeSyntaxHighlighter.tokenize("Get-ChildItem \$env:PATH -Force", CodeLanguage.PowerShell)
        assertTrue(psTokens.any { it.kind == TokenKind.FunctionOrCommand })
        assertTrue(psTokens.any { it.kind == TokenKind.FlagOrVariable })

        val jsTokens = CodeSyntaxHighlighter.tokenize("const msg = 'hi'; console.log(42);", CodeLanguage.JavaScript)
        assertTrue(jsTokens.any { it.kind == TokenKind.Keyword })
        assertTrue(jsTokens.any { it.kind == TokenKind.StringLiteral })
        assertTrue(jsTokens.any { it.kind == TokenKind.Number })

        val rsTokens = CodeSyntaxHighlighter.tokenize("fn first<'a>(s: &'a str) -> &'a str { println!(\"ok\"); s }", CodeLanguage.Rust)
        assertTrue(rsTokens.any { it.kind == TokenKind.Keyword })
        assertTrue(rsTokens.any { it.kind == TokenKind.OperatorOrMacro })
        assertTrue(rsTokens.any { it.kind == TokenKind.StringLiteral })
        assertTrue(rsTokens.any { it.kind == TokenKind.TypeOrTag })
    }

    @Test
    fun formatterParsesTildeAndNestedBacktickFences() {
        val tilde = ModelAnswerFormatter.parse("~~~powershell\nWrite-Host 'hi'\n~~~")
        val tildeCode = tilde.single() as ModelAnswerSegment.Code
        assertEquals("powershell", tildeCode.language)
        assertEquals("Write-Host 'hi'", tildeCode.code)

        val nested = ModelAnswerFormatter.parse("````markdown\n```rust\nfn main() {}\n```\n````")
        val nestedCode = nested.single() as ModelAnswerSegment.Code
        assertEquals("markdown", nestedCode.language)
        assertFalse(nestedCode.code.isBlank())
        assertTrue(nestedCode.code.contains("```rust"))
    }
}
