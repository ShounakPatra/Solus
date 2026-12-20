package com.shounak.localmeshai.ai.tts

import kotlin.math.max

/**
 * Pure-Kotlin rule-based Spanish (Latin American, es-419) grapheme-to-phoneme converter.
 *
 * It approximates espeak-ng's `es-419` output closely enough for Piper's `es_MX-claude-high`
 * voice, which was trained on espeak phoneme ids. Output uses the IPA symbols of the voice's
 * `phoneme_id_map`: stress marks (ˈ) sit directly before the stressed vowel, unstressed i/u next to
 * another vowel become glides (j/w), and sentence punctuation is kept as its own token.
 *
 * Known simplifications: seseo (c/z before e/i and z give s), no linking across words beyond
 * nasal and consonant-lenition context, word-final d is always d, and numbers are spelled out
 * for 0..999,999 (larger numbers are read digit by digit).
 */
object SpanishPhonemizer {

    /** Words that are never stressed when they are one syllable and carry no written accent. */
    private val FUNCTION_WORDS = setOf(
        "el", "la", "los", "las", "de", "del", "en", "y", "o", "a", "un", "que", "se", "me", "te",
        "lo", "le", "por", "con", "mi", "tu", "su", "es", "no", "al"
    )

    /** Words where the spelled "x" is pronounced /x/ (Mexican place names) instead of /ks/ or /s/. */
    private val X_EXCEPTIONS = setOf(
        "mexico", "mexicano", "mexicana", "mexicanos", "mexicanas", "oaxaca", "texas", "mexicali"
    )

    private const val VOWEL_LETTERS = "aeiou"
    private const val PUNCTUATION = ",.;:?!"

    private val UNITS = arrayOf("cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve")
    private val TEENS = arrayOf(
        "diez", "once", "doce", "trece", "catorce", "quince", "dieciséis", "diecisiete", "dieciocho", "diecinueve"
    )
    private val TWENTIES = arrayOf(
        "veinte", "veintiuno", "veintidós", "veintitrés", "veinticuatro", "veinticinco",
        "veintiséis", "veintisiete", "veintiocho", "veintinueve"
    )
    private val TENS = mapOf(
        3 to "treinta", 4 to "cuarenta", 5 to "cincuenta", 6 to "sesenta",
        7 to "setenta", 8 to "ochenta", 9 to "noventa"
    )
    private val HUNDREDS = mapOf(
        1 to "ciento", 2 to "doscientos", 3 to "trescientos", 4 to "cuatrocientos", 5 to "quinientos",
        6 to "seiscientos", 7 to "setecientos", 8 to "ochocientos", 9 to "novecientos"
    )

    private val DIGIT_RUN = Regex("[0-9]+")

    /** Converts [text] to a space-separated IPA string (punctuation attached to the word before it). */
    fun phonemize(text: String): String {
        val tokens = tokenize(normalize(text))
        val out = StringBuilder()
        var phraseStart = true
        var previousLast: Char? = null
        for ((index, token) in tokens.withIndex()) {
            if (token is PunctToken) {
                out.append(token.char)
                phraseStart = true
                previousLast = null
                continue
            }
            val word = (token as WordToken).text
            val next = (tokens.getOrNull(index + 1) as? WordToken)?.text
            val ipa = wordToIpa(word, if (phraseStart) null else previousLast, next)
            if (ipa.isEmpty()) continue
            if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
            out.append(ipa)
            previousLast = baseLetter(word.last())
            phraseStart = false
        }
        return out.toString().trim()
    }

    // -- Normalization --------------------------------------------------------------------------

    /** Lowercases, expands symbols and spells out digits. Output still contains raw punctuation. */
    internal fun normalize(raw: String): String {
        val lowered = raw.lowercase()
            .replace("%", " por ciento ")
            .replace("&", " y ")
        return DIGIT_RUN.replace(lowered) { match -> expandDigits(match.value) }
    }

