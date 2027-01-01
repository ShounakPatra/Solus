package com.shounak.localmeshai.utils

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

object ModelOutputSanitizer {
    private const val PYTHON_TAG = "<|python_tag|>"
    private const val BYTE_LEVEL_TAB = '\u0109'
    private const val BYTE_LEVEL_NEWLINE = '\u010A'
    private const val BYTE_LEVEL_CR = '\u010D'
    private const val BYTE_LEVEL_SPACE = '\u0120'
    private const val SENTENCEPIECE_SPACE = '\u2581'

    private val specialTokenRegex = Regex(
        // ChatML tokens, Llama 2/3 BOS/EOS, Llama 3 header/turn tokens, Gemma turn tokens, generic <s>/<\s>
        pattern = """\<\|(?:im_start|im_end|begin_of_text|end_of_text|endoftext|eot_id|eom_id|python_tag|finetune_right_pad_id|reserved_special_token_\d+|start_header_id|end_header_id|start_of_role|end_of_role)\|\>|<\|turn>(?:user|model|system)?|<turn\|>|<(?:bos|eos|start_of_turn|end_of_turn)>|<\s*/?s\s*>""",
        option = RegexOption.IGNORE_CASE
    )
    private val assistantRoleLineRegex = Regex(
        pattern = """^(?:assistant|model)\s*:?\s*$""",
        option = RegexOption.IGNORE_CASE
    )
    private val userRolePrefixRegex = Regex(
        pattern = """^user\s*:\s*""",
        option = RegexOption.IGNORE_CASE
    )
    private val byteLevelClusterAfterPunctuationRegex =
        Regex("""([.!?…。！？\n\r]\s*)[\u0100-\u0143]{1,8}(?=\s|$)""")
    private val isolatedByteLevelClusterRegex =
        Regex("""(?<![\p{L}\p{N}])[\u0100-\u0143]{2,}(?![\p{L}\p{N}])""")
    private val imYourGreetingPrefixRegex = Regex(
        pattern = """\b(hi[!,]?|hello[!,]?|hey[!,]?)\s+i(?:'m| am)\s+your[.,!]\s*""",
        option = RegexOption.IGNORE_CASE
    )
    private val imYourIsolatedPrefixRegex = Regex(
        pattern = """\bi(?:'m| am)\s+your[.,!]\s*""",
        option = RegexOption.IGNORE_CASE
    )
    private val dateTimePlaceholderSentenceRegex = Regex(
        pattern = """(?i)[ \t]*(?:it(?:'s| is)\s+(?:currently\s+)?|the\s+current\s+(?:date\s+and\s+time|time\s+and\s+date|date|time)\s+is\s+)\[(?:current|insert)\s+(?:date\s+and\s+time|time\s+and\s+date|date|time)\][.!]?"""
    )
    private val incompleteDateTimePlaceholderTailRegex = Regex(
        pattern = """(?i)[ \t]*(?:it(?:'s| is)\s+(?:currently\s+)?|the\s+current\s+(?:date\s+and\s+time|time\s+and\s+date|date|time)\s+is\s+)\[[^\]]{0,40}$"""
    )

    fun clean(text: String): String {
        if (text.isEmpty()) return ""

        // <|python_tag|> introduces a tool call (code/JSON for a tool), never user-visible text. A tool
        // call that reaches the visible answer (for example with tools off) is dropped with its payload.
        val visible = text.substringBefore(PYTHON_TAG)
        val withoutSpecialTokens = specialTokenRegex.replace(visible, "")
        val decoded = decodeByteLevelArtifacts(withoutSpecialTokens)
        val withoutReplacementChars = decoded.replace("\uFFFD", "")
        val stripped = stripDanglingArtifacts(withoutReplacementChars).trimEnd()
        val withoutPlaceholder = stripDateTimePlaceholderArtifact(stripped)
        return sanitizeImYourArtifact(withoutPlaceholder)
    }

    internal fun stripDateTimePlaceholderArtifact(text: String): String {
        if (!text.contains('[')) return text
        val cleaned = dateTimePlaceholderSentenceRegex.replace(text, "")
        return if (cleaned == text) text else cleaned.replace(Regex(""" {2,}"""), " ").trim()
    }

