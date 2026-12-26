package com.shounak.localmeshai.utils

import java.util.Locale

/**
 * Pure-Kotlin, regex-free code language identifier and tokenizer.
 * Safe across Android ICU versions and linear-time for live streaming code blocks.
 */
object CodeSyntaxHighlighter {

    enum class CodeLanguage(val displayName: String, val accentArgb: Long) {
        JavaScript("JavaScript", 0xFFFACC15),
        TypeScript("TypeScript", 0xFF38BDF8),
        Bash("Bash", 0xFF4ADE80),
        Shell("Shell", 0xFF4ADE80),
        Cmd("CMD", 0xFF60A5FA),
        PowerShell("PowerShell", 0xFF3B82F6),
        Rust("Rust", 0xFFFB923C),
        Python("Python", 0xFFFACC15),
        Kotlin("Kotlin", 0xFFA78BFA),
        Java("Java", 0xFFF87171),
        C("C", 0xFF93C5FD),
        Cpp("C++", 0xFF818CF8),
        CSharp("C#", 0xFFC084FC),
        Go("Go", 0xFF22D3EE),
        Ruby("Ruby", 0xFFFB7185),
        Php("PHP", 0xFF818CF8),
        Swift("Swift", 0xFFFB923C),
        Dart("Dart", 0xFF38BDF8),
        Sql("SQL", 0xFF2DD4BF),
        Json("JSON", 0xFFFBBF24),
        Yaml("YAML", 0xFFFB7185),
        Toml("TOML", 0xFF94A3B8),
        Ini("INI", 0xFF94A3B8),
        Html("HTML", 0xFFFB923C),
        Xml("XML", 0xFF38BDF8),
        Css("CSS", 0xFF60A5FA),
        Markdown("Markdown", 0xFF94A3B8),
        Diff("Diff", 0xFF4ADE80),
        Dockerfile("Dockerfile", 0xFF38BDF8),
        Makefile("Makefile", 0xFF94A3B8),
        Gradle("Gradle", 0xFF4ADE80),
        Lua("Lua", 0xFF60A5FA),
        Perl("Perl", 0xFF93C5FD),
        R("R", 0xFF60A5FA),
        Scala("Scala", 0xFFFB7185),
        GraphQl("GraphQL", 0xFFE879F9),
        Latex("LaTeX", 0xFF2DD4BF),
        PlainText("Text", 0xFF94A3B8)
    }

    data class ResolvedLanguage(
        val language: CodeLanguage,
        val displayLabel: String,
        val wasAutoDetected: Boolean = false
    )

    enum class TokenKind {
        Comment,
        StringLiteral,
        Keyword,
        FunctionOrCommand,
        TypeOrTag,
        Number,
        FlagOrVariable,
        OperatorOrMacro,
        DiffAdded,
        DiffRemoved,
        DiffHeader
    }

    data class Token(val start: Int, val end: Int, val kind: TokenKind)

    private val ALIASES: Map<String, CodeLanguage> = buildMap {
        fun add(lang: CodeLanguage, vararg names: String) {
            names.forEach { put(it, lang) }
        }
        add(CodeLanguage.JavaScript, "javascript", "js", "mjs", "cjs", "jsx", "node", "nodejs", "es6", "ecmascript")
        add(CodeLanguage.TypeScript, "typescript", "ts", "mts", "cts", "tsx")
        add(CodeLanguage.Bash, "bash", "zsh", "fish", "ksh", "bash-script")
        add(CodeLanguage.Shell, "sh", "shell", "console", "terminal", "shellsession", "shell-session", "posix", "dash", "ash")
        add(CodeLanguage.Cmd, "cmd", "bat", "batch", "dos", "cmd.exe", "winbatch", "commandprompt", "msdos")
        add(CodeLanguage.PowerShell, "powershell", "pwsh", "ps1", "psm1", "psd1", "ps", "posh")
        add(CodeLanguage.Rust, "rust", "rs", "rustlang")
        add(CodeLanguage.Python, "python", "py", "python3", "py3", "pyi")
        add(CodeLanguage.Kotlin, "kotlin", "kt", "kts")
        add(CodeLanguage.Java, "java", "jdk")
        add(CodeLanguage.C, "c", "h")
        add(CodeLanguage.Cpp, "cpp", "c++", "cc", "cxx", "hpp", "hh", "hxx", "ino")
        add(CodeLanguage.CSharp, "csharp", "cs", "c#", "dotnet")
        add(CodeLanguage.Go, "go", "golang")
        add(CodeLanguage.Ruby, "ruby", "rb")
        add(CodeLanguage.Php, "php")
        add(CodeLanguage.Swift, "swift")
        add(CodeLanguage.Dart, "dart", "flutter")
        add(CodeLanguage.Sql, "sql", "sqlite", "mysql", "postgres", "postgresql", "tsql", "plsql")
        add(CodeLanguage.Json, "json", "jsonc", "json5", "jsonl")
        add(CodeLanguage.Yaml, "yaml", "yml")
        add(CodeLanguage.Toml, "toml")
        add(CodeLanguage.Ini, "ini", "cfg", "conf", "config", "properties", "env", "dotenv")
        add(CodeLanguage.Html, "html", "htm", "xhtml")
        add(CodeLanguage.Xml, "xml", "svg", "plist", "xsl", "xsd")
        add(CodeLanguage.Css, "css", "scss", "sass", "less")
        add(CodeLanguage.Markdown, "markdown", "md")
        add(CodeLanguage.Diff, "diff", "patch")
        add(CodeLanguage.Dockerfile, "dockerfile", "docker")
        add(CodeLanguage.Makefile, "makefile", "make", "mk")
        add(CodeLanguage.Gradle, "gradle", "groovy")
        add(CodeLanguage.Lua, "lua")
        add(CodeLanguage.Perl, "perl", "pl")
        add(CodeLanguage.R, "r", "rlang")
        add(CodeLanguage.Scala, "scala", "sc")
        add(CodeLanguage.GraphQl, "graphql", "gql")
        add(CodeLanguage.Latex, "latex", "tex")
        add(CodeLanguage.PlainText, "text", "txt", "plain", "plaintext", "code", "output", "log")
    }

    private val GENERIC_TAGS = hashSetOf("", "code", "text", "txt", "plain", "plaintext", "output")

    fun resolve(rawTag: String, code: String): ResolvedLanguage {
        val cleanedTag = extractLanguageToken(rawTag)
        val lower = cleanedTag.lowercase(Locale.ROOT)
        val mapped = ALIASES[lower]
        if (mapped != null && lower !in GENERIC_TAGS) {
            return ResolvedLanguage(mapped, mapped.displayName, wasAutoDetected = false)
        }
        if (lower in GENERIC_TAGS) {
            val detected = detectLanguage(code)
            if (detected != CodeLanguage.PlainText) {
                return ResolvedLanguage(detected, detected.displayName, wasAutoDetected = true)
            }
            return ResolvedLanguage(
                language = CodeLanguage.PlainText,
                displayLabel = if (lower.isEmpty() || lower == "code") "Code" else "Text",
                wasAutoDetected = false
            )
        }
        return ResolvedLanguage(
            language = CodeLanguage.PlainText,
            displayLabel = cleanedTag.uppercase(Locale.ROOT),
            wasAutoDetected = false
        )
    }

    private fun extractLanguageToken(rawTag: String): String {
        val trimmed = rawTag.trim().removePrefix("language-").removePrefix("lang-")
            .removePrefix("{").removePrefix(".")
            .trimEnd('}')
        if (trimmed.isEmpty()) return ""
        val end = trimmed.indexOfFirst { it.isWhitespace() || it == ':' || it == ',' || it == ';' }
        return if (end > 0) trimmed.substring(0, end) else trimmed
    }

