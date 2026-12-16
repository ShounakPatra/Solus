package com.shounak.localmeshai.ai.tts

import org.json.JSONObject
import java.io.File
import java.util.Locale

internal data class ClauseUnit(
    val word: String,
    var phones: List<PhoneUnit>,
    val kind: String = "c",
    val finalForm: List<PhoneUnit>? = null,
    val attach: Boolean = false,
    val source: String = "",
    val uiWordIndex: Int = -1,
    val spanUiWordIndices: List<Int> = emptyList()
) {
    val lastWord: String
        get() {
            val idx = word.lastIndexOf(' ')
            return if (idx >= 0) word.substring(idx + 1) else word
        }

    val firstWord: String
        get() {
            val idx = word.indexOf(' ')
            return if (idx >= 0) word.substring(0, idx) else word
        }
}

/**
 * Port of Dizione v4 `morphology.js`: voicing-conditioned plurals/possessives/past tense,
 * phonological stem joining (rhotic linking, intervocalic t-flapping, nasal assimilation),
 * prefixes, derivational suffixes, British->US stems, and compound word decomposition.
 */
internal object DizioneMorphology {
    private val SHORT_STEM = Regex("""(?:^|[^aeiou])[aeiou](?:[bcdfgklmnprstvz]|th)$""")
    private val SPLIT = mapOf(
        "ɑːɹ" to "ɑː", "ɔːɹ" to "ɔː", "oːɹ" to "oː",
        "ɪɹ" to "ɪ", "ɛɹ" to "ɛ"
    )
    private val RHOTIC = setOf("ɚ", "ɜː", "aɪɚ", "ʊɹ")
    private val CONSONANT_LETTERS = setOf('b', 'c', 'd', 'f', 'g', 'h', 'j', 'k', 'l', 'm', 'n', 'p', 'q', 'r', 's', 't', 'v', 'w', 'x', 'z')
    private val VOWELS = DizioneSymbols.VOWELS

    private fun p(vararg phones: String): List<PhoneUnit> = phones.map { PhoneUnit(it, 0) }

    private val ENDINGS: List<Pair<String, List<PhoneUnit>>> = listOf(
        "fully" to p("f", "əl", "i"),
        "lessly" to p("l", "ə", "s", "l", "i"),
        "ness" to p("n", "ə", "s"),
        "less" to p("l", "ə", "s"),
        "ments" to p("m", "ə", "n", "t", "s"),
        "ment" to p("m", "ə", "n", "t"),
        "ful" to p("f", "əl"),
        "ship" to listOf(PhoneUnit("ʃ", 0), PhoneUnit("ɪ", 2), PhoneUnit("p", 0)),
        "hood" to listOf(PhoneUnit("h", 0), PhoneUnit("ʊ", 2), PhoneUnit("d", 0)),
        "like" to listOf(PhoneUnit("l", 0), PhoneUnit("aɪ", 2), PhoneUnit("k", 0)),
        "dom" to p("d", "ə", "m"),
        "ish" to p("ɪ", "ʃ"),
        "able" to p("ə", "b", "əl"),
        "ism" to p("ɪ", "z", "ə", "m"),
        "ist" to p("ɪ", "s", "t"),
        "wards" to p("w", "ɚ", "d", "z"),
        "ward" to p("w", "ɚ", "d"),
        "age" to p("ɪ", "dʒ"),
        "ers" to p("ɚ", "z"),
        "er" to p("ɚ"),
        "est" to p("ɪ", "s", "t"),
        "y" to p("i")
    )

    private val PREFIXES: List<Triple<String, List<PhoneUnit>, List<PhoneUnit>>> = run {
        val under = listOf(PhoneUnit("ʌ", 2), PhoneUnit("n", 0), PhoneUnit("d", 0), PhoneUnit("ɚ", 0))
        val over = listOf(PhoneUnit("oʊ", 2), PhoneUnit("v", 0), PhoneUnit("ɚ", 0))
        val anti = listOf(PhoneUnit("æ", 2), PhoneUnit("n", 0), PhoneUnit("t", 0), PhoneUnit("i", 0))
        val semi = listOf(PhoneUnit("s", 0), PhoneUnit("ɛ", 2), PhoneUnit("m", 0), PhoneUnit("i", 0))
        val non = listOf(PhoneUnit("n", 0), PhoneUnit("ɑː", 2), PhoneUnit("n", 0))
        val out = listOf(PhoneUnit("aʊ", 2), PhoneUnit("t", 0))
        val pre = listOf(PhoneUnit("p", 0), PhoneUnit("ɹ", 0), PhoneUnit("iː", 2))
        listOf(
            Triple("under", under, under),
            Triple("over", over, over),
            Triple("anti", anti, anti),
            Triple("semi", semi, semi),
            Triple("non", non, non),
            Triple("out", out, out),
            Triple("dis", p("d", "ɪ", "s"), listOf(PhoneUnit("d", 0), PhoneUnit("ɪ", 2), PhoneUnit("s", 0))),
            Triple("mis", p("m", "ɪ", "s"), listOf(PhoneUnit("m", 0), PhoneUnit("ɪ", 2), PhoneUnit("s", 0))),
            Triple("un", p("ʌ", "n"), listOf(PhoneUnit("ʌ", 2), PhoneUnit("n", 0))),
            Triple("in", p("ɪ", "n"), listOf(PhoneUnit("ɪ", 2), PhoneUnit("n", 0))),
            Triple("re", p("ɹ", "ᵻ"), listOf(PhoneUnit("ɹ", 0), PhoneUnit("iː", 2))),
            Triple("pre", pre, pre)
        )
    }

    private val BRITISH: List<Pair<String, String>> = listOf(
        "isation" to "ization", "ising" to "izing", "ised" to "ized", "ises" to "izes", "ise" to "ize", "yse" to "yze",
        "our" to "or", "ourable" to "orable", "ours" to "ors", "oured" to "ored", "ouring" to "oring",
        "tre" to "ter", "tres" to "ters", "bre" to "ber", "ence" to "ense", "ogue" to "og", "mme" to "m",
        "lled" to "led", "lling" to "ling", "ller" to "ler", "oul" to "ol", "ae" to "e", "enqui" to "inqui"
    )