    private val incompleteSpecialTokenTailRegex = Regex("""<\|?[A-Za-z_0-9]{0,32}$""")

    /**
     * Holds back a trailing, still-arriving special token such as "<|pyth" while streaming, so
     * control tokens such as <|python_tag|> never flash on screen before the closing "|>" arrives
     * and the full token is stripped by [clean].
     */
    fun holdIncompleteSpecialToken(text: String): String {
        if (!text.contains('<')) return text
        val match = incompleteSpecialTokenTailRegex.find(text) ?: return text
        // Only hold something that already looks like a "<|...|>" token. A reply that ends in a
        // literal "<" must survive: structured answers are stored as held, not recomputed at the end.
        if (!match.value.startsWith("<|")) return text
        return text.substring(0, match.range.first)
    }

    /**
     * Holds back an incomplete trailing "It is currently [..." placeholder while streaming so it
     * never flashes on screen before the closing bracket arrives and gets stripped.
     */
    fun holdIncompleteDateTimePlaceholder(text: String): String {
        if (!text.contains('[')) return text
        val match = incompleteDateTimePlaceholderTailRegex.find(text) ?: return text
        return text.substring(0, match.range.first).trimEnd()
    }

    /**
     * Removes chat-template material that a small completion model may echo before
     * its actual answer. It only removes the latest user text when that text is a
     * complete leading line and more generated content follows, so a legitimate
     * one-line greeting such as "Hi!" remains untouched.
     */
    fun cleanAssistantText(text: String, latestUserText: String): String {
        var lines = clean(text).lines().toMutableList()
        fun dropLeadingBlankLines() {
            while (lines.firstOrNull()?.isBlank() == true) lines.removeAt(0)
        }

        dropLeadingBlankLines()
        if (lines.size > 1 && latestUserText.isNotBlank()) {
            val leadingContent = userRolePrefixRegex.replace(lines.first().trim(), "")
            if (leadingContent.equals(latestUserText.trim(), ignoreCase = true)) {
                lines.removeAt(0)
                dropLeadingBlankLines()
            }
        }
        while (lines.size > 1 && assistantRoleLineRegex.matches(lines.first().trim())) {
            lines.removeAt(0)
            dropLeadingBlankLines()
        }
        val cleaned = lines.joinToString("\n").trim()
        val perspectiveSanitized = sanitizeUserFacingPerspective(cleaned, latestUserText)
        return sanitizeImYourArtifact(perspectiveSanitized)
    }

    /**
     * Strips prompt-leak artifacts like "Hi! I'm Your." or "I'm Your." where small models
     * confused the system memory instruction "address the user as 'Your'" with their own name/greeting.
     */
    fun sanitizeImYourArtifact(text: String): String {
        if (text.isBlank()) return text
        var result = imYourGreetingPrefixRegex.replace(text, "$1 ")
        result = imYourIsolatedPrefixRegex.replace(result, "")
        val trimmed = result.trim()
        if (trimmed.equals("Hi!", ignoreCase = true) ||
            trimmed.equals("Hello!", ignoreCase = true) ||
            trimmed.equals("Hey!", ignoreCase = true) ||
            trimmed.equals("Hi,", ignoreCase = true) ||
            trimmed.equals("Hello,", ignoreCase = true) ||
            trimmed.equals("Hey,", ignoreCase = true)
        ) {
            return trimmed.trimEnd(',')
        }
        return if (trimmed.isEmpty()) "" else result.trimStart()
    }

