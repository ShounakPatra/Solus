package com.shounak.localmeshai.ai.tts

/**
 * Pure-Kotlin rule-based Italian grapheme-to-phoneme converter for Piper `it_IT` voices, which were
 * trained on espeak-ng phoneme ids.
 *
 * Italian spelling is close to phonemic, so ordered letter rules cover most words: c/g before
 * e/i (tʃ, dʒ) with a silent i before another vowel, ch/gh, gn (ɲ), gli (ʎ), sc(i) (ʃ), qu (kw),
 * intervocalic and pre-voiced s (z), z (ts, or dz word-initially), silent h, doubled consonants
 * kept double, and i/u before another vowel as glides (j/w). Stress follows a written accent;
 * otherwise it falls on the penultimate vowel, which is right for most Italian words (words
 * stressed on the antepenultimate syllable, like "tavolo", get penultimate stress).
 * Output matches [SpanishPhonemizer]: words separated by spaces, ˈ right before the stressed
 * vowel, sentence punctuation kept as its own symbol.
 */
object ItalianPhonemizer {

    private const val STRESS = 'ˈ'
    private const val PUNCTUATION = ",.;:?!"

    /** One-syllable words left unstressed. */
    private val FUNCTION_WORDS = setOf(
        "il", "lo", "la", "i", "gli", "le", "un", "uno", "una", "di", "a", "da", "in", "con", "su", "per",
        "tra", "fra", "e", "o", "ma", "se", "che", "non", "mi", "ti", "si", "ci", "vi", "ne", "del", "al",
        "dal", "nel", "col", "sul"
    )