    /** Heuristic content-based language detection for untagged code fences. */
    fun detectLanguage(code: String): CodeLanguage {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return CodeLanguage.PlainText
        val lower = trimmed.lowercase(Locale.ROOT)
        val firstLine = trimmed.lineSequence().first().trim().lowercase(Locale.ROOT)

        // Shebang checks
        if (firstLine.startsWith("#!")) {
            return when {
                "python" in firstLine -> CodeLanguage.Python
                "node" in firstLine || "deno" in firstLine || "bun" in firstLine -> CodeLanguage.JavaScript
                "pwsh" in firstLine || "powershell" in firstLine -> CodeLanguage.PowerShell
                "bash" in firstLine || "zsh" in firstLine -> CodeLanguage.Bash
                "/sh" in firstLine || "env sh" in firstLine -> CodeLanguage.Shell
                "ruby" in firstLine -> CodeLanguage.Ruby
                "perl" in firstLine -> CodeLanguage.Perl
                else -> CodeLanguage.Bash
            }
        }

        // JSON check
        if ((trimmed.startsWith("{") && trimmed.endsWith("}")) ||
            (trimmed.startsWith("[") && trimmed.endsWith("]"))
        ) {
            if (trimmed.contains("\":") || trimmed.contains("\" :")) {
                return CodeLanguage.Json
            }
        }

        // Diff check
        if (firstLine.startsWith("diff --git") ||
            (trimmed.contains("\n@@ ") && (trimmed.contains("\n+") || trimmed.contains("\n-")))
        ) {
            return CodeLanguage.Diff
        }

        // HTML / XML check
        if (firstLine.startsWith("<!doctype html") ||
            (trimmed.startsWith("<") && (lower.contains("<html") || lower.contains("<div") || lower.contains("<script") || lower.contains("<body")))
        ) {
            return CodeLanguage.Html
        }
        if (firstLine.startsWith("<?xml") || (trimmed.startsWith("<") && trimmed.endsWith(">") && trimmed.contains("</"))) {
            return CodeLanguage.Xml
        }

        // Dockerfile
        if (RegexLineStarts(trimmed, listOf("FROM ", "RUN ", "COPY ", "WORKDIR ", "ENTRYPOINT ", "CMD ")) >= 2) {
            return CodeLanguage.Dockerfile
        }

        // LaTeX
        if (trimmed.contains("\\begin{") || trimmed.contains("\\frac{") || trimmed.contains("\\documentclass")) {
            return CodeLanguage.Latex
        }

        val scores = linkedMapOf<CodeLanguage, Int>()
        fun boost(lang: CodeLanguage, points: Int) {
            scores[lang] = (scores[lang] ?: 0) + points
        }

        // CMD / Batch
        if (lower.contains("@echo off") || lower.contains("setlocal")) boost(CodeLanguage.Cmd, 6)
        if (lower.contains("%errorlevel%") || lower.contains("%~dp0") || lower.contains("%userprofile%")) boost(CodeLanguage.Cmd, 5)
        if (containsAny(lower, "endlocal", "tasklist", "taskkill", "ipconfig", "netsh ", "reg query", "reg add", "findstr ", "winget ", "chcp ")) boost(CodeLanguage.Cmd, 4)
        if (trimmed.lines().any { it.trimStart().startsWith("REM ", ignoreCase = true) || it.trimStart().startsWith("::") }) boost(CodeLanguage.Cmd, 3)

        // PowerShell
        if (containsAny(lower, "write-host", "write-output", "get-childitem", "get-content", "set-content", "get-process", "invoke-webrequest", "invoke-restmethod", "new-item", "remove-item", "set-executionpolicy", "get-service", "select-object", "where-object", "foreach-object", "test-path", "join-path", "out-file")) boost(CodeLanguage.PowerShell, 6)
        if (containsAny(lower, "\$env:", "\$psversiontable", "param(", " -eq ", " -ne ", " -match ", " -like ", " -contains ", "[pscustomobject]")) boost(CodeLanguage.PowerShell, 4)
        if (trimmed.contains("<#") && trimmed.contains("#>")) boost(CodeLanguage.PowerShell, 4)

        // Rust
        if (containsAny(trimmed, "fn main(", "pub fn ", "let mut ", "use std::", "impl ", "println!(", "eprintln!(", "vec![", "match ", "Result<", "Option<", "#[derive(")) boost(CodeLanguage.Rust, 5)
        if (trimmed.contains("->") && (trimmed.contains("fn ") || trimmed.contains("pub "))) boost(CodeLanguage.Rust, 3)
        if (trimmed.contains("::") && (trimmed.contains("fn ") || trimmed.contains("let "))) boost(CodeLanguage.Rust, 2)

        // Kotlin
        if (containsAny(trimmed, "fun main(", "fun ", "val ", "var ", "data class ", "sealed class ", "sealed interface ", "println(", "object ", "companion object")) boost(CodeLanguage.Kotlin, 3)
        if (trimmed.contains("fun ") && (trimmed.contains("val ") || trimmed.contains("override fun "))) boost(CodeLanguage.Kotlin, 4)

        // TypeScript
        if (containsAny(trimmed, "interface ", ": string", ": number", ": boolean", "readonly ", " as const", "type ") &&
            containsAny(trimmed, "const ", "let ", "export ", "function ", "=>")
        ) boost(CodeLanguage.TypeScript, 5)

        // JavaScript
        if (containsAny(trimmed, "console.log(", "const ", "function ", "=>", "document.", "window.", "module.exports", "require(", "async function", "export default", "addEventListener(")) boost(CodeLanguage.JavaScript, 3)
        if (containsAny(trimmed, "console.log(", "document.querySelector", "document.getElementById", "module.exports")) boost(CodeLanguage.JavaScript, 4)

        // Python
        if (containsAny(trimmed, "def ", "elif ", "import ", "from ", "print(", "if __name__ == ", "self.", "lambda ")) boost(CodeLanguage.Python, 3)
        if (trimmed.contains("def ") && trimmed.contains(":\n")) boost(CodeLanguage.Python, 4)

        // Java
        if (containsAny(trimmed, "public static void main", "System.out.println", "public class ", "private final ", "ArrayList<", "@Override")) boost(CodeLanguage.Java, 5)

        // C++ / C
        if (containsAny(trimmed, "#include <", "std::", "cout <<", "nullptr", "int main(")) {
            if (containsAny(trimmed, "std::", "cout <<", "nullptr", "template<", "namespace ")) boost(CodeLanguage.Cpp, 5)
            else boost(CodeLanguage.C, 4)
        }

        // Go
        if (containsAny(trimmed, "package main", "func main(", "fmt.Println", "func ", ":=")) boost(CodeLanguage.Go, 4)

        // C#
        if (containsAny(trimmed, "using System;", "Console.WriteLine", "namespace ", "async Task")) boost(CodeLanguage.CSharp, 5)

        // SQL
        if (containsAny(lower, "select ", "insert into ", "update ", "delete from ", "create table ", "alter table ", "drop table ") &&
            containsAny(lower, " from ", " where ", " values ", " set ", " join ", " group by ", " order by ")
        ) boost(CodeLanguage.Sql, 6)

        // Bash / Shell (single-line commands and scripts)
        val firstWord = firstLine.trimStart('$', ' ', '>').substringBefore(' ').substringBefore('\t')
        if (firstWord in SHELL_COMMANDS) boost(CodeLanguage.Bash, 4)
        if (containsAny(lower, "sudo ", "apt-get ", "apt ", "export ", "chmod ", "chown ", "grep ", "awk ", "sed ", "curl ", "wget ", "git ", "docker ", "cargo ", "npm ", "pnpm ", "yarn ", "pip ", "python3 ", "hydra ", "nmap ", "ssh ", "scp ", "tar ", "mkdir ", "cat ", "ls -", "cd ")) {
            boost(CodeLanguage.Bash, 3)
        }
        if (containsAny(trimmed, " && ", " || ", " | grep ", " | awk ", " | sed ", " | jq ", "fi\n", "\nfi", "esac", "done\n", "\ndone")) {
            boost(CodeLanguage.Bash, 3)
        }

        // CSS
        if (trimmed.contains('{') && trimmed.contains('}') && containsAny(lower, "color:", "background:", "display:", "margin:", "padding:", "font-size:", "border-radius:", "flex-direction:")) {
            boost(CodeLanguage.Css, 5)
        }

        // YAML / TOML
        if (!trimmed.contains('{') && !trimmed.contains(';')) {
            val lines = trimmed.lines().filter { it.isNotBlank() && !it.trimStart().startsWith('#') }
            if (lines.size >= 2 && lines.all { it.contains(':') && !it.trimStart().startsWith("http") }) {
                boost(CodeLanguage.Yaml, 3)
            }
            if (lines.any { it.trim().startsWith('[') && it.trim().endsWith(']') } && lines.any { it.contains('=') }) {
                boost(CodeLanguage.Toml, 4)
            }
        }

        val best = scores.maxByOrNull { it.value }
        return if (best != null && best.value >= 3) best.key else CodeLanguage.PlainText
    }