    private fun expandDigits(digits: String): String {
        val value = digits.toLongOrNull()
        val words = if (value != null && value <= 999_999L) {
            numberToWords(value.toInt())
        } else {
            digits.map { UNITS[it - '0'] }.joinToString(" ")
        }
        return " $words "
    }

    /** Spanish cardinal for 0..999,999, e.g. 2026 -> "dos mil veintiséis". */
    internal fun numberToWords(n: Int): String {
        require(n in 0..999_999) { "numberToWords supports 0..999999, got $n" }
        if (n < 1_000) return below1000(n)
        val thousands = n / 1_000
        val rest = n % 1_000
        val prefix = if (thousands == 1) "mil" else "${below1000(thousands)} mil"
        return if (rest == 0) prefix else "$prefix ${below1000(rest)}"
    }

    private fun below1000(n: Int): String {
        val hundreds = n / 100
        val rest = n % 100
        if (hundreds == 0) return below100(rest)
        if (hundreds == 1 && rest == 0) return "cien"
        val head = HUNDREDS.getValue(hundreds)
        return if (rest == 0) head else "$head ${below100(rest)}"
    }

    private fun below100(n: Int): String = when {
        n < 10 -> UNITS[n]
        n < 20 -> TEENS[n - 10]
        n < 30 -> TWENTIES[n - 20]
        else -> {
            val tens = TENS.getValue(n / 10)
            val unit = n % 10
            if (unit == 0) tens else "$tens y ${UNITS[unit]}"
        }
    }

    // -- Tokenization ---------------------------------------------------------------------------

    private sealed interface Token
    private class WordToken(val text: String) : Token
    private class PunctToken(val char: Char) : Token

