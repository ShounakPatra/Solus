package com.shounak.localmeshai.ai.tts

import java.io.File
import java.util.Locale

/**
 * Exact token-index range `[phonemeStart, phonemeEnd)` within a [PhonemizedUtterance]
 * corresponding to a single [MappedSpokenWord].
 */
data class PhonemizedWordRange(
    val word: MappedSpokenWord,
    val phonemeStart: Int,
    val phonemeEnd: Int
)

/**
 * A single ONNX-ready utterance within TinyVoca's 512-token context cap.
 */
data class PhonemizedUtterance(
    val tokenIds: LongArray,
    val stress: LongArray,
    val wordRanges: List<PhonemizedWordRange>,
    val sentenceDisplayStart: Int,
    val sentenceDisplayEnd: Int
) {
    val sentenceRange: IntRange
        get() = if (sentenceDisplayStart >= 0 && sentenceDisplayEnd > sentenceDisplayStart) {
            sentenceDisplayStart until sentenceDisplayEnd
        } else {
            IntRange.EMPTY
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PhonemizedUtterance) return false
        return tokenIds.contentEquals(other.tokenIds) &&
            stress.contentEquals(other.stress) &&
            wordRanges == other.wordRanges &&
            sentenceDisplayStart == other.sentenceDisplayStart &&
            sentenceDisplayEnd == other.sentenceDisplayEnd
    }

    override fun hashCode(): Int {
        var result = tokenIds.contentHashCode()
        result = 31 * result + stress.contentHashCode()
        result = 31 * result + wordRanges.hashCode()
        result = 31 * result + sentenceDisplayStart
        result = 31 * result + sentenceDisplayEnd
        return result
    }
}

/**
 * Pure Kotlin phonemizer & tokenizer matching `n4ze3m/tiny-voca` (`config.json` v4, 76 vocab tokens).
 *
 * Uses `lexicon.tsv` (from `n4ze3m/tiny-voca/phonemizer/lexicon.tsv`) when available on disk,
 * supplemented by English morphology rules and deterministic rule-based G2P so offline speech
 * never fails even for out-of-vocabulary words.
 */