    private fun RegexLineStarts(code: String, prefixes: List<String>): Int {
        var count = 0
        code.lineSequence().forEach { line ->
            val trimmed = line.trimStart()
            if (prefixes.any { trimmed.startsWith(it, ignoreCase = false) }) count++
        }
        return count
    }

    private fun containsAny(text: String, vararg needles: String): Boolean =
        needles.any { text.contains(it) }

    fun tokenize(code: String, language: CodeLanguage): List<Token> {
        if (code.isEmpty() || language == CodeLanguage.PlainText) return emptyList()
        return when (language) {
            CodeLanguage.Bash, CodeLanguage.Shell -> tokenizeShell(code)
            CodeLanguage.Cmd -> tokenizeCmd(code)
            CodeLanguage.PowerShell -> tokenizePowerShell(code)
            CodeLanguage.Json -> tokenizeJson(code)
            CodeLanguage.Yaml, CodeLanguage.Toml, CodeLanguage.Ini -> tokenizeConfig(code, language)
            CodeLanguage.Html, CodeLanguage.Xml -> tokenizeMarkup(code)
            CodeLanguage.Css -> tokenizeCss(code)
            CodeLanguage.Sql -> tokenizeSql(code)
            CodeLanguage.Diff -> tokenizeDiff(code)
            CodeLanguage.Dockerfile -> tokenizeDockerfile(code)
            CodeLanguage.Makefile -> tokenizeMakefile(code)
            CodeLanguage.Markdown -> tokenizeMarkdownCode(code)
            CodeLanguage.Latex -> tokenizeLatex(code)
            else -> tokenizeGeneral(code, language)
        }
    }

    // ── Shell / Bash ────────────────────────────────────────────────────────
    private fun tokenizeShell(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var i = 0
        var expectCommand = true
        while (i < n) {
            val ch = code[i]
            if (ch == '\n') {
                expectCommand = true
                i++
                continue
            }
            if (ch.isWhitespace()) {
                i++
                continue
            }
            if (ch == '#' && (i == 0 || code[i - 1].isWhitespace() || code[i - 1] in ";|&(")) {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '"' || ch == '\'') {
                val end = scanString(code, i, ch, allowEscape = ch == '"')
                tokens += Token(i, end, TokenKind.StringLiteral)
                expectCommand = false
                i = end
                continue
            }
            if (ch == '$') {
                var end = i + 1
                if (end < n && code[end] == '{') {
                    val close = code.indexOf('}', end + 1)
                    end = if (close >= 0) close + 1 else n
                } else if (end < n && (code[end].isLetterOrDigit() || code[end] in "_?@*#$!0123456789")) {
                    while (end < n && (code[end].isLetterOrDigit() || code[end] in "_?@*#$!")) end++
                }
                if (end > i + 1) {
                    tokens += Token(i, end, TokenKind.FlagOrVariable)
                    expectCommand = false
                    i = end
                    continue
                }
            }
            // Operators like |, ||, &&, ;, >, >>
            if (ch in "|&;<>") {
                var end = i + 1
                while (end < n && code[end] in "|&<>") end++
                tokens += Token(i, end, TokenKind.OperatorOrMacro)
                if (ch in "|&;") expectCommand = true
                i = end
                continue
            }
            // CLI flags: -L, -P, --verbose, --target=foo
            if (ch == '-' && i + 1 < n && (code[i + 1].isLetter() || code[i + 1] == '-') &&
                (i == 0 || code[i - 1].isWhitespace())
            ) {
                var end = i + 1
                while (end < n && (code[end].isLetterOrDigit() || code[end] in "-_")) end++
                tokens += Token(i, end, TokenKind.FlagOrVariable)
                expectCommand = false
                i = end
                continue
            }
            if (ch.isDigit() && (i == 0 || code[i - 1].isWhitespace() || code[i - 1] in "=:,(")) {
                val end = scanNumber(code, i)
                if (end > i && (end == n || code[end].isWhitespace() || code[end] in ";|&),")) {
                    tokens += Token(i, end, TokenKind.Number)
                    expectCommand = false
                    i = end
                    continue
                }
            }
            if (isWordChar(ch) || ch == '/') {
                var end = i
                while (end < n && !code[end].isWhitespace() && code[end] !in ";|&<>\"'()$") end++
                val word = code.substring(i, end)
                when {
                    word in SHELL_KEYWORDS -> {
                        tokens += Token(i, end, TokenKind.Keyword)
                        expectCommand = word in setOf("then", "do", "else", "elif", "sudo", "exec", "time", "env")
                    }
                    word.contains('=') && word.substringBefore('=').all { it.isLetterOrDigit() || it == '_' } -> {
                        val eq = i + word.indexOf('=')
                        tokens += Token(i, eq, TokenKind.FlagOrVariable)
                        expectCommand = false
                    }
                    expectCommand -> {
                        tokens += Token(i, end, TokenKind.FunctionOrCommand)
                        expectCommand = word in setOf("sudo", "doas", "env", "xargs", "exec", "nohup")
                    }
                    word in SHELL_COMMANDS -> {
                        tokens += Token(i, end, TokenKind.FunctionOrCommand)
                        expectCommand = false
                    }
                    else -> {
                        expectCommand = false
                    }
                }
                i = end
                continue
            }
            i++
        }
        return tokens
    }