    fun join(stemPhones: List<PhoneUnit>, ending: List<PhoneUnit>): List<PhoneUnit> {
        if (stemPhones.isEmpty() || ending.isEmpty()) return stemPhones + ending
        val stem = stemPhones.toMutableList()
        val (last, stress) = stem.last()
        val (first, firstStress) = ending.first()
        if (first in VOWELS) {
            val splitBase = SPLIT[last]
            when {
                splitBase != null -> {
                    stem[stem.lastIndex] = PhoneUnit(splitBase, stress)
                    stem.add(PhoneUnit("ɹ", 0))
                }
                last in RHOTIC -> {
                    stem.add(PhoneUnit("ɹ", 0))
                }
                last == "t" && stem.size > 1 &&
                    (stem[stem.size - 2].phone in VOWELS || stem[stem.size - 2].phone == "ɹ") &&
                    firstStress == 0 && !(first == "ə" && ending.size > 1 && ending[1].phone == "n") -> {
                    stem[stem.lastIndex] = PhoneUnit("ɾ", 0)
                }
                last == "i" -> {
                    stem[stem.lastIndex] = PhoneUnit(if (first != "ɪ") "ɪ" else "i", stress)
                }
            }
        } else if (last == "i" && (first == "n" || first == "l" || first == "f" || first == "m")) {
            stem[stem.lastIndex] = PhoneUnit("ɪ", stress)
        } else if (last == "n" && (first == "k" || first == "ɡ")) {
            stem[stem.lastIndex] = PhoneUnit("ŋ", 0)
        }
        stem.addAll(ending)
        return stem
    }

    fun plural(stem: List<PhoneUnit>): List<PhoneUnit> {
        if (stem.isEmpty()) return emptyList()
        val last = stem.last().phone
        val ending = when {
            last in DizioneSymbols.SIBILANTS -> p("ᵻ", "z")
            last in DizioneSymbols.VOICELESS -> p("s")
            else -> p("z")
        }
        return join(stem, ending)
    }

    fun past(stem: List<PhoneUnit>): List<PhoneUnit> {
        if (stem.isEmpty()) return emptyList()
        val last = stem.last().phone
        val ending = when {
            last == "t" || last == "d" || last == "ɾ" -> p("ᵻ", "d")
            last in DizioneSymbols.VOICELESS || last == "s" || last == "ʃ" || last == "tʃ" -> p("t")
            else -> p("d")
        }
        return join(stem, ending)
    }

    fun adverb(stem: List<PhoneUnit>): List<PhoneUnit> {
        if (stem.isEmpty()) return emptyList()
        val last = stem.last().phone
        return join(stem, if (last == "əl" || last == "l") p("i") else p("l", "i"))
    }

    fun compound(first: List<PhoneUnit>, second: List<PhoneUnit>): List<PhoneUnit> {
        val sec = second.map { u -> if (u.stress == 1) u.copy(stress = 2) else u }
        return join(first, sec)
    }

    private fun stems(body: String): List<String> {
        val out = ArrayList<String>(4)
        out.add(body)
        if (body.length > 2 && body[body.length - 1] == body[body.length - 2] && body.last() in CONSONANT_LETTERS) {
            out.add(body.dropLast(1))
        }
        if (body.isNotEmpty() && (body.last() in CONSONANT_LETTERS || body.last() == 'u')) {
            val withE = body + "e"
            if (SHORT_STEM.containsMatchIn(body)) out.add(0, withE) else out.add(withE)
        }
        if (body.endsWith("i") && body.length > 2) {
            out.add(body.dropLast(1) + "y")
        }
        return out
    }

    fun derive(
        word: String,
        lookup: (String) -> List<PhoneUnit>?,
        partLookup: ((String) -> List<PhoneUnit>?)? = null,
        depth: Int = 0
    ): List<PhoneUnit>? {
        val partFn = partLookup ?: lookup
        fun stem(spelling: String): List<PhoneUnit>? {
            if (spelling.length < 2) return null
            lookup(spelling)?.takeIf { it.isNotEmpty() }?.let { return it }
            return if (depth < 2) derive(spelling, lookup, partFn, depth + 1) else null
        }

        fun firstMatch(candidates: List<String>, build: (List<PhoneUnit>) -> List<PhoneUnit>?): List<PhoneUnit>? {
            for (spelling in candidates) {
                val found = stem(spelling)
                if (found != null && found.isNotEmpty()) {
                    val built = build(found)
                    if (built != null && built.isNotEmpty()) return built
                }
            }
            return null
        }

        val size = word.length
        if (word.endsWith("'s") && size > 2) {
            return firstMatch(listOf(word.dropLast(2)), ::plural)
        }
        if (word.endsWith("s'") && size > 2) {
            return firstMatch(listOf(word.dropLast(1))) { it }
        }
        if (word.endsWith("ies") && size > 4) {
            firstMatch(listOf(word.dropLast(3) + "y"), ::plural)?.let { return it }
        }
        if (word.endsWith("ves") && size > 4) {
            val base = word.dropLast(3)
            firstMatch(listOf(base + "f", base + "fe")) { f ->
                if (f.lastOrNull()?.phone == "f") {
                    join(f.dropLast(1) + PhoneUnit("v", 0), p("z"))
                } else {
                    null
                }
            }?.let { return it }
        }
        if (word.endsWith("es") && size > 3 && word[size - 3] in "sxzh") {
            firstMatch(listOf(word.dropLast(2)), ::plural)?.let { return it }
        }
        if (word.endsWith("s") && size > 3 && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            firstMatch(listOf(word.dropLast(1)), ::plural)?.let { return it }
        }
        if (word.endsWith("ied") && size > 4) {
            firstMatch(listOf(word.dropLast(3) + "y"), ::past)?.let { return it }
        }
        if (word.endsWith("ed") && size > 3) {
            firstMatch(stems(word.dropLast(2)), ::past)?.let { return it }
        }
        if (word.endsWith("ing") && size > 4) {
            firstMatch(stems(word.dropLast(3))) { join(it, p("ɪ", "ŋ")) }?.let { return it }
        }
        if (word.endsWith("ily") && size > 4) {
            firstMatch(listOf(word.dropLast(3) + "y"), ::adverb)?.let { return it }
        }
        if (word.endsWith("ly") && size > 3) {
            val candidates = if (word.endsWith("bly") || word.endsWith("ply")) {
                listOf(word.dropLast(2), word.dropLast(2) + "le", word.dropLast(1) + "e")
            } else {
                listOf(word.dropLast(2))
            }
            firstMatch(candidates, ::adverb)?.let { return it }
        }

        for ((spelling, phones) in ENDINGS) {
            if (!word.endsWith(spelling) || size - spelling.length <= 2) continue
            val body = word.dropLast(spelling.length)
            if (spelling == "y" && body.last() !in CONSONANT_LETTERS) continue
            val candidates = when {
                phones.first().phone in VOWELS -> stems(body)
                body.endsWith("i") -> listOf(body.dropLast(1) + "y", body)
                else -> listOf(body)
            }
            firstMatch(candidates) { join(it, phones) }?.let { return it }
        }

        for ((prefix, plain, stressed) in PREFIXES) {
            if (!word.startsWith(prefix) || size - prefix.length <= 2) continue
            val rest = stem(word.substring(prefix.length)) ?: continue
            val hasInitialPrimary = rest.firstOrNull { it.phone in VOWELS }?.stress == 1
            return join(if (hasInitialPrimary) plain else stressed, rest)
        }

        for ((old, fresh) in BRITISH) {
            if (word.contains(old)) {
                stem(word.replaceFirst(old, fresh))?.let { return it }
            }
        }

        if (depth == 0) {
            var bestScore = -1
            var bestLeft: List<PhoneUnit>? = null
            var bestRight: List<PhoneUnit>? = null
            for (cut in 4 until size - 3) {
                val left = partFn(word.substring(0, cut))?.takeIf { it.isNotEmpty() } ?: continue
                val right = partFn(word.substring(cut))?.takeIf { it.isNotEmpty() } ?: continue
                val score = minOf(cut, size - cut)
                if (score > bestScore) {
                    bestScore = score
                    bestLeft = left
                    bestRight = right
                }
            }
            if (bestLeft != null && bestRight != null) {
                return compound(bestLeft, bestRight)
            }
        }
        return null
    }
}

