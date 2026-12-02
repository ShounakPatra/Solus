package com.shounak.localmeshai.ai.voice

/**
 * Represents one chunk flushed for sequential TTS synthesis:
 * - [displayText]: clean text shown in the Voice caption overlay (no added synthetic punctuation).
 * - [ttsText]: prosody-safe text passed to TinyVoca phonemizer so early clause chunks without
 *   terminal punctuation do not clip their final word.
 */
data class EmittedSpeechChunk(
    val displayText: String,
    val ttsText: String
)

/**
 * Incrementally splits streaming assistant LLM output into clean spoken sentences for
 * low-latency TTS queuing in Hands-Free Voice Mode.
 *
 * Strips `<think>...</think>` blocks, fenced code blocks, Markdown formatting, and URLs,
 * avoids splitting mid-decimal (`3.14`), ellipsis (`...`), or common abbreviations (`Dr.`),
 * and optionally flushes the very first chunk of each assistant turn on an early clause or
 * word boundary (~5+ words with clause punctuation or ~9 words without punctuation) for fast TTS start.
 */
class SentenceSpeechChunker(
    private val earlyFirstChunkFlush: Boolean = true
) {
    private val rawAccumulated = StringBuilder()
    private var emittedCursor = 0
    private var hasEmittedFirstChunk = false

    fun reset() {
        rawAccumulated.setLength(0)
        emittedCursor = 0
        hasEmittedFirstChunk = false
    }

    /**
     * Replaces or appends the latest full streaming answer snapshot (matching [ChatViewModel]'s
     * cumulative `answerText` updates) and returns zero or more complete spoken sentences ready to queue.
     */
    fun updateSnapshot(fullAnswerText: String): List<String> =
        updateSnapshotChunks(fullAnswerText).map { it.displayText }

    fun updateSnapshotChunks(fullAnswerText: String): List<EmittedSpeechChunk> {
        if (fullAnswerText.length >= rawAccumulated.length && fullAnswerText.startsWith(rawAccumulated)) {
            rawAccumulated.append(fullAnswerText, rawAccumulated.length, fullAnswerText.length)
        } else {
            rawAccumulated.setLength(0)
            rawAccumulated.append(fullAnswerText)
            emittedCursor = emittedCursor.coerceAtMost(rawAccumulated.length)
        }
        return extractReadyChunks()
    }

    /**
     * Appends an incremental delta token and returns any completed spoken sentences.
     */
    fun appendDelta(delta: String): List<String> =
        appendDeltaChunks(delta).map { it.displayText }

    fun appendDeltaChunks(delta: String): List<EmittedSpeechChunk> {
        if (delta.isEmpty()) return emptyList()
        rawAccumulated.append(delta)
        return extractReadyChunks()
    }

    /**
     * Flushes any remaining partial tail once the LLM response finishes streaming.
     */
    fun flushRemainder(): String? = flushRemainderChunk()?.displayText

    fun flushRemainderChunk(): EmittedSpeechChunk? {
        if (emittedCursor >= rawAccumulated.length) return null
        val tail = rawAccumulated.substring(emittedCursor)
        emittedCursor = rawAccumulated.length
        val cleaned = sanitizeForSpeech(tail).takeIf { it.isNotBlank() } ?: return null
        hasEmittedFirstChunk = true
        return EmittedSpeechChunk(
            displayText = cleaned,
            ttsText = formatChunkForTts(cleaned)
        )
    }

    private fun extractReadyChunks(): List<EmittedSpeechChunk> {
        val text = rawAccumulated.toString()
        if (emittedCursor >= text.length) return emptyList()

        // Hold back while inside an unclosed <think> or fenced ``` code block
        val unclosedThinkStart = text.lastIndexOf("<think>", ignoreCase = true)
        val closedThinkEnd = text.lastIndexOf("</think>", ignoreCase = true)
        val effectiveEnd = if (unclosedThinkStart > closedThinkEnd) unclosedThinkStart else text.length
        if (effectiveEnd <= emittedCursor) return emptyList()

        val ready = ArrayList<EmittedSpeechChunk>(2)
        var scan = emittedCursor
        var insideFence = countFencesBefore(text, scan) % 2 == 1

        var i = scan
        while (i < effectiveEnd) {
            if (text.regionMatches(i, "<think>", 0, 7, ignoreCase = true)) {
                val closeIdx = text.indexOf("</think>", startIndex = i + 7, ignoreCase = true)
                if (closeIdx < 0) break
                val afterClose = closeIdx + 8
                if (scan == i) {
                    scan = afterClose
                    emittedCursor = scan
                }
                i = afterClose
                continue
            }
            if (text.startsWith("```", startIndex = i)) {
                insideFence = !insideFence
                i += 3
                continue
            }
            if (!insideFence) {
                val ch = text[i]
                if (ch == '\n' || ch == '.' || ch == '!' || ch == '?') {
                    if (isSentenceBoundary(text, i)) {
                        val candidateRaw = text.substring(scan, i + 1)
                        val cleaned = sanitizeForSpeech(candidateRaw)
                        scan = i + 1
                        emittedCursor = scan
                        if (cleaned.isNotBlank()) {
                            hasEmittedFirstChunk = true
                            ready.add(
                                EmittedSpeechChunk(
                                    displayText = cleaned,
                                    ttsText = formatChunkForTts(cleaned)
                                )
                            )
                        }
                    }
                } else if (earlyFirstChunkFlush && !hasEmittedFirstChunk) {
                    if (isEarlyClauseBoundary(text, scan, i)) {
                        val candidateRaw = text.substring(scan, i + 1)
                        val cleaned = sanitizeForSpeech(candidateRaw)
                        if (countWords(cleaned) >= MIN_FIRST_CHUNK_CLAUSE_WORDS) {
                            scan = i + 1
                            emittedCursor = scan
                            hasEmittedFirstChunk = true
                            ready.add(
                                EmittedSpeechChunk(
                                    displayText = cleaned,
                                    ttsText = formatChunkForTts(cleaned)
                                )
                            )
                        }
                    } else if (ch.isWhitespace() && !hasOpenInlineConstruct(text, scan, i)) {
                        val candidateRaw = text.substring(scan, i)
                        val cleaned = sanitizeForSpeech(candidateRaw)
                        if (countWords(cleaned) >= FIRST_CHUNK_WORD_LIMIT) {
                            scan = i + 1
                            emittedCursor = scan
                            hasEmittedFirstChunk = true
                            ready.add(
                                EmittedSpeechChunk(
                                    displayText = cleaned,
                                    ttsText = formatChunkForTts(cleaned)
                                )
                            )
                        }
                    }
                }
            }
            i++
        }
        return ready
    }

    private fun isEarlyClauseBoundary(text: String, scan: Int, idx: Int): Boolean {
        val ch = text[idx]
        if (ch != ',' && ch != ';' && ch != ':' && ch != '\u2014') return false
        if (hasOpenInlineConstruct(text, scan, idx)) return false
        val prev = text.getOrNull(idx - 1)
        val next = text.getOrNull(idx + 1) ?: return false
        // Avoid splitting formatted numbers like "1,000" or times like "12:30" or URLs like "https://..."
        if ((ch == ',' || ch == ':') && prev?.isDigit() == true && next.isDigit()) return false
        if (ch == ':' && next == '/') return false
        return next.isWhitespace() || next == '"' || next == '\'' || next == ')'
    }

    private fun hasOpenInlineConstruct(text: String, start: Int, endExclusive: Int): Boolean {
        var openBrackets = 0
        var openParens = 0
        var backtickOpen = false
        for (k in start until endExclusive) {
            when (text[k]) {
                '[' -> openBrackets++
                ']' -> if (openBrackets > 0) openBrackets--
                '(' -> openParens++
                ')' -> if (openParens > 0) openParens--
                '`' -> backtickOpen = !backtickOpen
            }
        }
        return openBrackets > 0 || openParens > 0 || backtickOpen
    }

    private fun countFencesBefore(text: String, limit: Int): Int {
        var count = 0
        var idx = 0
        while (idx + 3 <= limit) {
            val found = text.indexOf("```", startIndex = idx)
            if (found < 0 || found >= limit) break
            count++
            idx = found + 3
        }
        return count
    }

    private fun isSentenceBoundary(text: String, idx: Int): Boolean {
        val ch = text[idx]
        if (ch == '\n') return true
        val next = text.getOrNull(idx + 1)
        val prev = text.getOrNull(idx - 1)
        if (ch == '.') {
            // Do not split inside ellipses ("...")
            if (prev == '.' || next == '.') return false
            // Do not split inside decimal numbers or version numbers ("3.14", "1.0")
            if (prev != null && prev.isDigit() && next != null && next.isDigit()) return false
            // Wait for trailing whitespace or closing punctuation before committing '.' as a boundary
            if (next == null) return false
            if (!next.isWhitespace() && next != '"' && next != '\'' && next != ')') return false
            val wordBefore = wordBeforeDot(text, idx).lowercase()
            if (wordBefore in ABBREVIATIONS) return false
            // Also don't split inside URLs like "example.com"
            if (prev != null && !next.isWhitespace() && next != '"' && next != '\'' && next != ')') return false
            return true
        }
        return next != null && (next.isWhitespace() || next == '"' || next == '\'' || next == ')')
    }

    private fun wordBeforeDot(text: String, dotIdx: Int): String {
        var start = dotIdx - 1
        while (start >= 0 && text[start].isLetter()) start--
        return text.substring(start + 1, dotIdx)
    }

    companion object {
        const val MIN_FIRST_CHUNK_CLAUSE_WORDS = 5
        const val FIRST_CHUNK_WORD_LIMIT = 9
        private val ABBREVIATIONS = setOf("dr", "mr", "mrs", "ms", "prof", "sr", "jr", "vs", "etc", "eg", "ie", "e.g", "i.e")
        private val WORD_REGEX = Regex("""[\p{L}\p{N}'-]+""")

        fun countWords(text: String): Int {
            if (text.isBlank()) return 0
            return WORD_REGEX.findAll(text).count()
        }

        /**
         * Ensures early-flushed chunks sent to TinyVoca end with clean terminal/prosodic punctuation
         * so the phonemizer does not clip the final word, without altering displayed caption text.
         */
        fun formatChunkForTts(displayText: String): String {
            val trimmed = displayText.trim()
            if (trimmed.isEmpty()) return ""
            val last = trimmed.last()
            return if (last == '.' || last == '!' || last == '?' || last == ',' || last == ';' || last == ':' || last == '\u2026') {
                trimmed
            } else {
                "$trimmed,"
            }
        }

        fun sanitizeForSpeech(raw: String): String {
            var t = raw
            t = t.replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), " ")
            t = t.replace(Regex("""```[\s\S]*?```"""), " Code block omitted. ")
            t = t.replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
            t = t.replace(Regex("""https?://\S+"""), "")
            t = t.replace(Regex("""`([^`]+)`"""), "$1")
            t = t.replace(Regex("""\$\$[\s\S]*?\$\$"""), " ")
            t = t.replace(Regex("""\$([^$]+)\$"""), "$1")
            t = t.replace(Regex("""[#*_~>]+"""), " ")
            t = t.replace(Regex("""\s+"""), " ").trim()
            return t
        }
    }
}
