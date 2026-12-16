package com.shounak.localmeshai.ai.tts

import java.io.File
import java.util.Collections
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
 * Result of validating and loading a pronunciation lexicon file.
 */
data class LexiconLoadReport(
    val entryCount: Int,
    val invalidLines: Int,
    val isValid: Boolean,
    val errorReason: String? = null,
    val sourceBytes: Long = 0L
)

/**
 * Result of phonemizing an arbitrary string directly through the Dizione v4 pipeline,
 * exposing symbol names, IDs, stress levels, and any unsupported symbol diagnostics.
 */
data class DirectPhonemizationResult(
    val symbols: List<String>,
    val tokenIds: LongArray,
    val stress: LongArray,
    val unknownSymbols: List<String>
)

/**
 * Pure Kotlin phonemizer & tokenizer compatible with `n4ze3m/tiny-voca` (`config.json` v4,
 * fingerprint `c729f235e10daa1a08ce7711169c1cb93fb552b3c24eecb16527513d7b69d4da`, 76 symbols).
 *
 * Combines `tiny_voca_lexicon.tsv` and `tiny_voca_homographs.json` when available on disk with
 * full Dizione v4 text normalization, English morphology (voicing-aware plurals, possessives,
 * past tense, participles, prefixes, compounds), function-word clause stress & liaison,
 * rule-based G2P fallback, and user pronunciation overrides.
 */