/**
 * Port of Dizione v4 `sentence.js`: clause-level function word reduction, final promotion,
 * primary stress guarantee, vowel-initial liaison (`the` / `to` / rhotic linking / flapping),
 * and attachment grouping.
 */
internal object DizioneSentenceProcessor {
    private val SPLIT = mapOf(
        "ɑːɹ" to "ɑː", "ɔːɹ" to "ɔː", "oːɹ" to "oː",
        "ɪɹ" to "ɪ", "ɛɹ" to "ɛ", "ʊɹ" to "ʊ"
    )
    private val RHOTIC = setOf("ɚ", "ɜː", "aɪɚ")
    private val NO_LINK_BEFORE = setOf("and", "or", "if")
    private val FLAP_BEFORE_VOWEL = setOf("it", "at")
    private val VOWELS = DizioneSymbols.VOWELS

    fun unstress(phones: List<PhoneUnit>): List<PhoneUnit> =
        phones.map { if (it.stress != 0) it.copy(stress = 0) else it }

    fun promote(phones: List<PhoneUnit>): List<PhoneUnit> {
        if (phones.any { it.stress == 1 }) return phones
        val secIdx = phones.indexOfLast { it.stress == 2 }
        val target = if (secIdx >= 0) secIdx else phones.indexOfFirst { it.phone in VOWELS }
        if (target < 0) return phones
        return phones.mapIndexed { idx, p -> if (idx == target) p.copy(stress = 1) else p }
    }

    fun stressClause(units: List<ClauseUnit>) {
        if (units.isEmpty()) return
        var primaryFollows = false
        for (i in units.indices.reversed()) {
            val unit = units[i]
            val isLast = i == units.lastIndex
            val promoted: () -> List<PhoneUnit> = { unit.finalForm ?: promote(unit.phones) }
            val nextPhones = when (unit.kind) {
                "u" -> unstress(unit.phones)
                "uf" -> if (isLast) promoted() else unstress(unit.phones)
                "ur" -> if (primaryFollows) unstress(unit.phones) else promoted()
                "s" -> if (primaryFollows) unit.phones else promoted()
                "si" -> if (!primaryFollows) promoted() else if (i == 0) unit.phones else unstress(unit.phones)
                "pf" -> if (isLast) promoted() else unit.phones
                else -> unit.phones
            }
            unit.phones = nextPhones
            if (nextPhones.any { it.stress == 1 }) {
                primaryFollows = true
            }
        }
        val anyStress = units.any { u -> u.phones.any { it.stress != 0 } }
        if (!anyStress) {
            for (u in units.asReversed()) {
                if (u.phones.any { it.phone in VOWELS }) {
                    u.phones = promote(u.phones)
                    break
                }
            }
        }
    }

    fun joinClause(units: List<ClauseUnit>) {
        for (i in 0 until units.lastIndex) {
            val unit = units[i]
            val following = units[i + 1]
            if (unit.phones.isEmpty() || following.phones.isEmpty()) continue
            if (following.phones.first().phone !in VOWELS) continue
            val last = unit.phones.last()
            val head = unit.phones.dropLast(1)
            when {
                unit.lastWord == "the" && last.phone == "ə" -> {
                    unit.phones = head + PhoneUnit("ɪ", last.stress)
                }
                unit.lastWord == "to" && last.phone == "ə" -> {
                    unit.phones = head + PhoneUnit("ʊ", last.stress)
                }
                following.firstWord in NO_LINK_BEFORE -> Unit
                SPLIT[last.phone] != null -> {
                    unit.phones = head + PhoneUnit(SPLIT.getValue(last.phone), last.stress) + PhoneUnit("ɹ", 0)
                }
                last.phone in RHOTIC -> {
                    unit.phones = unit.phones + PhoneUnit("ɹ", 0)
                }
                last.phone == "t" && unit.word in FLAP_BEFORE_VOWEL &&
                    unit.phones.size > 1 && unit.phones[unit.phones.size - 2].phone in VOWELS -> {
                    unit.phones = head + PhoneUnit("ɾ", 0)
                }
            }
        }
    }
}

/**
 * Context-aware homograph disambiguator using Dizione's curated grammar rules,
 * downloaded `homographs.json` linear perceptron weights (when present), and built-in fallback senses.
 */
