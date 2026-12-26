package com.shounak.localmeshai.utils

import java.util.Locale

/**
 * Pure-Kotlin, regex-free link and bare-domain detector shared by ChatScreen
 * and Markdown renderers. Converts bare domains such as `example.com` or
 * `www.example.com/docs` to `https://` URLs while avoiding false positives on
 * filenames (`.txt`, `.gguf`, `.kt`), code identifiers (`java.io`), and emails.
 */
object ChatLinkDetector {

    data class DetectedLink(
        val endExclusive: Int,
        val displayText: String,
        val url: String
    )

    private val COMMON_TLDS = hashSetOf(
        // Generic / tech TLDs
        "com", "org", "net", "edu", "gov", "mil", "int",
        "io", "dev", "app", "ai", "co", "me", "info", "biz", "name", "pro", "mobi",
        "xyz", "gg", "sh", "tv", "cc", "ly", "to", "fm", "so", "im", "vc", "la",
        "tech", "cloud", "site", "online", "store", "blog", "wiki", "page", "link",
        "run", "build", "tools", "codes", "design", "studio", "space", "live", "news",
        "web", "host", "zone", "docs", "chat", "api", "bot", "fun", "top", "vip",
        "icu", "lol", "one", "art", "bio", "pub", "fyi", "how", "wtf",
        // Country-code TLDs
        "in", "uk", "us", "ca", "au", "nz", "ie",
        "de", "fr", "es", "it", "pt", "nl", "be", "ch", "at", "se", "no", "fi", "dk",
        "pl", "cz", "hu", "ro", "gr", "ua", "ru", "tr", "il", "eu",
        "jp", "kr", "cn", "tw", "hk", "sg", "my", "th", "vn", "ph", "id", "pk", "bd",
        "br", "mx", "ar", "cl", "pe", "za", "ae", "sa", "eg", "ng", "ke"
    )

    private val CODE_PACKAGE_PREFIXES = hashSetOf(
        "java", "javax", "kotlin", "kotlinx", "android", "androidx",
        "std", "core", "alloc", "self", "this", "super", "window",
        "document", "console", "process", "object", "module", "system",
        "com.shounak"
    )

    fun isSafeUrl(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("mailto:", ignoreCase = true)
    }