    // ── CMD / Batch ─────────────────────────────────────────────────────────
    private fun tokenizeCmd(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var lineStart = 0
        while (lineStart < n) {
            val lineEnd = code.indexOf('\n', lineStart).let { if (it < 0) n else it }
            var i = lineStart
            while (i < lineEnd && code[i].isWhitespace()) i++
            if (i < lineEnd) {
                val trimmedStart = code.substring(i, lineEnd)
                if (trimmedStart.startsWith("::") || trimmedStart.startsWith("REM ", ignoreCase = true) || trimmedStart.equals("REM", ignoreCase = true)) {
                    tokens += Token(i, lineEnd, TokenKind.Comment)
                    lineStart = lineEnd + 1
                    continue
                }
                if (trimmedStart.startsWith(":") && trimmedStart.length > 1 && !trimmedStart[1].isWhitespace()) {
                    tokens += Token(i, lineEnd, TokenKind.TypeOrTag)
                    lineStart = lineEnd + 1
                    continue
                }
            }
            var expectCommand = true
            while (i < lineEnd) {
                val ch = code[i]
                if (ch.isWhitespace()) {
                    i++
                    continue
                }
                if (ch == '"') {
                    val end = scanString(code, i, '"', allowEscape = false)
                    tokens += Token(i, end.coerceAtMost(lineEnd), TokenKind.StringLiteral)
                    expectCommand = false
                    i = end
                    continue
                }
                if (ch == '%' || ch == '!') {
                    val close = code.indexOf(ch, i + 1)
                    if (close in (i + 1) until lineEnd && !code.substring(i + 1, close).contains(' ')) {
                        tokens += Token(i, close + 1, TokenKind.FlagOrVariable)
                        expectCommand = false
                        i = close + 1
                        continue
                    } else if (ch == '%' && i + 1 < lineEnd && (code[i + 1].isDigit() || code[i + 1] in "~*")) {
                        var end = i + 2
                        while (end < lineEnd && (code[end].isLetterOrDigit() || code[end] == '~')) end++
                        tokens += Token(i, end, TokenKind.FlagOrVariable)
                        expectCommand = false
                        i = end
                        continue
                    }
                }
                if (ch == '/' && i + 1 < lineEnd && code[i + 1].isLetter() && (i == lineStart || code[i - 1].isWhitespace())) {
                    var end = i + 1
                    while (end < lineEnd && (code[end].isLetterOrDigit() || code[end] in ":_-")) end++
                    tokens += Token(i, end, TokenKind.FlagOrVariable)
                    expectCommand = false
                    i = end
                    continue
                }
                if (ch in "&|<>^@") {
                    var end = i + 1
                    while (end < lineEnd && code[end] in "&|<>") end++
                    tokens += Token(i, end, TokenKind.OperatorOrMacro)
                    if (ch in "&|") expectCommand = true
                    i = end
                    continue
                }
                if (ch.isLetterOrDigit() || ch in "_-") {
                    var end = i
                    while (end < lineEnd && (code[end].isLetterOrDigit() || code[end] in "_.-")) end++
                    val word = code.substring(i, end)
                    val lower = word.lowercase(Locale.ROOT)
                    when {
                        lower in CMD_KEYWORDS -> {
                            tokens += Token(i, end, TokenKind.Keyword)
                            expectCommand = lower in setOf("do", "else", "call", "start")
                        }
                        expectCommand -> {
                            tokens += Token(i, end, TokenKind.FunctionOrCommand)
                            expectCommand = false
                        }
                        lower in CMD_COMMANDS -> {
                            tokens += Token(i, end, TokenKind.FunctionOrCommand)
                        }
                    }
                    i = end
                    continue
                }
                i++
            }
            lineStart = lineEnd + 1
        }
        return tokens
    }