internal class DizioneHomographResolver(
    private val jsonWords: Map<String, JsonHomographEntry> = emptyMap(),
    private val pooledBias: Double = 0.0,
    private val pooledWeights: Map<String, Double> = emptyMap(),
    private val pluralBases: Set<String> = emptySet()
) {
    internal data class JsonHomographSense(
        val id: String,
        val role: String,
        val phones: List<PhoneUnit>
    )

    internal data class JsonHomographEntry(
        val kind: String,
        val singleBias: Double,
        val singleWeights: Map<String, Double>,
        val multiBiases: List<Double>,
        val multiWeights: List<Map<String, Double>>,
        val senses: List<JsonHomographSense>
    )

    val hasModel: Boolean
        get() = jsonWords.isNotEmpty()

    private val rulesByWord: Map<String, List<HomographRule>> = DizioneTables.HOMOGRAPH_RULES.groupBy { it.word }

    fun covers(word: String): Boolean {
        val lower = word.lowercase(Locale.US)
        if (lower in jsonWords || lower in DizioneTables.BUILTIN_HOMOGRAPHS) return true
        if (lower.endsWith("s") && lower.length > 2) {
            val base = lower.dropLast(1)
            return base in pluralBases || base in DizioneTables.BUILTIN_HOMOGRAPHS
        }
        return false
    }

    fun resolve(
        word: String,
        clauseWords: List<String>,
        wordIndex: Int,
        joinedHyphen: Boolean = false
    ): List<PhoneUnit>? {
        val lower = word.lowercase(Locale.US)
        if (lower in jsonWords || lower in DizioneTables.BUILTIN_HOMOGRAPHS) {
            return chooseSense(lower, clauseWords, wordIndex, joinedHyphen)
        }
        if (lower.endsWith("s") && lower.length > 2) {
            val base = lower.dropLast(1)
            val baseEntry = jsonWords[base]
            val adjSense = baseEntry?.senses?.firstOrNull { it.role == "n" && it.id == "adj" }
            val chosen = if (adjSense != null) {
                baseEntry.senses.firstOrNull { it.role == "v" }?.phones
            } else if (baseEntry == null && DizioneTables.BUILTIN_HOMOGRAPHS[base]?.containsKey("adj") == true &&
                DizioneTables.BUILTIN_HOMOGRAPHS[base]?.containsKey("vrb") == true
            ) {
                DizioneTables.BUILTIN_HOMOGRAPHS[base]?.get("vrb")
            } else {
                chooseSense(base, clauseWords, wordIndex, joinedHyphen)
            }
            if (chosen != null) return DizioneMorphology.plural(chosen)
        }
        return null
    }

    private fun chooseSense(
        word: String,
        clauseWords: List<String>,
        index: Int,
        joinedHyphen: Boolean
    ): List<PhoneUnit>? {
        val jsonEntry = jsonWords[word]
        val builtinEntry = DizioneTables.BUILTIN_HOMOGRAPHS[word]
        val availableIds: Set<String> = when {
            jsonEntry != null -> jsonEntry.senses.map { it.id }.toSet()
            builtinEntry != null -> builtinEntry.keys
            else -> return null
        }

        // 1. Evaluate Dizione grammar/context rules first
        for (rule in rulesByWord[word].orEmpty()) {
            if (rule.senseId !in availableIds) continue
            if (rule.conditions.all { cond -> conditionHolds(cond, clauseWords, index, joinedHyphen) }) {
                jsonEntry?.senses?.firstOrNull { it.id == rule.senseId }?.let { return it.phones }
                builtinEntry?.get(rule.senseId)?.let { return it }
            }
        }

        // 2. Evaluate trained linear feature classifier if homographs.json is loaded
        if (jsonEntry != null && jsonEntry.senses.isNotEmpty()) {
            val features = extractFeatures(clauseWords, index)
            val scores = if (jsonEntry.kind == "noun-verb") {
                val verbScore = pooledBias + weigh(pooledWeights, features.filter { it[0] == 't' || it == "first" || it == "cap" }) +
                    jsonEntry.singleBias + weigh(jsonEntry.singleWeights, features)
                jsonEntry.senses.map { if (it.role == "v") verbScore else -verbScore }
            } else {
                jsonEntry.multiBiases.indices.map { idx ->
                    jsonEntry.multiBiases[idx] + weigh(jsonEntry.multiWeights.getOrNull(idx).orEmpty(), features)
                }
            }
            val bestIdx = scores.indices.maxByOrNull { scores[it] } ?: 0
            return jsonEntry.senses.getOrNull(bestIdx)?.phones
        }

        // 3. Offline heuristic fallback on built-in homographs
        return builtinHeuristicSense(word, clauseWords, index)
            ?: builtinEntry?.values?.firstOrNull()
    }

    private fun builtinHeuristicSense(word: String, clauseWords: List<String>, index: Int): List<PhoneUnit>? {
        val map = DizioneTables.BUILTIN_HOMOGRAPHS[word] ?: return null
        if (word in NOUN_VERB_HOMOGRAPHS) {
            val isVerb = looksLikeVerb(clauseWords, index)
            return if (isVerb) {
                map["vrb"] ?: map["2"] ?: map.values.lastOrNull()
            } else {
                map["nou"] ?: map["adj-nou"] ?: map["adj"] ?: map["1"] ?: map.values.firstOrNull()
            }
        }
        return when (word) {
            "read" -> {
                val prev = leftNonAdv(clauseWords, index, SKIP_FOR_AUX)
                val nxt = clauseWords.getOrNull(index + 1)?.lowercase(Locale.US)
                val hasPastCue = (maxOf(0, index - 4)..minOf(clauseWords.lastIndex, index + 4))
                    .any { i -> clauseWords[i].lowercase(Locale.US) in READ_PAST_CUES }
                when {
                    prev in PAST_AUX || hasPastCue -> map["past"]
                    prev in THIRD_SINGULAR_SUBJ -> map["past"]
                    nxt in END_OF_CLAUSE_TOKENS && prev !in VERB_CUES -> map["past"]
                    else -> map["present"]
                }
            }
            "live" -> {
                val prev = leftNonAdv(clauseWords, index, SKIP_FOR_BEFORE)
                if (prev in MODAL_OR_SUBJ || prev == "to") map["vrb"] else map["adj"]
            }
            "wind" -> if (looksLikeVerb(clauseWords, index)) map["vrb"] else map["nou"]
            "does" -> {
                val prev = leftNonAdv(clauseWords, index, SKIP_FOR_BEFORE)
                if (prev in NUMBER_OR_DET) map["nou"] else map["vrb"]
            }
            else -> map.values.firstOrNull()
        }
    }

    private fun looksLikeVerb(tokens: List<String>, index: Int): Boolean {
        val prevAux = leftNonAdv(tokens, index, SKIP_FOR_AUX)
        if (prevAux in VERB_CUES) return true
        val prev = leftNonAdv(tokens, index, SKIP_FOR_BEFORE)
        if (prev in DET_OR_PREP) return false
        val next = tokens.getOrNull(index + 1)?.lowercase(Locale.US)
        if (next in DET_AFTER_VERB || next in PRONOUN_AFTER_VERB) return true
        return false
    }

    private fun conditionHolds(
        cond: HomographCondition,
        tokens: List<String>,
        index: Int,
        joinedHyphen: Boolean
    ): Boolean {
        return when (cond.type) {
            "first" -> index == 0
            "joined" -> joinedHyphen && index > 0 && tokens[index - 1].lowercase(Locale.US) in cond.words
            "aux" -> leftNonAdv(tokens, index, SKIP_FOR_AUX) in cond.words
            "before" -> leftNonAdv(tokens, index, SKIP_FOR_BEFORE) in cond.words
            "next" -> {
                val nxt = if (index + 1 < tokens.size) tokens[index + 1].lowercase(Locale.US) else "</s>"
                nxt in cond.words
            }
            else -> {
                val from = (index - 6).coerceAtLeast(0)
                val to = (index + 6).coerceAtMost(tokens.lastIndex)
                (from..to).any { i -> tokens[i].lowercase(Locale.US) in cond.words }
            }
        }
    }

    private fun leftNonAdv(tokens: List<String>, index: Int, skipTags: Set<String>): String {
        val stopAt = (index - 6).coerceAtLeast(-1)
        var pos = index - 1
        while (pos > stopAt) {
            val tok = tokens[pos]
            if (tag(tok) !in skipTags) {
                val lower = tok.lowercase(Locale.US)
                return when {
                    lower.endsWith("'ll") -> "will"
                    lower.endsWith("'ve") -> "have"
                    else -> lower
                }
            }
            pos--
        }
        return "<s>"
    }

    private fun tag(token: String): String {
        if (token == "<s>" || token == "</s>") return token
        if (token.isEmpty() || !token.first().isLetter()) {
            return if (token.any { it.isDigit() }) "NUM" else "PUNCT"
        }
        val lower = token.lowercase(Locale.US)
        POS_TAG[lower]?.let { return it }
        if (lower.endsWith("'s") && lower.length > 3) return "POS"
        if (lower.endsWith("ly") && lower.length > 3) return "LY"
        if (lower.endsWith("ing") && lower.length > 4) return "ING"
        if (lower.endsWith("ed") && lower.length > 3) return "ED"
        if (lower.endsWith("s") && !lower.endsWith("ss") && lower.length > 3) return "S"
        return if (token.first().isUpperCase()) "CAP" else "W"
    }

    private fun extractFeatures(tokens: List<String>, index: Int): List<String> {
        fun at(offset: Int): String {
            val pos = index + offset
            return when {
                pos in tokens.indices -> tokens[pos]
                offset < 0 -> "<s>"
                else -> "</s>"
            }
        }
        val p2 = at(-2)
        val p1 = at(-1)
        val n1 = at(1)
        val n2 = at(2)
        val tp2 = tag(p2)
        val tp1 = tag(p1)
        val tn1 = tag(n1)
        val tn2 = tag(n2)
        val out = ArrayList<String>(16)
        out.add("tp1=$tp1")
        out.add("tp2=$tp2")
        out.add("tn1=$tn1")
        out.add("tn2=$tn2")
        out.add("tp2p1=$tp2+$tp1")
        out.add("tp1n1=$tp1+$tn1")
        out.add("tn1n2=$tn1+$tn2")
        if (index == 0) out.add("first")
        else if (tokens[index].firstOrNull()?.isUpperCase() == true) out.add("cap")
        out.add("p1=${p1.lowercase(Locale.US)}")
        out.add("p2=${p2.lowercase(Locale.US)}")
        out.add("n1=${n1.lowercase(Locale.US)}")
        out.add("n2=${n2.lowercase(Locale.US)}")

        val target = tokens[index].lowercase(Locale.US)
        val from = (index - 6).coerceAtLeast(0)
        val to = (index + 6).coerceAtMost(tokens.lastIndex)
        val nearby = sortedSetOf<String>()
        for (i in from..to) {
            val tok = tokens[i]
            if (tok.isNotEmpty() && tok.first().isLetter()) {
                val lower = tok.lowercase(Locale.US)
                if (lower != target) nearby.add(lower)
            }
        }
        for (w in nearby) out.add("w=$w")
        return out
    }

    private fun weigh(weights: Map<String, Double>, features: List<String>): Double {
        if (weights.isEmpty()) return 0.0
        var sum = 0.0
        for (f in features) {
            weights[f]?.let { sum += it }
        }
        return sum
    }

    companion object {
        private val SKIP_FOR_BEFORE = setOf("ADV", "NEG", "LY")
        private val SKIP_FOR_AUX = SKIP_FOR_BEFORE + setOf("SUBJ", "OBJ", "DET", "POSS")
        private val NOUN_VERB_HOMOGRAPHS = setOf(
            "present", "record", "object", "project", "produce", "refuse",
            "use", "close", "desert", "permit", "conflict", "conduct", "contract"
        )
        private val PAST_AUX = setOf("have", "has", "had", "having", "haven't", "hasn't", "hadn't", "was", "were", "been", "being", "is", "are", "be", "am", "got")
        private val READ_PAST_CUES = setOf("yesterday", "ago", "earlier", "previously", "already", "once", "last", "recently", "finished")
        private val THIRD_SINGULAR_SUBJ = setOf("he", "she", "it")
        private val END_OF_CLAUSE_TOKENS = setOf(".", ",", "!", "?", ";", ":")
        private val MODAL_OR_SUBJ = setOf("i", "you", "we", "they", "who", "people", "to", "will", "would", "can", "could", "should", "may", "might", "must", "do", "does", "did")
        private val VERB_CUES = setOf("to", "will", "would", "can", "could", "should", "shall", "may", "might", "must", "do", "does", "did", "don't", "doesn't", "didn't", "let", "please", "have", "has", "had")
        private val DET_OR_PREP = setOf("a", "an", "the", "this", "that", "these", "those", "my", "your", "his", "her", "its", "our", "their", "in", "on", "of", "for", "with", "from", "at", "by", "new", "good", "old", "strong", "cold")
        private val DET_AFTER_VERB = setOf("the", "a", "an", "this", "that", "these", "those", "my", "your", "our", "their")
        private val PRONOUN_AFTER_VERB = setOf("it", "them", "him", "her", "us", "me", "up", "down", "out")
        private val NUMBER_OR_DET = setOf("the", "two", "three", "four", "five", "six", "seven", "eight", "ten", "many", "several", "wild", "female")

        private val POS_TAG: Map<String, String> = buildMap {
            put("to", "TO")
            for (w in "the a an this that these those every each no some any another such what which whose".split(' ')) put(w, "DET")
            for (w in "my your his her its our their".split(' ')) put(w, "POSS")
            for (w in "i you he she it we they who".split(' ')) put(w, "SUBJ")
            for (w in "me him us them".split(' ')) put(w, "OBJ")
            for (w in "will would shall should can could may might must 'll 'd won't can't cannot couldn't shouldn't wouldn't let's please".split(' ')) put(w, "MODAL")
            for (w in "do does did don't doesn't didn't".split(' ')) put(w, "DO")
            for (w in "am is are was were be been being isn't aren't wasn't weren't i'm you're we're they're he's she's it's that's there's".split(' ')) put(w, "BE")
            for (w in "have has had having haven't hasn't hadn't i've you've we've they've".split(' ')) put(w, "HAVE")
            put("not", "NEG"); put("never", "NEG")
            for (w in "of in on at by for from with into onto over under about after before between through during without within against among around across behind beside near upon toward towards as than like".split(' ')) put(w, "PREP")
            for (w in "and or but nor so yet if because although though while when where unless until since whether".split(' ')) put(w, "CONJ")
            for (w in "very too quite rather more most less least also just only even still always often sometimes usually again now then here there soon already almost".split(' ')) put(w, "ADV")
        }

        fun loadFromFile(file: File): DizioneHomographResolver {
            if (!file.isFile || file.length() <= 100L) return DizioneHomographResolver()
            return try {
                val root = JSONObject(file.readText(Charsets.UTF_8))
                val pluralObj = root.optJSONArray("plural_bases")
                val plurals = HashSet<String>(pluralObj?.length() ?: 0)
                if (pluralObj != null) {
                    for (i in 0 until pluralObj.length()) {
                        plurals.add(pluralObj.getString(i))
                    }
                }
                val pooledObj = root.optJSONObject("pooled")
                val pooledBias = pooledObj?.optDouble("bias", 0.0) ?: 0.0
                val pooledWObj = pooledObj?.optJSONObject("weights")
                val pooledWeights = HashMap<String, Double>(pooledWObj?.length() ?: 0)
                if (pooledWObj != null) {
                    val keys = pooledWObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        pooledWeights[k] = pooledWObj.getDouble(k)
                    }
                }
                val wordsObj = root.getJSONObject("words")
                val wordsMap = HashMap<String, JsonHomographEntry>(wordsObj.length())
                val wKeys = wordsObj.keys()
                while (wKeys.hasNext()) {
                    val wordKey = wKeys.next()
                    val entryObj = wordsObj.getJSONObject(wordKey)
                    val modelObj = entryObj.getJSONObject("model")
                    val kind = modelObj.getString("kind")
                    var singleBias = 0.0
                    var singleWeights = emptyMap<String, Double>()
                    var multiBiases = emptyList<Double>()
                    var multiWeights = emptyList<Map<String, Double>>()
                    if (kind == "noun-verb") {
                        singleBias = modelObj.optDouble("bias", 0.0)
                        val wObj = modelObj.optJSONObject("weights")
                        if (wObj != null) {
                            val m = HashMap<String, Double>(wObj.length())
                            val kIt = wObj.keys()
                            while (kIt.hasNext()) {
                                val fk = kIt.next()
                                m[fk] = wObj.getDouble(fk)
                            }
                            singleWeights = m
                        }
                    } else {
                        val bArr = modelObj.getJSONArray("bias")
                        multiBiases = List(bArr.length()) { bArr.getDouble(it) }
                        val wArr = modelObj.getJSONArray("weights")
                        multiWeights = List(wArr.length()) { idx ->
                            val wObj = wArr.getJSONObject(idx)
                            val m = HashMap<String, Double>(wObj.length())
                            val kIt = wObj.keys()
                            while (kIt.hasNext()) {
                                val fk = kIt.next()
                                m[fk] = wObj.getDouble(fk)
                            }
                            m
                        }
                    }
                    val sensesArr = entryObj.getJSONArray("senses")
                    val senses = List(sensesArr.length()) { sIdx ->
                        val sObj = sensesArr.getJSONObject(sIdx)
                        JsonHomographSense(
                            id = sObj.getString("id"),
                            role = sObj.optString("role", ""),
                            phones = DizioneSymbols.parseIpaPhones(sObj.getString("phones"))
                        )
                    }
                    wordsMap[wordKey] = JsonHomographEntry(
                        kind = kind,
                        singleBias = singleBias,
                        singleWeights = singleWeights,
                        multiBiases = multiBiases,
                        multiWeights = multiWeights,
                        senses = senses
                    )
                }
                DizioneHomographResolver(wordsMap, pooledBias, pooledWeights, plurals)
            } catch (_: Throwable) {
                DizioneHomographResolver()
            }
        }
    }
}