class TinyVocaPhonemizer(
    private val lexicon: Map<String, String> = emptyMap()
) {
    fun phonemizePrepared(
        prepared: PreparedSpeechText,
        maxTokensPerUtterance: Int = SAFE_UTTERANCE_TOKEN_LIMIT
    ): List<PhonemizedUtterance> {
        if (prepared.sentences.isEmpty()) return emptyList()
        val limit = maxTokensPerUtterance.coerceIn(32, MAX_MODEL_TOKENS)
        val out = ArrayList<PhonemizedUtterance>(prepared.sentences.size)
        for (sentence in prepared.sentences) {
            emitSentenceUtterances(sentence.words, sentence.displayStart, sentence.displayEnd, limit, out)
        }
        return out
    }

    private fun emitSentenceUtterances(
        words: List<MappedSpokenWord>,
        sentenceDisplayStart: Int,
        sentenceDisplayEnd: Int,
        limit: Int,
        out: MutableList<PhonemizedUtterance>
    ) {
        if (words.isEmpty()) return
        val full = encodeWordsSlice(words, sentenceDisplayStart, sentenceDisplayEnd)
        if (full.tokenIds.size <= limit) {
            if (full.wordRanges.isNotEmpty()) out.add(full)
            return
        }
        if (words.size == 1) {
            // Single massive token: truncate safely inside limit while keeping <bos>/<eos>.
            val keep = (limit - 1).coerceAtLeast(2)
            val truncatedIds = LongArray(keep + 1)
            val truncatedStress = LongArray(keep + 1)
            for (k in 0 until keep) {
                truncatedIds[k] = full.tokenIds[k]
                truncatedStress[k] = full.stress[k]
            }
            truncatedIds[keep] = EOS_ID
            truncatedStress[keep] = 0L
            val wRange = full.wordRanges.first()
            out.add(
                PhonemizedUtterance(
                    tokenIds = truncatedIds,
                    stress = truncatedStress,
                    wordRanges = listOf(
                        wRange.copy(phonemeEnd = wRange.phonemeEnd.coerceAtMost(keep))
                    ),
                    sentenceDisplayStart = sentenceDisplayStart,
                    sentenceDisplayEnd = sentenceDisplayEnd
                )
            )
            return
        }

        // Prefer splitting on clause punctuation if near middle; else binary split words.
        val mid = words.size / 2
        val clauseSplit = (1 until words.size - 1)
            .filter { words[it].hasClauseEnd }
            .minByOrNull { kotlin.math.abs(it - mid) }
            ?.let { it + 1 }
            ?: mid
        val firstHalf = words.subList(0, clauseSplit)
        val secondHalf = words.subList(clauseSplit, words.size)
        emitSentenceUtterances(firstHalf, sentenceDisplayStart, sentenceDisplayEnd, limit, out)
        emitSentenceUtterances(secondHalf, sentenceDisplayStart, sentenceDisplayEnd, limit, out)
    }

    internal fun encodeWordsSlice(
        words: List<MappedSpokenWord>,
        sentenceDisplayStart: Int,
        sentenceDisplayEnd: Int
    ): PhonemizedUtterance {
        val ids = ArrayList<Long>(words.size * 6 + 4)
        val stress = ArrayList<Long>(words.size * 6 + 4)
        val wordRanges = ArrayList<PhonemizedWordRange>(words.size)

        ids.add(BOS_ID)
        stress.add(0L)

        for (word in words) {
            val prevId = ids.last()
            if (isPhonemeOrUnk(prevId)) {
                ids.add(SP_ID)
                stress.add(0L)
            }

            val phones = wordToPhonemes(word.word)
            val phonemeStart = ids.size
            if (phones.isEmpty()) {
                ids.add(UNK_ID)
                stress.add(0L)
            } else {
                for ((id, s) in phones) {
                    ids.add(id)
                    stress.add(s)
                }
            }
            val phonemeEnd = ids.size
            wordRanges.add(
                PhonemizedWordRange(
                    word = word,
                    phonemeStart = phonemeStart,
                    phonemeEnd = phonemeEnd
                )
            )

            // Emit supported trailing punctuation tokens cleanly outside word's phoneme range.
            for (ch in word.trailingPunctuation) {
                val punctId = PUNCT_CHAR_TO_ID[ch] ?: continue
                if (ids.last() != punctId) {
                    ids.add(punctId)
                    stress.add(0L)
                }
            }
        }

        // Ensure terminal sentence punctuation like tiny-voca's `finished()` helper when missing.
        val lastNonEos = ids.last()
        if (lastNonEos !in TERMINAL_PUNCT_IDS) {
            ids.add(PUNCT_PERIOD_ID)
            stress.add(0L)
        }

        ids.add(EOS_ID)
        stress.add(0L)

        return PhonemizedUtterance(
            tokenIds = ids.toLongArray(),
            stress = stress.toLongArray(),
            wordRanges = wordRanges,
            sentenceDisplayStart = sentenceDisplayStart,
            sentenceDisplayEnd = sentenceDisplayEnd
        )
    }

    internal fun wordToPhonemes(rawWord: String): List<Pair<Long, Long>> {
        val trimmed = rawWord.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Numeric tokens ("42", "2026", "3.14")
        if (trimmed.all { it.isDigit() }) {
            return numberToWords(trimmed).flatMap { lookupSingleWord(it) }
        }
        // Hyphenated tokens ("on-device")
        if (trimmed.contains('-')) {
            val parts = trimmed.split('-').filter { it.isNotBlank() }
            if (parts.size > 1) {
                return parts.flatMap { wordToPhonemes(it) }
            }
        }
        return lookupSingleWord(trimmed)
    }

    private fun lookupSingleWord(word: String): List<Pair<Long, Long>> {
        val lower = word.lowercase(Locale.US)
        lexicon[lower]?.let { entry ->
            return parseLexiconPhonemes(entry)
        }
        BUILTIN_WORDS[lower]?.let { entry ->
            return parseLexiconPhonemes(entry)
        }
        // Simple English morphology suffixes against lexicon
        if (lower.endsWith("'s") && lower.length > 2) {
            val base = lower.dropLast(2)
            (lexicon[base] ?: BUILTIN_WORDS[base])?.let { entry ->
                val basePhones = parseLexiconPhonemes(entry).toMutableList()
                basePhones.add(SYMBOL_TO_ID["z"]!! to 0L)
                return basePhones
            }
        }
        if (lower.endsWith("s") && !lower.endsWith("ss") && lower.length > 3) {
            val base = lower.dropLast(1)
            (lexicon[base] ?: BUILTIN_WORDS[base])?.let { entry ->
                val basePhones = parseLexiconPhonemes(entry).toMutableList()
                basePhones.add(SYMBOL_TO_ID["s"]!! to 0L)
                return basePhones
            }
        }
        if (lower.endsWith("ing") && lower.length > 5) {
            val base = lower.dropLast(3)
            val baseWithE = base + "e"
            (lexicon[base] ?: lexicon[baseWithE] ?: BUILTIN_WORDS[base] ?: BUILTIN_WORDS[baseWithE])?.let { entry ->
                val basePhones = parseLexiconPhonemes(entry).toMutableList()
                basePhones.add(SYMBOL_TO_ID["ɪ"]!! to 0L)
                basePhones.add(SYMBOL_TO_ID["ŋ"]!! to 0L)
                return basePhones
            }
        }
        return fallbackG2p(lower)
    }

    private fun parseLexiconPhonemes(ipaString: String): List<Pair<Long, Long>> {
        val tokens = ipaString.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val result = ArrayList<Pair<Long, Long>>(tokens.size)
        for (tok in tokens) {
            val stressLevel: Long
            val symbol: String
            when {
                tok.startsWith("ˈ") -> {
                    stressLevel = 1L
                    symbol = tok.substring(1)
                }
                tok.startsWith("ˌ") -> {
                    stressLevel = 2L
                    symbol = tok.substring(1)
                }
                else -> {
                    stressLevel = 0L
                    symbol = tok
                }
            }
            val id = SYMBOL_TO_ID[symbol] ?: UNK_ID
            result.add(id to if (id == UNK_ID) 0L else stressLevel)
        }
        return result
    }

    private fun fallbackG2p(word: String): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>(word.length)
        var i = 0
        var assignedPrimaryStress = false
        val len = word.length

        fun emit(sym: String, isVowel: Boolean = false) {
            val id = SYMBOL_TO_ID[sym] ?: return
            val stressVal = if (isVowel && !assignedPrimaryStress) {
                assignedPrimaryStress = true
                1L
            } else {
                0L
            }
            out.add(id to stressVal)
        }

        while (i < len) {
            val rem = len - i
            val two = if (rem >= 2) word.substring(i, i + 2) else ""
            val three = if (rem >= 3) word.substring(i, i + 3) else ""

            when {
                three == "tch" -> { emit("tʃ"); i += 3 }
                three == "ing" && i + 3 == len -> { emit("ɪ", true); emit("ŋ"); i += 3 }
                two == "th" -> { emit("θ"); i += 2 }
                two == "sh" -> { emit("ʃ"); i += 2 }
                two == "ch" -> { emit("tʃ"); i += 2 }
                two == "ng" -> { emit("ŋ"); i += 2 }
                two == "ph" -> { emit("f"); i += 2 }
                two == "qu" -> { emit("k"); emit("w"); i += 2 }
                two == "ee" || two == "ea" -> { emit("iː", true); i += 2 }
                two == "oo" -> { emit("uː", true); i += 2 }
                two == "ai" || two == "ay" -> { emit("eɪ", true); i += 2 }
                two == "oa" -> { emit("oʊ", true); i += 2 }
                two == "ou" || two == "ow" -> { emit("aʊ", true); i += 2 }
                two == "oi" || two == "oy" -> { emit("ɔɪ", true); i += 2 }
                two == "ar" -> { emit("ɑːɹ", true); i += 2 }
                two == "or" -> { emit("ɔːɹ", true); i += 2 }
                two == "er" || two == "ir" || two == "ur" -> { emit("ɜː", true); i += 2 }
                else -> {
                    when (val ch = word[i]) {
                        'a' -> emit("æ", true)
                        'e' -> if (i != len - 1 || len <= 2) emit("ɛ", true)
                        'i' -> emit("ɪ", true)
                        'o' -> emit("ɑː", true)
                        'u' -> emit("ʌ", true)
                        'y' -> if (i == 0) emit("j") else emit("i", true)
                        'b' -> emit("b")
                        'c' -> if (i + 1 < len && word[i + 1] in "eiy") emit("s") else emit("k")
                        'd' -> emit("d")
                        'f' -> emit("f")
                        'g' -> emit("ɡ")
                        'h' -> emit("h")
                        'j' -> emit("dʒ")
                        'k' -> emit("k")
                        'l' -> emit("l")
                        'm' -> emit("m")
                        'n' -> emit("n")
                        'p' -> emit("p")
                        'q' -> emit("k")
                        'r' -> emit("ɹ")
                        's' -> emit("s")
                        't' -> emit("t")
                        'v' -> emit("v")
                        'w' -> emit("w")
                        'x' -> { emit("k"); emit("s") }
                        'z' -> emit("z")
                        else -> Unit
                    }
                    i++
                }
            }
        }
        return out
    }

    private fun numberToWords(digits: String): List<String> {
        val value = digits.toLongOrNull()
        if (value == null || value > 9999) {
            return digits.map { DIGIT_WORDS[it - '0'] }
        }
        if (value == 0L) return listOf("zero")
        val out = mutableListOf<String>()
        val n = value.toInt()
        if (n >= 1000) {
            out += ONES[n / 1000]
            out += "thousand"
        }
        val remH = n % 1000
        if (remH >= 100) {
            out += ONES[remH / 100]
            out += "hundred"
        }
        val remT = remH % 100
        if (remT in 1..19) {
            out += ONES[remT]
        } else if (remT >= 20) {
            out += TENS[remT / 10]
            if (remT % 10 > 0) out += ONES[remT % 10]
        }
        return out
    }

    companion object {
        const val MAX_MODEL_TOKENS = 512
        const val SAFE_UTTERANCE_TOKEN_LIMIT = 500
        const val HOP_SAMPLES = 256L
        const val SAMPLE_RATE = 24_000

        const val PAD_ID = 0L
        const val BOS_ID = 1L
        const val EOS_ID = 2L
        const val SP_ID = 3L
        const val UNK_ID = 4L

        const val PUNCT_COMMA_ID = 5L
        const val PUNCT_PERIOD_ID = 6L

        private val TERMINAL_PUNCT_IDS = setOf(6L, 7L, 8L, 16L)

        // Exact vocab table verified from https://huggingface.co/n4ze3m/tiny-voca/raw/main/config.json
        val VOCAB_SYMBOLS: List<String> = listOf(
            "<pad>", "<bos>", "<eos>", "<sp>", "<unk>",
            ",", ".", "?", "!", ";", ":", "\"", "'", "(", ")", "—", "…",
            "p", "b", "t", "d", "k", "ɡ", "f", "v", "θ", "ð", "s", "z", "ʃ", "ʒ", "h",
            "m", "n", "ŋ", "l", "ɹ", "j", "w", "tʃ", "dʒ", "ɾ", "ʔ",
            "ə", "ɐ", "ɚ", "ᵻ", "ɪ", "i", "iː", "ɛ", "æ", "ʌ", "ɑː", "ɔ", "ɔː",
            "ʊ", "uː", "ɜː", "eɪ", "aɪ", "ɔɪ", "oʊ", "aʊ", "iə", "oː",
            "ɑːɹ", "ɔːɹ", "oːɹ", "ɪɹ", "ɛɹ", "ʊɹ", "aɪɚ", "aɪə", "əl", "n̩"
        )

        val SYMBOL_TO_ID: Map<String, Long> = VOCAB_SYMBOLS
            .mapIndexed { idx, sym -> sym to idx.toLong() }
            .toMap()

        private val PUNCT_CHAR_TO_ID: Map<Char, Long> = mapOf(
            ',' to 5L,
            '.' to 6L,
            '?' to 7L,
            '!' to 8L,
            ';' to 9L,
            ':' to 10L,
            '"' to 11L,
            '\'' to 12L,
            '(' to 13L,
            ')' to 14L,
            '—' to 15L,
            '-' to 15L,
            '…' to 16L
        )

        private fun isPhonemeOrUnk(id: Long): Boolean = id == UNK_ID || id >= 17L

        private val DIGIT_WORDS = listOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"
        )
        private val ONES = listOf(
            "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
            "seventeen", "eighteen", "nineteen"
        )
        private val TENS = listOf(
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
        )

        // Compact built-in core English lexicon so standalone tests & pre-lexicon fallback are accurate.
        private val BUILTIN_WORDS = mapOf(
            "a" to "ə",
            "the" to "ð ə",
            "is" to "ˈɪ z",
            "are" to "ˈɑːɹ",
            "am" to "ˈæ m",
            "i" to "ˈaɪ",
            "you" to "j ˈuː",
            "your" to "j ˈɔːɹ",
            "we" to "w ˈiː",
            "it" to "ˈɪ t",
            "hello" to "h ə l ˈoʊ",
            "world" to "w ˈɜː l d",
            "solus" to "s ˈoʊ l ə s",
            "private" to "p ɹ ˈaɪ v ə t",
            "assistant" to "ə s ˈɪ s t ə n t",
            "model" to "m ˈɑː d ə l",
            "one" to "w ˈʌ n",
            "two" to "t ˈuː",
            "three" to "θ ɹ ˈiː",
            "four" to "f ˈɔːɹ",
            "five" to "f ˈaɪ v",
            "six" to "s ˈɪ k s",
            "seven" to "s ˈɛ v ə n",
            "eight" to "ˈeɪ t",
            "nine" to "n ˈaɪ n",
            "ten" to "t ˈɛ n",
            "zero" to "z ˈɪɹ oʊ",
            "thousand" to "θ ˈaʊ z ə n d",
            "hundred" to "h ˈʌ n d ɹ ə d",
            "on" to "ˈɑː n",
            "device" to "d ɪ v ˈaɪ s",
            "and" to "æ n d",
            "to" to "t ə",
            "in" to "ɪ n",
            "of" to "ʌ v",
            "for" to "f ɔːɹ"
        )

        fun loadLexiconFile(file: File): Map<String, String> {
            if (!file.isFile) return emptyMap()
            val map = HashMap<String, String>(131_072)
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab > 0 && tab + 1 < line.length) {
                        map[line.substring(0, tab)] = line.substring(tab + 1)
                    }
                }
            }
            return map
        }
    }
}