    // ── PowerShell ──────────────────────────────────────────────────────────
    private fun tokenizePowerShell(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            if (ch == '<' && i + 1 < n && code[i + 1] == '#') {
                val end = code.indexOf("#>", i + 2).let { if (it < 0) n else it + 2 }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '#') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '"' || ch == '\'') {
                val end = scanString(code, i, ch, allowEscape = ch == '"', escapeChar = '`')
                tokens += Token(i, end, TokenKind.StringLiteral)
                i = end
                continue
            }
            if (ch == '$') {
                var end = i + 1
                while (end < n && (code[end].isLetterOrDigit() || code[end] in "_:")) end++
                if (end > i + 1) {
                    tokens += Token(i, end, TokenKind.FlagOrVariable)
                    i = end
                    continue
                }
            }
            if (ch == '-' && i + 1 < n && code[i + 1].isLetter() && (i == 0 || code[i - 1].isWhitespace())) {
                var end = i + 1
                while (end < n && (code[end].isLetterOrDigit() || code[end] == '_')) end++
                val flag = code.substring(i + 1, end).lowercase(Locale.ROOT)
                val kind = if (flag in PS_OPERATORS) TokenKind.OperatorOrMacro else TokenKind.FlagOrVariable
                tokens += Token(i, end, kind)
                i = end
                continue
            }
            if (ch == '[' && i + 1 < n && code[i + 1].isLetter()) {
                val close = code.indexOf(']', i + 1)
                if (close > i + 1 && close - i < 40 && !code.substring(i + 1, close).contains('\n')) {
                    tokens += Token(i, close + 1, TokenKind.TypeOrTag)
                    i = close + 1
                    continue
                }
            }
            if (ch.isDigit()) {
                val end = scanNumber(code, i)
                tokens += Token(i, end, TokenKind.Number)
                i = end
                continue
            }
            if (ch.isLetter() || ch == '_') {
                var end = i
                while (end < n && (code[end].isLetterOrDigit() || code[end] in "_-")) end++
                val word = code.substring(i, end)
                val lower = word.lowercase(Locale.ROOT)
                when {
                    lower in PS_KEYWORDS -> tokens += Token(i, end, TokenKind.Keyword)
                    word.contains('-') && word.substringBefore('-').isNotEmpty() && word.substringAfter('-').isNotEmpty() -> {
                        tokens += Token(i, end, TokenKind.FunctionOrCommand)
                    }
                    else -> {
                        var next = end
                        while (next < n && code[next] == ' ') next++
                        if (next < n && code[next] == '(') tokens += Token(i, end, TokenKind.FunctionOrCommand)
                    }
                }
                i = end
                continue
            }
            i++
        }
        return tokens
    }

    // ── General programming languages (JS/TS/Rust/Python/Kotlin/Java/C/C++/C#/Go/etc.) ──
    private fun tokenizeGeneral(code: String, language: CodeLanguage): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        val hashComments = language in setOf(
            CodeLanguage.Python, CodeLanguage.Ruby, CodeLanguage.Perl, CodeLanguage.R,
            CodeLanguage.GraphQl
        )
        val slashComments = language !in setOf(CodeLanguage.Python, CodeLanguage.Ruby, CodeLanguage.Perl, CodeLanguage.R, CodeLanguage.Lua)
        val keywords = keywordsFor(language)
        val types = typesFor(language)
        val isRust = language == CodeLanguage.Rust
        val isJsLike = language in setOf(CodeLanguage.JavaScript, CodeLanguage.TypeScript, CodeLanguage.Kotlin, CodeLanguage.Dart)

        var i = 0
        while (i < n) {
            val ch = code[i]
            if (slashComments && ch == '/' && i + 1 < n && code[i + 1] == '/') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (slashComments && ch == '/' && i + 1 < n && code[i + 1] == '*') {
                val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (language == CodeLanguage.Lua && ch == '-' && i + 1 < n && code[i + 1] == '-') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (hashComments && ch == '#') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            // Rust attributes #[derive(...)] and C/C++ preprocessor #include
            if (ch == '#' && isRust && i + 1 < n && (code[i + 1] == '[' || code[i + 1] == '!')) {
                val close = code.indexOf(']', i + 1).let { if (it < 0) code.indexOf('\n', i).let { nl -> if (nl < 0) n else nl } else it + 1 }
                tokens += Token(i, close, TokenKind.OperatorOrMacro)
                i = close
                continue
            }
            if (ch == '#' && language in setOf(CodeLanguage.C, CodeLanguage.Cpp, CodeLanguage.CSharp)) {
                var end = i + 1
                while (end < n && code[end].isLetter()) end++
                if (end > i + 1) {
                    tokens += Token(i, end, TokenKind.OperatorOrMacro)
                    i = end
                    continue
                }
            }
            // Python/Kotlin/Java/TS decorators/annotations
            if (ch == '@' && i + 1 < n && code[i + 1].isLetter()) {
                var end = i + 1
                while (end < n && (code[end].isLetterOrDigit() || code[end] in "_.")) end++
                tokens += Token(i, end, TokenKind.OperatorOrMacro)
                i = end
                continue
            }
            // Triple-quoted strings in Python/Kotlin
            if ((ch == '"' || ch == '\'') && i + 2 < n && code[i + 1] == ch && code[i + 2] == ch) {
                val delim = "$ch$ch$ch"
                val end = code.indexOf(delim, i + 3).let { if (it < 0) n else it + 3 }
                tokens += Token(i, end, TokenKind.StringLiteral)
                i = end
                continue
            }
            // Rust lifetimes `'a` vs char literals `'a'`
            if (isRust && ch == '\'' && i + 1 < n && (code[i + 1].isLetter() || code[i + 1] == '_')) {
                var end = i + 1
                while (end < n && (code[end].isLetterOrDigit() || code[end] == '_')) end++
                if (end < n && code[end] == '\'') {
                    tokens += Token(i, end + 1, TokenKind.StringLiteral)
                    i = end + 1
                    continue
                }
                tokens += Token(i, end, TokenKind.TypeOrTag)
                i = end
                continue
            }
            if (ch == '"' || ch == '\'' || (ch == '`' && isJsLike)) {
                val end = scanString(code, i, ch, allowEscape = true)
                tokens += Token(i, end, TokenKind.StringLiteral)
                i = end
                continue
            }
            if (ch == '$' && language == CodeLanguage.Php && i + 1 < n && (code[i + 1].isLetter() || code[i + 1] == '_')) {
                var end = i + 1
                while (end < n && (code[end].isLetterOrDigit() || code[end] == '_')) end++
                tokens += Token(i, end, TokenKind.FlagOrVariable)
                i = end
                continue
            }
            if (ch.isDigit() && (i == 0 || (!code[i - 1].isLetterOrDigit() && code[i - 1] != '_'))) {
                val end = scanNumber(code, i)
                tokens += Token(i, end, TokenKind.Number)
                i = end
                continue
            }
            if (ch.isLetter() || ch == '_') {
                var end = i
                while (end < n && (code[end].isLetterOrDigit() || code[end] == '_')) end++
                val word = code.substring(i, end)
                // Rust macros like println!(...) or vec![...]
                if (isRust && end < n && code[end] == '!') {
                    tokens += Token(i, end + 1, TokenKind.OperatorOrMacro)
                    i = end + 1
                    continue
                }
                when {
                    word in keywords -> tokens += Token(i, end, TokenKind.Keyword)
                    word in types -> tokens += Token(i, end, TokenKind.TypeOrTag)
                    word[0].isUpperCase() && word.any { it.isLowerCase() } -> tokens += Token(i, end, TokenKind.TypeOrTag)
                    else -> {
                        var next = end
                        while (next < n && code[next] == ' ') next++
                        if (next < n && code[next] == '(') {
                            tokens += Token(i, end, TokenKind.FunctionOrCommand)
                        }
                    }
                }
                i = end
                continue
            }
            i++
        }
        return tokens
    }

    // ── JSON ────────────────────────────────────────────────────────────────
    private fun tokenizeJson(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            if (ch == '/' && i + 1 < n && code[i + 1] == '/') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '"') {
                val end = scanString(code, i, '"', allowEscape = true)
                var next = end
                while (next < n && code[next].isWhitespace()) next++
                val kind = if (next < n && code[next] == ':') TokenKind.FunctionOrCommand else TokenKind.StringLiteral
                tokens += Token(i, end, kind)
                i = end
                continue
            }
            if (ch.isDigit() || (ch == '-' && i + 1 < n && code[i + 1].isDigit())) {
                val end = scanNumber(code, if (ch == '-') i + 1 else i)
                tokens += Token(i, end, TokenKind.Number)
                i = end
                continue
            }
            if (ch.isLetter()) {
                var end = i
                while (end < n && code[end].isLetter()) end++
                val word = code.substring(i, end)
                if (word == "true" || word == "false" || word == "null") {
                    tokens += Token(i, end, TokenKind.Keyword)
                }
                i = end
                continue
            }
            i++
        }
        return tokens
    }

    // ── YAML / TOML / INI ───────────────────────────────────────────────────
    private fun tokenizeConfig(code: String, language: CodeLanguage): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var lineStart = 0
        while (lineStart < n) {
            val lineEnd = code.indexOf('\n', lineStart).let { if (it < 0) n else it }
            var i = lineStart
            while (i < lineEnd && code[i].isWhitespace()) i++
            if (i < lineEnd && (code[i] == '#' || (language == CodeLanguage.Ini && code[i] == ';'))) {
                tokens += Token(i, lineEnd, TokenKind.Comment)
                lineStart = lineEnd + 1
                continue
            }
            if (i < lineEnd && language != CodeLanguage.Yaml && code[i] == '[') {
                val close = code.indexOf(']', i + 1)
                if (close in (i + 1) until lineEnd) {
                    tokens += Token(i, close + 1, TokenKind.TypeOrTag)
                    lineStart = lineEnd + 1
                    continue
                }
            }
            val sep = if (language == CodeLanguage.Yaml) ':' else '='
            val sepIdx = code.indexOf(sep, i)
            if (sepIdx in (i + 1) until lineEnd && (language != CodeLanguage.Yaml || sepIdx + 1 == lineEnd || code[sepIdx + 1].isWhitespace())) {
                tokens += Token(i, sepIdx, TokenKind.FunctionOrCommand)
                var v = sepIdx + 1
                while (v < lineEnd) {
                    val ch = code[v]
                    if (ch == '#') {
                        tokens += Token(v, lineEnd, TokenKind.Comment)
                        break
                    }
                    if (ch == '"' || ch == '\'') {
                        val end = scanString(code, v, ch, allowEscape = ch == '"')
                        tokens += Token(v, end.coerceAtMost(lineEnd), TokenKind.StringLiteral)
                        v = end
                        continue
                    }
                    if (ch.isDigit()) {
                        val end = scanNumber(code, v)
                        if (end > v && (end == lineEnd || code[end].isWhitespace() || code[end] in ",]")) {
                            tokens += Token(v, end, TokenKind.Number)
                            v = end
                            continue
                        }
                    }
                    if (ch.isLetter()) {
                        var end = v
                        while (end < lineEnd && code[end].isLetter()) end++
                        val w = code.substring(v, end).lowercase(Locale.ROOT)
                        if (w in setOf("true", "false", "null", "yes", "no", "none")) {
                            tokens += Token(v, end, TokenKind.Keyword)
                        }
                        v = end
                        continue
                    }
                    v++
                }
            }
            lineStart = lineEnd + 1
        }
        return tokens
    }

    // ── HTML / XML ──────────────────────────────────────────────────────────
    private fun tokenizeMarkup(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var i = 0
        while (i < n) {
            if (code.startsWith("<!--", i)) {
                val end = code.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (code[i] == '<') {
                var j = i + 1
                if (j < n && (code[j] == '/' || code[j] == '!' || code[j] == '?')) j++
                val tagStart = j
                while (j < n && (code[j].isLetterOrDigit() || code[j] in "-_:")) j++
                if (j > tagStart) tokens += Token(tagStart, j, TokenKind.TypeOrTag)
                while (j < n && code[j] != '>') {
                    val c = code[j]
                    if (c == '"' || c == '\'') {
                        val end = scanString(code, j, c, allowEscape = false)
                        tokens += Token(j, end, TokenKind.StringLiteral)
                        j = end
                    } else if (c.isLetter() || c == '_') {
                        var end = j
                        while (end < n && (code[end].isLetterOrDigit() || code[end] in "-_:")) end++
                        tokens += Token(j, end, TokenKind.FlagOrVariable)
                        j = end
                    } else {
                        j++
                    }
                }
                i = if (j < n) j + 1 else n
                continue
            }
            i++
        }
        return tokens
    }

    // ── CSS ─────────────────────────────────────────────────────────────────
    private fun tokenizeCss(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var i = 0
        var inBlock = false
        while (i < n) {
            val ch = code[i]
            if (ch == '/' && i + 1 < n && code[i + 1] == '*') {
                val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '{') { inBlock = true; i++; continue }
            if (ch == '}') { inBlock = false; i++; continue }
            if (ch == '"' || ch == '\'') {
                val end = scanString(code, i, ch, allowEscape = true)
                tokens += Token(i, end, TokenKind.StringLiteral)
                i = end
                continue
            }
            if (inBlock && ch == '#' && i + 1 < n && code[i + 1].isLetterOrDigit()) {
                var end = i + 1
                while (end < n && (code[end] in '0'..'9' || code[end] in 'a'..'f' || code[end] in 'A'..'F')) end++
                tokens += Token(i, end, TokenKind.Number)
                i = end
                continue
            }
            if (ch.isDigit() && inBlock) {
                var end = scanNumber(code, i)
                while (end < n && (code[end].isLetter() || code[end] == '%')) end++
                tokens += Token(i, end, TokenKind.Number)
                i = end
                continue
            }
            if (ch.isLetter() || ch == '-' || ch == '.' || ch == '#') {
                var end = i
                while (end < n && (code[end].isLetterOrDigit() || code[end] in "-_.#")) end++
                if (!inBlock) {
                    tokens += Token(i, end, TokenKind.TypeOrTag)
                } else {
                    var next = end
                    while (next < n && code[next].isWhitespace()) next++
                    if (next < n && code[next] == ':') tokens += Token(i, end, TokenKind.FunctionOrCommand)
                }
                i = end
                continue
            }
            i++
        }
        return tokens
    }

    // ── SQL ─────────────────────────────────────────────────────────────────
    private fun tokenizeSql(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            if (ch == '-' && i + 1 < n && code[i + 1] == '-') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '/' && i + 1 < n && code[i + 1] == '*') {
                val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '\'' || ch == '"') {
                val end = scanString(code, i, ch, allowEscape = true)
                tokens += Token(i, end, TokenKind.StringLiteral)
                i = end
                continue
            }
            if (ch.isDigit()) {
                val end = scanNumber(code, i)
                tokens += Token(i, end, TokenKind.Number)
                i = end
                continue
            }
            if (ch.isLetter() || ch == '_') {
                var end = i
                while (end < n && (code[end].isLetterOrDigit() || code[end] == '_')) end++
                val upper = code.substring(i, end).uppercase(Locale.ROOT)
                when {
                    upper in SQL_KEYWORDS -> tokens += Token(i, end, TokenKind.Keyword)
                    end < n && code[end] == '(' -> tokens += Token(i, end, TokenKind.FunctionOrCommand)
                }
                i = end
                continue
            }
            i++
        }
        return tokens
    }

    // ── Diff ────────────────────────────────────────────────────────────────
    private fun tokenizeDiff(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        var lineStart = 0
        val n = code.length
        while (lineStart < n) {
            val lineEnd = code.indexOf('\n', lineStart).let { if (it < 0) n else it }
            if (lineEnd > lineStart) {
                val line = code.substring(lineStart, lineEnd)
                when {
                    line.startsWith("@@") || line.startsWith("diff ") || line.startsWith("index ") ->
                        tokens += Token(lineStart, lineEnd, TokenKind.DiffHeader)
                    line.startsWith("+++") || line.startsWith("---") ->
                        tokens += Token(lineStart, lineEnd, TokenKind.DiffHeader)
                    line.startsWith("+") ->
                        tokens += Token(lineStart, lineEnd, TokenKind.DiffAdded)
                    line.startsWith("-") ->
                        tokens += Token(lineStart, lineEnd, TokenKind.DiffRemoved)
                }
            }
            lineStart = lineEnd + 1
        }
        return tokens
    }

    // ── Dockerfile / Makefile / Markdown / LaTeX ────────────────────────────
    private fun tokenizeDockerfile(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        var lineStart = 0
        val n = code.length
        while (lineStart < n) {
            val lineEnd = code.indexOf('\n', lineStart).let { if (it < 0) n else it }
            var i = lineStart
            while (i < lineEnd && code[i].isWhitespace()) i++
            if (i < lineEnd && code[i] == '#') {
                tokens += Token(i, lineEnd, TokenKind.Comment)
            } else if (i < lineEnd && code[i].isLetter()) {
                var end = i
                while (end < lineEnd && code[end].isLetter()) end++
                val cmd = code.substring(i, end).uppercase(Locale.ROOT)
                if (cmd in DOCKER_KEYWORDS) tokens += Token(i, end, TokenKind.Keyword)
            }
            lineStart = lineEnd + 1
        }
        return tokens
    }

    private fun tokenizeMakefile(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        var lineStart = 0
        val n = code.length
        while (lineStart < n) {
            val lineEnd = code.indexOf('\n', lineStart).let { if (it < 0) n else it }
            var i = lineStart
            while (i < lineEnd && code[i] == ' ') i++
            if (i < lineEnd && code[i] == '#') {
                tokens += Token(i, lineEnd, TokenKind.Comment)
            } else if (i == lineStart && lineStart < lineEnd) {
                val colon = code.indexOf(':', lineStart)
                if (colon in (lineStart + 1) until lineEnd && !code.substring(lineStart, colon).contains('\t')) {
                    tokens += Token(lineStart, colon, TokenKind.FunctionOrCommand)
                }
            }
            lineStart = lineEnd + 1
        }
        return tokens
    }

    private fun tokenizeMarkdownCode(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        var lineStart = 0
        val n = code.length
        while (lineStart < n) {
            val lineEnd = code.indexOf('\n', lineStart).let { if (it < 0) n else it }
            val line = code.substring(lineStart, lineEnd)
            val trimmed = line.trimStart()
            if (trimmed.startsWith("#")) {
                tokens += Token(lineStart, lineEnd, TokenKind.Keyword)
            } else if (trimmed.startsWith(">")) {
                tokens += Token(lineStart, lineEnd, TokenKind.Comment)
            }
            lineStart = lineEnd + 1
        }
        return tokens
    }

    private fun tokenizeLatex(code: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            if (ch == '%') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                tokens += Token(i, end, TokenKind.Comment)
                i = end
                continue
            }
            if (ch == '\\' && i + 1 < n && code[i + 1].isLetter()) {
                var end = i + 1
                while (end < n && code[end].isLetter()) end++
                tokens += Token(i, end, TokenKind.Keyword)
                i = end
                continue
            }
            if (ch == '{' || ch == '}') {
                tokens += Token(i, i + 1, TokenKind.OperatorOrMacro)
            }
            i++
        }
        return tokens
    }

    // ── Shared scanners ─────────────────────────────────────────────────────
    private fun scanString(
        code: String,
        start: Int,
        quote: Char,
        allowEscape: Boolean,
        escapeChar: Char = '\\'
    ): Int {
        var i = start + 1
        val n = code.length
        while (i < n) {
            val c = code[i]
            if (allowEscape && c == escapeChar && i + 1 < n) {
                i += 2
                continue
            }
            if (c == quote) return i + 1
            if (c == '\n' && quote != '`') return i
            i++
        }
        return n
    }

    private fun scanNumber(code: String, start: Int): Int {
        var i = start
        val n = code.length
        if (i + 1 < n && code[i] == '0' && code[i + 1] in "xXbBoO") {
            i += 2
            while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
            return i
        }
        while (i < n && (code[i].isDigit() || code[i] == '_' || (code[i] == '.' && i + 1 < n && code[i + 1].isDigit()))) i++
        while (i < n && code[i] in "fFdDlLuUi") i++
        return i
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c in "_.-"

    private fun keywordsFor(lang: CodeLanguage): Set<String> = when (lang) {
        CodeLanguage.JavaScript, CodeLanguage.TypeScript -> JS_KEYWORDS
        CodeLanguage.Rust -> RUST_KEYWORDS
        CodeLanguage.Python -> PYTHON_KEYWORDS
        CodeLanguage.Kotlin -> KOTLIN_KEYWORDS
        CodeLanguage.Java -> JAVA_KEYWORDS
        CodeLanguage.C, CodeLanguage.Cpp -> CPP_KEYWORDS
        CodeLanguage.CSharp -> CSHARP_KEYWORDS
        CodeLanguage.Go -> GO_KEYWORDS
        CodeLanguage.Ruby -> RUBY_KEYWORDS
        CodeLanguage.Php -> PHP_KEYWORDS
        CodeLanguage.Swift -> SWIFT_KEYWORDS
        CodeLanguage.Dart -> DART_KEYWORDS
        CodeLanguage.Lua -> LUA_KEYWORDS
        CodeLanguage.Perl -> PERL_KEYWORDS
        CodeLanguage.R -> R_KEYWORDS
        CodeLanguage.Scala -> SCALA_KEYWORDS
        CodeLanguage.Gradle -> GRADLE_KEYWORDS
        CodeLanguage.GraphQl -> GRAPHQL_KEYWORDS
        else -> JS_KEYWORDS
    }

    private fun typesFor(lang: CodeLanguage): Set<String> = when (lang) {
        CodeLanguage.Rust -> RUST_TYPES
        CodeLanguage.C, CodeLanguage.Cpp -> CPP_TYPES
        CodeLanguage.Go -> GO_TYPES
        CodeLanguage.TypeScript -> TS_TYPES
        else -> emptySet()
    }

    private val SHELL_KEYWORDS = hashSetOf(
        "if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done",
        "case", "esac", "in", "function", "select", "export", "local", "readonly",
        "unset", "return", "exit", "break", "continue", "source", "eval", "exec",
        "set", "shift", "trap", "alias", "unalias", "declare", "typeset"
    )
    private val SHELL_COMMANDS = hashSetOf(
        "sudo", "apt", "apt-get", "yum", "dnf", "pacman", "brew", "apk", "pip", "pip3",
        "npm", "npx", "pnpm", "yarn", "node", "deno", "bun", "python", "python3",
        "cargo", "rustc", "rustup", "git", "gh", "docker", "podman", "kubectl", "helm",
        "curl", "wget", "ssh", "scp", "sftp", "rsync", "ping", "dig", "nslookup", "nc",
        "netcat", "nmap", "hydra", "sqlmap", "gobuster", "ffuf", "nikto", "aircrack-ng",
        "ls", "cd", "pwd", "cat", "head", "tail", "less", "more", "grep", "egrep", "rg",
        "find", "locate", "awk", "sed", "cut", "sort", "uniq", "wc", "tr", "xargs", "jq",
        "mkdir", "rmdir", "rm", "cp", "mv", "ln", "touch", "chmod", "chown", "tar", "zip",
        "unzip", "gzip", "gunzip", "echo", "printf", "read", "test", "kill", "pkill", "ps",
        "top", "htop", "df", "du", "free", "uname", "whoami", "id", "su", "systemctl",
        "service", "journalctl", "adb", "fastboot", "gradle", "gradlew", "make", "cmake",
        "gcc", "g++", "clang", "go", "java", "javac", "kotlinc", "clear", "history"
    )
    private val CMD_KEYWORDS = hashSetOf(
        "if", "else", "for", "in", "do", "goto", "call", "exit", "exist", "defined",
        "not", "equ", "neq", "lss", "leq", "gtr", "geq", "set", "setlocal", "endlocal",
        "shift", "errorlevel", "enabledelayedexpansion", "disabledelayedexpansion", "rem"
    )
    private val CMD_COMMANDS = hashSetOf(
        "echo", "dir", "cd", "chdir", "md", "mkdir", "rd", "rmdir", "copy", "xcopy",
        "robocopy", "move", "del", "erase", "ren", "rename", "type", "more", "cls", "pause",
        "start", "pushd", "popd", "path", "title", "color", "prompt", "ver", "vol", "tree",
        "find", "findstr", "where", "whoami", "hostname", "ipconfig", "ping", "tracert",
        "netstat", "nslookup", "netsh", "net", "reg", "sc", "tasklist", "taskkill", "sfc",
        "dism", "chkdsk", "diskpart", "shutdown", "chcp", "fc", "comp", "attrib", "icacls",
        "powershell", "pwsh", "winget", "choco", "git", "curl", "python", "node", "npm", "cargo"
    )
    private val PS_KEYWORDS = hashSetOf(
        "function", "filter", "param", "begin", "process", "end", "if", "elseif", "else",
        "switch", "for", "foreach", "while", "do", "until", "break", "continue", "return",
        "throw", "try", "catch", "finally", "trap", "class", "enum", "using", "in", "true",
        "false", "null", "import", "module", "default", "dynamicparam"
    )
    private val PS_OPERATORS = hashSetOf(
        "eq", "ne", "gt", "ge", "lt", "le", "ieq", "ine", "ceq", "cne",
        "like", "notlike", "match", "notmatch", "contains", "notcontains",
        "in", "notin", "replace", "split", "join", "is", "isnot", "as",
        "and", "or", "xor", "not", "band", "bor", "bxor", "bnot", "f"
    )
    private val JS_KEYWORDS = hashSetOf(
        "abstract", "as", "async", "await", "break", "case", "catch", "class", "const",
        "continue", "debugger", "default", "delete", "do", "else", "enum", "export",
        "extends", "false", "finally", "for", "from", "function", "get", "if", "implements",
        "import", "in", "instanceof", "interface", "let", "new", "null", "of", "package",
        "private", "protected", "public", "readonly", "return", "set", "static", "super",
        "switch", "this", "throw", "true", "try", "type", "typeof", "undefined", "var",
        "void", "while", "with", "yield"
    )
    private val TS_TYPES = hashSetOf("string", "number", "boolean", "any", "unknown", "never", "object", "symbol", "bigint")
    private val RUST_KEYWORDS = hashSetOf(
        "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else",
        "enum", "extern", "false", "fn", "for", "if", "impl", "in", "let", "loop", "match",
        "mod", "move", "mut", "pub", "ref", "return", "self", "Self", "static", "struct",
        "super", "trait", "true", "type", "unsafe", "use", "where", "while"
    )
    private val RUST_TYPES = hashSetOf(
        "i8", "i16", "i32", "i64", "i128", "isize", "u8", "u16", "u32", "u64", "u128", "usize",
        "f32", "f64", "bool", "char", "str", "String", "Vec", "Option", "Result", "Box", "Rc", "Arc"
    )
    private val PYTHON_KEYWORDS = hashSetOf(
        "False", "None", "True", "and", "as", "assert", "async", "await", "break", "class",
        "continue", "def", "del", "elif", "else", "except", "finally", "for", "from",
        "global", "if", "import", "in", "is", "lambda", "nonlocal", "not", "or", "pass",
        "raise", "return", "try", "while", "with", "yield", "match", "case"
    )
    private val KOTLIN_KEYWORDS = hashSetOf(
        "as", "break", "by", "catch", "class", "companion", "const", "constructor", "continue",
        "data", "do", "else", "enum", "false", "final", "finally", "for", "fun", "get", "if",
        "import", "in", "init", "inline", "interface", "internal", "is", "it", "lateinit",
        "null", "object", "open", "operator", "out", "override", "package", "private",
        "protected", "public", "reified", "return", "sealed", "set", "super", "suspend",
        "this", "throw", "true", "try", "typealias", "val", "var", "vararg", "when", "while"
    )
    private val JAVA_KEYWORDS = hashSetOf(
        "abstract", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
        "continue", "default", "do", "double", "else", "enum", "extends", "false", "final",
        "finally", "float", "for", "if", "implements", "import", "instanceof", "int",
        "interface", "long", "new", "null", "package", "private", "protected", "public",
        "record", "return", "short", "static", "super", "switch", "synchronized", "this",
        "throw", "throws", "true", "try", "var", "void", "volatile", "while"
    )
    private val CPP_KEYWORDS = hashSetOf(
        "alignas", "auto", "bool", "break", "case", "catch", "char", "class", "const",
        "constexpr", "continue", "default", "delete", "do", "double", "else", "enum",
        "explicit", "extern", "false", "float", "for", "friend", "goto", "if", "inline",
        "int", "long", "namespace", "new", "noexcept", "nullptr", "operator", "override",
        "private", "protected", "public", "return", "short", "signed", "sizeof", "static",
        "struct", "switch", "template", "this", "throw", "true", "try", "typedef",
        "typename", "union", "unsigned", "using", "virtual", "void", "volatile", "while", "NULL"
    )
    private val CPP_TYPES = hashSetOf("size_t", "uint8_t", "uint16_t", "uint32_t", "uint64_t", "int8_t", "int16_t", "int32_t", "int64_t", "string", "vector", "map")
    private val CSHARP_KEYWORDS = hashSetOf(
        "abstract", "as", "async", "await", "base", "bool", "break", "byte", "case", "catch",
        "char", "class", "const", "continue", "decimal", "default", "delegate", "do", "double",
        "else", "enum", "false", "finally", "float", "for", "foreach", "get", "if", "in", "int",
        "interface", "internal", "is", "long", "namespace", "new", "null", "object", "out",
        "override", "private", "protected", "public", "readonly", "record", "ref", "return",
        "sealed", "set", "static", "string", "struct", "switch", "this", "throw", "true", "try",
        "typeof", "using", "var", "virtual", "void", "while"
    )
    private val GO_KEYWORDS = hashSetOf(
        "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough",
        "false", "for", "func", "go", "goto", "if", "import", "interface", "map", "nil",
        "package", "range", "return", "select", "struct", "switch", "true", "type", "var"
    )
    private val GO_TYPES = hashSetOf("string", "bool", "byte", "rune", "error", "int", "int8", "int16", "int32", "int64", "uint", "uint8", "uint16", "uint32", "uint64", "float32", "float64", "any")
    private val RUBY_KEYWORDS = hashSetOf(
        "alias", "and", "begin", "break", "case", "class", "def", "defined?", "do", "else",
        "elsif", "end", "ensure", "false", "for", "if", "in", "module", "next", "nil", "not",
        "or", "redo", "rescue", "retry", "return", "self", "super", "then", "true", "undef",
        "unless", "until", "when", "while", "yield", "require"
    )
    private val PHP_KEYWORDS = hashSetOf(
        "abstract", "and", "array", "as", "break", "case", "catch", "class", "const",
        "continue", "default", "die", "do", "echo", "else", "elseif", "empty", "extends",
        "false", "final", "finally", "fn", "for", "foreach", "function", "global", "if",
        "implements", "include", "instanceof", "interface", "isset", "match", "namespace",
        "new", "null", "or", "private", "protected", "public", "require", "return", "static",
        "switch", "throw", "true", "try", "use", "var", "while"
    )
    private val SWIFT_KEYWORDS = hashSetOf(
        "actor", "as", "async", "await", "break", "case", "catch", "class", "continue",
        "default", "defer", "do", "else", "enum", "extension", "false", "for", "func",
        "guard", "if", "import", "in", "init", "is", "let", "nil", "override", "private",
        "protocol", "public", "repeat", "return", "self", "static", "struct", "super",
        "switch", "throw", "throws", "true", "try", "var", "where", "while"
    )
    private val DART_KEYWORDS = hashSetOf(
        "abstract", "as", "async", "await", "break", "case", "catch", "class", "const",
        "continue", "default", "do", "dynamic", "else", "enum", "extends", "factory", "false",
        "final", "finally", "for", "if", "implements", "import", "in", "is", "late", "mixin",
        "new", "null", "override", "required", "return", "static", "super", "switch", "this",
        "throw", "true", "try", "var", "void", "while", "with", "yield"
    )
    private val LUA_KEYWORDS = hashSetOf(
        "and", "break", "do", "else", "elseif", "end", "false", "for", "function", "goto",
        "if", "in", "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while"
    )
    private val PERL_KEYWORDS = hashSetOf(
        "my", "our", "local", "sub", "if", "elsif", "else", "unless", "while", "until", "for",
        "foreach", "do", "last", "next", "redo", "return", "use", "require", "package", "print", "say"
    )
    private val R_KEYWORDS = hashSetOf(
        "if", "else", "repeat", "while", "function", "for", "in", "next", "break",
        "TRUE", "FALSE", "NULL", "NA", "Inf", "NaN", "library", "require", "return"
    )
    private val SCALA_KEYWORDS = hashSetOf(
        "abstract", "case", "catch", "class", "def", "do", "else", "enum", "extends", "false",
        "final", "finally", "for", "given", "if", "implicit", "import", "lazy", "match", "new",
        "null", "object", "override", "package", "private", "protected", "return", "sealed",
        "super", "then", "this", "throw", "trait", "true", "try", "type", "using", "val", "var", "while", "with", "yield"
    )
    private val GRADLE_KEYWORDS = KOTLIN_KEYWORDS + setOf("plugins", "dependencies", "implementation", "android", "buildscript", "repositories", "tasks", "def")
    private val GRAPHQL_KEYWORDS = hashSetOf("query", "mutation", "subscription", "fragment", "on", "type", "input", "enum", "interface", "union", "scalar", "schema", "directive", "extend", "implements", "true", "false", "null")
    private val SQL_KEYWORDS = hashSetOf(
        "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE",
        "CREATE", "TABLE", "ALTER", "DROP", "INDEX", "VIEW", "JOIN", "INNER", "LEFT", "RIGHT",
        "FULL", "OUTER", "CROSS", "ON", "AS", "AND", "OR", "NOT", "NULL", "IS", "IN", "EXISTS",
        "BETWEEN", "LIKE", "ORDER", "BY", "GROUP", "HAVING", "LIMIT", "OFFSET", "DISTINCT",
        "UNION", "ALL", "CASE", "WHEN", "THEN", "ELSE", "END", "PRIMARY", "KEY", "FOREIGN",
        "REFERENCES", "UNIQUE", "DEFAULT", "CHECK", "WITH", "ASC", "DESC", "COUNT", "SUM", "AVG",
        "TRUE", "FALSE", "BEGIN", "COMMIT", "ROLLBACK"
    )
    private val DOCKER_KEYWORDS = hashSetOf(
        "FROM", "RUN", "CMD", "LABEL", "EXPOSE", "ENV", "ADD", "COPY", "ENTRYPOINT",
        "VOLUME", "USER", "WORKDIR", "ARG", "ONBUILD", "STOPSIGNAL", "HEALTHCHECK", "SHELL", "AS"
    )
}