/**
 * Deterministic rule-based English G2P fallback for out-of-vocabulary words and proper names.
 * Handles silent letters (`kn`, `gn`, `wr`, `ps`, `-mb`, `igh`, `eigh`, `ough`, `augh`),
 * magic silent-e, vowel digraphs & r-colored vowels, soft/hard `c`/`g`, suffixes (`-tion`, `-sion`,
 * `-ture`, `-ous`, `-le`), voicing-conditioned `-s`/`-ed`, and multi-syllable stress placement.
 */
internal object EnglishG2pFallback {
    private val VOWELS = setOf('a', 'e', 'i', 'o', 'u', 'y')
    private val SOFT_E_CONSONANTS = setOf('b', 'c', 'd', 'f', 'g', 'k', 'l', 'm', 'n', 'p', 'r', 's', 't', 'v', 'z')
    private val UNSTRESSED_PREFIXES = listOf("trans", "super", "inter", "under", "over", "comp", "conf", "cons", "cont", "conv", "dis", "mis", "pre", "pro", "per", "sub", "un", "in", "im", "re", "de", "be", "ex", "en", "em", "ad", "ap", "at", "ob", "oc", "of", "op", "co")
    private val HARD_G_STEMS = setOf("get", "give", "gift", "girl", "gear", "geese", "gild", "girt", "begin", "finger", "anger", "linger", "hunger", "tiger", "target", "forget")

