package com.shounak.localmeshai.ai.tts

/**
 * Pure Kotlin symbol inventory and rule tables matching `n4ze3m/tiny-voca` (`phonemizer: dizione v4`,
 * `config.json` 76-token vocabulary).
 */
internal object DizioneSymbols {
    const val PAD = "<pad>"
    const val BOS = "<bos>"
    const val EOS = "<eos>"
    const val SP = "<sp>"
    const val UNK = "<unk>"

    val VOCAB_SYMBOLS: List<String> = listOf(
        PAD, BOS, EOS, SP, UNK,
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

    val PHONES: Set<String> = VOCAB_SYMBOLS.subList(17, VOCAB_SYMBOLS.size).toSet()
    val VOWELS: Set<String> = VOCAB_SYMBOLS.subList(43, VOCAB_SYMBOLS.size).toSet()
    val SIBILANTS: Set<String> = setOf("s", "z", "ʃ", "ʒ", "tʃ", "dʒ")
    val VOICELESS: Set<String> = setOf("p", "t", "k", "f", "θ", "ʔ")

    val PUNCT_CHAR_TO_ID: Map<Char, Long> = mapOf(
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

    val TERMINAL_PUNCT_IDS: Set<Long> = setOf(6L, 7L, 8L, 16L)

    // Fallback phone normalization matching tiny_voca/text.py FALLBACK so stray IPA symbols
    // map onto valid inventory tokens instead of producing <unk>.
    private val FALLBACK: Map<String, List<String>> = mapOf(
        "r" to listOf("ɹ"),
        "ɻ" to listOf("ɹ"),
        "ʁ" to listOf("ɹ"),
        "x" to listOf("k"),
        "ç" to listOf("h"),
        "ɬ" to listOf("l"),
        "ɫ" to listOf("l"),
        "ɲ" to listOf("n", "j"),
        "ts" to listOf("t", "s"),
        "dz" to listOf("d", "z"),
        "β" to listOf("v"),
        "ɣ" to listOf("ɡ"),
        "ʎ" to listOf("l", "j"),
        "g" to listOf("ɡ"),
        "a" to listOf("æ"),
        "aː" to listOf("ɑː"),
        "ɑ" to listOf("ɑː"),
        "ɒ" to listOf("ɑː"),
        "ɑ̃" to listOf("ɑː"),
        "ɔ̃" to listOf("ɔː"),
        "ɛ̃" to listOf("æ"),
        "e" to listOf("eɪ"),
        "eː" to listOf("eɪ"),
        "o" to listOf("oʊ"),
        "u" to listOf("uː"),
        "y" to listOf("uː"),
        "yː" to listOf("uː"),
        "ø" to listOf("ɜː"),
        "øː" to listOf("ɜː"),
        "œ" to listOf("ɜː"),
        "ɜ" to listOf("ɜː"),
        "ɛː" to listOf("ɛ"),
        "ɪː" to listOf("ɪ"),
        "əʊ" to listOf("oʊ"),
        "eə" to listOf("ɛɹ"),
        "ɪə" to listOf("iə"),
        "ʊə" to listOf("ʊɹ"),
        "aʊɚ" to listOf("aʊ", "ɚ"),
        "l̩" to listOf("əl"),
        "m̩" to listOf("ə", "m")
    )

    fun canonical(phone: String): List<String>? {
        if (phone in PHONES) return listOf(phone)
        FALLBACK[phone]?.let { return it }
        val candidates = listOf(phone.replace("ː", ""), phone + "ː")
        for (c in candidates) {
            if (c != phone && c in PHONES) return listOf(c)
            if (c != phone) FALLBACK[c]?.let { return it }
        }
        return null
    }

    fun parseIpaPhones(ipaText: String): List<PhoneUnit> {
        val rawTokens = ipaText.trim().split(WHITESPACE_REGEX)
        if (rawTokens.isEmpty()) return emptyList()
        val out = ArrayList<PhoneUnit>(rawTokens.size)
        for (raw in rawTokens) {
            if (raw.isEmpty()) continue
            var stress = 0
            val cleanSym: String
            when {
                raw.startsWith("ˈ") -> {
                    stress = 1
                    cleanSym = raw.substring(1)
                }
                raw.startsWith("ˌ") -> {
                    stress = 2
                    cleanSym = raw.substring(1)
                }
                else -> {
                    cleanSym = raw
                }
            }
            val mapped = canonical(cleanSym)
            if (mapped == null) {
                out.add(PhoneUnit(UNK, 0))
            } else {
                val carrier = mapped.indexOfFirst { it in VOWELS }.let { if (it >= 0) it else 0 }
                for (i in mapped.indices) {
                    val sym = mapped[i]
                    val assignedStress = if (i == carrier && sym in VOWELS) stress else 0
                    out.add(PhoneUnit(sym, assignedStress))
                }
            }
        }
        return out
    }

    fun toTokenPairs(phones: List<PhoneUnit>): List<Pair<Long, Long>> {
        if (phones.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, Long>>(phones.size)
        for (p in phones) {
            val id = SYMBOL_TO_ID[p.phone] ?: TinyVocaPhonemizer.UNK_ID
            val s = if (id == TinyVocaPhonemizer.UNK_ID || p.phone !in VOWELS) 0L else p.stress.toLong()
            out.add(id to s)
        }
        return out
    }

    fun settleStress(phones: List<PhoneUnit>): List<PhoneUnit> {
        if (phones.isEmpty()) return emptyList()
        val out = phones.toMutableList()
        val vowelIndices = ArrayList<Int>(out.size)
        for (i in out.indices) {
            if (out[i].phone in VOWELS) vowelIndices.add(i)
        }
        val primaryIndices = vowelIndices.filter { out[it].stress == 1 }
        if (primaryIndices.size > 1) {
            for (k in 0 until primaryIndices.lastIndex) {
                val idx = primaryIndices[k]
                out[idx] = out[idx].copy(stress = 2)
            }
        }
        for (pos in vowelIndices.indices) {
            val idx = vowelIndices[pos]
            if (out[idx].stress != 2) continue
            val prevPrimary = pos > 0 && out[vowelIndices[pos - 1]].stress == 1
            val nextPrimary = pos + 1 < vowelIndices.size && out[vowelIndices[pos + 1]].stress == 1
            if (prevPrimary || nextPrimary) {
                out[idx] = out[idx].copy(stress = 0)
            }
        }
        return out
    }

    private val WHITESPACE_REGEX = Regex("""\s+""")
}

internal data class PhoneUnit(
    val phone: String,
    val stress: Int = 0
)

/**
 * Port of Dizione v4 `convert.js` ARPABET -> 76-symbol IPA + stress converter, including
 * vowel reduction, rhotic coloring, intervocalic t-flapping, glottalization, and stress settling.
 */
internal object DizioneArpabet {
    private val CONSONANTS = mapOf(
        "B" to "b", "CH" to "tʃ", "D" to "d", "DH" to "ð", "F" to "f", "G" to "ɡ",
        "HH" to "h", "JH" to "dʒ", "K" to "k", "L" to "l", "M" to "m", "N" to "n",
        "NG" to "ŋ", "P" to "p", "R" to "ɹ", "S" to "s", "SH" to "ʃ", "T" to "t",
        "TH" to "θ", "V" to "v", "W" to "w", "Y" to "j", "Z" to "z", "ZH" to "ʒ"
    )
    private val FULL_VOWELS = mapOf(
        "AA" to "ɑː", "AE" to "æ", "AH" to "ʌ", "AO" to "ɔː", "AW" to "aʊ",
        "AY" to "aɪ", "EH" to "ɛ", "ER" to "ɜː", "EY" to "eɪ", "IH" to "ɪ",
        "IY" to "iː", "OW" to "oʊ", "OY" to "ɔɪ", "UH" to "ʊ", "UW" to "uː"
    )
    private val ARPA_VOWELS = FULL_VOWELS.keys
    private val SIBILANTS = setOf("S", "Z", "SH", "ZH", "CH", "JH")
    private val FORCE_SPELLINGS = listOf("forc", "ford", "sword", "worn", "torn", "sworn", "borne", "shorn", "pork", "divorc")
    private val R_COLORED = setOf("AA", "AO", "IH", "IY", "EH", "UH", "UW", "AY")
    private val STRESS_SUFFIX_REGEX = Regex("""[012]+$""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun isArpabet(symbols: List<String>): Boolean {
        if (symbols.isEmpty()) return false
        return symbols.all { sym ->
            val base = baseOf(sym)
            base in CONSONANTS || (base in ARPA_VOWELS && sym.lastOrNull() in setOf('0', '1', '2'))
        }
    }

    fun parseEntry(word: String, pronunciation: String): List<PhoneUnit> {
        val tokens = pronunciation.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        return if (isArpabet(tokens)) convert(word, tokens) else DizioneSymbols.parseIpaPhones(pronunciation)
    }

    private fun baseOf(symbol: String): String = symbol.replace(STRESS_SUFFIX_REGEX, "")

    fun convert(word: String, arpabet: List<String>): List<PhoneUnit> {
        val bases = arpabet.map(::baseOf)
        val stresses = arpabet.map { sym ->
            val last = sym.lastOrNull()
            if (last == '0' || last == '1' || last == '2') last - '0' else null
        }
        val count = bases.size
        val out = ArrayList<PhoneUnit>(count)

        fun base(idx: Int): String? = if (idx in 0 until count) bases[idx] else null
        fun isVowel(idx: Int): Boolean = idx in 0 until count && bases[idx] in ARPA_VOWELS
        fun isUnstressed(idx: Int): Boolean = isVowel(idx) && (stresses[idx] ?: 0) == 0
        fun endsWith(idx: Int, vararg seq: String): Boolean {
            if (count - (idx + 1) != seq.size) return false
            for (k in seq.indices) {
                if (bases[idx + 1 + k] != seq[k]) return false
            }
            return true
        }
        fun nextVowelStress(idx: Int): Int? {
            for (j in (idx + 1) until count) {
                if (bases[j] in ARPA_VOWELS) return stresses[j]
            }
            return null
        }

        val lower = word.lowercase()
        var i = 0
        while (i < count) {
            val name = bases[i]
            val stress = stresses[i] ?: 0
            val nxt = base(i + 1)
            val prev = base(i - 1)

            if (name !in ARPA_VOWELS) {
                if (name == "Y" && nxt == "AH" && isUnstressed(i + 1) &&
                    (prev == "N" || prev == "L") && base(i + 2) != "L"
                ) {
                    out.add(PhoneUnit("iə", 0))
                    i += 2
                    continue
                }
                out.add(PhoneUnit(CONSONANTS[name] ?: DizioneSymbols.UNK, 0))
                i++
                continue
            }

            val beforeVowel = isVowel(i + 2)
            when {
                name == "ER" -> {
                    out.add(PhoneUnit(if (stress != 0) "ɜː" else "ɚ", stress))
                    if (nxt == "R") i++
                    if (isVowel(i + 1)) out.add(PhoneUnit("ɹ", 0))
                }
                nxt == "R" && name == "AW" -> {
                    out.add(PhoneUnit("aʊ", stress))
                    out.add(PhoneUnit("ɚ", 0))
                    if (beforeVowel) out.add(PhoneUnit("ɹ", 0))
                    i++
                }
                nxt == "R" && name in R_COLORED -> {
                    val (quality, single) = when (name) {
                        "AA" -> "ɑː" to "ɑːɹ"
                        "AO" -> {
                            val q = if (FORCE_SPELLINGS.any { lower.contains(it) }) "oː" else "ɔː"
                            q to (q + "ɹ")
                        }
                        "IH", "IY" -> "ɪ" to "ɪɹ"
                        "EH" -> "ɛ" to "ɛɹ"
                        "UH", "UW" -> "ʊɹ" to "ʊɹ"
                        else -> "aɪɚ" to "aɪɚ"
                    }
                    if (beforeVowel) {
                        out.add(PhoneUnit(quality, stress))
                        out.add(PhoneUnit("ɹ", 0))
                    } else {
                        out.add(PhoneUnit(single, stress))
                    }
                    i++
                }
                name == "AY" && nxt == "ER" && isUnstressed(i + 1) -> {
                    out.add(PhoneUnit("aɪɚ", stress))
                    i++
                    if (isVowel(i + 1)) out.add(PhoneUnit("ɹ", 0))
                }
                name == "AY" && nxt == "AH" && isUnstressed(i + 1) -> {
                    out.add(PhoneUnit("aɪə", stress))
                    i++
                }
                name == "IY" && nxt == "AH" && isUnstressed(i + 1) -> {
                    val after = base(i + 2)
                    if (stress != 1 && (after in setOf("L", "D", "T") || (after == "N" && base(i + 3) == "S"))) {
                        out.add(PhoneUnit("ɪ", 0))
                    } else {
                        out.add(PhoneUnit("iə", stress))
                        i++
                    }
                }
                stress == 0 && name == "AH" && nxt == "N" && prev == "T" && base(i + 2) != "T" &&
                    out.size >= 2 && out.last().phone == "t" && out[out.size - 2].phone in DizioneSymbols.VOWELS &&
                    out[out.size - 2].stress != 0 -> {
                    out[out.lastIndex] = PhoneUnit("ʔ", 0)
                    out.add(PhoneUnit("n̩", 0))
                    i++
                }
                stress == 0 && name == "AH" && nxt == "L" && i > 0 && !(isVowel(i + 2) && (stresses[i + 2] ?: 0) != 0) -> {
                    out.add(PhoneUnit("əl", 0))
                    i++
                }
                stress == 0 && (name == "AH" || name == "IH") -> {
                    val red = when {
                        name == "IH" && nxt == "NG" -> "ɪ"
                        (nxt == "D" && (prev == "T" || prev == "D") && (endsWith(i, "D") || endsWith(i, "D", "L", "IY"))) -> "ᵻ"
                        (nxt == "Z" && prev in SIBILANTS && endsWith(i, "Z")) -> "ᵻ"
                        name == "AH" && i == 0 && lower.startsWith("a") -> "ɐ"
                        name == "AH" && i == 0 && nxt == "N" && lower.startsWith("un") -> "ʌ"
                        name == "IH" && (nxt == "T" && base(i + 2) == "IY" || nxt == "B" && (base(i + 2) == "AH" || base(i + 2) == "L")) -> "ᵻ"
                        name == "IH" -> "ɪ"
                        else -> "ə"
                    }
                    out.add(PhoneUnit(red, 0))
                }
                name == "IY" && (stress == 0 || (stress == 2 && nxt == null)) -> {
                    val p = when {
                        nxt == null || endsWith(i, "Z") || endsWith(i, "D") -> "i"
                        isVowel(i + 1) -> if (nxt == "IH" && base(i + 2) == "NG") "i" else "ɪ"
                        lower.startsWith("be") || lower.startsWith("de") || lower.startsWith("re") || lower.startsWith("pre") ->
                            if (nextVowelStress(i) == 1) "ᵻ" else "iː"
                        else -> "ɪ"
                    }
                    val s = if (p == "iː") 2 else 0
                    out.add(PhoneUnit(p, s))
                }
                stress == 0 && name == "AE" && i == 0 && (lower.startsWith("ad") || lower.startsWith("acc")) &&
                    (nxt == "D" || nxt == "K") -> {
                    out.add(PhoneUnit("ɐ", 0))
                }
                stress == 0 && name == "ER" -> out.add(PhoneUnit("ɚ", 0))
                else -> out.add(PhoneUnit(FULL_VOWELS[name] ?: "ə", stress))
            }
            i++
        }

        // Intervocalic t-flapping and n -> ŋ assimilation before k / ɡ
        for (k in 1 until out.lastIndex) {
            if (out[k].phone != "t") continue
            val before = out[k - 1].phone
            val after = out[k + 1]
            if ((before !in DizioneSymbols.VOWELS && before != "ɹ") || before == "n̩" || before == "əl" ||
                after.phone !in DizioneSymbols.VOWELS || after.phone == "n̩"
            ) continue
            val finalO = after.phone == "oʊ" && (k + 2 == out.size || (k + 3 == out.size && out[k + 2].phone == "z"))
            if (after.stress != 0 && !finalO) continue
            if ((after.phone == "ə" || after.phone == "ɚ") && k + 2 < out.size && out[k + 2].phone == "n") continue
            out[k] = PhoneUnit("ɾ", 0)
        }
        for (k in 0 until out.lastIndex) {
            if (out[k].phone == "n" && (out[k + 1].phone == "k" || out[k + 1].phone == "ɡ")) {
                out[k] = PhoneUnit("ŋ", 0)
            }
        }
        return DizioneSymbols.settleStress(out)
    }
}

internal enum class FunctionStressClass {
    U,   // never stressed
    UF,  // unstressed; stressed when final in clause
    UR,  // unstressed; stressed when no stressed word follows in clause
    S,   // secondary; primary when no stressed word follows
    SS,  // always secondary
    SI,  // secondary when clause-initial, else unstressed; primary when no stressed follows
    PF,  // as written; final form when clause-final
    P    // as written
}

internal data class FunctionWordEntry(
    val stressClass: FunctionStressClass,
    val form: List<PhoneUnit>,
    val finalForm: List<PhoneUnit>? = null
)

internal data class PhraseEntry(
    val stressClass: FunctionStressClass,
    val forms: List<List<PhoneUnit>>,
    val finalForm: List<PhoneUnit>? = null
)

internal enum class AbbrevWhen { ALWAYS, SMALL, TITLE, NUMBER }

internal data class AbbrevEntry(
    val whenRule: AbbrevWhen,
    val expansion: String
)

internal data class UnitEntry(
    val singular: String,
    val plural: String
)

internal data class HomographCondition(
    val type: String, // "aux", "before", "next", "near", "first", "joined"
    val words: Set<String>
)

internal data class HomographRule(
    val word: String,
    val senseId: String,
    val conditions: List<HomographCondition>
)

/**
 * Curated Dizione v4 rule tables (exact rules from `n4ze3m/dizione/src/dizione/data`).
 */
internal object DizioneTables {

    val LETTERS: Map<Char, List<PhoneUnit>> by lazy {
        mapOf(
            'a' to ipa("ˈeɪ"),
            'b' to ipa("b ˈiː"),
            'c' to ipa("s ˈiː"),
            'd' to ipa("d ˈiː"),
            'e' to ipa("ˈiː"),
            'f' to ipa("ˈɛ f"),
            'g' to ipa("dʒ ˈiː"),
            'h' to ipa("ˈeɪ tʃ"),
            'i' to ipa("ˈaɪ"),
            'j' to ipa("dʒ ˈeɪ"),
            'k' to ipa("k ˈeɪ"),
            'l' to ipa("ˈɛ l"),
            'm' to ipa("ˈɛ m"),
            'n' to ipa("ˈɛ n"),
            'o' to ipa("ˈoʊ"),
            'p' to ipa("p ˈiː"),
            'q' to ipa("k j ˈuː"),
            'r' to ipa("ˈɑːɹ"),
            's' to ipa("ˈɛ s"),
            't' to ipa("t ˈiː"),
            'u' to ipa("j ˈuː"),
            'v' to ipa("v ˈiː"),
            'w' to ipa("d ˈʌ b əl j uː"),
            'x' to ipa("ˈɛ k s"),
            'y' to ipa("w ˈaɪ"),
            'z' to ipa("z ˈiː")
        )
    }

    val FUNCTION_WORDS: Map<String, FunctionWordEntry> by lazy {
        fun fw(cls: FunctionStressClass, form: String, finalForm: String? = null) =
            FunctionWordEntry(cls, ipa(form), finalForm?.let(::ipa))
        hashMapOf(
            "the" to fw(FunctionStressClass.U, "ð ə"),
            "a" to fw(FunctionStressClass.U, "ɐ"),
            "an" to fw(FunctionStressClass.U, "ɐ n"),
            "i" to fw(FunctionStressClass.UF, "aɪ"),
            "you" to fw(FunctionStressClass.U, "j uː"),
            "he" to fw(FunctionStressClass.U, "h iː"),
            "she" to fw(FunctionStressClass.U, "ʃ iː"),
            "it" to fw(FunctionStressClass.U, "ɪ t"),
            "we" to fw(FunctionStressClass.U, "w iː"),
            "they" to fw(FunctionStressClass.U, "ð eɪ"),
            "me" to fw(FunctionStressClass.SS, "m ˌiː"),
            "him" to fw(FunctionStressClass.SS, "h ˌɪ m"),
            "her" to fw(FunctionStressClass.U, "h ɜː"),
            "us" to fw(FunctionStressClass.SS, "ˌʌ s"),
            "them" to fw(FunctionStressClass.SS, "ð ˌɛ m"),
            "my" to fw(FunctionStressClass.UF, "m aɪ"),
            "your" to fw(FunctionStressClass.U, "j ʊɹ"),
            "his" to fw(FunctionStressClass.UF, "h ɪ z"),
            "its" to fw(FunctionStressClass.U, "ɪ t s"),
            "our" to fw(FunctionStressClass.SS, "ˌaʊ ɚ"),
            "their" to fw(FunctionStressClass.U, "ð ɛɹ"),
            "this" to fw(FunctionStressClass.UF, "ð ɪ s"),
            "that" to fw(FunctionStressClass.UF, "ð æ t"),
            "these" to fw(FunctionStressClass.UF, "ð iː z"),
            "those" to fw(FunctionStressClass.UF, "ð oʊ z"),
            "some" to fw(FunctionStressClass.SS, "s ˌʌ m"),
            "any" to fw(FunctionStressClass.SS, "ˌɛ n i"),
            "who" to fw(FunctionStressClass.S, "h ˌuː"),
            "whose" to fw(FunctionStressClass.S, "h ˌuː z"),
            "which" to fw(FunctionStressClass.SS, "w ˌɪ tʃ"),
            "what" to fw(FunctionStressClass.SI, "w ˌʌ t"),
            "where" to fw(FunctionStressClass.S, "w ˌɛɹ"),
            "when" to fw(FunctionStressClass.SI, "w ˌɛ n"),
            "why" to fw(FunctionStressClass.S, "w ˌaɪ"),
            "how" to fw(FunctionStressClass.S, "h ˌaʊ"),
            "there" to fw(FunctionStressClass.UF, "ð ɛɹ"),
            // auxiliaries
            "am" to fw(FunctionStressClass.U, "æ m"),
            "is" to fw(FunctionStressClass.U, "ɪ z"),
            "are" to fw(FunctionStressClass.U, "ɑːɹ"),
            "was" to fw(FunctionStressClass.U, "w ʌ z"),
            "were" to fw(FunctionStressClass.U, "w ɜː"),
            "be" to fw(FunctionStressClass.UF, "b iː"),
            "been" to fw(FunctionStressClass.SS, "b ˌɪ n"),
            "being" to fw(FunctionStressClass.S, "b ˌiː ɪ ŋ"),
            "have" to fw(FunctionStressClass.UF, "h æ v"),
            "has" to fw(FunctionStressClass.UF, "h ɐ z", "h ˈæ z"),
            "had" to fw(FunctionStressClass.UF, "h æ d", "h ˌæ d"),
            "having" to fw(FunctionStressClass.SS, "h ˌæ v ɪ ŋ"),
            "will" to fw(FunctionStressClass.UR, "w ɪ l"),
            "would" to fw(FunctionStressClass.UF, "w ʊ d"),
            "shall" to fw(FunctionStressClass.SS, "ʃ ˌæ l"),
            "should" to fw(FunctionStressClass.S, "ʃ ˌʊ d"),
            "can" to fw(FunctionStressClass.UR, "k æ n"),
            "could" to fw(FunctionStressClass.UF, "k ʊ d"),
            "might" to fw(FunctionStressClass.S, "m ˌaɪ t"),
            "get" to fw(FunctionStressClass.UR, "ɡ ɛ t"),
            "got" to fw(FunctionStressClass.UR, "ɡ ɑː t"),
            "getting" to fw(FunctionStressClass.SS, "ɡ ˌɛ ɾ ɪ ŋ"),
            "go" to fw(FunctionStressClass.S, "ɡ ˌoʊ"),
            "goes" to fw(FunctionStressClass.UR, "ɡ oʊ z"),
            "going" to fw(FunctionStressClass.S, "ɡ ˌoʊ ɪ ŋ"),
            "gone" to fw(FunctionStressClass.UR, "ɡ ɔ n"),
            "went" to fw(FunctionStressClass.UF, "w ɛ n t"),
            "make" to fw(FunctionStressClass.SS, "m ˌeɪ k"),
            "makes" to fw(FunctionStressClass.SS, "m ˌeɪ k s"),
            "making" to fw(FunctionStressClass.SS, "m ˌeɪ k ɪ ŋ"),
            "made" to fw(FunctionStressClass.S, "m ˌeɪ d"),
            "put" to fw(FunctionStressClass.SS, "p ˌʊ t"),
            "doing" to fw(FunctionStressClass.SS, "d ˌuː ɪ ŋ"),
            "became" to fw(FunctionStressClass.SS, "b ɪ k ˌeɪ m"),
            "become" to fw(FunctionStressClass.S, "b ɪ k ˌʌ m"),
            // contractions
            "i'm" to fw(FunctionStressClass.U, "aɪ m"),
            "i'll" to fw(FunctionStressClass.U, "aɪ l"),
            "i've" to fw(FunctionStressClass.U, "aɪ v"),
            "i'd" to fw(FunctionStressClass.U, "aɪ d"),
            "you're" to fw(FunctionStressClass.U, "j ʊɹ"),
            "you'll" to fw(FunctionStressClass.U, "j uː l"),
            "you've" to fw(FunctionStressClass.U, "j uː v"),
            "you'd" to fw(FunctionStressClass.U, "j uː d"),
            "he's" to fw(FunctionStressClass.U, "h iː z"),
            "he'll" to fw(FunctionStressClass.U, "h iː l"),
            "he'd" to fw(FunctionStressClass.U, "h iː d"),
            "she's" to fw(FunctionStressClass.U, "ʃ iː z"),
            "she'll" to fw(FunctionStressClass.U, "ʃ iː l"),
            "she'd" to fw(FunctionStressClass.U, "ʃ iː d"),
            "it's" to fw(FunctionStressClass.U, "ɪ t s"),
            "it'll" to fw(FunctionStressClass.SS, "ˌɪ ɾ əl"),
            "we're" to fw(FunctionStressClass.U, "w ɪɹ"),
            "we'll" to fw(FunctionStressClass.U, "w iː l"),
            "we've" to fw(FunctionStressClass.U, "w iː v"),
            "we'd" to fw(FunctionStressClass.U, "w iː d"),
            "they're" to fw(FunctionStressClass.U, "ð eɪ ɚ"),
            "they'll" to fw(FunctionStressClass.U, "ð eɪ l"),
            "they've" to fw(FunctionStressClass.U, "ð eɪ v"),
            "they'd" to fw(FunctionStressClass.U, "ð eɪ d"),
            "that's" to fw(FunctionStressClass.U, "ð æ t s"),
            "there's" to fw(FunctionStressClass.U, "ð ɛɹ z"),
            "what's" to fw(FunctionStressClass.SS, "w ˌʌ t s"),
            "who's" to fw(FunctionStressClass.SS, "h ˌuː z"),
            "where's" to fw(FunctionStressClass.SS, "w ˌɛɹ z"),
            "how's" to fw(FunctionStressClass.SS, "h ˌaʊ z"),
            "isn't" to fw(FunctionStressClass.S, "ˌɪ z ə n t"),
            "won't" to fw(FunctionStressClass.UF, "w oʊ n t"),
            "couldn't" to fw(FunctionStressClass.S, "k ˌʊ d ə n t"),
            "shouldn't" to fw(FunctionStressClass.S, "ʃ ˌʊ d ə n t"),
            // prepositions, conjunctions, particles
            "of" to fw(FunctionStressClass.U, "ʌ v"),
            "to" to fw(FunctionStressClass.UF, "t ə", "t uː"),
            "in" to fw(FunctionStressClass.UF, "ɪ n"),
            "on" to fw(FunctionStressClass.S, "ˌɔ n"),
            "at" to fw(FunctionStressClass.U, "æ t"),
            "by" to fw(FunctionStressClass.UF, "b aɪ"),
            "for" to fw(FunctionStressClass.U, "f ɔːɹ"),
            "from" to fw(FunctionStressClass.U, "f ɹ ʌ m"),
            "with" to fw(FunctionStressClass.U, "w ɪ ð"),
            "as" to fw(FunctionStressClass.U, "æ z"),
            "than" to fw(FunctionStressClass.U, "ð ɐ n"),
            "and" to fw(FunctionStressClass.UF, "æ n d"),
            "or" to fw(FunctionStressClass.U, "ɔːɹ"),
            "if" to fw(FunctionStressClass.U, "ɪ f"),
            "but" to fw(FunctionStressClass.S, "b ˌʌ t"),
            "so" to fw(FunctionStressClass.S, "s ˌoʊ"),
            "not" to fw(FunctionStressClass.S, "n ˌɑː t"),
            "up" to fw(FunctionStressClass.S, "ˌʌ p"),
            "down" to fw(FunctionStressClass.S, "d ˌaʊ n"),
            "about" to fw(FunctionStressClass.S, "ɐ b ˌaʊ t"),
            "above" to fw(FunctionStressClass.S, "ə b ˌʌ v"),
            "across" to fw(FunctionStressClass.SS, "ə k ɹ ˌɑː s"),
            "among" to fw(FunctionStressClass.SS, "ɐ m ˌʌ ŋ"),
            "before" to fw(FunctionStressClass.S, "b ᵻ f ˌoːɹ"),
            "behind" to fw(FunctionStressClass.S, "b ᵻ h ˌaɪ n d"),
            "below" to fw(FunctionStressClass.S, "b ᵻ l ˌoʊ"),
            "beneath" to fw(FunctionStressClass.SS, "b ᵻ n ˌiː θ"),
            "beside" to fw(FunctionStressClass.S, "b ᵻ s ˌaɪ d"),
            "between" to fw(FunctionStressClass.S, "b ᵻ t w ˌiː n"),
            "beyond" to fw(FunctionStressClass.SS, "b ᵻ j ˌɔ n d"),
            "into" to fw(FunctionStressClass.SS, "ˌɪ n t ʊ"),
            "onto" to fw(FunctionStressClass.SS, "ˌɑː n t ʊ"),
            "unto" to fw(FunctionStressClass.SS, "ˌʌ n t ʊ"),
            "upon" to fw(FunctionStressClass.SS, "ə p ˌɑː n"),
            "over" to fw(FunctionStressClass.S, "ˌoʊ v ɚ"),
            "under" to fw(FunctionStressClass.S, "ˌʌ n d ɚ"),
            "near" to fw(FunctionStressClass.S, "n ˌɪɹ"),
            "nearly" to fw(FunctionStressClass.SS, "n ˌɪɹ l i"),
            "through" to fw(FunctionStressClass.UR, "θ ɹ uː"),
            "within" to fw(FunctionStressClass.S, "w ɪ ð ˌɪ n"),
            "without" to fw(FunctionStressClass.S, "w ɪ ð ˌaʊ t"),
            "while" to fw(FunctionStressClass.S, "w ˌaɪ l"),
            "though" to fw(FunctionStressClass.S, "ð ˌoʊ"),
            "together" to fw(FunctionStressClass.S, "t ə ɡ ˌɛ ð ɚ"),
            "already" to fw(FunctionStressClass.S, "ɔː l ɹ ˌɛ d i"),
            "whenever" to fw(FunctionStressClass.SS, "w ɛ n ˌɛ v ɚ"),
            "sir" to fw(FunctionStressClass.S, "s ˌɜː"),
            // numbers
            "one" to fw(FunctionStressClass.PF, "w ˈʌ n", "w ˌʌ n"),
            "thirteen" to fw(FunctionStressClass.PF, "θ ˈɜː t iː n", "θ ɜː t ˈiː n"),
            "fourteen" to fw(FunctionStressClass.PF, "f ˈoːɹ t iː n", "f oːɹ t ˈiː n"),
            "fifteen" to fw(FunctionStressClass.PF, "f ˈɪ f t iː n", "f ɪ f t ˈiː n"),
            "sixteen" to fw(FunctionStressClass.PF, "s ˈɪ k s t iː n", "s ɪ k s t ˈiː n"),
            "seventeen" to fw(FunctionStressClass.PF, "s ˈɛ v ə n t iː n", "s ɛ v ə n t ˈiː n"),
            "eighteen" to fw(FunctionStressClass.PF, "ˈeɪ t iː n", "eɪ t ˈiː n"),
            "nineteen" to fw(FunctionStressClass.PF, "n ˈaɪ n t iː n", "n aɪ n t ˈiː n")
        )
    }

    val PHRASES: Map<String, PhraseEntry> by lazy {
        fun ph(cls: FunctionStressClass, form: String, finalForm: String? = null): PhraseEntry {
            val forms = form.split("|").map { ipa(it) }
            return PhraseEntry(cls, forms, finalForm?.let(::ipa))
        }
        hashMapOf(
            "of the" to ph(FunctionStressClass.U, "ʌ v ð ə"),
            "in the" to ph(FunctionStressClass.U, "ɪ n ð ə"),
            "on the" to ph(FunctionStressClass.U, "ɔ n ð ə"),
            "for the" to ph(FunctionStressClass.U, "f ɚ ð ə"),
            "from the" to ph(FunctionStressClass.U, "f ɹ ʌ m ð ə"),
            "with the" to ph(FunctionStressClass.U, "w ɪ ð ð ə"),
            "that the" to ph(FunctionStressClass.U, "ð æ t ð ə"),
            "was the" to ph(FunctionStressClass.U, "w ʌ z ð ə"),
            "of a" to ph(FunctionStressClass.U, "ə v ə"),
            "of an" to ph(FunctionStressClass.U, "ə v ə n"),
            "for a" to ph(FunctionStressClass.U, "f ɚ ɹ ə"),
            "for an" to ph(FunctionStressClass.U, "f ɚ ɹ ə n"),
            "at a" to ph(FunctionStressClass.U, "æ ɾ ə"),
            "was a" to ph(FunctionStressClass.U, "w ʌ z ɐ"),
            "to be" to ph(FunctionStressClass.UF, "t ə b i", "t ə b ˈiː"),
            "had to" to ph(FunctionStressClass.U, "h æ d t ə"),
            "i am" to ph(FunctionStressClass.U, "aɪ ɐ m"),
            "i shall" to ph(FunctionStressClass.SS, "aɪ ʃ ˌɐ l"),
            "we shall" to ph(FunctionStressClass.SS, "w iː ʃ ˌɐ l"),
            "had been" to ph(FunctionStressClass.U, "h ɐ d b ɪ n"),
            "have been" to ph(FunctionStressClass.U, "h ɐ v b ɪ n"),
            "has been" to ph(FunctionStressClass.P, "h ˈæ z b iː n"),
            "would have" to ph(FunctionStressClass.U, "w ʊ d h ɐ v"),
            "could have" to ph(FunctionStressClass.SS, "k ˌʊ d ɐ v"),
            "should have" to ph(FunctionStressClass.SS, "ʃ ˌʊ d ə v"),
            "might have" to ph(FunctionStressClass.SS, "m ˌaɪ t h ɐ v"),
            "must have" to ph(FunctionStressClass.P, "m ˈʌ s t ɐ v"),
            "did not" to ph(FunctionStressClass.S, "d ɪ d n ˌɑː t"),
            "do not" to ph(FunctionStressClass.S, "d uː n ˌɑː t"),
            "does not" to ph(FunctionStressClass.S, "d ʌ z n ˌɑː t"),
            "have not" to ph(FunctionStressClass.S, "h ɐ v n ˌɑː t"),
            "there was" to ph(FunctionStressClass.S, "ð ɛɹ w ˌʌ z"),
            "there were" to ph(FunctionStressClass.S, "ð ɛɹ w ˌɜː"),
            "there are" to ph(FunctionStressClass.SS, "ð ɛ ɹ ˌɑːɹ"),
            "out of" to ph(FunctionStressClass.SS, "ˌaʊ ɾ ə v"),
            "at once" to ph(FunctionStressClass.P, "ɐ t w ˈʌ n s"),
            "no one" to ph(FunctionStressClass.P, "n ˈoʊ w ˈʌ n"),
            "that one" to ph(FunctionStressClass.P, "ð ˈæ t w ˌʌ n"),
            "this one" to ph(FunctionStressClass.P, "ð ˈɪ s w ˌʌ n"),
            "that it" to ph(FunctionStressClass.SS, "ð ˌɐ ɾ ɪ t"),
            "that a" to ph(FunctionStressClass.SS, "ð ˌæ ɾ ə"),
            "not a" to ph(FunctionStressClass.SS, "n ˌɑː ɾ ə"),
            "not have" to ph(FunctionStressClass.SS, "n ˌɑː ɾ ɐ v"),
            "of which" to ph(FunctionStressClass.P, "ʌ v w ˈɪ tʃ"),
            "in which" to ph(FunctionStressClass.SS, "ɪ n w ˌɪ tʃ"),
            "so much" to ph(FunctionStressClass.P, "s ˈoʊ | m ˌʌ tʃ"),
            "so far" to ph(FunctionStressClass.P, "s ˈoʊ | f ˌɑːɹ"),
            "too much" to ph(FunctionStressClass.P, "t ˈuː | m ʌ tʃ"),
            "no longer" to ph(FunctionStressClass.P, "n ˌoʊ | l ˈɔ ŋ ɡ ɚ")
        )
    }

    val EXCEPTIONS: Map<String, List<PhoneUnit>> by lazy {
        val raw = mapOf(
            "every" to "EH1 V R IY0",
            "because" to "B IH0 K AH1 Z",
            "really" to "ɹ ˈiə l i",
            "real" to "ɹ ˈiː ə l",
            "thirty" to "TH ER1 T IY0",
            "houses" to "HH AW1 Z AH0 Z",
            "enough" to "ɪ n ˈʌ f",
            "minutes" to "m ˈɪ n ɪ t s",
            "email" to "IY1 M EY2 L",
            "emails" to "IY1 M EY2 L Z",
            "monday" to "M AH1 N D EY2",
            "tuesday" to "T UW1 Z D EY2",
            "wednesday" to "W EH1 N Z D EY2",
            "thursday" to "TH ER1 Z D EY2",
            "friday" to "F R AY1 D EY2",
            "saturday" to "S AE1 T ER0 D EY2",
            "sunday" to "S AH1 N D EY2",
            "yesterday" to "Y EH1 S T ER0 D EY2",
            "didn't" to "d ˈɪ d n t",
            "wasn't" to "w ˈʌ z n̩ t",
            "don't" to "d ˈoʊ n t",
            "can't" to "k ˈæ n t",
            "cannot" to "K AE0 N AA1 T",
            "different" to "D IH1 F R AH0 N T",
            "difference" to "D IH1 F R AH0 N S",
            "differences" to "D IH1 F R AH0 N S AH0 Z",
            "sometimes" to "S AH1 M T AY2 M Z",
            "downtown" to "D AW1 N T AW2 N",
            "putting" to "P UH1 T IH0 NG",
            "women" to "w ˈɪ m ɪ n",
            "maybe" to "m ˈeɪ b iː",
            "herself" to "h ɜː s ˈɛ l f",
            "yourself" to "j oːɹ s ˈɛ l f",
            "yours" to "j ˈoːɹ z",
            "direct" to "d ᵻ ɹ ˈɛ k t",
            "directly" to "d ᵻ ɹ ˈɛ k t l i",
            "direction" to "d ᵻ ɹ ˈɛ k ʃ ə n",
            "directions" to "d ᵻ ɹ ˈɛ k ʃ ə n z",
            "director" to "d ᵻ ɹ ˈɛ k t ɚ",
            "schedule" to "S K EH1 JH UW0 L",
            "schedules" to "S K EH1 JH UW0 L Z",
            "scheduled" to "S K EH1 JH UW0 L D",
            "conference" to "K AA1 N F R AH0 N S",
            "conferences" to "K AA1 N F R AH0 N S AH0 Z",
            "polished" to "P AA1 L IH0 SH T",
            "polishing" to "P AA1 L IH0 SH IH0 NG",
            "polishes" to "P AA1 L IH0 SH IH0 Z",
            "address" to "AH0 D R EH1 S",
            "addresses" to "AH0 D R EH1 S IH0 Z",
            "government" to "G AH1 V ER0 N M AH0 N T",
            "governments" to "G AH1 V ER0 N M AH0 N T S",
            "wifi" to "W AY1 F AY2",
            "wi" to "W AY1",
            "covid" to "K OW1 V IH0 D",
            "emoji" to "IH0 M OW1 JH IY0",
            "emojis" to "IH0 M OW1 JH IY0 Z",
            "selfie" to "S EH1 L F IY0",
            "selfies" to "S EH1 L F IY0 Z",
            "blog" to "B L AO1 G",
            "blogs" to "B L AO1 G Z",
            "podcast" to "P AA1 D K AE2 S T",
            "podcasts" to "P AA1 D K AE2 S T S",
            "smartphone" to "S M AA1 R T F OW2 N",
            "smartphones" to "S M AA1 R T F OW2 N Z",
            "bluetooth" to "B L UW1 T UW2 TH",
            "hashtag" to "HH AE1 SH T AE2 G",
            "hashtags" to "HH AE1 SH T AE2 G Z",
            "login" to "L AO1 G IH2 N",
            "username" to "Y UW1 Z ER0 N EY2 M",
            "meme" to "M IY1 M",
            "memes" to "M IY1 M Z",
            "gif" to "G IH1 F",
            "jpeg" to "JH EY1 P EH2 G",
            "json" to "JH EY1 S AH0 N",
            "linux" to "L IH1 N AH0 K S",
            "github" to "G IH1 T HH AH2 B",
            "chatbot" to "CH AE1 T B AA2 T",
            "chatbots" to "CH AE1 T B AA2 T S",
            "webcam" to "W EH1 B K AE2 M",
            "touchscreen" to "T AH1 CH S K R IY2 N",
            "netflix" to "N EH1 T F L IH0 K S",
            "spotify" to "S P AA1 T IH0 F AY2",
            "instagram" to "IH1 N S T AH0 G R AE2 M",
            "tiktok" to "T IH1 K T AA2 K",
            "whatsapp" to "W AH1 T S AE2 P",
            "youtube" to "Y UW1 T UW2 B",
            "iphone" to "AY1 F OW2 N",
            "ipad" to "AY1 P AE2 D",
            "android" to "AE1 N D R OY2 D",
            "google" to "G UW1 G AH0 L",
            "uber" to "UW1 B ER0",
            "tesla" to "T EH1 S L AH0",
            "okay" to "OW2 K EY1",
            "bobsleigh" to "B AA1 B S L EY2",
            "tsk" to "T IH1 S K",
            "psst" to "P S T",
            "pfft" to "P F T",
            "hmph" to "HH AH1 M F",
            "psh" to "P SH",
            "pssh" to "P SH",
            "milliamp" to "M IH1 L IY0 AE2 M P",
            "milliamps" to "M IH1 L IY0 AE2 M P S",
            "kilocalorie" to "K IH1 L AH0 K AE2 L ER0 IY0",
            "kilocalories" to "K IH1 L AH0 K AE2 L ER0 IY0 Z",
            "gigabit" to "G IH1 G AH0 B IH2 T",
            "gigabits" to "G IH1 G AH0 B IH2 T S",
            "megabit" to "M EH1 G AH0 B IH2 T",
            "megabits" to "M EH1 G AH0 B IH2 T S",
            "kilobit" to "K IH1 L AH0 B IH2 T",
            "kilobits" to "K IH1 L AH0 B IH2 T S",
            "kilobyte" to "K IH1 L AH0 B AY2 T",
            "kilobytes" to "K IH1 L AH0 B AY2 T S",
            "megabyte" to "M EH1 G AH0 B AY2 T",
            "megabytes" to "M EH1 G AH0 B AY2 T S",
            "gigabyte" to "G IH1 G AH0 B AY2 T",
            "gigabytes" to "G IH1 G AH0 B AY2 T S",
            "terabyte" to "T EH1 R AH0 B AY2 T",
            "terabytes" to "T EH1 R AH0 B AY2 T S",
            "kilohertz" to "K IH1 L AH0 HH ER2 T S",
            "megahertz" to "M EH1 G AH0 HH ER2 T S",
            "gigahertz" to "G IH1 G AH0 HH ER2 T S",
            "nginx" to "EH1 N JH AH0 N EH2 K S",
            "conf" to "K AA1 N F",
            "yaml" to "Y AE1 M AH0 L",
            "toml" to "T AA1 M AH0 L",
            "mpeg" to "EH1 M P EH2 G",
            "flac" to "F L AE1 K",
            "epub" to "IY1 P AH2 B"
        )
        val out = HashMap<String, List<PhoneUnit>>(raw.size)
        for ((k, v) in raw) {
            out[k] = DizioneArpabet.parseEntry(k, v)
        }
        out
    }

    /**
     * Common English / number / date / Solus fallback pronunciations consulted ONLY after `lexicon.tsv`
     * so they never shadow the trained lexicon's phoneme alignments.
     */
    val CORE_FALLBACK_WORDS: Map<String, List<PhoneUnit>> by lazy {
        val raw = mapOf(
            "kilometer" to "K IH0 L AA1 M AH0 T ER0",
            "kilometers" to "K IH0 L AA1 M AH0 T ER0 Z",
            "solus" to "s ˈoʊ l ə s",
            "hello" to "h ə l ˈoʊ",
            "world" to "w ˈɜː l d",
            "private" to "p ɹ ˈaɪ v ə t",
            "assistant" to "ə s ˈɪ s t ə n t",
            "model" to "m ˈɑː d ə l",
            "device" to "d ɪ v ˈaɪ s",
            "zero" to "z ˈɪɹ oʊ",
            "two" to "t ˈuː",
            "three" to "θ ɹ ˈiː",
            "four" to "f ˈoːɹ",
            "five" to "f ˈaɪ v",
            "six" to "s ˈɪ k s",
            "seven" to "s ˈɛ v ə n",
            "eight" to "ˈeɪ t",
            "nine" to "n ˈaɪ n",
            "ten" to "t ˈɛ n",
            "eleven" to "IH0 L EH1 V AH0 N",
            "twelve" to "T W EH1 L V",
            "twenty" to "T W EH1 N T IY0",
            "forty" to "F AO1 R T IY0",
            "fifty" to "F IH1 F T IY0",
            "sixty" to "S IH1 K S T IY0",
            "seventy" to "S EH1 V AH0 N T IY0",
            "eighty" to "EY1 T IY0",
            "ninety" to "N AY1 N T IY0",
            "hundred" to "h ˈʌ n d ɹ ə d",
            "thousand" to "θ ˈaʊ z ə n d",
            "million" to "M IH1 L Y AH0 N",
            "billion" to "B IH1 L Y AH0 N",
            "trillion" to "T R IH1 L Y AH0 N",
            "first" to "F ER1 S T",
            "second" to "S EH1 K AH0 N D",
            "third" to "TH ER1 D",
            "fifth" to "F IH1 F TH",
            "eighth" to "EY1 T TH",
            "ninth" to "N AY1 N TH",
            "twelfth" to "T W EH1 L F TH",
            "dollar" to "D AA1 L ER0",
            "dollars" to "D AA1 L ER0 Z",
            "cent" to "S EH1 N T",
            "cents" to "S EH1 N T S",
            "percent" to "P ER0 S EH1 N T",
            "point" to "P OY1 N T",
            "doctor" to "D AA1 K T ER0",
            "mister" to "M IH1 S T ER0",
            "street" to "S T R IY1 T",
            "january" to "JH AE1 N Y UW0 EH2 R IY0",
            "february" to "F EH1 B R UW0 EH2 R IY0",
            "march" to "M AA1 R CH",
            "april" to "EY1 P R AH0 L",
            "june" to "JH UW1 N",
            "july" to "JH UW0 L AY1",
            "august" to "AO1 G AH0 S T",
            "september" to "S EH0 P T EH1 M B ER0",
            "october" to "AA0 K T OW1 B ER0",
            "november" to "N OW0 V EH1 M B ER0",
            "december" to "D IH0 S EH1 M B ER0"
        )
        val out = HashMap<String, List<PhoneUnit>>(raw.size)
        for ((k, v) in raw) {
            out[k] = DizioneArpabet.parseEntry(k, v)
        }
        out
    }

    val ABBREVIATIONS: Map<String, AbbrevEntry> by lazy {
        hashMapOf(
            "mr" to AbbrevEntry(AbbrevWhen.TITLE, "mister"),
            "mrs" to AbbrevEntry(AbbrevWhen.TITLE, "missus"),
            "ms" to AbbrevEntry(AbbrevWhen.TITLE, "miz"),
            "prof" to AbbrevEntry(AbbrevWhen.TITLE, "professor"),
            "gen" to AbbrevEntry(AbbrevWhen.TITLE, "general"),
            "col" to AbbrevEntry(AbbrevWhen.TITLE, "colonel"),
            "lt" to AbbrevEntry(AbbrevWhen.TITLE, "lieutenant"),
            "capt" to AbbrevEntry(AbbrevWhen.TITLE, "captain"),
            "sgt" to AbbrevEntry(AbbrevWhen.TITLE, "sergeant"),
            "cpl" to AbbrevEntry(AbbrevWhen.TITLE, "corporal"),
            "rev" to AbbrevEntry(AbbrevWhen.TITLE, "reverend"),
            "hon" to AbbrevEntry(AbbrevWhen.TITLE, "honorable"),
            "gov" to AbbrevEntry(AbbrevWhen.TITLE, "governor"),
            "sen" to AbbrevEntry(AbbrevWhen.TITLE, "senator"),
            "rep" to AbbrevEntry(AbbrevWhen.TITLE, "representative"),
            "pres" to AbbrevEntry(AbbrevWhen.TITLE, "president"),
            "mt" to AbbrevEntry(AbbrevWhen.TITLE, "mount"),
            "ft" to AbbrevEntry(AbbrevWhen.TITLE, "fort"),
            "fr" to AbbrevEntry(AbbrevWhen.TITLE, "father"),
            "jr" to AbbrevEntry(AbbrevWhen.ALWAYS, "junior"),
            "sr" to AbbrevEntry(AbbrevWhen.ALWAYS, "senior"),
            "vs" to AbbrevEntry(AbbrevWhen.ALWAYS, "versus"),
            "etc" to AbbrevEntry(AbbrevWhen.ALWAYS, "et cetera"),
            "inc" to AbbrevEntry(AbbrevWhen.ALWAYS, "incorporated"),
            "ltd" to AbbrevEntry(AbbrevWhen.ALWAYS, "limited"),
            "co" to AbbrevEntry(AbbrevWhen.ALWAYS, "company"),
            "corp" to AbbrevEntry(AbbrevWhen.ALWAYS, "corporation"),
            "ave" to AbbrevEntry(AbbrevWhen.ALWAYS, "avenue"),
            "blvd" to AbbrevEntry(AbbrevWhen.ALWAYS, "boulevard"),
            "rd" to AbbrevEntry(AbbrevWhen.ALWAYS, "road"),
            "ln" to AbbrevEntry(AbbrevWhen.ALWAYS, "lane"),
            "hwy" to AbbrevEntry(AbbrevWhen.ALWAYS, "highway"),
            "apt" to AbbrevEntry(AbbrevWhen.ALWAYS, "apartment"),
            "bldg" to AbbrevEntry(AbbrevWhen.ALWAYS, "building"),
            "dept" to AbbrevEntry(AbbrevWhen.ALWAYS, "department"),
            "govt" to AbbrevEntry(AbbrevWhen.ALWAYS, "government"),
            "univ" to AbbrevEntry(AbbrevWhen.ALWAYS, "university"),
            "assn" to AbbrevEntry(AbbrevWhen.ALWAYS, "association"),
            "bros" to AbbrevEntry(AbbrevWhen.ALWAYS, "brothers"),
            "approx" to AbbrevEntry(AbbrevWhen.ALWAYS, "approximately"),
            "est" to AbbrevEntry(AbbrevWhen.ALWAYS, "established"),
            "misc" to AbbrevEntry(AbbrevWhen.ALWAYS, "miscellaneous"),
            "tel" to AbbrevEntry(AbbrevWhen.ALWAYS, "telephone"),
            "max" to AbbrevEntry(AbbrevWhen.ALWAYS, "maximum"),
            "min" to AbbrevEntry(AbbrevWhen.ALWAYS, "minimum"),
            "sq" to AbbrevEntry(AbbrevWhen.ALWAYS, "square"),
            "pkwy" to AbbrevEntry(AbbrevWhen.ALWAYS, "parkway"),
            "appt" to AbbrevEntry(AbbrevWhen.ALWAYS, "appointment"),
            "qty" to AbbrevEntry(AbbrevWhen.ALWAYS, "quantity"),
            "acct" to AbbrevEntry(AbbrevWhen.ALWAYS, "account"),
            "avg" to AbbrevEntry(AbbrevWhen.ALWAYS, "average"),
            "incl" to AbbrevEntry(AbbrevWhen.ALWAYS, "including"),
            "excl" to AbbrevEntry(AbbrevWhen.ALWAYS, "excluding"),
            "attn" to AbbrevEntry(AbbrevWhen.ALWAYS, "attention"),
            "fl" to AbbrevEntry(AbbrevWhen.SMALL, "floor"),
            "ct" to AbbrevEntry(AbbrevWhen.SMALL, "court"),
            "no" to AbbrevEntry(AbbrevWhen.NUMBER, "number"),
            "nos" to AbbrevEntry(AbbrevWhen.NUMBER, "numbers"),
            "p" to AbbrevEntry(AbbrevWhen.NUMBER, "page"),
            "pp" to AbbrevEntry(AbbrevWhen.NUMBER, "pages"),
            "fig" to AbbrevEntry(AbbrevWhen.NUMBER, "figure"),
            "vol" to AbbrevEntry(AbbrevWhen.NUMBER, "volume"),
            "ch" to AbbrevEntry(AbbrevWhen.NUMBER, "chapter"),
            "sec" to AbbrevEntry(AbbrevWhen.NUMBER, "section"),
            "ref" to AbbrevEntry(AbbrevWhen.NUMBER, "reference"),
            "ext" to AbbrevEntry(AbbrevWhen.NUMBER, "extension"),
            "ste" to AbbrevEntry(AbbrevWhen.NUMBER, "suite"),
            "rm" to AbbrevEntry(AbbrevWhen.NUMBER, "room"),
            "ca" to AbbrevEntry(AbbrevWhen.NUMBER, "circa"),
            "jan" to AbbrevEntry(AbbrevWhen.ALWAYS, "January"),
            "feb" to AbbrevEntry(AbbrevWhen.ALWAYS, "February"),
            "mar" to AbbrevEntry(AbbrevWhen.ALWAYS, "March"),
            "apr" to AbbrevEntry(AbbrevWhen.ALWAYS, "April"),
            "jun" to AbbrevEntry(AbbrevWhen.ALWAYS, "June"),
            "jul" to AbbrevEntry(AbbrevWhen.ALWAYS, "July"),
            "aug" to AbbrevEntry(AbbrevWhen.ALWAYS, "August"),
            "sep" to AbbrevEntry(AbbrevWhen.ALWAYS, "September"),
            "sept" to AbbrevEntry(AbbrevWhen.ALWAYS, "September"),
            "oct" to AbbrevEntry(AbbrevWhen.ALWAYS, "October"),
            "nov" to AbbrevEntry(AbbrevWhen.ALWAYS, "November"),
            "dec" to AbbrevEntry(AbbrevWhen.ALWAYS, "December"),
            "mon" to AbbrevEntry(AbbrevWhen.ALWAYS, "Monday"),
            "tue" to AbbrevEntry(AbbrevWhen.ALWAYS, "Tuesday"),
            "tues" to AbbrevEntry(AbbrevWhen.ALWAYS, "Tuesday"),
            "wed" to AbbrevEntry(AbbrevWhen.ALWAYS, "Wednesday"),
            "thu" to AbbrevEntry(AbbrevWhen.ALWAYS, "Thursday"),
            "thur" to AbbrevEntry(AbbrevWhen.ALWAYS, "Thursday"),
            "thurs" to AbbrevEntry(AbbrevWhen.ALWAYS, "Thursday"),
            "fri" to AbbrevEntry(AbbrevWhen.ALWAYS, "Friday"),
            "sat" to AbbrevEntry(AbbrevWhen.ALWAYS, "Saturday"),
            "sun" to AbbrevEntry(AbbrevWhen.ALWAYS, "Sunday")
        )
    }

    val UNITS: Map<String, UnitEntry> by lazy {
        hashMapOf(
            "km" to UnitEntry("kilometer", "kilometers"),
            "kg" to UnitEntry("kilogram", "kilograms"),
            "cm" to UnitEntry("centimeter", "centimeters"),
            "mm" to UnitEntry("millimeter", "millimeters"),
            "ml" to UnitEntry("milliliter", "milliliters"),
            "mg" to UnitEntry("milligram", "milligrams"),
            "kb" to UnitEntry("kilobyte", "kilobytes"),
            "mb" to UnitEntry("megabyte", "megabytes"),
            "gb" to UnitEntry("gigabyte", "gigabytes"),
            "tb" to UnitEntry("terabyte", "terabytes"),
            "hz" to UnitEntry("hertz", "hertz"),
            "khz" to UnitEntry("kilohertz", "kilohertz"),
            "mhz" to UnitEntry("megahertz", "megahertz"),
            "ghz" to UnitEntry("gigahertz", "gigahertz"),
            "kw" to UnitEntry("kilowatt", "kilowatts"),
            "kwh" to UnitEntry("kilowatt hour", "kilowatt hours"),
            "lb" to UnitEntry("pound", "pounds"),
            "lbs" to UnitEntry("pound", "pounds"),
            "oz" to UnitEntry("ounce", "ounces"),
            "ft" to UnitEntry("foot", "feet"),
            "mi" to UnitEntry("mile", "miles"),
            "min" to UnitEntry("minute", "minutes"),
            "mins" to UnitEntry("minute", "minutes"),
            "hr" to UnitEntry("hour", "hours"),
            "hrs" to UnitEntry("hour", "hours"),
            "sec" to UnitEntry("second", "seconds"),
            "secs" to UnitEntry("second", "seconds"),
            "ms" to UnitEntry("millisecond", "milliseconds"),
            "mph" to UnitEntry("mile per hour", "miles per hour"),
            "kph" to UnitEntry("kilometer per hour", "kilometers per hour"),
            "km/h" to UnitEntry("kilometer per hour", "kilometers per hour"),
            "°c" to UnitEntry("degree Celsius", "degrees Celsius"),
            "°f" to UnitEntry("degree Fahrenheit", "degrees Fahrenheit"),
            "°" to UnitEntry("degree", "degrees"),
            "m/s" to UnitEntry("meter per second", "meters per second"),
            "yd" to UnitEntry("yard", "yards"),
            "nm" to UnitEntry("nanometer", "nanometers"),
            "μm" to UnitEntry("micrometer", "micrometers"),
            "μg" to UnitEntry("microgram", "micrograms"),
            "mcg" to UnitEntry("microgram", "micrograms"),
            "mah" to UnitEntry("milliamp hour", "milliamp hours"),
            "hp" to UnitEntry("horsepower", "horsepower"),
            "tsp" to UnitEntry("teaspoon", "teaspoons"),
            "tbsp" to UnitEntry("tablespoon", "tablespoons"),
            "db" to UnitEntry("decibel", "decibels"),
            "kcal" to UnitEntry("kilocalorie", "kilocalories"),
            "px" to UnitEntry("pixel", "pixels"),
            "rpm" to UnitEntry("revolution per minute", "revolutions per minute"),
            "bpm" to UnitEntry("beat per minute", "beats per minute"),
            "fps" to UnitEntry("frame per second", "frames per second"),
            "mpg" to UnitEntry("mile per gallon", "miles per gallon"),
            "psi" to UnitEntry("pound per square inch", "pounds per square inch"),
            "kbps" to UnitEntry("kilobit per second", "kilobits per second"),
            "mbps" to UnitEntry("megabit per second", "megabits per second"),
            "gbps" to UnitEntry("gigabit per second", "gigabits per second"),
            "yr" to UnitEntry("year", "years"),
            "yrs" to UnitEntry("year", "years"),
            "wk" to UnitEntry("week", "weeks"),
            "wks" to UnitEntry("week", "weeks")
        )
    }

    val EXACT_UNITS: Map<String, UnitEntry> by lazy {
        mapOf(
            "m" to UnitEntry("meter", "meters"),
            "g" to UnitEntry("gram", "grams"),
            "l" to UnitEntry("liter", "liters"),
            "L" to UnitEntry("liter", "liters"),
            "h" to UnitEntry("hour", "hours"),
            "V" to UnitEntry("volt", "volts"),
            "W" to UnitEntry("watt", "watts"),
            "MW" to UnitEntry("megawatt", "megawatts"),
            "p" to UnitEntry("penny", "pence"),
            "ha" to UnitEntry("hectare", "hectares")
        )
    }

    val CHAT_FORMS: Map<String, String> by lazy {
        hashMapOf(
            "lol" to "*LOL",
            "lmao" to "*LMAO",
            "rofl" to "*ROFL",
            "omg" to "*OMG",
            "omfg" to "*OMG",
            "wtf" to "*WTF",
            "wth" to "what the heck",
            "idk" to "I don't know",
            "idc" to "I don't care",
            "btw" to "by the way",
            "imo" to "in my opinion",
            "imho" to "in my humble opinion",
            "tbh" to "to be honest",
            "brb" to "be right back",
            "bbl" to "be back later",
            "ttyl" to "talk to you later",
            "gtg" to "got to go",
            "g2g" to "got to go",
            "afaik" to "as far as I know",
            "iirc" to "if I recall correctly",
            "fyi" to "*FYI",
            "faq" to "*FAQ",
            "diy" to "*DIY",
            "aka" to "*AKA",
            "eta" to "*ETA",
            "tba" to "*TBA",
            "tbd" to "*TBD",
            "rsvp" to "*RSVP",
            "asap" to "*ASAP",
            "smh" to "*SMH",
            "irl" to "in real life",
            "dm" to "*DM",
            "dms" to "*DM s",
            "thx" to "thanks",
            "tnx" to "thanks",
            "ty" to "thank you",
            "tysm" to "thank you so much",
            "yw" to "you're welcome",
            "np" to "no problem",
            "pls" to "please",
            "plz" to "please",
            "ppl" to "people",
            "msg" to "message",
            "msgs" to "messages",
            "u" to "you",
            "ur" to "your",
            "r" to "are",
            "k" to "okay",
            "kk" to "okay",
            "ok" to "okay",
            "nvm" to "never mind",
            "bc" to "because",
            "cuz" to "because",
            "coz" to "because",
            "tho" to "though",
            "thru" to "through",
            "w/" to "with",
            "w/o" to "without",
            "b4" to "before",
            "gr8" to "great",
            "l8r" to "later",
            "2day" to "today",
            "2moro" to "tomorrow",
            "2nite" to "tonight",
            "rn" to "right now",
            "jk" to "just kidding",
            "ikr" to "I know right",
            "omw" to "on my way",
            "hbu" to "how about you",
            "wyd" to "what are you doing",
            "fr" to "for real",
            "ngl" to "not gonna lie",
            "icl" to "I can't lie",
            "istg" to "I swear to god",
            "idek" to "I don't even know",
            "tbf" to "to be fair",
            "iykyk" to "if you know you know",
            "pov" to "*POV",
            "fyp" to "*FYP",
            "afk" to "*AFK",
            "npc" to "*NPC",
            "gg" to "*GG",
            "n/a" to "not applicable",
            "ctrl" to "control",
            "cmd" to "command",
            "esc" to "escape"
        )
    }

    val CHAT_REPLIES: Set<String> = setOf("k")

    val FILE_ENDINGS: Map<String, String> by lazy {
        hashMapOf(
            "com" to "word", "org" to "word", "net" to "word", "gov" to "word", "info" to "word",
            "biz" to "word", "app" to "word", "dev" to "word", "co" to "word",
            "edu" to "letters", "io" to "letters", "ai" to "letters", "sh" to "letters",
            "ly" to "letters", "tv" to "letters", "fm" to "letters", "gg" to "letters",
            "xyz" to "letters", "uk" to "letters", "eu" to "letters", "de" to "letters",
            "fr" to "letters", "es" to "letters", "nl" to "letters", "se" to "letters",
            "ch" to "letters", "ca" to "letters", "au" to "letters", "jp" to "letters",
            "pdf" to "letters", "txt" to "letters", "csv" to "letters", "tsv" to "letters",
            "doc" to "word", "docx" to "letters", "xls" to "letters", "xlsx" to "letters",
            "ppt" to "letters", "pptx" to "letters", "md" to "letters", "epub" to "word",
            "json" to "word", "yaml" to "word", "yml" to "letters", "toml" to "word",
            "xml" to "letters", "html" to "letters", "htm" to "letters", "sql" to "letters",
            "log" to "word", "conf" to "word", "cfg" to "letters", "ini" to "letters",
            "env" to "letters", "lock" to "word",
            "png" to "letters", "jpg" to "letters", "jpeg" to "word", "gif" to "word",
            "svg" to "letters", "bmp" to "letters", "tiff" to "word", "webp" to "letters",
            "mp3" to "letters", "mp4" to "letters", "m4a" to "letters", "wav" to "word",
            "flac" to "word", "midi" to "word", "mpeg" to "word", "mov" to "letters",
            "avi" to "letters", "mkv" to "letters", "webm" to "letters",
            "exe" to "letters", "dll" to "letters", "apk" to "letters", "iso" to "letters",
            "zip" to "word", "tar" to "word", "gz" to "letters", "rar" to "letters",
            "jar" to "letters", "bin" to "word", "bat" to "word",
            "py" to "letters", "js" to "letters", "ts" to "letters", "jsx" to "letters",
            "tsx" to "letters", "css" to "letters", "rb" to "letters", "rs" to "letters",
            "cpp" to "letters", "php" to "letters", "java" to "word", "swift" to "word",
            "kt" to "letters", "ipynb" to "letters"
        )
    }

    val HOMOGRAPH_RULES: List<HomographRule> by lazy {
        fun cond(type: String, words: String = "") =
            HomographCondition(type, if (words.isEmpty()) emptySet() else words.split(' ').toSet())
        listOf(
            HomographRule("read", "past", listOf(cond("joined", "well widely best better most least little much oft often rarely seldom never half un"))),
            HomographRule("read", "past", listOf(cond("aux", "have has had having haven't hasn't hadn't was were been being is are be am got"))),
            HomographRule("read", "present", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't let let's please cannot can't won't wouldn't couldn't shouldn't"))),
            HomographRule("read", "present", listOf(cond("first"))),
            HomographRule("live", "vrb", listOf(cond("before", "i you we they who people to"))),
            HomographRule("live", "adj", listOf(cond("next", "music show shows broadcast performance performances concert concerts stream streaming coverage tv television album recording audience action event events demo feed wire ammunition"))),
            HomographRule("wind", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't let please"))),
            HomographRule("wind", "vrb", listOf(cond("next", "up down back"))),
            HomographRule("wound", "vrb", listOf(cond("aux", "has have had having was were been got get tightly"))),
            HomographRule("wound", "vrb", listOf(cond("next", "up around round down through back tightly"))),
            HomographRule("wound", "vrb", listOf(cond("before", "he she it and then"))),
            HomographRule("bow", "nou-ship", listOf(cond("aux", "take took takes taking taken to will would must"))),
            HomographRule("bow", "nou-knot", listOf(cond("near", "tie tied tying ties ribbon ribbons hair arrow arrows violin cello fiddle string strings rainbow gift shoelace shoelaces"))),
            HomographRule("bow", "nou-ship", listOf(cond("near", "ship ships boat deck stern captain audience curtain applause stage head knee knees waist"))),
            HomographRule("bass", "corp", listOf(cond("near", "fish fishing fished caught catch lake river pond sea striped largemouth smallmouth angler trout"))),
            HomographRule("lead", "nou", listOf(cond("near", "pipe pipes paint pencil poisoning metal metals bullet bullets zinc copper tin mercury ore"))),
            HomographRule("lead", "vrb", listOf(cond("aux", "will would can could should shall may might must to do does did don't doesn't didn't"))),
            HomographRule("minute", "adj", listOf(cond("before", "is are was were so very extremely too such"), cond("next", "</s> , . ! ? and but details detail amount amounts quantities quantity particles differences changes fraction"))),
            HomographRule("content", "adj-nou-vrb", listOf(cond("before", "is are was were am be been feel feels felt seem seems seemed quite so very perfectly not"), cond("next", "</s> , . ! ? with to in and"))),
            HomographRule("present", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't please let"))),
            HomographRule("record", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't please let"))),
            HomographRule("object", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't I you we they"))),
            HomographRule("project", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't"))),
            HomographRule("produce", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't"))),
            HomographRule("refuse", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't I you we they he she it"))),
            HomographRule("use", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't I you we they"))),
            HomographRule("close", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't please"))),
            HomographRule("tear", "vrb", listOf(cond("aux", "to will would can could should shall may might must do does did don't doesn't didn't"))),
            HomographRule("row", "2", listOf(cond("near", "argument arguments fight heated noisy loud")))
        )
    }

    /**
     * Built-in homograph senses matching Dizione `homographs.json` / `homograph_fixes.txt`
     * so homograph resolution works cleanly offline even when `homographs.json` is absent.
     */
    val BUILTIN_HOMOGRAPHS: Map<String, Map<String, List<PhoneUnit>>> by lazy {
        mapOf(
            "read" to mapOf("present" to ipa("ɹ ˈiː d"), "past" to ipa("ɹ ˈɛ d")),
            "live" to mapOf("adj" to ipa("l ˈaɪ v"), "vrb" to ipa("l ˈɪ v")),
            "wind" to mapOf("nou" to ipa("w ˈɪ n d"), "vrb" to ipa("w ˈaɪ n d")),
            "lead" to mapOf("vrb" to ipa("l ˈiː d"), "nou" to ipa("l ˈɛ d")),
            "wound" to mapOf("nou" to ipa("w ˈuː n d"), "vrb" to ipa("w ˈaʊ n d")),
            "bow" to mapOf("nou-knot" to ipa("b ˈoʊ"), "nou-ship" to ipa("b ˈaʊ")),
            "bass" to mapOf("mus" to ipa("b ˈeɪ s"), "corp" to ipa("b ˈæ s")),
            "minute" to mapOf("minute" to ipa("m ˈɪ n ɪ t"), "adj" to ipa("m aɪ n j ˈuː t")),
            "content" to mapOf("nou" to ipa("k ˈɑː n t ɛ n t"), "adj-nou-vrb" to ipa("k ə n t ˈɛ n t")),
            "present" to mapOf("adj-nou" to ipa("p ɹ ˈɛ z ə n t"), "vrb" to ipa("p ɹ ᵻ z ˈɛ n t")),
            "record" to mapOf("nou" to ipa("ɹ ˈɛ k ɚ d"), "vrb" to ipa("ɹ ɪ k ˈoːɹ d")),
            "object" to mapOf("nou" to ipa("ˈɑː b dʒ ᵻ k t"), "vrb" to ipa("ə b dʒ ˈɛ k t")),
            "project" to mapOf("nou" to ipa("p ɹ ˈɑː dʒ ɛ k t"), "vrb" to ipa("p ɹ ə dʒ ˈɛ k t")),
            "produce" to mapOf("nou" to ipa("p ɹ ˈoʊ d uː s"), "vrb" to ipa("p ɹ ə d ˈuː s")),
            "refuse" to mapOf("nou" to ipa("ɹ ˈɛ f j ˌuː s"), "vrb" to ipa("ɹ ɪ f j ˈuː z")),
            "use" to mapOf("nou" to ipa("j ˈuː s"), "vrb" to ipa("j ˈuː z")),
            "close" to mapOf("adj" to ipa("k l ˈoʊ s"), "vrb" to ipa("k l ˈoʊ z")),
            "tear" to mapOf("nou" to ipa("t ˈɪɹ"), "vrb" to ipa("t ˈɛɹ")),
            "row" to mapOf("1" to ipa("ɹ ˈoʊ"), "2" to ipa("ɹ ˈaʊ")),
            "desert" to mapOf("nou" to ipa("d ˈɛ z ɚ t"), "vrb" to ipa("d ᵻ z ˈɜː t")),
            "permit" to mapOf("nou" to ipa("p ˈɜː m ɪ t"), "vrb" to ipa("p ɚ m ˈɪ t")),
            "conflict" to mapOf("nou" to ipa("k ˈɑː n f l ɪ k t"), "vrb" to ipa("k ə n f l ˈɪ k t")),
            "conduct" to mapOf("nou" to ipa("k ˈɑː n d ʌ k t"), "vrb" to ipa("k ə n d ˈʌ k t")),
            "contract" to mapOf("nou" to ipa("k ˈɑː n t ɹ æ k t"), "vrb" to ipa("k ə n t ɹ ˈæ k t")),
            "resume" to mapOf("vrb" to ipa("ɹ ᵻ z ˈuː m"), "nou" to ipa("ɹ ˈɛ z ə m ˌeɪ")),
            "does" to mapOf("vrb" to ipa("d ˈʌ z"), "nou" to ipa("d ˈoʊ z")),
            "polish" to mapOf("nou" to ipa("p ˈɑː l ɪ ʃ"), "adj" to ipa("p ˈoʊ l ɪ ʃ"))
        )
    }

    internal fun ipa(text: String): List<PhoneUnit> = DizioneSymbols.parseIpaPhones(text)
}