    /**
     * Normalizes explicit links including bare domains inside `[label](example.com)`.
     * Returns `null` for unsafe schemes such as `javascript:` or invalid text.
     */
    fun normalizeLinkUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return null
        if (isSafeUrl(trimmed)) return trimmed
        // Reject explicit non-http schemes like javascript:, data:, file:, intent:
        val colonIdx = trimmed.indexOf(':')
        val slashIdx = trimmed.indexOf('/')
        if (colonIdx > 0 && (slashIdx < 0 || colonIdx < slashIdx)) {
            val beforeColon = trimmed.substring(0, colonIdx)
            val afterColon = trimmed.substring(colonIdx + 1)
            val isPort = afterColon.isNotEmpty() && afterColon.takeWhile { it.isDigit() }.isNotEmpty() &&
                !beforeColon.any { it == '@' } && beforeColon.contains('.')
            if (!isPort) return null
        }
        val detected = detectLinkAt(trimmed, 0)
        return if (detected != null && detected.endExclusive == trimmed.length) detected.url else null
    }

    /**
     * Returns a safe `https://` or `http://` URL if the entire inline-code span
     * (e.g. `` `example.com` `` or `` `https://github.com/foo/bar` ``) is a link.
     */
    fun standaloneDomainUrl(rawCode: String): String? {
        val trimmed = rawCode.trim()
        if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return null
        val detected = detectLinkAt(trimmed, 0) ?: return null
        return if (detected.endExclusive == trimmed.length) detected.url else null
    }

    /**
     * Attempts to read a URL or bare domain starting at [start] inside [source].
     * Returns `null` if [start] is not the start of a valid link.
     */
    fun detectLinkAt(source: String, start: Int): DetectedLink? {
        val n = source.length
        if (start !in 0 until n) return null
        val ch = source[start]

        // 1. Explicit http:// or https:// URL
        if ((ch == 'h' || ch == 'H') &&
            (source.startsWith("https://", start, ignoreCase = true) ||
                source.startsWith("http://", start, ignoreCase = true))
        ) {
            if (start > 0 && (source[start - 1].isLetterOrDigit() || source[start - 1] == '_')) {
                return null
            }
            val rawEnd = scanUrlEnd(source, start)
            val cleaned = trimTrailingPunctuation(source.substring(start, rawEnd))
            val schemeLen = if (cleaned.startsWith("https://", ignoreCase = true)) 8 else 7
            if (cleaned.length <= schemeLen) return null
            val hostPart = cleaned.substring(schemeLen).substringBefore('/').substringBefore('?').substringBefore('#')
            if (hostPart.isEmpty() || hostPart.any { it.isWhitespace() }) return null
            return DetectedLink(
                endExclusive = start + cleaned.length,
                displayText = cleaned,
                url = cleaned
            )
        }

        // 2. Bare domain or www.domain
        if (!ch.isLetterOrDigit()) return null
        if (start > 0) {
            val prev = source[start - 1]
            if (prev.isLetterOrDigit() || prev in "_-./\\@:") return null
        }

        val rawEnd = scanUrlEnd(source, start)
        if (rawEnd <= start + 3) return null
        val cleaned = trimTrailingPunctuation(source.substring(start, rawEnd))
        if (cleaned.isEmpty() || cleaned.contains('@')) return null

        // Do not match method calls such as console.log() or foo.bar()
        val endIdx = start + cleaned.length
        if (endIdx < n && source[endIdx] == '(') return null

        val pathStart = indexOfFirstAny(cleaned, "/?#")
        val authority = if (pathStart >= 0) cleaned.substring(0, pathStart) else cleaned
        val hasPath = pathStart >= 0 && pathStart < cleaned.length - 1

        // Strip optional :port
        val colonIdx = authority.indexOf(':')
        val host = if (colonIdx >= 0) {
            val portStr = authority.substring(colonIdx + 1)
            val port = portStr.toIntOrNull()
            if (port == null || port !in 1..65535) return null
            authority.substring(0, colonIdx)
        } else {
            authority
        }

        if (!isValidBareHost(host, hasPath)) return null
        val url = "https://$cleaned"
        if (!isSafeUrl(url)) return null

        return DetectedLink(
            endExclusive = start + cleaned.length,
            displayText = cleaned,
            url = url
        )
    }

    private fun isValidBareHost(host: String, hasPath: Boolean): Boolean {
        if (host.length < 4 || host.length > 253) return false
        if (!host.contains('.')) return false
        if (host.startsWith('.') || host.endsWith('.') || host.contains("..")) return false
        val labels = host.split('.')
        if (labels.size < 2) return false
        for (label in labels) {
            if (label.isEmpty() || label.length > 63) return false
            if (label.first() == '-' || label.last() == '-') return false
            if (!label.all { it.isLetterOrDigit() || it == '-' }) return false
        }
        val tld = labels.last().lowercase(Locale.ROOT)
        if (tld.length !in 2..24 || !tld.all { it in 'a'..'z' }) return false
        if (tld !in COMMON_TLDS) return false

        // Reject common code namespace references like `java.io` or `kotlin.io` when no URL path is present
        val lowerHost = host.lowercase(Locale.ROOT)
        if (!hasPath) {
            val firstLabel = labels.first().lowercase(Locale.ROOT)
            if (labels.size == 2 && firstLabel in CODE_PACKAGE_PREFIXES && tld in setOf("io", "so", "in", "sh", "cc", "co", "me", "to", "ai", "dev", "app", "name")) {
                return false
            }
            if (CODE_PACKAGE_PREFIXES.any { lowerHost.startsWith("$it.") }) {
                return false
            }
            // Reject single-char labels like `a.in` or `x.co` unless it starts with `www.`
            if (labels.size == 2 && labels[0].length < 2) return false
        }
        return true
    }

    private fun scanUrlEnd(source: String, start: Int): Int {
        var i = start
        val n = source.length
        while (i < n) {
            val c = source[i]
            if (c.isWhitespace() || c in "<>\"`[]{}|\\^") break
            i++
        }
        return i
    }

    private fun trimTrailingPunctuation(raw: String): String {
        var s = raw
        while (s.isNotEmpty() && s.last() in ".,;:!?'\"`*") {
            s = s.dropLast(1)
        }
        while (s.endsWith(')') && s.count { it == ')' } > s.count { it == '(' }) {
            s = s.dropLast(1)
        }
        return s
    }

    private fun indexOfFirstAny(value: String, chars: String): Int {
        for (i in value.indices) {
            if (value[i] in chars) return i
        }
        return -1
    }
}