    fun phonemize(rawWord: String): List<PhoneUnit> {
        val word = rawWord.lowercase(Locale.US).filter { it in 'a'..'z' }
        if (word.isEmpty()) return emptyList()

        val units = ArrayList<PhoneUnit>(word.length + 2)
        val len = word.length
        var i = 0
        var vowelSyllableIndex = 0
        val stressPrefOffset = if (len > 5 && UNSTRESSED_PREFIXES.any { word.startsWith(it) && len - it.length >= 3 }) 1 else 0

        fun add(phone: String, isVowel: Boolean = false) {
            val s = if (isVowel) {
                val mark = if (vowelSyllableIndex == stressPrefOffset) 1 else 0
                vowelSyllableIndex++
                mark
            } else {
                0
            }
            units.add(PhoneUnit(phone, s))
        }

        fun hasMagicSilentE(vowelIdx: Int): Boolean {
            if (vowelIdx + 2 != len - 1) return false
            val c = word[vowelIdx + 1]
            return c in SOFT_E_CONSONANTS && word[len - 1] == 'e'
        }

        fun hasClusterMagicE(vowelIdx: Int): Boolean {
            if (vowelIdx + 3 != len - 1) return false
            val c1 = word[vowelIdx + 1]
            val c2 = word[vowelIdx + 2]
            return word[len - 1] == 'e' && c1 !in VOWELS && c2 in setOf('l', 'r')
        }

        fun isSoftG(idx: Int): Boolean {
            if (idx + 1 >= len || word[idx + 1] !in "eiy") return false
            if (HARD_G_STEMS.any { word.startsWith(it) }) return false
            if (idx > 0 && word[idx - 1] == 'g') return false
            return true
        }

        while (i < len) {
            val rem = len - i
            val s2 = if (rem >= 2) word.substring(i, i + 2) else ""
            val s3 = if (rem >= 3) word.substring(i, i + 3) else ""
            val s4 = if (rem >= 4) word.substring(i, i + 4) else ""
            val s5 = if (rem >= 5) word.substring(i, i + 5) else ""

            when {
                // Initial silent consonant clusters
                i == 0 && (s2 == "kn" || s2 == "gn" || s2 == "pn") -> { add("n"); i += 2 }
                i == 0 && s2 == "wr" -> { add("ɹ"); i += 2 }
                i == 0 && (s2 == "ps" || s2 == "sc" && rem >= 3 && word[2] in "eiy") -> { add("s"); i += 2 }
                i == 0 && s2 == "pt" -> { add("t"); i += 2 }
                i == 0 && s2 == "wh" -> { add("w"); i += 2 }

                // Multi-letter suffixes at end of word
                s5 == "tious" && i + 5 == len -> { add("ʃ"); add("ə", true); add("s"); i += 5 }
                s5 == "cious" && i + 5 == len -> { add("ʃ"); add("ə", true); add("s"); i += 5 }
                s4 == "tion" && i + 4 == len -> { add("ʃ"); add("ə", true); add("n"); i += 4 }
                s4 == "sion" && i + 4 == len -> {
                    val prevVowel = i > 0 && word[i - 1] in VOWELS
                    add(if (prevVowel) "ʒ" else "ʃ"); add("ə", true); add("n"); i += 4
                }
                s4 == "cian" && i + 4 == len -> { add("ʃ"); add("ə", true); add("n"); i += 4 }
                s4 == "ture" && i + 4 == len -> { add("tʃ"); add("ɚ", true); i += 4 }
                s4 == "sure" && i + 4 == len -> {
                    val prevVowel = i > 0 && word[i - 1] in VOWELS
                    add(if (prevVowel) "ʒ" else "ʃ"); add("ɚ", true); i += 4
                }
                s4 == "eigh" -> { add("eɪ", true); i += 4 }
                s4 == "augh" -> {
                    if (word.endsWith("laugh") || word.endsWith("laughs")) {
                        add("æ", true); add("f")
                    } else {
                        add("ɔː", true)
                    }
                    i += 4
                }
                s4 == "ough" -> {
                    when {
                        word.endsWith("through") -> add("uː", true)
                        word.endsWith("though") || word.endsWith("although") -> add("oʊ", true)
                        word.endsWith("tough") || word.endsWith("rough") || word.endsWith("enough") -> { add("ʌ", true); add("f") }
                        word.endsWith("cough") -> { add("ɔː", true); add("f") }
                        else -> add("ɔː", true)
                    }
                    i += 4
                }
                s3 == "igh" -> { add("aɪ", true); i += 3 }
                s3 == "dge" -> { add("dʒ"); i += 3 }
                s3 == "tch" -> { add("tʃ"); i += 3 }
                s3 == "ous" && i + 3 == len -> { add("ə", true); add("s"); i += 3 }
                s3 == "air" || s3 == "are" && i + 3 == len -> { add("ɛɹ", true); i += 3 }
                s3 == "ear" || s3 == "eer" -> { add("ɪɹ", true); i += 3 }
                s3 == "oor" || s3 == "oar" || s3 == "ore" && i + 3 == len -> { add("oːɹ", true); i += 3 }
                s3 == "our" -> {
                    if (i + 3 == len && len > 4) add("ɚ", true) else add("aʊ", true).also { add("ɚ", false) }
                    i += 3
                }
                s3 == "all" && (i + 3 == len || word[i + 3] !in VOWELS) -> { add("ɔː", true); add("l"); i += 3 }
                s3 == "ing" && i + 3 == len && len >= 5 -> { add("ɪ", true); add("ŋ"); i += 3 }
                s3 == "que" && i + 3 == len -> { add("k"); i += 3 }

                // Digraphs
                s2 == "mb" && i + 2 == len -> { add("m"); i += 2 }
                s2 == "bt" && i + 2 == len -> { add("t"); i += 2 }
                s2 == "mn" && i + 2 == len -> { add("m"); i += 2 }
                s2 == "gu" && rem >= 3 && word[i + 2] in "eiy" -> { add("ɡ"); i += 2 }
                s2 == "qu" -> { add("k"); add("w"); i += 2 }
                s2 == "ph" -> { add("f"); i += 2 }
                s2 == "sh" -> { add("ʃ"); i += 2 }
                s2 == "ch" -> { add("tʃ"); i += 2 }
                s2 == "th" -> {
                    val voiced = (i == 0 && word in setOf("the", "this", "that", "these", "those", "they", "them", "their", "there", "then", "than", "though")) ||
                        (i > 0 && i + 3 == len && word.endsWith("the"))
                    add(if (voiced) "ð" else "θ")
                    i += 2
                }
                s2 == "ng" -> { add("ŋ"); i += 2 }
                s2 == "ck" -> { add("k"); i += 2 }
                s2 == "wh" -> { add("w"); i += 2 }

                // Vowel teams & r-controlled vowels
                s2 == "ee" -> { add("iː", true); i += 2 }
                s2 == "ea" -> { add("iː", true); i += 2 }
                s2 == "oo" -> {
                    val shortFoot = word.endsWith("ook") || word.endsWith("ood") || word.endsWith("oot")
                    add(if (shortFoot) "ʊ" else "uː", true)
                    i += 2
                }
                s2 == "ai" || s2 == "ay" || s2 == "ey" || s2 == "ei" -> { add("eɪ", true); i += 2 }
                s2 == "oa" -> { add("oʊ", true); i += 2 }
                s2 == "ow" -> {
                    val dip = i == len - 2 && len > 4
                    add(if (dip) "oʊ" else "aʊ", true)
                    i += 2
                }
                s2 == "ou" -> { add("aʊ", true); i += 2 }
                s2 == "oi" || s2 == "oy" -> { add("ɔɪ", true); i += 2 }
                s2 == "au" || s2 == "aw" -> { add("ɔː", true); i += 2 }
                s2 == "ew" -> { add("uː", true); i += 2 }
                s2 == "ie" -> { add(if (i + 2 == len && len <= 4) "aɪ" else "iː", true); i += 2 }
                s2 == "ar" && !(rem >= 3 && word[i + 2] in VOWELS) -> { add("ɑːɹ", true); i += 2 }
                s2 == "or" && !(rem >= 3 && word[i + 2] in VOWELS) -> { add("ɔːɹ", true); i += 2 }
                (s2 == "er" || s2 == "ir" || s2 == "ur") && !(rem >= 3 && word[i + 2] in VOWELS) -> {
                    add(if (vowelSyllableIndex == stressPrefOffset) "ɜː" else "ɚ", true)
                    i += 2
                }
                // Trailing syllabic -le ("apple", "bottle", "little")
                s2 == "le" && i + 2 == len && i > 0 && word[i - 1] !in VOWELS -> {
                    add("əl", true)
                    i += 2
                }

                // Double identical consonants -> emit once
                rem >= 2 && word[i] == word[i + 1] && word[i] !in VOWELS -> {
                    emitSingleConsonant(word[i], i, word, len, isSoftG(i), ::add)
                    i += 2
                }

                // Silent trailing 'e'
                word[i] == 'e' && i == len - 1 && vowelSyllableIndex > 0 -> {
                    i++
                }

                // Regular single vowels (handling magic silent-e + open syllables)
                word[i] in VOWELS -> {
                    val longVowel = hasMagicSilentE(i) || hasClusterMagicE(i) || (i == len - 1 && word[i] != 'a')
                    when (word[i]) {
                        'a' -> add(if (longVowel) "eɪ" else if (i > 0 && word[i - 1] == 'w') "ɑː" else "æ", true)
                        'e' -> add(if (longVowel) "iː" else "ɛ", true)
                        'i' -> add(if (longVowel) "aɪ" else "ɪ", true)
                        'o' -> add(if (longVowel) "oʊ" else "ɑː", true)
                        'u' -> add(if (longVowel) "uː" else "ʌ", true)
                        'y' -> {
                            if (i == 0) {
                                add("j", false)
                            } else if (vowelSyllableIndex == 0 && len <= 4) {
                                add("aɪ", true)
                            } else {
                                add("i", true)
                            }
                        }
                    }
                    i++
                }

                // Regular single consonants
                else -> {
                    emitSingleConsonant(word[i], i, word, len, isSoftG(i), ::add)
                    i++
                }
            }
        }

        // Ensure at least one primary stress if any vowel was emitted
        if (units.any { it.phone in DizioneSymbols.VOWELS } && units.none { it.stress == 1 }) {
            val firstVowel = units.indexOfFirst { it.phone in DizioneSymbols.VOWELS }
            if (firstVowel >= 0) units[firstVowel] = units[firstVowel].copy(stress = 1)
        }
        return DizioneSymbols.settleStress(units)
    }