    /**
     * Converts first-person declarations (e.g. "I prefer Kotlin as my coding language")
     * into direct user addressing ("You prefer Kotlin as your coding language") when the user
     * asked about their own preferences or attributes.
     */
    fun sanitizeUserFacingPerspective(text: String, latestUserText: String): String {
        if (text.isBlank() || latestUserText.isBlank()) return text
        val lowerPrompt = latestUserText.lowercase(java.util.Locale.ROOT).trim()

        val isQueryingUserSelf =
            lowerPrompt.contains("i prefer") ||
            lowerPrompt.contains("do i prefer") ||
            lowerPrompt.contains("i like") ||
            lowerPrompt.contains("do i like") ||
            lowerPrompt.contains("what is my name") ||
            lowerPrompt.contains("what's my name") ||
            lowerPrompt.contains("whats my name") ||
            lowerPrompt.contains("who am i") ||
            lowerPrompt.contains("my favorite") ||
            lowerPrompt.contains("my favourite") ||
            lowerPrompt.contains("my preferred") ||
            lowerPrompt.contains("what is my") ||
            lowerPrompt.contains("what's my") ||
            lowerPrompt.contains("whats my") ||
            lowerPrompt.contains("what do i") ||
            lowerPrompt.contains("where do i")

        if (!isQueryingUserSelf) return text

        var result = text
        val greetingPrefixMatch = Regex("""^(?:hi|hello|hey|greetings)[!,.]*\s+""", RegexOption.IGNORE_CASE).find(result)
        val prefix = greetingPrefixMatch?.value ?: ""
        var body = if (prefix.isNotEmpty()) result.substring(prefix.length) else result
        if (body.startsWith("I prefer ", ignoreCase = true)) {
            body = "You prefer " + body.substring(9)
        } else if (body.startsWith("I like ", ignoreCase = true)) {
            body = "You like " + body.substring(7)
        } else if (body.startsWith("I love ", ignoreCase = true)) {
            body = "You love " + body.substring(7)
        } else if (body.startsWith("My name is ", ignoreCase = true)) {
            body = "Your name is " + body.substring(11)
        } else if (body.startsWith("My full name is ", ignoreCase = true)) {
            body = "Your full name is " + body.substring(16)
        }
        result = prefix + body

        // Replace "as my coding language" -> "as your coding language", "for my" -> "for your", etc.
        result = result.replace(Regex("""\bas my\b""", RegexOption.IGNORE_CASE), "as your")
            .replace(Regex("""\bfor my\b""", RegexOption.IGNORE_CASE), "for your")
            .replace(Regex("""\bin my\b""", RegexOption.IGNORE_CASE), "in your")
            .replace(Regex("""\bof my\b""", RegexOption.IGNORE_CASE), "of your")

        return result
    }

    /**
     * Removes an exact or near-identical greeting/opening sentence that the model repeated
     * from the immediately preceding assistant message in the conversation.
     * Prevents small models from prefixing every response with e.g. "Hi! I love pizza too! 🍕".
     */
    fun removeRepeatedOpeningPrefix(
        currentText: String,
        previousAssistantText: String?
    ): String {
        if (previousAssistantText.isNullOrBlank() || currentText.isBlank()) return currentText
        val prevClean = clean(previousAssistantText).trim()
        val currClean = currentText.trim()

        val commonPrefixLength = prevClean.commonPrefixWith(currClean, ignoreCase = true).length
        if (commonPrefixLength >= 10) {
            val commonPrefix = currClean.substring(0, commonPrefixLength)
            // Strip when the common prefix contains a sentence end or conversational greeting/small-talk
            val isConversationalPrefix = commonPrefix.contains("!") || commonPrefix.contains(".") ||
                commonPrefix.contains("?") || commonPrefix.contains("\n") ||
                listOf("hi", "hello", "hey", "i love", "i like", "i'm", "i am", "okay").any { commonPrefix.contains(it, ignoreCase = true) }

            if (isConversationalPrefix) {
                val lastBoundary = commonPrefix.lastIndexOfAny(charArrayOf(' ', '.', '!', '?', ',', '\n'))
                val splitIndex = if (lastBoundary >= 8) lastBoundary + 1 else commonPrefixLength
                val remainder = currClean.substring(splitIndex).trimStart {
                    it == '.' || it == '!' || it == '?' || it.isWhitespace() || Character.isSurrogate(it) || !it.isLetterOrDigit()
                }
                if (remainder.isNotBlank()) {
                    return remainder.trim()
                }
            }
        }
        return currentText
    }