    private val UNITS = arrayOf("zero", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove")
    private val TEENS = arrayOf(
        "dieci", "undici", "dodici", "tredici", "quattordici", "quindici", "sedici", "diciassette", "diciotto", "diciannove"
    )
    private val TENS = arrayOf("", "", "venti", "trenta", "quaranta", "cinquanta", "sessanta", "settanta", "ottanta", "novanta")
    private val DIGIT_RUN = Regex("[0-9]+")

    private data class Phone(val ipa: String, val vowel: Boolean, val accented: Boolean = false)

    fun phonemize(text: String): String {
        val normalized = normalize(text)
        val out = StringBuilder()
        val word = StringBuilder()

        fun flushWord() {
            if (word.isEmpty()) return
            val ipa = wordToIpa(word.toString())
            word.setLength(0)
            if (ipa.isEmpty()) return
            if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
            out.append(ipa)
        }

        for (ch in normalized) {
            when {
                ch.isLetter() || ch == '\'' || ch == '’' -> {
                    // Elision (l'amico): split into two words at the apostrophe.
                    if (ch == '\'' || ch == '’') flushWord() else word.append(ch)
                }
                ch in PUNCTUATION -> {
                    flushWord()
                    out.append(ch)
                }
                else -> flushWord()
            }
        }
        flushWord()
        return out.toString().trim()
    }

    internal fun normalize(raw: String): String =
        DIGIT_RUN.replace(raw.lowercase().replace("%", " per cento ").replace("&", " e ")) { m ->
            val value = m.value.toLongOrNull()
            if (value != null && value <= 999_999L) " ${numberToWords(value.toInt())} " else
                m.value.map { UNITS[it - '0'] }.joinToString(" ", " ", " ")
        }

    /** Italian cardinal for 0..999,999, e.g. 2026 -> "duemilaventisei". */
    internal fun numberToWords(n: Int): String {
        require(n in 0..999_999)
        if (n < 1_000) return below1000(n)
        val thousands = n / 1_000
        val rest = n % 1_000
        val head = if (thousands == 1) "mille" else below1000(thousands) + "mila"
        return if (rest == 0) head else head + below1000(rest)
    }

    private fun below1000(n: Int): String {
        val hundreds = n / 100
        val rest = n % 100
        val head = when (hundreds) {
            0 -> ""
            1 -> "cento"
            else -> UNITS[hundreds] + "cento"
        }
        if (rest == 0) return if (hundreds == 0) "zero" else head
        return head + below100(rest)
    }

    private fun below100(n: Int): String = when {
        n < 10 -> UNITS[n]
        n < 20 -> TEENS[n - 10]
        else -> {
            val tens = TENS[n / 10]
            val unit = n % 10
            when (unit) {
                0 -> tens
                1, 8 -> tens.dropLast(1) + UNITS[unit] // ventuno, ventotto
                else -> tens + UNITS[unit]
            }
        }
    }

    internal fun wordToIpa(rawWord: String): String {
        val w = rawWord.lowercase()
        if (w.isEmpty()) return ""
        val phones = letters(w)
        if (phones.isEmpty()) return ""
        val vowelIdx = phones.indices.filter { phones[it].vowel }
        val stressAt: Int? = when {
            phones.any { it.accented } -> phones.indexOfFirst { it.accented }
            vowelIdx.isEmpty() -> null
            vowelIdx.size == 1 -> if (w in FUNCTION_WORDS) null else vowelIdx[0]
            else -> vowelIdx[vowelIdx.size - 2]
        }
        val sb = StringBuilder()
        phones.forEachIndexed { i, p ->
            if (i == stressAt) sb.append(STRESS)
            sb.append(p.ipa)
        }
        return sb.toString()
    }

    private fun isVowelLetter(c: Char?): Boolean = c != null && c in "aeiouàèéìíòóùú"

    private fun isFrontVowel(c: Char?): Boolean = c != null && c in "eiéèìí"

    private fun vowelPhone(c: Char): Phone = when (c) {
        'à' -> Phone("a", vowel = true, accented = true)
        'è' -> Phone("ɛ", vowel = true, accented = true)
        'é' -> Phone("e", vowel = true, accented = true)
        'ì', 'í' -> Phone("i", vowel = true, accented = true)
        'ò' -> Phone("ɔ", vowel = true, accented = true)
        'ó' -> Phone("o", vowel = true, accented = true)
        'ù', 'ú' -> Phone("u", vowel = true, accented = true)
        else -> Phone(c.toString(), vowel = true)
    }

    private fun isVoicedConsonant(c: Char?): Boolean = c != null && c in "bdgvlmnr"

    /** Letter rules, left to right. */
    private fun letters(w: String): List<Phone> {
        val out = ArrayList<Phone>(w.length)
        var i = 0
        fun at(k: Int): Char? = w.getOrNull(k)
        while (i < w.length) {
            val c = w[i]
            val n1 = at(i + 1)
            val n2 = at(i + 2)
            when {
                c == 'h' -> i += 1
                // gli + vowel -> ʎ + vowel; gli alone -> ʎi
                c == 'g' && n1 == 'l' && n2 == 'i' -> {
                    out.add(Phone("ʎ", false))
                    i += if (isVowelLetter(at(i + 3))) 3 else 2
                }
                c == 'g' && n1 == 'n' -> {
                    out.add(Phone("ɲ", false)); i += 2
                }
                c == 's' && n1 == 'c' && isFrontVowel(n2) -> {
                    out.add(Phone("ʃ", false))
                    i += if (n2 == 'i' && isVowelLetter(at(i + 3))) 3 else 2
                }
                c == 's' && n1 == 'c' && n2 == 'h' -> {
                    out.add(Phone("s", false)); out.add(Phone("k", false)); i += 3
                }
                (c == 'c' || c == 'g') && n1 == c && isFrontVowel(n2) -> {
                    // cce/cci -> ttʃ, gge/ggi -> ddʒ
                    out.add(Phone(if (c == 'c') "ttʃ" else "ddʒ", false))
                    i += if (n2 == 'i' && isVowelLetter(at(i + 3))) 3 else 2
                }
                (c == 'c' || c == 'g') && isFrontVowel(n1) -> {
                    out.add(Phone(if (c == 'c') "tʃ" else "dʒ", false))
                    // ci/gi before another vowel: the i only marks the soft sound.
                    i += if (n1 == 'i' && isVowelLetter(n2)) 2 else 1
                }
                c == 'c' && n1 == 'q' -> {
                    out.add(Phone("k", false)); i += 1
                }
                c == 'c' && n1 == 'h' -> {
                    out.add(Phone("k", false)); i += 2
                }
                c == 'g' && n1 == 'h' -> {
                    out.add(Phone("ɡ", false)); i += 2
                }
                c == 'q' && n1 == 'u' -> {
                    out.add(Phone("k", false)); out.add(Phone("w", false)); i += 2
                }
                c == 'c' || c == 'k' -> {
                    out.add(Phone("k", false)); i += 1
                }
                c == 'g' -> {
                    out.add(Phone("ɡ", false)); i += 1
                }
                c == 'z' -> {
                    val doubled = n1 == 'z'
                    val ipa = if (i == 0) "dz" else if (doubled) "tts" else "ts"
                    out.add(Phone(ipa, false)); i += if (doubled) 2 else 1
                }
                c == 's' -> {
                    val prev = at(i - 1)
                    val voiced = (isVowelLetter(prev) && isVowelLetter(n1)) || isVoicedConsonant(n1)
                    out.add(Phone(if (voiced) "z" else "s", false)); i += 1
                }
                c == 'x' -> {
                    out.add(Phone("k", false)); out.add(Phone("s", false)); i += 1
                }
                c == 'y' -> {
                    out.add(Phone("i", true)); i += 1
                }
                c == 'j' -> {
                    out.add(Phone("j", false)); i += 1
                }
                c == 'w' -> {
                    out.add(Phone("w", false)); i += 1
                }
                c == 'i' && isVowelLetter(n1) -> {
                    // Unstressed i before a vowel is a glide (piano -> pjano), unless word-initial before a consonant cluster.
                    out.add(Phone("j", false)); i += 1
                }
                c == 'u' && isVowelLetter(n1) && !isVowelLetter(at(i - 1)) -> {
                    out.add(Phone("w", false)); i += 1
                }
                isVowelLetter(c) -> {
                    out.add(vowelPhone(c)); i += 1
                }
                c.isLetter() -> {
                    out.add(Phone(if (c == 'r') "r" else c.toString(), false)); i += 1
                }
                else -> i += 1
            }
        }
        return out
    }
}