    private inline fun emitSingleConsonant(
        ch: Char,
        idx: Int,
        word: String,
        len: Int,
        softG: Boolean,
        add: (String, Boolean) -> Unit
    ) {
        when (ch) {
            'b' -> add("b", false)
            'c' -> add(if (idx + 1 < len && word[idx + 1] in "eiy") "s" else "k", false)
            'd' -> add("d", false)
            'f' -> add("f", false)
            'g' -> add(if (softG) "dʒ" else "ɡ", false)
            'h' -> add("h", false)
            'j' -> add("dʒ", false)
            'k' -> add("k", false)
            'l' -> add("l", false)
            'm' -> add("m", false)
            'n' -> {
                val velarNext = idx + 1 < len && (word[idx + 1] == 'k' || word[idx + 1] == 'c' || (word[idx + 1] == 'g' && idx + 2 < len))
                add(if (velarNext) "ŋ" else "n", false)
            }
            'p' -> add("p", false)
            'q' -> add("k", false)
            'r' -> add("ɹ", false)
            's' -> {
                val voicedIntervocalic = idx > 0 && idx + 1 < len && word[idx - 1] in VOWELS && word[idx + 1] in VOWELS
                add(if (voicedIntervocalic) "z" else "s", false)
            }
            't' -> add("t", false)
            'v' -> add("v", false)
            'w' -> add("w", false)
            'x' -> {
                val voicedGz = idx > 0 && idx + 1 < len && word[idx - 1] == 'e' && word[idx + 1] in VOWELS
                if (voicedGz) {
                    add("ɡ", false); add("z", false)
                } else {
                    add("k", false); add("s", false)
                }
            }
            'z' -> add("z", false)
        }
    }
}