    private fun decodeByteLevelArtifacts(input: String): String {
        val output = StringBuilder(input.length)
        var index = 0
        while (index < input.length) {
            val decoded = decodeUtf8ArtifactAt(input, index)
            if (decoded != null) {
                if (decoded.text.isNotEmpty()) {
                    output.append(decoded.text)
                }
                index += decoded.consumed
                if (decoded.text.isEmpty() && output.lastOrNull() == ' ') {
                    while (index < input.length && input[index] == ' ') {
                        index++
                    }
                }
                continue
            }

            when (val char = input[index]) {
                BYTE_LEVEL_SPACE, SENTENCEPIECE_SPACE -> appendSingleSpace(output)
                BYTE_LEVEL_NEWLINE -> output.append('\n')
                BYTE_LEVEL_TAB -> output.append('\t')
                BYTE_LEVEL_CR -> output.append('\n')
                else -> output.append(char)
            }
            index++
        }
        return output.toString()
    }

    private fun decodeUtf8ArtifactAt(input: String, start: Int): DecodeResult? {
        val firstByte = byteLevelByteFor(input[start]) ?: return null
        val expectedLength = utf8SequenceLength(firstByte) ?: return null
        val bytes = ByteArray(expectedLength)
        bytes[0] = firstByte.toByte()

        var offset = 1
        var hasByteLevelOnlyChar = isByteLevelOnlyChar(input[start])
        while (offset < expectedLength && start + offset < input.length) {
            val char = input[start + offset]
            val byte = byteLevelByteFor(char) ?: break
            if (!isUtf8ContinuationByte(byte)) break
            bytes[offset] = byte.toByte()
            hasByteLevelOnlyChar = hasByteLevelOnlyChar || isByteLevelOnlyChar(char)
            offset++
        }

        if (offset < expectedLength) {
            return if (offset > 1 && hasByteLevelOnlyChar) {
                DecodeResult(text = "", consumed = offset)
            } else {
                null
            }
        }

        val decoded = decodeUtf8(bytes)
        val shouldDecode = hasByteLevelOnlyChar || isCommonMojibakeLead(input[start])
        return when {
            decoded != null && shouldDecode -> DecodeResult(text = decoded, consumed = expectedLength)
            decoded == null && hasByteLevelOnlyChar -> DecodeResult(text = "", consumed = expectedLength)
            else -> null
        }
    }

    private fun stripDanglingArtifacts(text: String): String {
        return text
            .replace(byteLevelClusterAfterPunctuationRegex, "$1")
            .replace(isolatedByteLevelClusterRegex, "")
            .trimEnd { char -> char.code in 0x0080..0x009F || char == '\uFFFD' }
    }

    private fun appendSingleSpace(output: StringBuilder) {
        if (output.isEmpty() || output.last() != ' ') {
            output.append(' ')
        }
    }

    private fun byteLevelByteFor(char: Char): Int? {
        val code = char.code
        return when {
            code in 33..126 -> code
            code in 0x00A1..0x00AC -> code
            code in 0x00AE..0x00FF -> code
            code in 0x0100..0x0120 -> code - 0x0100
            code in 0x0121..0x0142 -> 127 + (code - 0x0121)
            code == 0x0143 -> 173
            else -> null
        }
    }

    private fun isByteLevelOnlyChar(char: Char): Boolean =
        char.code in 0x0100..0x0143

    private fun utf8SequenceLength(firstByte: Int): Int? {
        return when (firstByte) {
            in 0xC2..0xDF -> 2
            in 0xE0..0xEF -> 3
            in 0xF0..0xF4 -> 4
            else -> null
        }
    }

    private fun isUtf8ContinuationByte(byte: Int): Boolean =
        byte in 0x80..0xBF

    private fun isCommonMojibakeLead(char: Char): Boolean =
        char.code in 0x00C2..0x00F4

    private fun decodeUtf8(bytes: ByteArray): String? {
        val decoder = StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)

        return runCatching {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }

    private data class DecodeResult(
        val text: String,
        val consumed: Int
    )
}