class TinyVocaPhonemizer internal constructor(
    private val lexicon: Map<String, String> = emptyMap(),
    private val homographResolver: DizioneHomographResolver = DizioneHomographResolver(),
    initialOverrides: Map<String, String> = emptyMap()
) {
    constructor(lexicon: Map<String, String> = emptyMap()) : this(
        lexicon = lexicon,
        homographResolver = DizioneHomographResolver(),
        initialOverrides = emptyMap()
    )
    private val overrides = LinkedHashMap<String, List<PhoneUnit>>()
    private val normalizer = DizioneNormalizer(::isKnownLexiconWord)
    private val wordCache: MutableMap<String, List<PhoneUnit>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<PhoneUnit>>(512, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<PhoneUnit>>?): Boolean {
                return size > WORD_CACHE_LIMIT
            }
        }
    )

    init {
        if (initialOverrides.isNotEmpty()) {
            setOverrides(initialOverrides)
        }
    }

    fun setOverrides(entries: Map<String, String>) {
        synchronized(wordCache) {
            overrides.clear()
            for ((rawKey, rawPron) in entries) {
                val key = rawKey.trim().lowercase(Locale.US)
                if (key.isEmpty()) continue
                val parsed = parseOverridePronunciation(key, rawPron)
                if (parsed.isNotEmpty()) {
                    overrides[key] = parsed
                }
            }
            wordCache.clear()
        }
    }

    fun lexiconSize(): Int = lexicon.size

    fun hasHomographsModel(): Boolean = homographResolver.hasModel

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

    /**
     * Phonemizes raw text directly (matching Dizione v4's `phonemize(text)` contract) without
     * requiring UI highlight spans. Useful for golden-reference testing and diagnostics.
     */
    fun phonemizeDirect(text: String): DirectPhonemizationResult {
        val stream = normalizer.tokenize(text)
        if (stream.isEmpty()) {
            return DirectPhonemizationResult(emptyList(), LongArray(0), LongArray(0), emptyList())
        }
        return encodeStreamToTokens(stream, ensureTerminalPunct = false)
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
                    wordRanges = listOf(wRange.copy(phonemeEnd = wRange.phonemeEnd.coerceAtMost(keep))),
                    sentenceDisplayStart = sentenceDisplayStart,
                    sentenceDisplayEnd = sentenceDisplayEnd
                )
            )
            return
        }

        val mid = words.size / 2
        val clauseSplit = (1 until words.size - 1)
            .filter { words[it].hasClauseEnd }
            .minByOrNull { kotlin.math.abs(it - mid) }
            ?.let { it + 1 }
            ?: mid
        emitSentenceUtterances(words.subList(0, clauseSplit), sentenceDisplayStart, sentenceDisplayEnd, limit, out)
        emitSentenceUtterances(words.subList(clauseSplit, words.size), sentenceDisplayStart, sentenceDisplayEnd, limit, out)
    }

    internal fun encodeWordsSlice(
        words: List<MappedSpokenWord>,
        sentenceDisplayStart: Int,
        sentenceDisplayEnd: Int
    ): PhonemizedUtterance {
        if (words.isEmpty()) {
            return PhonemizedUtterance(LongArray(0), LongArray(0), emptyList(), sentenceDisplayStart, sentenceDisplayEnd)
        }

        // Build slice text alongside per-character MappedSpokenWord index ownership so normalized
        // expansions ($12.50, 2026, Dr., 24kHz, on-device) map all output tokens back to their exact UI word.
        val sliceBuilder = StringBuilder(words.size * 8)
        val ownerBuffer = ArrayList<Int>(words.size * 8)
        for (idx in words.indices) {
            val w = words[idx]
            for (ch in w.word) {
                sliceBuilder.append(ch)
                ownerBuffer.add(idx)
            }
            if (w.trailingPunctuation.isNotEmpty()) {
                for (ch in w.trailingPunctuation) {
                    sliceBuilder.append(ch)
                    ownerBuffer.add(-1)
                }
            }
            if (idx + 1 < words.size) {
                sliceBuilder.append(' ')
                ownerBuffer.add(-1)
            }
        }

        val stream = normalizer.tokenize(sliceBuilder.toString(), ownerBuffer.toIntArray())
        val written = stream.map { tok ->
            when (tok) {
                is NormalizedPunct -> tok.mark
                is NormalizedWord -> tok.raw.ifEmpty { tok.text.ifEmpty { "x" } }
            }
        }

        val ids = ArrayList<Long>(words.size * 8 + 4)
        val stress = ArrayList<Long>(words.size * 8 + 4)
        ids.add(BOS_ID)
        stress.add(0L)

        // Track min..max token bounds for every UI word index touched in this utterance.
        val wordStartPos = IntArray(words.size) { -1 }
        val wordEndPos = IntArray(words.size) { -1 }

        val clauseWords = ArrayList<NormalizedWord>(16)
        val clausePlaces = ArrayList<Int>(16)

        fun flushClause() {
            if (clauseWords.isEmpty()) return
            val units = buildClauseUnits(clauseWords, clausePlaces, written)
            DizioneSentenceProcessor.stressClause(units)
            DizioneSentenceProcessor.joinClause(units)

            for (unit in units) {
                val prevId = ids.last()
                if (!unit.attach && isPhonemeOrUnk(prevId)) {
                    ids.add(SP_ID)
                    stress.add(0L)
                    // If this attached or expanded unit belongs to the SAME UI word that was just active,
                    // extend that word's end boundary across its internal `<sp>` separator later on.
                }
                val unitStart = ids.size
                if (unit.phones.isEmpty()) {
                    ids.add(UNK_ID)
                    stress.add(0L)
                } else {
                    for (pu in unit.phones) {
                        val mappedSyms = DizioneSymbols.canonical(pu.phone)
                        if (mappedSyms == null) {
                            ids.add(UNK_ID)
                            stress.add(0L)
                        } else {
                            for (i in mappedSyms.indices) {
                                val sym = mappedSyms[i]
                                val id = SYMBOL_TO_ID[sym] ?: UNK_ID
                                ids.add(id)
                                val assignedStress = if (id != UNK_ID && sym in DizioneSymbols.VOWELS && i == 0) pu.stress.toLong() else 0L
                                stress.add(assignedStress)
                            }
                        }
                    }
                }
                val unitEnd = ids.size
                val spanned = unit.spanUiWordIndices.filter { it in words.indices }.distinct()
                if (spanned.size > 1 && unitEnd - unitStart >= spanned.size) {
                    val totalChars = spanned.sumOf { words[it].word.length.coerceAtLeast(1) }.coerceAtLeast(1)
                    var cursor = unitStart
                    var consumedChars = 0
                    for (k in spanned.indices) {
                        val wIdx = spanned[k]
                        val nextCursor = if (k == spanned.lastIndex) {
                            unitEnd
                        } else {
                            consumedChars += words[wIdx].word.length.coerceAtLeast(1)
                            val target = unitStart + ((consumedChars.toDouble() / totalChars.toDouble()) * (unitEnd - unitStart)).toInt()
                            val remainingWords = spanned.size - 1 - k
                            target.coerceIn(cursor + 1, unitEnd - remainingWords)
                        }
                        if (wordStartPos[wIdx] < 0) wordStartPos[wIdx] = cursor
                        wordEndPos[wIdx] = nextCursor
                        cursor = nextCursor
                    }
                } else {
                    val ownerIdx = unit.uiWordIndex
                    if (ownerIdx in words.indices) {
                        if (wordStartPos[ownerIdx] < 0) {
                            wordStartPos[ownerIdx] = unitStart
                        }
                        wordEndPos[ownerIdx] = unitEnd
                    }
                }
            }

            clauseWords.clear()
            clausePlaces.clear()
        }

        for (place in stream.indices) {
            val tok = stream[place]
            if (tok is NormalizedPunct) {
                flushClause()
                val punctId = if (tok.mark.length == 1) PUNCT_CHAR_TO_ID[tok.mark[0]] else null
                if (punctId != null && ids.last() != punctId) {
                    ids.add(punctId)
                    stress.add(0L)
                }
            } else if (tok is NormalizedWord) {
                clauseWords.add(tok)
                clausePlaces.add(place)
            }
        }
        flushClause()

        // Ensure terminal sentence punctuation like tiny-voca's `finished()` helper when missing.
        val lastNonEos = ids.last()
        if (lastNonEos !in TERMINAL_PUNCT_IDS) {
            ids.add(PUNCT_PERIOD_ID)
            stress.add(0L)
        }
        ids.add(EOS_ID)
        stress.add(0L)

        val wordRanges = ArrayList<PhonemizedWordRange>(words.size)
        for (idx in words.indices) {
            val start = wordStartPos[idx]
            val end = wordEndPos[idx]
            if (start >= 0 && end > start) {
                wordRanges.add(
                    PhonemizedWordRange(
                        word = words[idx],
                        phonemeStart = start,
                        phonemeEnd = end
                    )
                )
            }
        }

        return PhonemizedUtterance(
            tokenIds = ids.toLongArray(),
            stress = stress.toLongArray(),
            wordRanges = wordRanges,
            sentenceDisplayStart = sentenceDisplayStart,
            sentenceDisplayEnd = sentenceDisplayEnd
        )
    }

    private fun encodeStreamToTokens(
        stream: List<NormalizedToken>,
        ensureTerminalPunct: Boolean
    ): DirectPhonemizationResult {
        val written = stream.map { tok ->
            when (tok) {
                is NormalizedPunct -> tok.mark
                is NormalizedWord -> tok.raw.ifEmpty { tok.text.ifEmpty { "x" } }
            }
        }
        val symbols = ArrayList<String>(stream.size * 6 + 4)
        val ids = ArrayList<Long>(stream.size * 6 + 4)
        val stress = ArrayList<Long>(stream.size * 6 + 4)
        val unknown = ArrayList<String>()

        symbols.add("<bos>")
        ids.add(BOS_ID)
        stress.add(0L)

        val clauseWords = ArrayList<NormalizedWord>(16)
        val clausePlaces = ArrayList<Int>(16)

        fun flushClause() {
            if (clauseWords.isEmpty()) return
            val units = buildClauseUnits(clauseWords, clausePlaces, written)
            DizioneSentenceProcessor.stressClause(units)
            DizioneSentenceProcessor.joinClause(units)

            for (unit in units) {
                if (!unit.attach && isPhonemeOrUnk(ids.last())) {
                    symbols.add("<sp>")
                    ids.add(SP_ID)
                    stress.add(0L)
                }
                for (pu in unit.phones) {
                    val mappedSyms = DizioneSymbols.canonical(pu.phone)
                    if (mappedSyms == null) {
                        unknown.add(pu.phone)
                        symbols.add("<unk>")
                        ids.add(UNK_ID)
                        stress.add(0L)
                    } else {
                        for (i in mappedSyms.indices) {
                            val sym = mappedSyms[i]
                            val id = SYMBOL_TO_ID[sym]
                            if (id != null && sym in DizioneSymbols.PHONES) {
                                symbols.add(sym)
                                ids.add(id)
                                val assignedStress = if (sym in DizioneSymbols.VOWELS && i == 0) pu.stress.toLong() else 0L
                                stress.add(assignedStress)
                            } else {
                                unknown.add(sym)
                                symbols.add("<unk>")
                                ids.add(UNK_ID)
                                stress.add(0L)
                            }
                        }
                    }
                }
            }
            clauseWords.clear()
            clausePlaces.clear()
        }

        for (place in stream.indices) {
            when (val tok = stream[place]) {
                is NormalizedPunct -> {
                    flushClause()
                    val mark = tok.mark
                    val pid = if (mark.length == 1) PUNCT_CHAR_TO_ID[mark[0]] else null
                    if (pid != null && ids.last() != pid) {
                        symbols.add(mark)
                        ids.add(pid)
                        stress.add(0L)
                    }
                }
                is NormalizedWord -> {
                    clauseWords.add(tok)
                    clausePlaces.add(place)
                }
            }
        }
        flushClause()

        if (ensureTerminalPunct && ids.last() !in TERMINAL_PUNCT_IDS) {
            symbols.add(".")
            ids.add(PUNCT_PERIOD_ID)
            stress.add(0L)
        }
        symbols.add("<eos>")
        ids.add(EOS_ID)
        stress.add(0L)

        return DirectPhonemizationResult(
            symbols = symbols,
            tokenIds = ids.toLongArray(),
            stress = stress.toLongArray(),
            unknownSymbols = unknown
        )
    }

    private fun buildClauseUnits(
        words: List<NormalizedWord>,
        places: List<Int>,
        written: List<String>
    ): MutableList<ClauseUnit> {
        val units = ArrayList<ClauseUnit>(words.size)
        var index = 0
        while (index < words.size) {
            val token = words[index]
            if (token.phones != null) {
                units.add(
                    ClauseUnit(
                        word = token.text,
                        phones = token.phones,
                        kind = "p",
                        finalForm = null,
                        attach = token.attach,
                        source = "inline",
                        uiWordIndex = token.ownerWordIndex
                    )
                )
                index++
                continue
            }
            if (token.spell) {
                units.add(
                    ClauseUnit(
                        word = token.text,
                        phones = spellLetters(token.text),
                        kind = "p",
                        finalForm = null,
                        attach = token.attach,
                        source = "letters",
                        uiWordIndex = token.ownerWordIndex
                    )
                )
                index++
                continue
            }

            val phraseMatch = matchPhrase(words, index)
            if (phraseMatch != null) {
                val (size, entry) = phraseMatch
                if (entry.forms.size == 1) {
                    units.add(
                        ClauseUnit(
                            word = words.subList(index, index + size).joinToString(" ") { it.text },
                            phones = entry.forms[0],
                            kind = entry.stressClass.name.lowercase(Locale.US),
                            finalForm = entry.finalForm,
                            attach = token.attach,
                            source = "phrase",
                            uiWordIndex = token.ownerWordIndex,
                            spanUiWordIndices = words.subList(index, index + size).map { it.ownerWordIndex }
                        )
                    )
                } else {
                    val kindCode = entry.stressClass.name.lowercase(Locale.US)
                    for (pos in entry.forms.indices) {
                        val tok = words[index + pos]
                        units.add(
                            ClauseUnit(
                                word = tok.text,
                                phones = entry.forms[pos],
                                kind = kindCode,
                                finalForm = null,
                                attach = tok.attach && pos == 0,
                                source = "phrase",
                                uiWordIndex = tok.ownerWordIndex
                            )
                        )
                    }
                }
                index += size
                continue
            }

            val overridePhones = synchronized(wordCache) { overrides[token.text] }
            if (overridePhones != null) {
                units.add(
                    ClauseUnit(
                        word = token.text,
                        phones = overridePhones,
                        kind = "c",
                        finalForm = null,
                        attach = token.attach,
                        source = "override",
                        uiWordIndex = token.ownerWordIndex
                    )
                )
                index++
                continue
            }

            if (homographResolver.covers(token.text) && token.text !in DizioneTables.EXCEPTIONS) {
                val resolvedPhones = homographResolver.resolve(
                    word = token.text,
                    clauseWords = written,
                    wordIndex = places[index],
                    joinedHyphen = token.attach
                )
                if (resolvedPhones != null) {
                    units.add(
                        ClauseUnit(
                            word = token.text,
                            phones = resolvedPhones,
                            kind = "c",
                            finalForm = null,
                            attach = token.attach,
                            source = "homograph",
                            uiWordIndex = token.ownerWordIndex
                        )
                    )
                    index++
                    continue
                }
            }

            val fn = DizioneTables.FUNCTION_WORDS[token.text]
            if (fn != null) {
                units.add(
                    ClauseUnit(
                        word = token.text,
                        phones = fn.form,
                        kind = fn.stressClass.name.lowercase(Locale.US),
                        finalForm = fn.finalForm,
                        attach = token.attach,
                        source = "function",
                        uiWordIndex = token.ownerWordIndex
                    )
                )
                index++
                continue
            }

            val phones = lookupContentWord(token.text)
            units.add(
                ClauseUnit(
                    word = token.text,
                    phones = phones,
                    kind = "c",
                    finalForm = null,
                    attach = token.attach,
                    source = "word",
                    uiWordIndex = token.ownerWordIndex
                )
            )
            index++
        }
        return units
    }

    private fun matchPhrase(words: List<NormalizedWord>, index: Int): Pair<Int, PhraseEntry>? {
        val maxLen = minOf(MAX_PHRASE_WORDS, words.size - index)
        for (size in maxLen downTo 2) {
            val span = words.subList(index, index + size)
            if (span[0].phones != null || span[0].spell) continue
            if (span.drop(1).any { it.phones != null || it.spell || it.attach }) continue
            val hasOverride = synchronized(wordCache) { span.any { it.text in overrides } }
            if (hasOverride) continue
            val key = span.joinToString(" ") { it.text }
            val entry = DizioneTables.PHRASES[key]
            if (entry != null) return size to entry
        }
        return null
    }

    internal fun wordToPhonemes(rawWord: String): List<Pair<Long, Long>> {
        val direct = phonemizeDirect(rawWord)
        val result = ArrayList<Pair<Long, Long>>(direct.tokenIds.size)
        for (i in direct.tokenIds.indices) {
            val id = direct.tokenIds[i]
            if (id != BOS_ID && id != EOS_ID) {
                result.add(id to direct.stress[i])
            }
        }
        return result
    }

    private fun isKnownLexiconWord(word: String): Boolean {
        val lower = word.lowercase(Locale.US)
        if (synchronized(wordCache) { lower in overrides }) return true
        return lower in lexicon ||
            lower in DizioneTables.FUNCTION_WORDS ||
            lower in DizioneTables.EXCEPTIONS ||
            lower in DizioneTables.CORE_FALLBACK_WORDS ||
            lower in BUILTIN_WORDS
    }

    private fun lookupKnownBase(word: String): List<PhoneUnit>? {
        val lower = word.lowercase(Locale.US)
        synchronized(wordCache) { overrides[lower] }?.let { return it }
        DizioneTables.EXCEPTIONS[lower]?.let { return it }
        lexicon[lower]?.let { entry -> return DizioneSymbols.parseIpaPhones(entry) }
        DizioneTables.CORE_FALLBACK_WORDS[lower]?.let { return it }
        BUILTIN_WORDS[lower]?.let { entry -> return DizioneSymbols.parseIpaPhones(entry) }
        return null
    }

    private fun lookupOrdinaryBase(word: String): List<PhoneUnit>? {
        if (word.length < 3) return null
        val hasInflection = listOf("s", "es", "ed", "ing").any { ending ->
            val candidate = word + ending
            candidate in lexicon || candidate in BUILTIN_WORDS
        }
        return if (hasInflection) lookupKnownBase(word) else null
    }

    private fun lookupFromParts(word: String): List<PhoneUnit>? {
        if (word.endsWith("'s") && word.length > 3) {
            val base = lookupFromParts(word.dropLast(2))
            if (base != null) return DizioneMorphology.plural(base)
        }
        val leighMatch = LEIGH_REGEX.find(word)
        if (leighMatch != null) {
            return lookupContentWord(LEIGH_REGEX.replace(word, "ley"))
        }
        for (tail in VIRUS_TAILS) {
            if (word.endsWith(tail) && word.length - tail.length > 2) {
                val second = lookupKnownBase(tail) ?: continue
                val first = lookupContentWord(word.dropLast(tail.length))
                return DizioneSentenceProcessor.promote(
                    DizioneSymbols.settleStress(DizioneMorphology.compound(first, second))
                )
            }
        }
        return null
    }

    private fun lookupContentWord(word: String): List<PhoneUnit> {
        val lower = word.lowercase(Locale.US)
        wordCache[lower]?.let { return it }

        var phones = lookupKnownBase(lower)
        if (phones == null) {
            phones = DizioneMorphology.derive(lower, ::lookupKnownBase, ::lookupOrdinaryBase)
            if (phones != null) {
                phones = DizioneSymbols.settleStress(phones)
            }
        }
        if (phones == null) {
            phones = lookupFromParts(lower)
        }
        if (phones == null && lower.endsWith("'s") && lower.length > 3) {
            phones = DizioneMorphology.plural(guessPronunciation(lower.dropLast(2)))
        }
        if (phones == null) {
            phones = guessPronunciation(lower)
        }
        wordCache[lower] = phones
        return phones
    }

    private fun guessPronunciation(word: String): List<PhoneUnit> {
        val cleaned = word.trim()
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= 2 && !cleaned.any { it.isVowelLetter() }) {
            return spellLetters(cleaned)
        }
        val predicted = EnglishG2pFallback.phonemize(cleaned)
        if (predicted.isEmpty()) return spellLetters(cleaned)
        return DizioneSentenceProcessor.promote(DizioneSymbols.settleStress(predicted))
    }

    private fun spellLetters(letters: String): List<PhoneUnit> {
        val lower = letters.lowercase(Locale.US)
        val possessive = lower.endsWith("'s")
        val stem = if (possessive) lower.dropLast(2) else lower
        val names = stem.mapNotNull { DizioneTables.LETTERS[it] }
        val out = ArrayList<PhoneUnit>(names.size * 2 + 2)
        for (idx in names.indices) {
            val namePhones = names[idx]
            for (pu in namePhones) {
                val adjStress = if (pu.stress != 0 && idx < names.lastIndex) 2 else pu.stress
                out.add(PhoneUnit(pu.phone, adjStress))
            }
        }
        return if (possessive && out.isNotEmpty()) DizioneMorphology.plural(out) else out
    }

    private fun parseOverridePronunciation(word: String, pronunciation: String): List<PhoneUnit> {
        val parts = pronunciation.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()
        return try {
            if (DizioneArpabet.isArpabet(parts)) {
                DizioneArpabet.convert(word, parts)
            } else {
                DizioneSymbols.parseIpaPhones(pronunciation)
            }
        } catch (_: Throwable) {
            DizioneSymbols.parseIpaPhones(pronunciation)
        }
    }

    companion object {
        const val MAX_MODEL_TOKENS = 512
        const val SAFE_UTTERANCE_TOKEN_LIMIT = 500
        const val HOP_SAMPLES = 256L
        const val SAMPLE_RATE = 24_000
        private const val WORD_CACHE_LIMIT = 4096
        private val MAX_PHRASE_WORDS by lazy {
            DizioneTables.PHRASES.keys.maxOfOrNull { it.count { c -> c == ' ' } + 1 } ?: 3
        }

        const val PAD_ID = 0L
        const val BOS_ID = 1L
        const val EOS_ID = 2L
        const val SP_ID = 3L
        const val UNK_ID = 4L

        const val PUNCT_COMMA_ID = 5L
        const val PUNCT_PERIOD_ID = 6L

        private val TERMINAL_PUNCT_IDS = setOf(6L, 7L, 8L, 16L)
        private val LEIGH_REGEX = Regex("""(?<=[a-z]{2})leigh(?=s?$)""")
        private val VIRUS_TAILS = listOf("viruses", "virus")
        private val WHITESPACE_REGEX = Regex("""\s+""")

        // Exact vocab table verified from https://huggingface.co/n4ze3m/tiny-voca/raw/main/config.json (v4, 76 symbols)
        val VOCAB_SYMBOLS: List<String> = DizioneSymbols.VOCAB_SYMBOLS
        val SYMBOL_TO_ID: Map<String, Long> = DizioneSymbols.SYMBOL_TO_ID
        private val PUNCT_CHAR_TO_ID: Map<Char, Long> = DizioneSymbols.PUNCT_CHAR_TO_ID

        private fun isPhonemeOrUnk(id: Long): Boolean = id == UNK_ID || id >= 17L

        private fun Char.isVowelLetter(): Boolean = this in "aeiouyAEIOUY"

        // Minimal offline words guaranteed even when external lexicon file has not been downloaded yet.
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
            "for" to "f ɔːɹ",
            "alpha" to "ˈæ l f ə",
            "beta" to "b ˈeɪ t ə",
            "gamma" to "ɡ ˈæ m ə",
            "today" to "t ə d ˈeɪ",
            "save" to "s ˈeɪ v",
            "or" to "ɔːɹ",
            "next" to "n ˈɛ k s t",
            "sentence" to "s ˈɛ n t ə n s",
            "dollar" to "d ˈɑː l ɚ",
            "dollars" to "d ˈɑː l ɚ z",
            "cent" to "s ˈɛ n t",
            "cents" to "s ˈɛ n t s",
            "kilohertz" to "k ˈɪ l ə h ɜː t s"
        )

        fun validateAndLoadLexiconFile(file: File): Pair<Map<String, String>, LexiconLoadReport> {
            if (!file.isFile) {
                return emptyMap<String, String>() to LexiconLoadReport(
                    entryCount = 0,
                    invalidLines = 0,
                    isValid = false,
                    errorReason = "Lexicon file missing"
                )
            }
            val size = file.length()
            if (size <= 0L) {
                return emptyMap<String, String>() to LexiconLoadReport(
                    entryCount = 0,
                    invalidLines = 0,
                    isValid = false,
                    errorReason = "Lexicon file is empty",
                    sourceBytes = 0L
                )
            }

            val map = HashMap<String, String>(131_072)
            var invalidLines = 0
            var inspectedLines = 0
            var headerError: String? = null

            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (rawLine in lines) {
                    val line = rawLine.trimEnd('\r')
                    if (line.isBlank()) continue
                    if (inspectedLines < 5) {
                        val lowerTrimmed = line.trimStart().lowercase(Locale.US)
                        if (lowerTrimmed.startsWith("<!doctype") ||
                            lowerTrimmed.startsWith("<html") ||
                            lowerTrimmed.startsWith("<?xml") ||
                            lowerTrimmed.startsWith("{")
                        ) {
                            headerError = "Corrupted lexicon payload (HTML/JSON error page instead of TSV)"
                            break
                        }
                    }
                    inspectedLines++
                    val tab = line.indexOf('\t')
                    if (tab <= 0 || tab + 1 >= line.length) {
                        invalidLines++
                        continue
                    }
                    val word = line.substring(0, tab).trim()
                    val pron = line.substring(tab + 1).trim()
                    if (word.isEmpty() || pron.isEmpty()) {
                        invalidLines++
                        continue
                    }
                    map[word] = pron
                }
            }

            if (headerError != null) {
                return emptyMap<String, String>() to LexiconLoadReport(
                    entryCount = 0,
                    invalidLines = invalidLines,
                    isValid = false,
                    errorReason = headerError,
                    sourceBytes = size
                )
            }

            val valid = map.isNotEmpty() && invalidLines <= map.size
            val reason = when {
                map.isEmpty() -> "No valid TSV entries parsed from lexicon"
                invalidLines > map.size -> "Corrupted lexicon TSV ($invalidLines invalid vs ${map.size} valid lines)"
                else -> null
            }
            return (if (valid) map else emptyMap()) to LexiconLoadReport(
                entryCount = map.size,
                invalidLines = invalidLines,
                isValid = valid,
                errorReason = reason,
                sourceBytes = size
            )
        }

        fun loadLexiconFile(file: File): Map<String, String> = validateAndLoadLexiconFile(file).first

        fun parseOverridesText(text: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (rawLine in text.lineSequence()) {
                val stripped = rawLine.substringBefore('#').trim()
                if (stripped.isEmpty()) continue
                val sepIdx = when {
                    '=' in stripped -> stripped.indexOf('=')
                    '\t' in stripped -> stripped.indexOf('\t')
                    else -> -1
                }
                if (sepIdx <= 0 || sepIdx + 1 >= stripped.length) continue
                val key = stripped.substring(0, sepIdx).trim().lowercase(Locale.US)
                val valStr = stripped.substring(sepIdx + 1).trim()
                if (key.isNotEmpty() && valStr.isNotEmpty()) {
                    out[key] = valStr
                }
            }
            return out
        }

        fun loadOverridesFile(file: File): Map<String, String> {
            if (!file.isFile || file.length() <= 0L) return emptyMap()
            return runCatching {
                parseOverridesText(file.readText(Charsets.UTF_8))
            }.getOrDefault(emptyMap())
        }
    }
}