    private fun tokenize(normalized: String): List<Token> {
        val tokens = ArrayList<Token>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                tokens.add(WordToken(current.toString()))
                current.clear()
            }
        }
        for (c in normalized) {
            when {
                c.isLetter() -> current.append(c)
                PUNCTUATION.indexOf(c) >= 0 -> {
                    flush()
                    tokens.add(PunctToken(c))
                }
                else -> flush() // ¿ ¡ quotes, dashes and other symbols act as word breaks and are dropped
            }
        }
        flush()
        return tokens
    }

    // -- Letters ----------------------------------------------------------------------------------

    /** One output unit of a word: a consonant IPA string or a vowel nucleus/glide candidate. */
    private class Seg(
        var ipa: String,
        val vowel: Boolean = false,
        val accent: Boolean = false,
        val strong: Boolean = false,
        val glide: String? = null
    ) {
        var stressed: Boolean = false
    }

    /** Accent-free, lowercase form of a letter (á -> a, ü -> u). */
    private fun baseLetter(c: Char): Char = when (c) {
        'á' -> 'a'
        'é' -> 'e'
        'í' -> 'i'
        'ó' -> 'o'
        'ú' -> 'u'
        'ü' -> 'u'
        else -> c
    }

    private fun baseWord(word: String): String {
        val builder = StringBuilder(word.length)
        for (c in word) builder.append(baseLetter(c))
        return builder.toString()
    }

    /** Base letter of the nearest preceding letter that is not a silent h, or [fallback] at word start. */
    private fun previousLetter(word: String, index: Int, fallback: Char?): Char? {
        var j = index - 1
        while (j >= 0 && word[j] == 'h') j--
        return if (j >= 0) baseLetter(word[j]) else fallback
    }

    private fun nextSignificantIndex(word: String, from: Int): Int? {
        var j = from
        while (j < word.length) {
            if (word[j] != 'h') return j
            j++
        }
        return null
    }

    /** Converts one lowercase word. [prevLetter] is the last letter of the previous word, or null at a phrase start. */
    internal fun wordToIpa(word: String, prevLetter: Char?, nextWord: String?): String {
        val segs = segments(word, prevLetter, nextWord)
        val groups = syllableGroups(segs)
        if (groups.isEmpty()) return segs.joinToString("") { it.ipa }

        for (group in groups) {
            val nucleus = nucleusIndex(group)
            group.forEachIndexed { k, seg ->
                if (k != nucleus) seg.glide?.let { seg.ipa = it }
            }
        }

        val base = baseWord(word)
        val accented = groups.indexOfFirst { group -> group.any { it.accent } }
        val stressedGroup: Int? = when {
            accented >= 0 -> accented
            groups.size == 1 && base in FUNCTION_WORDS -> null
            else -> {
                val last = base.last()
                if (last in "aeiouy" || last == 'n' || last == 's') {
                    max(groups.size - 2, 0)
                } else {
                    groups.size - 1
                }
            }
        }
        if (stressedGroup != null) {
            val group = groups[stressedGroup]
            group[nucleusIndex(group)].stressed = true
        }
        return segs.joinToString("") { (if (it.stressed) "ˈ" else "") + it.ipa }
    }

    private fun segments(word: String, prevLetter: Char?, nextWord: String?): List<Seg> {
        val segs = ArrayList<Seg>()
        var i = 0
        while (i < word.length) {
            val c = word[i]
            val b = baseLetter(c)
            val nxt: Char? = word.getOrNull(i + 1)
            val afterNext: Char? = word.getOrNull(i + 2)
            val prev = previousLetter(word, i, prevLetter)
            val nsig = nextSignificantIndex(word, i + 1)
            val step: Int = when {
                c == 'h' -> 1
                b == 'a' || b == 'e' || b == 'i' || b == 'o' || b == 'u' -> {
                    segs.add(
                        Seg(
                            ipa = b.toString(),
                            vowel = true,
                            accent = c == 'á' || c == 'é' || c == 'í' || c == 'ó' || c == 'ú',
                            strong = b == 'a' || b == 'e' || b == 'o',
                            glide = when {
                                c == 'ü' || b == 'u' -> "w"
                                b == 'i' -> "j"
                                else -> null
                            }
                        )
                    )
                    1
                }
                b == 'y' -> {
                    val nextVowel = nsig != null && baseLetter(word[nsig]) in VOWEL_LETTERS
                    if (nextVowel) {
                        segs.add(Seg("ʝ"))
                    } else {
                        segs.add(Seg("i", vowel = true, glide = "j"))
                    }
                    1
                }
                b == 'c' -> when {
                    nxt == 'h' -> {
                        segs.add(Seg("tʃ"))
                        2
                    }
                    frontVowel(nxt) -> {
                        segs.add(Seg("s"))
                        1
                    }
                    else -> {
                        segs.add(Seg("k"))
                        1
                    }
                }
                b == 'q' -> {
                    segs.add(Seg("k"))
                    if (nxt == 'u') 2 else 1
                }
                b == 'g' -> when {
                    // gue / gui: the u is silent and the stop is /g/
                    nxt == 'u' && frontVowel(afterNext) -> {
                        segs.add(Seg("ɡ"))
                        2
                    }
                    // güe / güi: the ü stays as a glide vowel after /g/
                    nxt == 'ü' && frontVowel(afterNext) -> {
                        segs.add(Seg("ɡ"))
                        1
                    }
                    frontVowel(nxt) -> {
                        segs.add(Seg("x"))
                        1
                    }
                    prev == null || prev == 'n' -> {
                        segs.add(Seg("ɡ"))
                        1
                    }
                    else -> {
                        segs.add(Seg("ɣ"))
                        1
                    }
                }
                b == 'j' -> {
                    segs.add(Seg("x"))
                    1
                }
                b == 'k' -> {
                    segs.add(Seg("k"))
                    1
                }
                b == 'l' -> if (nxt == 'l') {
                    segs.add(Seg("ʝ"))
                    2
                } else {
                    segs.add(Seg("l"))
                    1
                }
                c == 'ñ' -> {
                    segs.add(Seg("ɲ"))
                    1
                }
                b == 'm' -> {
                    segs.add(Seg("m"))
                    1
                }
                b == 'n' -> {
                    val ipa = if (nsig != null) {
                        nasalIpa(word[nsig], word.getOrNull(nsig + 1))
                    } else if (nextWord != null) {
                        nasalIpa(nextWord.firstOrNull(), nextWord.getOrNull(1))
                    } else {
                        "n"
                    }
                    segs.add(Seg(ipa))
                    1
                }
                b == 'p' -> {
                    segs.add(Seg("p"))
                    1
                }
                b == 'r' -> when {
                    nxt == 'r' -> {
                        segs.add(Seg("r"))
                        2
                    }
                    i == 0 || prev == 'n' || prev == 'l' || prev == 's' -> {
                        segs.add(Seg("r"))
                        1
                    }
                    else -> {
                        segs.add(Seg("ɾ"))
                        1
                    }
                }
                b == 's' -> {
                    segs.add(Seg("s"))
                    1
                }
                b == 't' -> {
                    segs.add(Seg("t"))
                    1
                }
                b == 'w' -> {
                    segs.add(Seg("w"))
                    1
                }
                b == 'x' -> {
                    segs.add(Seg(xIpa(word, i)))
                    1
                }
                b == 'z' -> {
                    segs.add(Seg("s"))
                    1
                }
                b == 'b' || b == 'v' -> {
                    val stop = prev == null || prev == 'm' || prev == 'n'
                    segs.add(Seg(if (stop) "b" else "β"))
                    1
                }
                b == 'd' -> {
                    val stop = prev == null || prev == 'n' || prev == 'l' || i == word.length - 1
                    segs.add(Seg(if (stop) "d" else "ð"))
                    1
                }
                b == 'f' -> {
                    segs.add(Seg("f"))
                    1
                }
                else -> 1 // unknown symbol: skipped
            }
            i += step
        }
        return segs
    }

    private fun frontVowel(c: Char?): Boolean {
        val base = c?.let { baseLetter(it) } ?: return false
        return base == 'e' || base == 'i'
    }

    /** /n/ assimilation: before b/p/m/v it becomes /m/, before a velar it becomes /ŋ/. */
    private fun nasalIpa(next: Char?, afterNext: Char?): String {
        val nb = next?.let { baseLetter(it) } ?: return "n"
        return when {
            nb == 'b' || nb == 'p' || nb == 'm' || nb == 'v' -> "m"
            isVelar(nb, afterNext?.let { baseLetter(it) }) -> "ŋ"
            else -> "n"
        }
    }

    private fun isVelar(c: Char, after: Char?): Boolean = when (c) {
        'k', 'q', 'x', 'j', 'g' -> true
        'c' -> after != 'e' && after != 'i' && after != 'h'
        else -> false
    }

    private fun xIpa(word: String, index: Int): String = when {
        baseWord(word) in X_EXCEPTIONS -> "x"
        index == 0 -> "s"
        else -> "ks"
    }

    /**
     * Groups vowel segments into syllable nuclei. Two strong vowels, or a written accent on a weak
     * vowel, start a new syllable (hiatus); other adjacent vowels form one diphthong.
     */
    private fun syllableGroups(segs: List<Seg>): List<MutableList<Seg>> {
        val groups = ArrayList<MutableList<Seg>>()
        var current: MutableList<Seg>? = null
        for (seg in segs) {
            if (!seg.vowel) {
                current = null
                continue
            }
            val open = current
            if (open != null && !isHiatus(open.last(), seg)) {
                open.add(seg)
            } else {
                val fresh = mutableListOf(seg)
                groups.add(fresh)
                current = fresh
            }
        }
        return groups
    }

    private fun isHiatus(a: Seg, b: Seg): Boolean =
        (a.strong && b.strong) || (a.accent && !a.strong) || (b.accent && !b.strong)

    /** The strong vowel of a diphthong; the last vowel when the group has none. */
    private fun nucleusIndex(group: List<Seg>): Int {
        val strong = group.indices.filter { group[it].strong }
        return when {
            strong.isEmpty() -> group.size - 1
            else -> strong.first()
        }
    }
}
