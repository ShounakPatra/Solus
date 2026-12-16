package com.shounak.localmeshai.ai.tts

import java.math.BigInteger
import java.text.Normalizer

internal sealed interface NormalizedToken {
    val ownerWordIndex: Int
}

internal data class NormalizedWord(
    val text: String,
    val attach: Boolean = false,
    val raw: String = "",
    val spell: Boolean = false,
    val phones: List<PhoneUnit>? = null,
    override val ownerWordIndex: Int = -1
) : NormalizedToken

internal data class NormalizedPunct(
    val mark: String,
    override val ownerWordIndex: Int = -1
) : NormalizedToken

/**
 * Port of upstream Dizione v4 (`normalize.js`) text normalizer with character-level ownership
 * tracking so expanded spoken tokens (`$12.50`, `2026`, `Dr.`, `24kHz`, `on-device`, etc.) stay
 * mapped to their exact UI [MappedSpokenWord] indices during playback highlighting.
 */
internal class DizioneNormalizer(
    private val isWord: (String) -> Boolean = { true }
) {
    private data class OwnedChunk(val text: String, val owner: Int)

    private class TrackedText(initialText: String, initialOwners: IntArray) {
        var text: String = initialText
            private set
        var owners: IntArray = initialOwners
            private set

        fun ownerForRange(start: Int, end: Int): Int {
            val s = start.coerceIn(0, owners.size)
            val e = end.coerceIn(s, owners.size)
            var found = -1
            for (i in s until e) {
                val o = owners[i]
                if (o >= 0) {
                    if (found < 0) found = o
                    else if (found != o) return found
                }
            }
            return found
        }

        fun ownerOfNamedGroup(match: MatchResult, name: String, fallback: Int): Int {
            val g = match.groups[name] ?: return fallback
            val o = ownerForRange(g.range.first, g.range.last + 1)
            return if (o >= 0) o else fallback
        }

        fun ownerOfGroup(match: MatchResult, groupIndex: Int, fallback: Int): Int {
            val g = match.groups[groupIndex] ?: return fallback
            val o = ownerForRange(g.range.first, g.range.last + 1)
            return if (o >= 0) o else fallback
        }

        fun replaceContent(newText: String, newOwners: IntArray) {
            text = newText
            owners = newOwners
        }

        fun replaceAll(regex: Regex, transform: (MatchResult, TrackedText) -> List<OwnedChunk>?) {
            var idx = 0
            var changed = false
            var sb: StringBuilder? = null
            var outOwners: IntArrayBuilder? = null
            var m = regex.find(text, 0)
            while (m != null) {
                val replacement = transform(m, this)
                if (replacement != null) {
                    if (!changed) {
                        changed = true
                        sb = StringBuilder(text.length + 32)
                        outOwners = IntArrayBuilder(text.length + 32)
                    }
                    if (m.range.first > idx) {
                        sb!!.append(text, idx, m.range.first)
                        outOwners!!.appendSlice(owners, idx, m.range.first)
                    }
                    for (chunk in replacement) {
                        if (chunk.text.isNotEmpty()) {
                            sb!!.append(chunk.text)
                            outOwners!!.appendRepeated(chunk.owner, chunk.text.length)
                        }
                    }
                    idx = m.range.last + 1
                }
                val nextStart = if (m.range.isEmpty()) m.range.first + 1 else m.range.last + 1
                if (nextStart > text.length) break
                m = regex.find(text, nextStart)
            }
            if (!changed) return
            if (idx < text.length) {
                sb!!.append(text, idx, text.length)
                outOwners!!.appendSlice(owners, idx, text.length)
            }
            text = sb!!.toString()
            owners = outOwners!!.toIntArray()
        }

        fun replaceSimple(regex: Regex, transform: (MatchResult, TrackedText) -> String?) {
            replaceAll(regex) { m, tt ->
                val out = transform(m, tt) ?: return@replaceAll null
                val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
                listOf(OwnedChunk(out, owner))
            }
        }

        fun replaceLiteral(old: String, fresh: String) {
            if (!text.contains(old)) return
            val sb = StringBuilder(text.length)
            val outOwners = IntArrayBuilder(text.length)
            var idx = 0
            while (true) {
                val pos = text.indexOf(old, idx)
                if (pos < 0) break
                if (pos > idx) {
                    sb.append(text, idx, pos)
                    outOwners.appendSlice(owners, idx, pos)
                }
                val owner = ownerForRange(pos, pos + old.length)
                sb.append(fresh)
                outOwners.appendRepeated(owner, fresh.length)
                idx = pos + old.length
            }
            if (idx < text.length) {
                sb.append(text, idx, text.length)
                outOwners.appendSlice(owners, idx, text.length)
            }
            text = sb.toString()
            owners = outOwners.toIntArray()
        }

        fun stripChar(ch: Char) {
            if (!text.contains(ch)) return
            val sb = StringBuilder(text.length)
            val outOwners = IntArrayBuilder(text.length)
            for (i in text.indices) {
                if (text[i] != ch) {
                    sb.append(text[i])
                    outOwners.add(owners[i])
                }
            }
            text = sb.toString()
            owners = outOwners.toIntArray()
        }

        fun replaceNamedLetters(places: Set<Int>) {
            if (places.isEmpty()) return
            val sb = StringBuilder(text.length + places.size * 3)
            val outOwners = IntArrayBuilder(text.length + places.size * 3)
            for (i in text.indices) {
                val ch = text[i]
                val owner = owners[i]
                if (places.contains(i)) {
                    val rep = "$SPELL${ch.uppercaseChar()}$END"
                    sb.append(rep)
                    outOwners.appendRepeated(owner, rep.length)
                } else {
                    sb.append(ch)
                    outOwners.add(owner)
                }
            }
            text = sb.toString()
            owners = outOwners.toIntArray()
        }
    }

    private class IntArrayBuilder(initialCapacity: Int) {
        private var data = IntArray(initialCapacity.coerceAtLeast(16))
        private var size = 0

        private fun ensureCapacity(extra: Int) {
            val needed = size + extra
            if (needed > data.size) {
                data = data.copyOf(maxOf(needed, data.size * 2))
            }
        }

        fun add(value: Int) {
            ensureCapacity(1)
            data[size++] = value
        }

        fun appendSlice(src: IntArray, start: Int, end: Int) {
            val count = end - start
            if (count <= 0) return
            ensureCapacity(count)
            System.arraycopy(src, start, data, size, count)
            size += count
        }

        fun appendRepeated(value: Int, count: Int) {
            if (count <= 0) return
            ensureCapacity(count)
            data.fill(value, size, size + count)
            size += count
        }

        fun toIntArray(): IntArray = data.copyOf(size)
    }

    private val inlineEntries = ArrayList<Pair<String, List<PhoneUnit>>>()
    private var dayFirst = false
    private var dated = false

    fun tokenize(text: String, charOwners: IntArray? = null): List<NormalizedToken> {
        if (text.isBlank()) return emptyList()
        val baseOwners = if (charOwners != null && charOwners.size == text.length) {
            charOwners.copyOf()
        } else {
            IntArray(text.length) { -1 }
        }
        val tracked = TrackedText(text, baseOwners)
        rewriteTracked(tracked)
        val processed = tracked.text
        val processedOwners = tracked.owners

        val runs = UPPER_RUN_REGEX.findAll(processed).map { it.value }.toList()
        val allCaps = runs.size >= 3 && runs.count { isAllUpper(it) } >= 0.6 * runs.size

        val out = ArrayList<NormalizedToken>(32)
        var attach = false
        var previous = ""
        var fresh = true
        val shortSounds = ArrayList<Int>()
        val replyIndices = ArrayList<Int>()

        for (m in TOKEN_SCAN_REGEX.findAll(processed)) {
            val spelled = m.groups[1]?.value
            val inlineMarker = m.groups[2]?.value
            var word = m.groups[3]?.value
            val number = m.groups[4]?.value
            val hyphen = m.groups[5]?.value
            val other = m.groups[6]?.value
            val matchStart = m.range.first
            val matchEnd = m.range.last + 1
            val beforeChar = if (matchStart > 0) processed[matchStart - 1] else ' '
            val tokenOwner = tracked.ownerForRange(matchStart, matchEnd)

            if (hyphen != null) {
                attach = out.isNotEmpty() &&
                    out.last() !is NormalizedPunct &&
                    !beforeChar.isWhitespace() &&
                    matchEnd < processed.length &&
                    processed[matchEnd].isLetterOrDigit()
                continue
            }

            val added: List<NormalizedWord>
            if (spelled != null) {
                added = listOf(
                    NormalizedWord(
                        text = spelled.replace(" ", "").lowercase(),
                        raw = spelled,
                        spell = true,
                        ownerWordIndex = tokenOwner
                    )
                )
            } else if (inlineMarker != null) {
                val entryIdx = inlineMarker[0].code - INLINE_BASE
                val entry = inlineEntries.getOrNull(entryIdx)
                added = if (entry != null) {
                    listOf(
                        NormalizedWord(
                            text = entry.first.lowercase(),
                            raw = entry.first,
                            phones = entry.second,
                            ownerWordIndex = tokenOwner
                        )
                    )
                } else {
                    emptyList()
                }
            } else if (word != null) {
                if (word.startsWith("'") && word.lowercase() !in LEADING_APOSTROPHE) {
                    out.add(NormalizedPunct("'", ownerWordIndex = tokenOwner))
                    word = word.substring(1)
                } else if (word.startsWith("'") && !isWord(word.lowercase())) {
                    word = word.substring(1)
                }
                val hasFollowingLetter = FOLLOWING_LETTER_REGEX.containsMatchIn(processed.substring(matchEnd))
                added = wordTokens(
                    raw = word,
                    allCaps = allCaps,
                    previous = previous,
                    following = hasFollowingLetter,
                    fresh = fresh,
                    ownerWordIndex = tokenOwner
                )
                previous = word
                if (word in SHORT_BUZZ_WORDS && added.size == 1 &&
                    (beforeChar.isWhitespace() || beforeChar == '"' || beforeChar == '\'' || beforeChar == '(') &&
                    TAIL_SOUND_END_REGEX.containsMatchIn(processed.substring(matchEnd))
                ) {
                    shortSounds.add(out.size)
                }
                val lowerWord = word.lowercase()
                if (lowerWord in DizioneTables.CHAT_REPLIES &&
                    (word.length > 1 || word[0].isLowerCase()) &&
                    added.size == 1 &&
                    (beforeChar.isWhitespace() || beforeChar == '"' || beforeChar == '\'') &&
                    REPLY_TAIL_REGEX.containsMatchIn(processed.substring(matchEnd))
                ) {
                    replyIndices.add(out.size)
                }
            } else if (number != null) {
                added = splitFields(numberWords(number)).map { part ->
                    NormalizedWord(text = part, raw = number, ownerWordIndex = tokenOwner)
                }
            } else if (other != null && other in DizioneSymbols.PUNCT_CHAR_TO_ID.keys.map { it.toString() } || (other != null && other.length == 1 && isPunctuationMark(other[0]))) {
                val afterOk = matchEnd < processed.length && processed[matchEnd].isLetterOrDigit()
                if (!(other == "'" && beforeChar.isLetterOrDigit() && afterOk)) {
                    out.add(NormalizedPunct(other, ownerWordIndex = tokenOwner))
                }
                if (other in ".!?;…") fresh = true
                attach = false
                continue
            } else {
                continue
            }

            if (added.isNotEmpty()) {
                for (k in added.indices) {
                    val tok = if (k == 0 && attach) added[0].copy(attach = true) else added[k]
                    out.add(tok)
                }
            }
            attach = false
            if (added.isNotEmpty()) fresh = false
            // ensure owner array ref stays live until end
            if (processedOwners.isEmpty() && out.isEmpty()) break
        }

        for (place in shortSounds) {
            if (place >= out.size) continue
            var first = place
            var last = place + 1
            while (first > 0) {
                val prev = out[first - 1]
                if (prev !is NormalizedPunct || prev.mark in "\"'()") first-- else break
            }
            while (last < out.size) {
                val next = out[last]
                if (next !is NormalizedPunct || next.mark in "\"'()") last++ else break
            }
            val clauseWords = out.subList(first, last).filterIsInstance<NormalizedWord>()
            val allSounds = clauseWords.all { tok ->
                tok.text in SOUNDS || (tok.phones != null && tok.text.toSet().size == 1)
            }
            if (allSounds) {
                val target = out[place] as? NormalizedWord ?: continue
                out[place] = target.copy(phones = listOf(PhoneUnit(target.text.take(1), 0)))
            }
        }

        for (place in replyIndices.asReversed()) {
            if (place < out.size && isReplyContext(out, place)) {
                val target = out[place] as? NormalizedWord ?: continue
                val chatValue = DizioneTables.CHAT_FORMS[target.raw.lowercase()]
                if (chatValue != null) {
                    val expansion = chatWords(chatValue, target.raw, target.ownerWordIndex)
                    out.removeAt(place)
                    out.addAll(place, expansion)
                }
            }
        }

        return out
    }

    private fun rewriteTracked(t: TrackedText) {
        t.replaceAll(VULGAR_REGEX) { m, tt ->
            val whole = m.groups[1]?.value
            val fracChar = m.groups[2]!!.value
            val normalizedFrac = Normalizer.normalize(fracChar, Normalizer.Form.NFKC)
            val fracParts = normalizedFrac.split('⁄')
            if (fracParts.size != 2) return@replaceAll null
            val top = fracParts[0].toLongOrNull() ?: return@replaceAll null
            val bottom = fracParts[1].toLongOrNull() ?: return@replaceAll null
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            val rep = if (whole == null) {
                " $top/$bottom "
            } else {
                val wholeInt = whole.toLongOrNull() ?: return@replaceAll null
                " ${cardinal(wholeInt)} and ${fractionWords(top, bottom, article = true)} "
            }
            listOf(OwnedChunk(rep, owner))
        }

        t.replaceAll(AREA_REGEX) { m, tt ->
            val num = decimalComma(m.groups[1]!!.value)
            val unit = m.groups[2]!!.value
            val sup = m.groups[3]!!.value
            val names = AREA_OVERRIDE[unit] ?: DizioneTables.EXACT_UNITS[unit] ?: DizioneTables.UNITS[unit]
                ?: return@replaceAll null
            val kind = if (sup == "²" || sup == "2") "square" else "cubic"
            val numOwner = tt.ownerOfGroup(m, 1, tt.ownerForRange(m.range.first, m.range.last + 1))
            val unitOwner = tt.ownerOfGroup(m, 2, numOwner)
            val singular = num == "1" || num == "1.0"
            listOf(
                OwnedChunk(" ${numberWords(num)} ", numOwner),
                OwnedChunk("$kind ${if (singular) names.singular else names.plural} ", unitOwner)
            )
        }

        t.replaceLiteral("²", " squared ")
        t.replaceLiteral("³", " cubed ")
        t.replaceLiteral("⁄", "/")
        t.replaceLiteral("−", " minus ")
        t.replaceAll(COMBINING_NON_ASCII_REGEX) { m, tt ->
            val ch = m.value
            val norm = Normalizer.normalize(ch, Normalizer.Form.NFKC)
            if (norm == ch) null else listOf(OwnedChunk(norm, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }

        if (t.text.any { it.code >= 128 }) {
            t.replaceAll(ACCENTED_REGEX) { m, tt ->
                val key = m.groups[1]!!.value.lowercase()
                val plural = m.groups[2]?.value ?: ""
                val arpa = ACCENT_DECIDES[key] ?: return@replaceAll null
                val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
                listOf(OwnedChunk("{$arpa${if (plural.isNotEmpty()) " Z" else ""}}", owner))
            }
            stripDiacriticsTracked(t)
        }

        t.replaceSimple(DIGIT_EN_DASH_REGEX) { _, _ -> "-" }
        t.replaceAll(DAY_RANGE_REGEX) { m, tt ->
            val w1 = m.groups[1]!!.value
            val d1 = m.groups[2]?.value ?: ""
            val w2 = m.groups[3]!!.value
            val d2 = m.groups[4]?.value ?: ""
            val k1 = w1.lowercase()
            val k2 = w2.lowercase()
            val n1 = DizioneTables.ABBREVIATIONS[k1]?.expansion ?: DAY_NAMES[k1] ?: w1
            val n2 = DizioneTables.ABBREVIATIONS[k2]?.expansion ?: DAY_NAMES[k2] ?: w2
            val following = t.text.substring(m.range.last + 1).trimStart()
            val firstFollowing = WORD_CHARS_REGEX.find(following)?.value
            val ends = d2.isNotEmpty() && (following.isEmpty() ||
                (following[0].isUpperCase() && firstFollowing != null && firstFollowing.lowercase() in SENTENCE_STARTERS))
            val o1 = tt.ownerOfGroup(m, 1, -1)
            val o2 = tt.ownerOfGroup(m, 3, o1)
            val midOwner = if (o1 == o2) o1 else o1
            val tail = if (ends) " ." else ""
            if (o1 == o2 || o2 < 0) {
                listOf(OwnedChunk("$n1 to $n2$tail", if (o1 >= 0) o1 else o2))
            } else {
                listOf(
                    OwnedChunk("$n1 ", o1),
                    OwnedChunk("to ", midOwner),
                    OwnedChunk("$n2$tail", o2)
                )
            }
        }

        for ((old, fresh) in PUNCT_REPLACEMENTS) {
            t.replaceLiteral(old, fresh)
        }

        inlineEntries.clear()
        t.replaceAll(INLINE_REGEX) { m, tt ->
            val rawWritten = m.groups[1]?.value ?: ""
            val rawSymbols = splitFields(m.groups[2]!!.value)
            if (rawSymbols.isEmpty() || rawSymbols.all { it.length == 1 && it[0].code < 128 }) {
                return@replaceAll null
            }
            val parsed = try {
                if (DizioneArpabet.isArpabet(rawSymbols)) {
                    DizioneArpabet.convert(rawWritten, rawSymbols)
                } else {
                    DizioneSymbols.parseIpaPhones(rawSymbols.joinToString(" "))
                }
            } catch (_: Throwable) {
                return@replaceAll null
            }
            if (parsed.isEmpty()) return@replaceAll null
            inlineEntries.add(rawWritten to parsed)
            val marker = "$INLINE${(INLINE_BASE + inlineEntries.size - 1).toChar()}$INLINE"
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" $marker ", owner))
        }
        t.replaceLiteral("{", "(")
        t.replaceLiteral("}", ")")

        t.replaceAll(ADDRESS_REGEX) { m, tt ->
            val whole = m.value
            val body = whole.trimEnd('.', ',', ';', ':', '!', '?', ')')
            val tail = whole.substring(body.length)
            val fileGroup = m.groups["file"]
            if (fileGroup != null) {
                val ending = m.groups["ending"]?.value ?: ""
                val known = ending.lowercase() in DizioneTables.FILE_ENDINGS
                val folder = m.groups["folder"]?.value
                val path = m.groups["path"]?.value
                val stem = m.groups["stem"]?.value ?: ""
                val marked = !folder.isNullOrEmpty() || !path.isNullOrEmpty() || '_' in stem
                val sameCase = ending.all { it.isLowerCase() } || ending.all { it.isUpperCase() }
                if (!(known || (marked && ending.length <= 5 && sameCase && !isWord(ending.lowercase())))) {
                    return@replaceAll null
                }
            }
            val core = body.replace(URL_PREFIX_REGEX, "").trimEnd('/')
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${spokenAddress(core)} $tail", owner))
        }

        t.replaceLiteral("→", " to ")
        t.replaceSimple(EMOJI_REGEX) { _, _ -> " " }
        t.replaceSimple(EMOTICON_REGEX) { _, _ -> " " }
        t.replaceSimple(ELLIPSIS_REGEX) { _, _ -> "…" }
        t.replaceSimple(SPACED_MINUS_EQUALS_REGEX) { _, _ -> " minus " }
        t.replaceAll(JOINED_MINUS_EQUALS_REGEX) { m, tt ->
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk("${m.groups[1]!!.value} minus ", owner))
        }
        t.replaceSimple(EM_DASH_RUN_REGEX) { _, _ -> "—" }
        t.replaceSimple(WITHOUT_SLASH_REGEX) { _, _ -> " without " }
        t.replaceSimple(WITH_SLASH_REGEX) { _, _ -> " with " }
        t.replaceSimple(NA_SLASH_REGEX) { _, _ -> " not applicable " }
        t.replaceLiteral("'n'", " 'n ")

        if (COMPARISON_TRIGGER_REGEX.containsMatchIn(t.text)) {
            markComparisons(t)
        }
        if (t.text.any { it.isDigit() }) {
            rewriteFigures(t)
        }
        rewriteSigns(t)
    }

    private fun rewriteFigures(t: TrackedText) {
        t.replaceAll(FORMULA_END_REGEX) { m, tt ->
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(m.value.dropLast(1) + FORMULA_SIGN, owner))
        }
        t.replaceSimple(CONTINENTAL_REGEX) { m, _ ->
            val groups = m.groups[1]!!.value.split('.')
            if (groups.size == 4 && groups.all { (it.toIntOrNull() ?: 999) <= 255 }) {
                null
            } else {
                groups.joinToString(",") + "." + m.groups[2]!!.value
            }
        }
        t.replaceSimple(COMMA_AFTER_SIGN_REGEX) { m, _ -> "${m.groups[1]!!.value}.${m.groups[2]!!.value}" }
        t.replaceSimple(COMMA_BEFORE_SIGN_REGEX) { m, _ -> "${m.groups[1]!!.value}.${m.groups[2]!!.value}" }

        t.replaceAll(MONEY_REGEX) { m, tt ->
            val minus = m.groups["minus"]?.value
            val inner = m.groups["inner"]?.value
            val sym = m.groups["symbol"]!!.value
            val whole = m.groups["whole"]!!.value.replace(",", "").replace(" ", "")
            val fraction = m.groups["fraction"]?.value
            val scale = m.groups["scale"]?.value
            val words = formatCurrencyAmount(sym, whole, fraction, scale)
            val prefix = if (!minus.isNullOrEmpty() || !inner.isNullOrEmpty()) " minus " else " "
            val symOwner = tt.ownerOfNamedGroup(m, "symbol", -1)
            val wholeOwner = tt.ownerOfNamedGroup(m, "whole", symOwner)
            val owner = if (wholeOwner >= 0) wholeOwner else symOwner
            listOf(OwnedChunk("$prefix$words ", owner))
        }

        t.replaceAll(RANGE_BEFORE_SIGN_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk("${m.groups[1]!!.value} to ", o))
        }

        t.replaceAll(MONEY_AFTER_REGEX) { m, tt ->
            val minus = m.groups["minus"]?.value
            val whole = m.groups["whole"]!!.value.replace(",", "").replace(" ", "")
            val fraction = m.groups["fraction"]?.value
            val sym = m.groups["symbol"]!!.value
            val words = formatCurrencyAmount(sym, whole, fraction, null)
            val prefix = if (!minus.isNullOrEmpty()) " minus " else " "
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk("$prefix$words ", owner))
        }

        t.replaceAll(CENTS_REGEX) { m, tt ->
            val rawNum = m.groups[1]!!.value
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${numberWords(rawNum)} ${if (rawNum == "1") "cent" else "cents"} ", owner))
        }

        t.replaceAll(CLOCK_ZONE_REGEX) { m, tt ->
            val cOwner = tt.ownerOfGroup(m, 1, -1)
            val zOwner = tt.ownerOfGroup(m, 2, cOwner)
            listOf(
                OwnedChunk("${m.groups[1]!!.value} ", cOwner),
                OwnedChunk(spelled(m.groups[2]!!.value), zOwner)
            )
        }
        t.replaceSimple(DOT_AMPM_TIME_REGEX) { m, _ -> "${m.groups[1]!!.value}:${m.groups[2]!!.value}" }
        t.replaceAll(DOT_TIME_RANGE_REGEX) { m, tt ->
            val following = t.text.substring(m.range.last + 1)
            val h1 = m.groups[1]!!.value.toIntOrNull() ?: 99
            val h2 = m.groups[4]!!.value.toIntOrNull() ?: 99
            val unitMatch = Regex("""\s?(?:%|percent|million|billion|$unitNamesRegex)(?![A-Za-z])""", RegexOption.IGNORE_CASE)
                .matchAt(following, 0)
            if (h1 > 23 || h2 > 23 ||
                !beforeWords(t.text, m.range.first).any { it in CLOCK_WORDS } ||
                unitMatch != null
            ) {
                return@replaceAll null
            }
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk("${m.groups[1]!!.value}:${m.groups[2]!!.value}${m.groups[3]!!.value}${m.groups[4]!!.value}:${m.groups[5]!!.value}", o))
        }
        t.replaceSimple(CLOCK_RANGE_HYPHEN_REGEX) { m, _ -> "${m.groups[1]!!.value} to " }
        t.replaceAll(RATIO_REGEX) { m, tt ->
            val first = m.groups[1]!!.value
            val second = m.groups[2]!!.value
            if (first.length <= 2 && second.length == 2 && second[0] in '0'..'5') {
                val afterWord = AFTER_WORD_REGEX.matchAt(t.text, m.range.last + 1)?.groups?.get(1)?.value?.lowercase()
                val hasRatioCtx = beforeWords(t.text, m.range.first, 3).any { it in RATIO_WORDS } ||
                    (afterWord != null && afterWord in RATIO_WORDS)
                if (!hasRatioCtx) return@replaceAll null
            }
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${numberWords(first)} to ${numberWords(second)} ", o))
        }

        t.replaceAll(TIME_COLON_REGEX) { m, tt ->
            val hour = m.groups[1]!!.value.toIntOrNull() ?: return@replaceAll null
            val minute = m.groups[2]!!.value.toIntOrNull() ?: return@replaceAll null
            val secondStr = m.groups[3]?.value
            val dottedHalf = m.groups[4]?.value
            val plainHalf = m.groups[5]?.value
            val half = dottedHalf ?: plainHalf
            val before = beforeWords(t.text, m.range.first, 3)
            val timeOwner = tt.ownerOfGroup(m, 1, -1)
            val halfOwner = tt.ownerOfGroup(m, if (dottedHalf != null) 4 else 5, timeOwner)

            if (secondStr != null && half == null && before.lastOrNull() != "at") {
                val sec = secondStr.toIntOrNull() ?: 0
                return@replaceAll listOf(OwnedChunk(" ${durationWords(hour, minute, sec)} ", timeOwner))
            }
            if (hour > 24 && secondStr == null && half == null) {
                val afterWord = AFTER_WORD_REGEX.matchAt(t.text, m.range.last + 1)?.groups?.get(1)?.value?.lowercase()
                if (before.any { it in DURATION_WORDS } || (afterWord != null && afterWord in DURATION_WORDS)) {
                    return@replaceAll listOf(OwnedChunk(" ${durationWords(0, hour, minute)} ", timeOwner))
                }
                return@replaceAll listOf(
                    OwnedChunk(" ${cardinal(hour)} ${if (minute < 10) "oh " else ""}${cardinal(minute)} ", timeOwner)
                )
            }
            if (hour > 24) return@replaceAll null
            var words = cardinal(hour)
            if (minute == 0) {
                if (half == null) {
                    words = when {
                        hour == 0 -> "midnight"
                        hour > 12 -> "$words hundred"
                        else -> "$words o'clock"
                    }
                }
            } else {
                words += (if (minute < 10) " oh " else " ") + cardinal(minute)
            }
            if (secondStr != null) {
                val sec = secondStr.toIntOrNull() ?: 0
                words += " and ${cardinal(sec)} ${if (sec == 1) "second" else "seconds"}"
            }
            val halfStr = formatHalfDay(t.text, m.range.last + 1, m.value, dottedHalf, plainHalf)
            if (halfStr.isEmpty() || halfOwner == timeOwner || halfOwner < 0) {
                listOf(OwnedChunk(" $words $halfStr", timeOwner))
            } else {
                listOf(OwnedChunk(" $words ", timeOwner), OwnedChunk(halfStr, halfOwner))
            }
        }

        t.replaceAll(TIME_SIMPLE_HALF_REGEX) { m, tt ->
            val hour = m.groups[1]!!.value.toIntOrNull() ?: return@replaceAll null
            val dottedHalf = m.groups[2]?.value
            val plainHalf = m.groups[3]?.value
            val numOwner = tt.ownerOfGroup(m, 1, -1)
            val halfOwner = tt.ownerOfGroup(m, if (dottedHalf != null) 2 else 3, numOwner)
            val halfStr = formatHalfDay(t.text, m.range.last + 1, m.value, dottedHalf, plainHalf)
            if (halfOwner == numOwner || halfOwner < 0) {
                listOf(OwnedChunk(" ${cardinal(hour)} $halfStr", numOwner))
            } else {
                listOf(OwnedChunk(" ${cardinal(hour)} ", numOwner), OwnedChunk(halfStr, halfOwner))
            }
        }

        val slashPairs = SLASH_PAIR_REGEX.findAll(t.text)
            .map { (it.groups[1]!!.value.toIntOrNull() ?: 0) to (it.groups[2]!!.value.toIntOrNull() ?: 0) }
            .filter { !(it.first == 24 && it.second == 7) }
            .toList()
        dayFirst = slashPairs.any { it.first > 12 && it.second <= 12 } &&
            !slashPairs.any { it.second > 12 && it.first <= 12 }
        dated = SLASH_FULL_DATE_SCAN_REGEX.containsMatchIn(t.text)

        t.replaceAll(ISO_DASH_DATE_REGEX) { m, tt ->
            val spoken = formatDate(m.groups[2]!!.value.toInt(), m.groups[3]!!.value.toInt(), m.groups[1]!!.value)
                ?: return@replaceAll null
            listOf(OwnedChunk(spoken, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }
        t.replaceAll(ISO_SLASH_DATE_REGEX) { m, tt ->
            val spoken = formatDate(m.groups[2]!!.value.toInt(), m.groups[3]!!.value.toInt(), m.groups[1]!!.value)
                ?: return@replaceAll null
            listOf(OwnedChunk(spoken, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }
        t.replaceAll(DOT_DATE_REGEX) { m, tt ->
            var d = m.groups[1]!!.value.toInt()
            var mo = m.groups[2]!!.value.toInt()
            if (mo > 12 && d <= 12) { val tmp = d; d = mo; mo = tmp }
            val spoken = formatDate(mo, d, m.groups[3]!!.value) ?: return@replaceAll null
            listOf(OwnedChunk(spoken, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }
        t.replaceAll(SLASH_DATE_REGEX) { m, tt ->
            var first = m.groups[1]!!.value.toInt()
            var second = m.groups[2]!!.value.toInt()
            if ((first > 12 && second <= 12) || (dayFirst && second <= 12)) {
                val tmp = first; first = second; second = tmp
            }
            val spoken = formatDate(first, second, m.groups[3]!!.value) ?: return@replaceAll null
            listOf(OwnedChunk(spoken, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }

        t.replaceAll(MONTH_DAY_RANGE_REGEX) { m, tt ->
            formatDaysOfMonth(
                monthStr = m.groups[1]!!.value,
                firstDay = m.groups[2]!!.value.toInt(),
                secondDay = m.groups[3]!!.value.toInt(),
                yearStr = m.groups[4]?.value,
                monthFirst = true,
                owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            )
        }
        t.replaceAll(DAY_MONTH_RANGE_REGEX) { m, tt ->
            formatDaysOfMonth(
                monthStr = m.groups[3]!!.value,
                firstDay = m.groups[1]!!.value.toInt(),
                secondDay = m.groups[2]!!.value.toInt(),
                yearStr = m.groups[4]?.value,
                monthFirst = false,
                owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            )
        }
        t.replaceAll(MONTH_DAY_REGEX) { m, tt ->
            val monthStr = m.groups[1]!!.value
            val monthNum = MONTH_NUMBER[monthStr.lowercase().take(3)] ?: return@replaceAll null
            val dayNum = m.groups[2]!!.value.toInt()
            val yearStr = m.groups[3]?.value
            val moOwner = tt.ownerOfGroup(m, 1, -1)
            val dayOwner = tt.ownerOfGroup(m, 2, moOwner)
            val yrOwner = if (yearStr != null) tt.ownerOfGroup(m, 3, dayOwner) else -1
            if (!(1 <= monthNum && monthNum <= 12 && 1 <= dayNum && dayNum <= 31)) return@replaceAll null
            val chunks = ArrayList<OwnedChunk>(4)
            chunks.add(OwnedChunk(" ${MONTHS[monthNum - 1]} ", moOwner))
            chunks.add(OwnedChunk("${ordinal(dayNum)} ", dayOwner))
            if (yearStr != null) {
                val yrSpoken = formatYearPart(yearStr)
                chunks.add(OwnedChunk("$yrSpoken ", yrOwner))
            }
            chunks
        }
        t.replaceAll(DAY_MONTH_REGEX) { m, tt ->
            val dayNum = m.groups[1]!!.value.toInt()
            val monthStr = m.groups[2]!!.value
            val stopDot = m.groups[3]?.value
            val yearStr = m.groups[4]?.value
            val monthNum = MONTH_NUMBER[monthStr.lowercase().take(3)] ?: return@replaceAll null
            if (!(1 <= monthNum && monthNum <= 12 && 1 <= dayNum && dayNum <= 31)) return@replaceAll null
            val dayOwner = tt.ownerOfGroup(m, 1, -1)
            val moOwner = tt.ownerOfGroup(m, 2, dayOwner)
            val yrOwner = if (yearStr != null) tt.ownerOfGroup(m, 4, moOwner) else -1
            val chunks = ArrayList<OwnedChunk>(4)
            chunks.add(OwnedChunk(" the ${ordinal(dayNum)} of ", dayOwner))
            chunks.add(OwnedChunk("${MONTHS[monthNum - 1]} ", moOwner))
            if (yearStr != null) {
                chunks.add(OwnedChunk("${formatYearPart(yearStr)} ", yrOwner))
            }
            if (!stopDot.isNullOrEmpty() && monthStr in MONTHS) {
                chunks.add(OwnedChunk(". ", yrOwner.takeIf { it >= 0 } ?: moOwner))
            }
            chunks
        }

        t.replaceAll(PHONE_FULL_REGEX) { m, tt ->
            val groups = listOfNotNull(m.groups[1]?.value, m.groups[2]?.value, m.groups[3]?.value, m.groups[4]?.value)
            val rep = " " + groups.joinToString(", ") { if (it == "800") "eight hundred" else digits(it, "oh") } + " "
            listOf(OwnedChunk(rep, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }
        t.replaceAll(PHONE_SHORT_REGEX) { m, tt ->
            val groups = listOf(m.groups[1]!!.value, m.groups[2]!!.value)
            val rep = " " + groups.joinToString(", ") { if (it == "800") "eight hundred" else digits(it, "oh") } + " "
            listOf(OwnedChunk(rep, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }

        t.replaceAll(VERSION_DOTTED_REGEX) { m, tt ->
            val vPrefix = m.groups[1]?.value
            val parts = m.groups[2]!!.value.split('.').joinToString(" point ") { versionPart(it) }
            val suffix = m.groups[3]?.value
            val rep = " " + (if (vPrefix != null) "${spelled(vPrefix)} " else "") + parts +
                (if (suffix != null) " dash ${numberWords(suffix)}" else "") + " "
            listOf(OwnedChunk(rep, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }
        t.replaceAll(VERSION_V_MINOR_REGEX) { m, tt ->
            val rep = " ${spelled(m.groups[1]!!.value)} ${cardinal(m.groups[2]!!.value.toLong())} point ${minorPart(m.groups[3]!!.value)} "
            listOf(OwnedChunk(rep, tt.ownerForRange(m.range.first, m.range.last + 1)))
        }
        t.replaceAll(VERSIONED_SW_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            val tail = if (m.groups[5] != null) {
                "${m.groups[5]!!.value}${cardinal(m.groups[6]!!.value.toLong())} point ${minorPart(m.groups[7]!!.value)}"
            } else {
                ""
            }
            val rep = "${m.groups[1]!!.value}${m.groups[2]!!.value}${cardinal(m.groups[3]!!.value.toLong())} point ${minorPart(m.groups[4]!!.value)}$tail "
            listOf(OwnedChunk(rep, o))
        }

        t.replaceAll(CODE_REGEX) { m, tt ->
            val words = formatCodeWords(m.groups[2]!!.value.split('-'), t.text, m.range.first)
                ?: return@replaceAll null
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk((if (m.groups[1] != null) " number " else " ") + words + " ", o))
        }
        t.replaceAll(SLASHED_GROUPS_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${digitGroups(m.groups[1]!!.value.split('/'))} ", o))
        }
        t.replaceAll(GROUPED_REGEX) { m, tt ->
            val plus = m.groups["plus"]?.value
            var lead = m.groups["lead"]?.value
            var trail: String? = null
            val core = m.groups["core"]!!.value.split(' ')
            if (lead != null) {
                val afterCore = t.text.substring(m.range.last + 1)
                // Handle optional trailing 2-letter uppercase code captured separately if needed
                val leadWord = lead
                if (leadWord in CAPITAL_WORDS) {
                    lead = null
                }
            }
            val head = if (lead == null && m.groups["lead"]?.value != null) "${m.groups["lead"]!!.value} " else ""
            val kind = identifierContext(t.text, m.range.first)
            val pure = core.all { part -> part.isNotEmpty() && part.all { it.isDigit() } }
            if (pure && plus == null && lead == null) {
                val following = t.text.substring(m.range.last + 1)
                val unitFollowing = Regex("""^\s?(?:$unitNamesRegex)(?![A-Za-z])""", RegexOption.IGNORE_CASE).containsMatchIn(following)
                val isAmount = countedContext(t.text, m.range.last + 1) || unitFollowing
                if (kind == null && core[0][0] != '0' && core[0].length <= 3 &&
                    core.drop(1).all { it.length == 3 } &&
                    (core.last() == "000" || (isAmount && core.size > 2))
                ) {
                    return@replaceAll listOf(
                        OwnedChunk("$head${core.joinToString(",")}", tt.ownerForRange(m.range.first, m.range.last + 1))
                    )
                }
                if (!(kind != null || (core[0].length > 1 && core[0][0] == '0') ||
                        (core.size > 2 && core.any { it.length > 2 }))
                ) {
                    return@replaceAll null
                }
            } else if (!pure && lead == null && plus == null && kind == null) {
                return@replaceAll null
            }
            val zeroWord = if (plus != null || kind == "phone" ||
                (pure && core[0][0] == '0' && core.sumOf { it.length } >= 10)
            ) "oh" else "zero"
            var spoken = if (pure) {
                digitGroups(core, zeroWord)
            } else {
                core.joinToString(" , ") { part -> if (part.all { it.isDigit() }) digits(part, zeroWord) else alnum(part, zeroWord) }
            }
            if (lead != null) spoken = "${spelled(lead)} , $spoken"
            if (trail != null) spoken = "$spoken , ${spelled(trail)}"
            val owner = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk("$head${if (plus != null) " plus " else " "}$spoken ", owner))
        }

        t.replaceSimple(LEADING_MINUS_REGEX) { _, _ -> " minus " }
        t.replaceSimple(BY_DIMENSION_REGEX) { _, _ -> " by " }
        t.replaceSimple(TIMES_X_REGEX) { _, _ -> " times " }
        t.replaceAll(CHAT_ALNUM_REGEX) { m, tt ->
            val said = DizioneTables.CHAT_FORMS[m.value.lowercase()] ?: return@replaceAll null
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(expandChatText(said), o))
        }
        t.replaceAll(DECADE_PLURAL_REGEX) { m, tt ->
            val digitsStr = m.groups[1]!!.value
            val base = if (digitsStr.length == 4) year(digitsStr.toInt()) else cardinal(digitsStr.toLong())
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${pluralOf(base)} ", o))
        }
        t.replaceAll(ORDINAL_REGEX) { m, tt ->
            val num = m.groups[1]!!.value.toLongOrNull() ?: return@replaceAll null
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${ordinal(num)} ", o))
        }
        t.replaceAll(VIDEO_RES_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${pairs(m.groups[1]!!.value.toInt())} ${spelled(m.groups[2]!!.value)} ", o))
        }
        t.replaceAll(PERCENT_REGEX) { m, tt ->
            val numStr = m.groups[1]!!.value
            val numOwner = tt.ownerOfGroup(m, 1, tt.ownerForRange(m.range.first, m.range.last + 1))
            listOf(OwnedChunk(" ${numberWords(numStr)} percent ", numOwner))
        }
        t.replaceAll(AREA_PLAIN_REGEX) { m, tt ->
            val num = decimalComma(m.groups[1]!!.value)
            val unit = m.groups[2]!!.value
            val sup = m.groups[3]!!.value
            val names = AREA_OVERRIDE[unit] ?: DizioneTables.EXACT_UNITS[unit] ?: DizioneTables.UNITS[unit]
                ?: return@replaceAll null
            val kind = if (sup == "2") "square" else "cubic"
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            val singular = num == "1" || num == "1.0"
            listOf(OwnedChunk(" ${numberWords(num)} $kind ${if (singular) names.singular else names.plural} ", o))
        }
        t.replaceAll(unitRegex) { m, tt ->
            val unit = m.groups[3]!!.value
            val names = DizioneTables.EXACT_UNITS[unit] ?: DizioneTables.UNITS[unit.lowercase()]
                ?: return@replaceAll null
            val end3 = m.groups[3]!!.range.last + 1
            if (unit.length == 1 && end3 < t.text.length && t.text[end3] in "-'/") {
                return@replaceAll null
            }
            if (unit == "p" && m.groups[3]!!.range.first > 0 && t.text[m.groups[3]!!.range.first - 1].isWhitespace() &&
                DOT_DIGIT_AFTER_REGEX.containsMatchIn(t.text.substring(end3))
            ) {
                return@replaceAll null
            }
            val valStr = decimalComma(m.groups[1]!!.value)
            val upperStr = m.groups[2]?.value?.let { decimalComma(it) }
            val numOwner = tt.ownerOfGroup(m, 1, -1)
            val unitOwner = tt.ownerOfGroup(m, 3, numOwner)
            val singular = valStr == "1" || valStr == "1.0"
            if (upperStr != null) {
                val u2Owner = tt.ownerOfGroup(m, 2, numOwner)
                listOf(
                    OwnedChunk(" ${numberWords(valStr)} to ", numOwner),
                    OwnedChunk("${numberWords(upperStr)} ", u2Owner),
                    OwnedChunk("${names.plural} ", unitOwner)
                )
            } else {
                listOf(
                    OwnedChunk(" ${numberWords(valStr)} ", numOwner),
                    OwnedChunk("${if (singular) names.singular else names.plural} ", unitOwner)
                )
            }
        }
        t.replaceAll(MIXED_FRACTION_REGEX) { m, tt ->
            val top = m.groups[2]!!.value.toLongOrNull() ?: return@replaceAll null
            val bottom = m.groups[3]!!.value.toLongOrNull() ?: return@replaceAll null
            if (!(0 < top && top < bottom)) return@replaceAll null
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${numberWords(m.groups[1]!!.value)} and ${fractionWords(top, bottom, article = true)} ", o))
        }
        t.replaceAll(FRACTION_REGEX) { m, tt ->
            val f1 = m.groups[1]!!.value
            val f2 = m.groups[2]!!.value
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            val shortDateSpoken = formatShortDate(f1, f2, t.text, m.range.first)
            if (shortDateSpoken != null) {
                return@replaceAll listOf(OwnedChunk(shortDateSpoken, o))
            }
            val top = f1.toLongOrNull() ?: return@replaceAll null
            val bottom = f2.toLongOrNull() ?: return@replaceAll null
            val rep = when {
                (top == 24L && bottom == 7L) || top == bottom -> " ${cardinal(top)} ${cardinal(bottom)} "
                !(top in 1..99 && bottom in 2..100) -> " ${cardinal(top)} over ${cardinal(bottom)} "
                else -> " ${fractionWords(top, bottom, article = false)} "
            }
            listOf(OwnedChunk(rep, o))
        }
        t.replaceAll(YEAR_RANGE_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${year(m.groups[1]!!.value.toInt())} to ${year(m.groups[2]!!.value.toInt())} ", o))
        }
        t.replaceAll(NUMBER_RANGE_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${numberWords(m.groups[1]!!.value)} to ${numberWords(m.groups[2]!!.value)} ", o))
        }
        t.replaceAll(MULT_X_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${numberWords(m.groups[1]!!.value)} times ", o))
        }
        t.replaceSimple(POWER_CARET_REGEX) { _, _ -> " to the power of " }
    }

    private fun rewriteSigns(t: TrackedText) {
        if (t.text.any { it in "=<>+*/^()≤≥≠≈×÷±" }) {
            val plain = withoutAngles(t.text)
            val places = HashSet<Int>()
            for (pat in LETTER_PLACE_REGEXES) {
                for (m in pat.findAll(plain)) {
                    val g = m.groups[1] ?: continue
                    places.add(g.range.first)
                }
            }
            t.replaceNamedLetters(places)
        }
        if ('<' in t.text || '>' in t.text) {
            val plain = withoutAngles(t.text)
            t.replaceAll(JOINED_COMPARISON_REGEX) { m, tt ->
                val start = m.range.first
                if (start >= plain.length || plain[start].toString() != m.value) return@replaceAll null
                val before = t.text.substring(0, start).trimEnd(IS_CHAR)
                val after = t.text.substring(m.range.last + 1)
                val ok = FIGURE_BEFORE_REGEX.containsMatchIn(before) ||
                    FIGURE_AFTER_REGEX.containsMatchIn(after) ||
                    (LETTER_BEFORE_REGEX.containsMatchIn(before) && LETTER_AFTER_REGEX.containsMatchIn(after))
                if (!ok) return@replaceAll null
                val spoken = comparedText(t.text, start, m.value, if (m.value == "<") "less than" else "greater than")
                listOf(OwnedChunk(spoken, tt.ownerForRange(m.range.first, m.range.last + 1)))
            }
        }
        t.replaceAll(SIZE_RANGE_REGEX) { m, tt ->
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(" ${spelled(m.groups[1]!!.value)} to ${spelled(m.groups[2]!!.value)} ", o))
        }
        t.replaceSimple(HASH_DIGIT_REGEX) { _, _ -> " number " }
        t.replaceSimple(HASH_CODE_REGEX) { _, _ -> " number " }
        t.replaceSimple(HASH_WORD_REGEX) { _, _ -> " hashtag " }
        t.replaceSimple(TILDE_APPROX_REGEX) { _, _ -> " about " }
        t.replaceAll(ASCII_COMPARISON_REGEX) { m, tt ->
            val words = COMPARISONS[m.groups[1]!!.value] ?: return@replaceAll null
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(comparedText(t.text, m.range.first, m.value, words), o))
        }
        t.replaceAll(TI_GRAPHICS_REGEX) { m, tt ->
            listOf(OwnedChunk(" ${spelled("TI")}", tt.ownerForRange(m.range.first, m.range.last + 1)))
        }
        t.replaceAll(REF_NO_REGEX) { m, tt ->
            val rChar = m.groups[1]!!.value
            listOf(OwnedChunk("${rChar}eference number", tt.ownerForRange(m.range.first, m.range.last + 1)))
        }

        if ('.' in t.text) {
            t.replaceAll(SPACED_DOTTED_REGEX) { m, tt ->
                val raw = m.value
                val rep = if (raw == "E. G." || raw == "I. E.") {
                    " ${spelled("${raw[0]}${raw[3]}")} "
                } else {
                    raw.replace(" ", "")
                }
                listOf(OwnedChunk(rep, tt.ownerForRange(m.range.first, m.range.last + 1)))
            }
            t.replaceAll(dottedFormRegex) { m, tt ->
                val letters = m.value.replace(".", "")
                val key = letters.lowercase()
                val following = t.text.substring(m.range.last + 1).trimStart()
                val words = when (key) {
                    "eg" -> "for example"
                    "ie" -> "that is"
                    else -> spelled(letters.uppercase())
                }
                val firstFollowing = WORD_CHARS_REGEX.find(following)?.value
                val endsSentence = following.isEmpty() ||
                    (following[0].isUpperCase() && firstFollowing != null && firstFollowing.lowercase() in SENTENCE_STARTERS)
                val dotTail = if (endsSentence && m.value.endsWith('.')) " ." else ""
                val o = tt.ownerForRange(m.range.first, m.range.last + 1)
                listOf(OwnedChunk(" $words$dotTail ", o))
            }
        }

        t.replaceAll(ABBREVIATION_TOKEN_REGEX) { m, tt ->
            val token = m.groups[1]!!.value
            val stop = m.groups[2]?.value ?: ""
            val key = token.lowercase()
            val following = t.text.substring(m.range.last + 1)
            val nextMatch = NEXT_ALNUM_REGEX.find(following)
            val nextWord = nextMatch?.groups?.get(1)?.value
            val capitalNext = nextWord != null && nextWord[0].isUpperCase()
            val prefixText = t.text.substring(0, m.range.first)
            val capitalBefore = CAP_BEFORE_REGEX.containsMatchIn(prefixText)
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)

            if ((key == "st" || key == "dr") && token[0].isUpperCase()) {
                if (capitalNext && (stop.isNotEmpty() || key == "dr")) {
                    return@replaceAll listOf(OwnedChunk(if (key == "st") " saint " else " doctor ", o))
                }
                if (capitalBefore && stop.isNotEmpty()) {
                    val base = if (key == "st") " street" else " drive"
                    val tail = if (following.isBlank()) " ." else " "
                    return@replaceAll listOf(OwnedChunk("$base$tail", o))
                }
                return@replaceAll null
            }

            val abbr = DizioneTables.ABBREVIATIONS[key] ?: return@replaceAll null
            val whenRule = abbr.whenRule
            var words = abbr.expansion
            val numberNext = nextWord != null && nextWord.all { it.isDigit() }
            when {
                whenRule == AbbrevWhen.TITLE -> {
                    if (!(token[0].isUpperCase() && (capitalNext || stop.isNotEmpty()))) return@replaceAll null
                }
                whenRule == AbbrevWhen.NUMBER -> {
                    val prev = PREV_WORD_REGEX.find(prefixText)?.groups?.get(1)?.value?.lowercase()
                    if (!(stop.isNotEmpty() && (numberNext || (key == "no" && prev in NUMBERED)))) {
                        return@replaceAll null
                    }
                }
                stop.isEmpty() || (whenRule == AbbrevWhen.SMALL && isAllUpper(token)) -> return@replaceAll null
                key in CONTEXT_LOWER_ABBREVS && !token[0].isUpperCase() && !numberNext -> {
                    if (!(key in EST_MIN_MAX && nextWord != null && nextWord[0].isLowerCase())) {
                        return@replaceAll null
                    }
                }
            }
            if (key == "est" && !numberNext) words = "estimated"
            val endsSentence = whenRule != AbbrevWhen.TITLE &&
                (following.isBlank() || (capitalNext && nextWord.lowercase() in SENTENCE_STARTERS))
            listOf(OwnedChunk(" $words${if (endsSentence) " ." else ""} ", o))
        }

        if (t.text.any { it.isDigit() }) {
            t.replaceAll(GLUED_REGEX) { m, tt ->
                val outParts = ArrayList<String>()
                for (run in ALPHA_OR_DIGIT_REGEX.findAll(m.value)) {
                    val rv = run.value
                    if (rv[0].isDigit()) {
                        outParts.add(if (shortNumber(rv)) cardinal(rv.toLong()) else digits(rv))
                    } else if (rv.length == 1 || ((isAllUpper(rv) || rv.length <= 3) && !readsAsWord(rv))) {
                        outParts.add(spelled(rv))
                    } else {
                        outParts.add(rv)
                    }
                }
                val o = tt.ownerForRange(m.range.first, m.range.last + 1)
                listOf(OwnedChunk(" ${outParts.joinToString(" ")} ", o))
            }
            t.replaceAll(GENERAL_NUMBER_REGEX) { m, tt ->
                val rep = expandStandaloneNumber(m.value, t.text, m.range.first, m.range.last + 1)
                val o = tt.ownerForRange(m.range.first, m.range.last + 1)
                listOf(OwnedChunk(rep, o))
            }
        }

        t.replaceSimple(ALPHA_SLASH_ALPHA_REGEX) { _, _ -> " " }
        t.replaceAll(ANGLE_COMP_REGEX) { m, tt ->
            val words = if ('<' in m.value) "less than" else "greater than"
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk(comparedText(t.text, m.range.first, m.value, words), o))
        }
        t.replaceAll(SYMBOL_WORDS_REGEX) { m, tt ->
            val sym = m.value
            val words = SYMBOL_WORDS[sym] ?: return@replaceAll null
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            val rep = if (sym in "≥≤≠") comparedText(t.text, m.range.first, sym, words) else " $words "
            listOf(OwnedChunk(rep, o))
        }
        t.stripChar(IS_CHAR)
    }

    private fun wordTokens(
        raw: String,
        allCaps: Boolean,
        previous: String,
        following: Boolean,
        fresh: Boolean,
        ownerWordIndex: Int
    ): List<NormalizedWord> {
        val lower = raw.lowercase()
        val chat = DizioneTables.CHAT_FORMS[lower]
        if (chat != null && (raw.length > 1 || raw[0].isLowerCase()) && lower !in DizioneTables.CHAT_REPLIES) {
            return chatWords(chat, raw, ownerWordIndex)
        }
        val romanVal = ROMAN_NUMERALS[raw]
        if (romanVal != null && previous.isNotEmpty() && previous[0].isUpperCase()) {
            val words = if (previous.lowercase() in CARDINAL_AFTER) cardinal(romanVal.toLong()) else "the ${ordinal(romanVal.toLong())}"
            return splitFields(words).map { NormalizedWord(text = it, raw = raw, ownerWordIndex = ownerWordIndex) }
        }
        val letters = raw.replace("'", "")
        val possessive = lower.endsWith("'s")
        val stem = if (possessive) raw.dropLast(2) else raw
        if (stem.length == 1 && stem[0].isLetter()) {
            val label = stem == "A" && previous.isNotEmpty() && (!following || (!fresh && previous.lowercase() in LABELLED))
            if (stem in setOf("a", "A", "I", "i") && !possessive && !label) {
                return listOf(NormalizedWord(text = stem.lowercase(), raw = raw, ownerWordIndex = ownerWordIndex))
            }
            return listOf(NormalizedWord(text = lower, raw = raw, spell = true, ownerWordIndex = ownerWordIndex))
        }
        if (stem.length > 2 && stem[0] in "SsZz" && lower.toSet().size == 1 && (allCaps || !isAllUpper(stem))) {
            return listOf(
                NormalizedWord(
                    text = lower,
                    raw = raw,
                    phones = listOf(PhoneUnit(lower.take(1), 0)),
                    ownerWordIndex = ownerWordIndex
                )
            )
        }
        if (isAllUpper(stem) && stem.all { it.isLetter() } && stem.length in 2..5 &&
            (!allCaps || !isWord(stem.lowercase()))
        ) {
            if (stem in INITIALISMS || !isWord(stem.lowercase())) {
                return listOf(NormalizedWord(text = lower, raw = raw, spell = true, ownerWordIndex = ownerWordIndex))
            }
        }
        if (!letters.all { it.isLetter() }) return emptyList()
        val trailingAcronym = TRAILING_ACRONYM_REGEX.matches(raw)
        if (trailingAcronym || !isWord(lower)) {
            if (!trailingAcronym) {
                for (candidate in unstretched(lower)) {
                    if (isWord(candidate)) {
                        return listOf(NormalizedWord(text = candidate, raw = raw, ownerWordIndex = ownerWordIndex))
                    }
                }
            }
            val parts = CAMEL_PART_REGEX.findAll(raw).map { it.value }.toList()
            if (parts.size > 1 && parts.joinToString("") == raw) {
                val out = ArrayList<NormalizedWord>(parts.size)
                for (part in parts) {
                    val named = trailingAcronym && isAllUpper(part) && part in INITIALISMS
                    val spelledPart = part.length == 1 || named || (isAllUpper(part) && !isWord(part.lowercase()))
                    if (trailingAcronym && out.isNotEmpty() && out.last().spell && (spelledPart || part == "'s")) {
                        val last = out.last()
                        out[out.lastIndex] = last.copy(text = last.text + part.lowercase(), raw = last.raw + part)
                    } else {
                        out.add(
                            NormalizedWord(
                                text = part.lowercase(),
                                attach = out.isNotEmpty(),
                                raw = part,
                                spell = spelledPart,
                                ownerWordIndex = ownerWordIndex
                            )
                        )
                    }
                }
                return out
            }
        }
        return listOf(NormalizedWord(text = lower, raw = raw, ownerWordIndex = ownerWordIndex))
    }

    private fun markComparisons(t: TrackedText) {
        val plain = withoutAngles(t.text)
        t.replaceAll(COMPARED_REGEX) { m, tt ->
            val signGroup = m.groups["sign"]!!
            val signStart = signGroup.range.first
            if (signStart >= plain.length || plain[signStart] != signGroup.value[0]) return@replaceAll null
            val before = plain.substring(0, m.range.first)
            val after = plain.substring(m.range.last + 1)
            val valueMatch = VALUE_BEFORE_REGEX.find(before) ?: return@replaceAll null
            if (!VALUE_AFTER_REGEX.containsMatchIn(after)) return@replaceAll null
            var start = valueMatch.range.first
            if (valueMatch.value in ")]") {
                var depth = 0
                while (start >= 0) {
                    val ch = before[start]
                    if (ch == ')' || ch == ']') depth++
                    else if (ch == '(' || ch == '[') depth--
                    if (depth == 0) break
                    start--
                }
                while (start > 0 && (before[start - 1].isLetterOrDigit() || before[start - 1] == '_' || before[start - 1] == '.')) {
                    start--
                }
            }
            val precedingWord = TRAILING_WORD_REGEX.find(before.substring(0, maxOf(start, 0)).trimEnd())?.value
            if (precedingWord != null && precedingWord.lowercase() !in CLAUSE_OPENERS) return@replaceAll null
            val o = tt.ownerForRange(m.range.first, m.range.last + 1)
            listOf(OwnedChunk("$IS_CHAR${m.value}", o))
        }
    }

    private fun stripDiacriticsTracked(t: TrackedText) {
        val text = t.text
        val owners = t.owners
        val sb = StringBuilder(text.length)
        val outOwners = IntArrayBuilder(text.length)
        for (i in text.indices) {
            val ch = text[i]
            val owner = owners[i]
            val rep = plainLetter(ch)
            sb.append(rep)
            outOwners.appendRepeated(owner, rep.length)
        }
        val builtText = sb.toString()
        if (builtText != text) {
            t.replaceContent(builtText, outOwners.toIntArray())
        }
    }

    private fun expandStandaloneNumber(value: String, fullText: String, start: Int, end: Int): String {
        val plain = value.replace(",", "")
        if ('.' !in plain && ',' !in value && !plain.startsWith('0') && plain.length > 2) {
            val kind = identifierContext(fullText, start)
            val limit = when (kind) {
                "phone", "pin" -> 3
                "strong", "enter" -> 4
                "weak" -> 5
                else -> 7
            }
            if (plain.length >= limit &&
                !(kind == null && plain.endsWith("000")) &&
                !(kind == "enter" && plain.length == 4 && plain.toIntOrNull() in 1900..2099) &&
                !(kind in setOf(null, "phone", "weak") && countedContext(fullText, end))
            ) {
                return " ${digits(plain, if (kind == "phone") "oh" else "zero")} "
            }
        }
        if ('.' !in plain && ',' !in value && plain.length == 4 && !plain.startsWith('0')) {
            val number = plain.toInt()
            val tailPrefix = fullText.substring(0, start).takeLast(24)
            val beforeWords = WORD_ONLY_REGEX.findAll(tailPrefix).map { it.value }.toList()
            val afterWord = AFTER_WORD_REGEX.matchAt(fullText, end)?.groups?.get(1)?.value?.lowercase()
            val counted = afterWord != null && COUNTED_PLURAL_END_REGEX.containsMatchIn(afterWord)
            val lastBeforeLower = beforeWords.lastOrNull()?.lowercase()
            val dated = lastBeforeLower != null && (lastBeforeLower in YEAR_CONTEXT || lastBeforeLower.take(3) in MONTH_NUMBER)
            val modelPrefix = CAP_CODE_BEFORE_REGEX.find(fullText.substring(0, start))?.groups?.get(1)?.value
            if (modelPrefix != null && modelPrefix !in CAPITAL_WORDS && !counted) {
                return " ${pairs(number)} "
            }
            if (number in 1100..1999 || (number in 2000..2099 && (dated || !counted))) {
                return " ${year(number)} "
            }
        }
        return " ${numberWords(value)} "
    }

    private fun countedContext(text: String, end: Int): Boolean {
        val word = AFTER_WORD_REGEX.matchAt(text, end)?.groups?.get(1)?.value?.lowercase() ?: return false
        if (word in IRREGULAR_COUNTED) return true
        return word.length > 3 && word.endsWith("s") && !word.endsWith("ss") &&
            word !in NOT_COUNTED && isWord(word.dropLast(1))
    }

    private fun readsAsWord(letters: String): Boolean {
        val lower = letters.lowercase()
        if (lower.length < 3 || !isWord(lower)) return false
        return lower.length > 3 || listOf("s", "es", "ed", "ing").any { isWord(lower + it) }
    }

    private fun formatCurrencyAmount(symbol: String, whole: String, fraction: String?, scale: String?): String {
        val (one, many, cent, cents) = CURRENCY[symbol] ?: listOf("dollar", "dollars", "cent", "cents")
        if (!scale.isNullOrEmpty()) {
            val scaleWord = SCALE_LETTER[scale.lowercase()] ?: scale.lowercase()
            val num = if (!fraction.isNullOrEmpty()) "$whole.$fraction" else whole
            return "${numberWords(num)} $scaleWord $many"
        }
        if (!fraction.isNullOrEmpty() && (fraction.length > 2 || cent.isEmpty())) {
            return "${numberWords("$whole.$fraction")} $many"
        }
        val amount = whole.toLongOrNull() ?: return "${digits(whole)} $many"
        val change = if (!fraction.isNullOrEmpty()) fraction.padEnd(2, '0').toLongOrNull() ?: 0L else 0L
        val parts = ArrayList<String>(2)
        if (amount != 0L || change == 0L) parts.add("${cardinal(amount)} ${if (amount == 1L) one else many}")
        if (change != 0L && cent.isNotEmpty()) parts.add("${cardinal(change)} ${if (change == 1L) cent else cents}")
        return parts.joinToString(" and ")
    }

    private fun formatDate(month: Int, day: Int, yearText: String? = null, useThe: Boolean = false): String? {
        if (month !in 1..12 || day !in 1..31) return null
        val words = if (useThe) {
            "the ${ordinal(day.toLong())} of ${MONTHS[month - 1]}"
        } else {
            "${MONTHS[month - 1]} ${ordinal(day.toLong())}"
        }
        return if (yearText.isNullOrEmpty()) " $words " else " $words ${formatYearPart(yearText)} "
    }

    private fun formatYearPart(yearText: String): String {
        val yr = yearText.toIntOrNull() ?: return digits(yearText)
        return when {
            yearText.length == 4 -> year(yr)
            yr < 10 -> "oh ${cardinal(yr.toLong())}"
            else -> cardinal(yr.toLong())
        }
    }

    private fun formatDaysOfMonth(
        monthStr: String,
        firstDay: Int,
        secondDay: Int,
        yearStr: String?,
        monthFirst: Boolean,
        owner: Int
    ): List<OwnedChunk>? {
        if (firstDay !in 1..31 || secondDay !in 1..31) return null
        val mNum = MONTH_NUMBER[monthStr.lowercase().take(3)] ?: return null
        val name = MONTHS[mNum - 1]
        val words = if (monthFirst) {
            "$name ${ordinal(firstDay.toLong())} to ${ordinal(secondDay.toLong())}"
        } else {
            "the ${ordinal(firstDay.toLong())} to the ${ordinal(secondDay.toLong())} of $name"
        }
        val yr = if (yearStr != null) " ${year(yearStr.toInt())}" else ""
        return listOf(OwnedChunk(" $words$yr ", owner))
    }

    private fun formatShortDate(firstText: String, secondText: String, text: String, pos: Int): String? {
        if (firstText.length > 2 || secondText.length > 2) return null
        var first = firstText.toInt()
        var second = secondText.toInt()
        val before = beforeWords(text, pos)
        if (first in 1..12 && second in 20..49 && "card" in before) {
            return " ${MONTHS[first - 1]} ${year(2000 + second)} "
        }
        val last = before.lastOrNull() ?: ""
        val classic = first < second && second in CLASSIC_FRACTIONS
        val hasLeadingZero = (firstText.length == 2 && firstText[0] == '0') ||
            (secondText.length == 2 && secondText[0] == '0')
        val looksDate = hasLeadingZero ||
            (first in 13..31 && second <= 12 && !(first == 24 && second == 7)) ||
            (last in DATE_BEFORE && (!classic || last == "on")) ||
            (dated && !classic && first != second)
        if (!looksDate) return null
        if (first > 12 || (dayFirst && second <= 12)) {
            val tmp = first; first = second; second = tmp
        }
        return formatDate(first, second)
    }

    private fun formatCodeWords(groups: List<String>, fullText: String, start: Int): String? {
        val token = groups.joinToString("-")
        if (!token.any { it.isDigit() }) return null
        val kinds = groups.map { g ->
            when {
                g.all { it.isDigit() } -> 'd'
                g.any { it.isDigit() } -> 'm'
                isAllUpper(g) -> 'u'
                else -> 'l'
            }
        }
        if (kinds.all { it == 'd' }) {
            if (groups.size == 2) {
                val years = groups.all { it.length == 4 && it.toInt() in 1000..2100 }
                val hasHash = start > 0 && fullText[start - 1] == '#'
                if (!(hasHash || groups.any { it.length > 1 && it[0] == '0' } ||
                        (groups.minOf { it.length } >= 4 && !years) ||
                        identifierContext(fullText, start) in setOf("strong", "pin"))
                ) {
                    return null
                }
            }
            return digitGroups(groups)
        }
        if (groups.size == 2 && kinds[1] == 'd' && kinds[0] in "ul") {
            val letters = groups[0]
            val number = groups[1]
            if ((kinds[0] == 'l' && letters.length > 1) || readsAsWord(letters)) return null
            return if (shortNumber(number)) {
                "${spelled(letters)} ${cardinal(number.toLong())}"
            } else {
                "${spelled(letters)} , ${digits(number)}"
            }
        }
        if (groups.size == 2 && kinds[0] == 'd' &&
            (kinds[1] == 'l' || groups[1].length == 1 || DIGIT_ALPHA_REGEX.matches(groups[1]))
        ) {
            return null
        }
        if (groups.indices.any { idx ->
                (kinds[idx] == 'l' && groups[idx].length > 2) ||
                    (kinds[idx] == 'm' && ORDINAL_SUFFIX_REGEX.matches(groups[idx]))
            }
        ) {
            return null
        }
        if (!token.any { it.isUpperCase() } && ('l' in kinds || 'm' in kinds)) return null
        val parts = ArrayList<String>(groups.size)
        for (idx in groups.indices) {
            val group = groups[idx]
            when (kinds[idx]) {
                'd' -> parts.add(digits(group))
                'm' -> parts.add(alnum(group))
                else -> if (group.length > 3 && isWord(group.lowercase())) {
                    parts.add(group)
                } else {
                    parts.add(if (group.length <= 5) spelled(group) else group)
                }
            }
        }
        return parts.joinToString(" , ")
    }

    private fun spokenAddress(core: String): String {
        val pieces = ADDRESS_PIECE_REGEX.findAll(core).map { it.value }.toList()
        val isMail = '@' in core
        var host = false
        val out = ArrayList<String>(pieces.size)
        for (idx in pieces.indices) {
            val piece = pieces[idx]
            val following = if (idx + 1 < pieces.size) pieces[idx + 1] else ""
            if (piece == "@") host = true
            when {
                piece.all { it.isDigit() } -> out.add(addressDigits(piece))
                !piece[0].isLetter() -> {
                    val sep = SEPARATORS[piece]
                    if (!sep.isNullOrEmpty()) out.add(sep)
                }
                idx > 0 && pieces[idx - 1] == "." && (host || !isMail) &&
                    (following in setOf("", "/", ":", "?", "#") ||
                        (piece.length <= 3 && (piece.lowercase() in DizioneTables.FILE_ENDINGS || !isWord(piece.lowercase())))) -> {
                    val lower = piece.lowercase()
                    out.add(if (DizioneTables.FILE_ENDINGS[lower] == "word") lower else spelled(piece))
                }
                else -> {
                    var letters = StringBuilder()
                    for (sub in ADDRESS_CAMEL_REGEX.findAll(piece)) {
                        val part = sub.value
                        val sp = addressPart(part)
                        if (sp.startsWith(SPELL)) {
                            letters.append(part)
                        } else {
                            if (letters.isNotEmpty()) {
                                out.add(spelled(letters.toString()))
                                letters = StringBuilder()
                            }
                            out.add(sp)
                        }
                    }
                    if (letters.isNotEmpty()) out.add(spelled(letters.toString()))
                }
            }
        }
        return out.joinToString(" ")
    }

    private fun addressPart(part: String): String {
        val lower = part.lowercase()
        if (part.length > 1 && isWord(lower) && (part.length > 2 || lower in SHORT_WORDS)) return part
        return if (part.length <= 3) spelled(part) else part
    }

    private fun chatWords(chat: String, raw: String, ownerWordIndex: Int): List<NormalizedWord> {
        if (chat == "-") return emptyList()
        return splitFields(chat).map { part ->
            if (part.startsWith("*")) {
                NormalizedWord(
                    text = part.substring(1).lowercase(),
                    raw = raw,
                    spell = true,
                    ownerWordIndex = ownerWordIndex
                )
            } else {
                NormalizedWord(
                    text = part.lowercase(),
                    raw = part,
                    ownerWordIndex = ownerWordIndex
                )
            }
        }
    }

    private fun expandChatText(said: String): String {
        if (said == "-") return " "
        return " " + splitFields(said).joinToString(" ") { part ->
            if (part.startsWith("*")) spelled(part.substring(1)) else part
        } + " "
    }

    private val unitNamesRegex: String by lazy {
        (DizioneTables.UNITS.keys + DizioneTables.EXACT_UNITS.keys)
            .distinct()
            .sortedWith(compareByDescending<String> { it.length }.thenBy { it })
            .joinToString("|") { Regex.escape(it) }
    }

    private val unitRegex: Regex by lazy {
        Regex(
            """(?<![\w.])(\d(?:[\d,]*\d)?(?:\.\d+)?)(?:[-–](\d(?:[\d,]*\d)?(?:\.\d+)?))?\s?($unitNamesRegex)(?![A-Za-z])(\.(?=\s+[a-z]))?""",
            RegexOption.IGNORE_CASE
        )
    }

    private val dottedFormRegex: Regex by lazy {
        val short = (DizioneTables.ABBREVIATIONS.keys + listOf("st", "dr")).filter { it.length == 2 }
        val titles = short
            .flatMap { k -> listOf("${k[0].uppercaseChar()}${k.substring(1).lowercase()}", k.uppercase()) }
            .distinct()
            .sorted()
            .joinToString("|")
        val part = """(?:[A-Za-z]|(?!(?:$titles)\.)[A-Z][A-Za-z])\."""
        val last = """(?:(?:(?<=[a-z]\.)[a-z]|(?<=[A-Z]\.)[A-Z])(?![A-Za-z\d]))"""
        Regex(
            """\b(?:(?:$part){2,}$last?|(?:[A-Z]|(?!(?:$titles)\.)[B-DF-HJ-NP-TV-Z][b-df-hj-np-tv-z])\.[A-Z](?![A-Za-z\d])|(?:[Ee]\.[Gg]|[Ii]\.[Ee])(?![A-Za-z\d]))"""
        )
    }

    companion object {
        private const val SPELL = "\uE000"
        private const val END = "\uE001"
        private const val INLINE = "\uE003"
        private const val FORMULA_SIGN = "\uE004"
        private const val ANGLE_MARK = "\uE005"
        private const val IS_CHAR = '\uE006'
        private const val INLINE_BASE = 0xE100
        private val WHITESPACE_SPLIT_REGEX = Regex("""\s+""")

        private val ONES = splitFields(
            "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen " +
                "seventeen eighteen nineteen"
        )
        private val TENS = splitFields("twenty thirty forty fifty sixty seventy eighty ninety")
        private val SCALES = listOf("thousand", "million", "billion", "trillion", "quadrillion", "quintillion")
        private val ORDINAL_SPECIALS = mapOf(
            "one" to "first", "two" to "second", "three" to "third", "five" to "fifth",
            "eight" to "eighth", "nine" to "ninth", "twelve" to "twelfth"
        )
        private val MONTHS = splitFields(
            "January February March April May June July August September October November December"
        )
        private val MONTH_NUMBER = MONTHS.mapIndexed { idx, n -> n.lowercase().take(3) to (idx + 1) }.toMap()
        private val MONTH_PATTERN = MONTHS.joinToString("|") + "|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sept|Sep|Oct|Nov|Dec"
        private val DAY_NAMES = mapOf(
            "mon" to "Monday", "tue" to "Tuesday", "wed" to "Wednesday", "thu" to "Thursday",
            "fri" to "Friday", "sat" to "Saturday", "sun" to "Sunday"
        )
        private val DAY_PATTERN = "Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday|Thurs|Thur|Tues|Mon|Tue|Wed|Thu|Fri|Sat|Sun"

        private val CURRENCY: Map<String, List<String>> = buildMap {
            val usd = listOf("dollar", "dollars", "cent", "cents")
            val gbp = listOf("pound", "pounds", "penny", "pence")
            val eur = listOf("euro", "euros", "cent", "cents")
            val jpy = listOf("yen", "yen", "", "")
            val inr = listOf("rupee", "rupees", "paisa", "paise")
            put("$", usd)
            put("£", gbp)
            put("€", eur)
            put("¥", jpy)
            put("₹", inr)
            put("USD", usd)
            put("EUR", eur)
            put("GBP", gbp)
            put("JPY", jpy)
            put("INR", inr)
            put("CHF", listOf("Swiss franc", "Swiss francs", "centime", "centimes"))
            put("CAD", listOf("Canadian dollar", "Canadian dollars", "cent", "cents"))
            put("AUD", listOf("Australian dollar", "Australian dollars", "cent", "cents"))
            put("CNY", listOf("yuan", "yuan", "", ""))
        }
        private const val CURRENCY_CODES = "USD|EUR|GBP|JPY|INR|CHF|CAD|AUD|CNY"
        private val SCALE_LETTER = mapOf("k" to "thousand", "m" to "million", "b" to "billion", "bn" to "billion", "t" to "trillion")
        private val FRACTION_SPECIALS = mapOf(2L to ("half" to "halves"), 4L to ("quarter" to "quarters"))
        private val SYMBOL_WORDS = mapOf(
            "&" to "and", "@" to "at", "+" to "plus", "=" to "equals", "%" to "percent",
            "×" to "times", "÷" to "divided by", "±" to "plus or minus", "©" to "copyright",
            "§" to "section", "°" to "degrees", "≥" to "greater than or equal to",
            "≤" to "less than or equal to", "≠" to "not equal to", "≈" to "approximately",
            "∞" to "infinity", "√" to "square root of", "π" to "pi"
        )
        private val COMPARISONS = mapOf(">=" to "greater than or equal to", "<=" to "less than or equal to", "!=" to "not equal to")
        private val INITIALISMS = splitFields("US IT AI ID UN EU UK LA AD BC AM PM OS PE PA MA LED SAT RIP ER").toSet()
        private val SOUNDS = splitFields("sh shh ss zz hm hmm mm tsk psst pfft hmph psh pssh").toSet()
        private val SENTENCE_STARTERS = splitFields(
            "the he she it i we they this that there but and in on at a an if when what why how who my our you then so now after before however"
        ).toSet()
        private val YEAR_CONTEXT = splitFields(
            "in since by from until till before after during around circa of year early late mid summer winter spring fall autumn class"
        ).toSet()
        private val CARDINAL_AFTER = splitFields(
            "war chapter part book volume act scene section phase type class level stage title article appendix world"
        ).toSet()
        private val LABELLED = splitFields(
            "plan vitamin grade type option class section part team group exhibit appendix point model series hepatitis level"
        ).toSet()
        private val ROMAN_NUMERALS = mapOf(
            "II" to 2, "III" to 3, "IV" to 4, "VI" to 6, "VII" to 7, "VIII" to 8, "IX" to 9,
            "XI" to 11, "XII" to 12, "XIII" to 13, "XIV" to 14, "XV" to 15, "XVI" to 16, "XVIII" to 18, "XX" to 20
        )
        private val LEADING_APOSTROPHE = setOf("'em", "'tis", "'twas", "'til", "'cause", "'bout", "'round", "'n")
        private val PHONE_WORDS = splitFields("call dial ring phone telephone tel mobile cell fax hotline text sms whatsapp").toSet()
        private val PHONE_LINKS = splitFields("to on at or us me him her them back").toSet()
        private val PIN_WORDS = splitFields("code pin extension ext passcode password zip postcode cvv cvc otp").toSet()
        private val STRONG_WORDS = splitFields("number id reference ref serial account tracking booking confirmation").toSet()
        private val WEAK_WORDS = splitFields(
            "order ticket invoice case claim policy receipt transaction parcel shipment container payment reservation membership customer batch lot item job issue bug request"
        ).toSet()
        private val LINK_WORDS = splitFields("is was are were ends ending in with starts starting begins beginning").toSet()
        private val NOT_COUNTED = splitFields(
            "is was has does goes ships arrives departs leaves shows needs blocks remains includes contains says reads starts ends closes opens runs takes comes this his its us as yes plus minus less"
        ).toSet()
        private val NUMBERED = splitFields(
            "ref reference serial account order invoice tracking part model phone tel fax id room flight case ticket policy licence license booking customer vat tax reg registration"
        ).toSet()
        private val DATE_BEFORE = splitFields(
            "on dated due until till by since from before after for shipped delivered arriving arrives arrive arrived expires expired ends ending starts starting begins beginning monday tuesday wednesday thursday friday saturday sunday mon tue tues wed thu thur thurs fri sat sun"
        ).toSet()
        private val CLASSIC_FRACTIONS = setOf(2, 3, 4, 5, 6, 8, 10, 16, 32, 64, 100)
        private val RATIO_WORDS = splitFields("ratio ratios scale odds aspect mix split proportion").toSet()
        private val DURATION_WORDS = splitFields("lasted took duration runtime recording video clip track lap pace length long").toSet()
        private val CLOCK_WORDS = splitFields(
            "window slot open opens opening hours shift session served service available booked appointment delivery arrive arrives arriving"
        ).toSet()
        private val CAPITAL_WORDS = splitFields(
            "IN ON AT TO OF BY OR IS AS IF NO SO WE HE MY ME DO GO UP AN AM PM BE IT US THE AND FOR BUT NOT ALL"
        ).toSet()
        private val SHORT_WORDS = splitFields("my to in on of go up no do me we us it is at by be so or an as if he hi ok").toSet()
        private val CLAUSE_OPENERS = splitFields(
            "if elif while when whenever where whether that because since as and or but so then think thinks thought know knows say says said suppose assume means implies hence thus therefore although though unless until once else also clearly obviously indeed here now again first next finally similarly otherwise however moreover"
        ).toSet()
        private val SEPARATORS = mapOf(
            "." to "dot", "/" to "slash", "@" to "at", "-" to "dash", "_" to "underscore",
            ":" to "colon", "=" to "equals", "&" to "and", "+" to "plus"
        )
        private val AREA_OVERRIDE = mapOf("in" to UnitEntry("inch", "inches"))
        private val IRREGULAR_COUNTED = setOf("people", "men", "women", "children", "feet", "miles")
        private val SHORT_BUZZ_WORDS = setOf("Ss", "ss", "Zz", "zz")
        private val CONTEXT_LOWER_ABBREVS = setOf("mar", "sun", "sat", "jan", "dec", "max", "min", "est", "no")
        private val EST_MIN_MAX = setOf("max", "min", "est")
        private val PUNCT_REPLACEMENTS = listOf(
            "‘" to "'", "’" to "'", "‚" to "'", "‛" to "'", "`" to "'", "´" to "'",
            "“" to "\"", "”" to "\"", "„" to "\"", "‟" to "\"", "«" to "\"", "»" to "\"",
            "–" to "—", "―" to "—", "[" to "(", "]" to ")"
        )
        private val ACCENT_DECIDES = mapOf(
            "résumé" to "R EH1 Z AH0 M EY2",
            "resumé" to "R EH1 Z AH0 M EY2",
            "exposé" to "EH2 K S P OW0 Z EY1",
            "rosé" to "R OW0 Z EY1",
            "pâté" to "P AA0 T EY1",
            "maté" to "M AA1 T EY2",
            "saké" to "S AA1 K EY2",
            "lamé" to "L AA0 M EY1"
        )
        private val LETTER_FORMS = mapOf(
            'ß' to "ss", 'æ' to "ae", 'Æ' to "Ae", 'œ' to "oe", 'Œ' to "Oe",
            'ø' to "o", 'Ø' to "O", 'đ' to "d", 'ł' to "l", 'Ł' to "L"
        )

        private const val HALF_DAY = """(?:\s?([AaPp])\.[Mm]\.?|\s?([AaPp])[Mm]\b)"""
        private const val AMOUNT = """(?<whole>\d{1,3}(?:,\d{3})+|\d+)(?:\.(?<fraction>\d+))?"""
        private const val CURRENCY_SIGNS = """[\${'$'}£€¥₹]"""
        private const val SIGN_AFTER = """$CURRENCY_SIGNS(?![\w\${'$'}£€¥₹])|(?:$CURRENCY_CODES)(?![A-Za-z])"""
        private const val ZONES = "ET|CT|MT|PT|EST|EDT|CST|CDT|MST|MDT|PST|PDT|GMT|UTC|BST|CET|CEST|IST|AEST|AEDT|JST"
        private const val SIZES = "XXXL|XXL|XXS|XL|XS|S|M|L"
        private const val LENGTHS = "mm|cm|km|m|ft|in|inch|inches|feet|foot|metres?|meters?|yards?|yd|px|pixels?"
        private const val VERSIONED = "version|ver|release|firmware|patch|kernel|build|python|node|nodejs|ios|ipados|macos|watchos|tvos|android|" +
            "chrome|firefox|safari|java|php|ruby|rust|swift|kotlin|golang|django|rails|react|angular|vue|docker|" +
            "kubernetes|ubuntu|debian|fedora|windows|linux|postgres|postgresql|mysql|redis|numpy|pytorch|tensorflow|cuda|" +
            "xcode|gcc|clang|unity|minecraft|typescript|bluetooth|usb|hdmi|opengl|vulkan|directx|upgrade[ds]?|update[ds]?|downgrade[ds]?"

        private val MONEY_REGEX = Regex(
            """(?:(?<![\w.])(?<minus>-)\s?)?(?<symbol>$CURRENCY_SIGNS|(?<![A-Za-z])(?:$CURRENCY_CODES)(?![A-Za-z]))\s?(?<inner>-)?$AMOUNT(?:\s?(?<scale>thousand|million|billion|trillion|bn|[kKmMbB])(?![A-Za-z]))?"""
        )
        private val MONEY_AFTER_REGEX = Regex(
            """(?:(?<![\w.])(?<minus>-)\s?)?(?<![\w.,^])(?<whole>\d{1,3}(?:,\d{3})+|[1-9]\d{0,2}(?: \d{3})+|\d+)(?:\.(?<fraction>\d+))?\s?(?<symbol>$SIGN_AFTER)"""
        )
        private val RANGE_BEFORE_SIGN_REGEX = Regex("""(?<![\w.,-])(\d[\d,]*(?:\.\d+)?)-(?=\d[\d,]*(?:\.\d+)?\s?(?:$SIGN_AFTER))""")
        private val CONTINENTAL_REGEX = Regex("""(?<![\w.,])([1-9]\d{0,2}(?:\.\d{3})+),(\d{1,2})(?!\d|[.,]\d)""")
        private val COMMA_AFTER_SIGN_REGEX = Regex("""((?:$CURRENCY_SIGNS|(?<![A-Za-z])(?:$CURRENCY_CODES))\s?-?\d+),(\d{1,2})(?!\d|[.,]\d)""")
        private val COMMA_BEFORE_SIGN_REGEX = Regex("""(?<![\w.,])(\d+),(\d{1,2})(?=\s?(?:%|$SIGN_AFTER))""")
        private val FORMULA_END_REGEX = Regex(
            """(?<![\w\$])(?<!\d\s)\$(?:(?=[^\s\d\$.,;:!?)])[^$\n]{0,80}|(?=\d)[^$\n]{0,80}[=^_\\{}+*/<>][^$\n]{0,80}|(?=\s)[^$\n]{0,80}[=^_\\{}+*<>][^$\n]{0,80})\d\s?\$(?![\w\$])"""
        )
        private val VULGAR_REGEX = Regex("""(?<![\d.,/])(?:(\d+)\s?)?([½⅓⅔¼¾⅕⅖⅗⅘⅙⅚⅐⅛⅜⅝⅞⅑⅒])""")
        private val AREA_REGEX = Regex("""(?<![\w.])(\d[\d,]*(?:\.\d+)?)\s?(km|cm|mm|m|ft|mi|yd|in)([²³])""")
        private val AREA_PLAIN_REGEX = Regex("""(?<![\w.])(\d[\d,]*(?:\.\d+)?)\s?(km|cm|mm|m|ft)([23])(?![\w])""")
        private val COMBINING_NON_ASCII_REGEX = Regex("""[^\x00-\x7F]""")
        private val ACCENTED_REGEX = Regex("""\b(${ACCENT_DECIDES.keys.joinToString("|") { Regex.escape(it) }})(s?)\b""", RegexOption.IGNORE_CASE)
        private val DIGIT_EN_DASH_REGEX = Regex("""(?<=\d)–(?=\d)""")
        private val DAY_RANGE_REGEX = Regex("""\b($DAY_PATTERN|$MONTH_PATTERN)\b(\.?)\s?[-–]\s?($DAY_PATTERN|$MONTH_PATTERN)\b(\.?)""")
        private val INLINE_REGEX = Regex("""([A-Za-z']+)?\{([^{}]*)\}""")
        private val ADDRESS_REGEX = Regex(
            """(?<url>(?:https?://|www\.)[^\s<>\"']+)|(?<mail>[\w.+-]+@[\w-]+(?:\.[\w-]+)+)|(?<file>(?<![\w@./-])(?<folder>/?(?:[\w~-]+/)+)?(?<stem>[\w-]+(?:\.[\w-]+)*)\.(?<ending>[A-Za-z][A-Za-z0-9]{0,9})(?![\w-])(?<path>/[^\s<>\"']*)?)"""
        )
        private val URL_PREFIX_REGEX = Regex("""^(?:https?://)?(?:www\.)?""")
        private val EMOJI_REGEX = Regex("""[\x{1F000}-\x{1FAFF}\x{2600}-\x{27BF}\x{1F1E6}-\x{1F1FF}\x{2190}-\x{21FF}\x{2B00}-\x{2BFF}\x{FE0F}\x{200D}\x{20E3}]+""")
        private val EMOTICON_REGEX = Regex(
            """(?<![A-Za-z0-9])(?:[:;=]['^-]?[DPpOo3|/\\*\]\[}{><]+|[)(\]\[][-^']?[:;=]|<3+|</3|\^_?\^|-_-|[oO]_[oO]|>_<|T_T|\\o/|:'[()])(?![A-Za-z0-9])|[:;]['^-]?[)(]+|(?<![A-Za-z0-9)])=['^-]?[)(]+|=['^-]?[)(]+(?![A-Za-z0-9(.$-])|(?<=[A-Za-z]{2})<3+(?![.,]?\d)"""
        )
        private val ELLIPSIS_REGEX = Regex("""\.{3,}""")
        private val SPACED_MINUS_EQUALS_REGEX = Regex("""(?<=\d)\s-\s(?=\d[\d.,]*\s?=)""")
        private val JOINED_MINUS_EQUALS_REGEX = Regex("""(?<![\d.,/-])(\d[\d.,]*)-(?=\d[\d.,]*=)""")
        private val EM_DASH_RUN_REGEX = Regex("""-{2,}|\s-\s""")
        private val WITHOUT_SLASH_REGEX = Regex("""\bw/o\b""", RegexOption.IGNORE_CASE)
        private val WITH_SLASH_REGEX = Regex("""\bw/(?=\s|$)""", RegexOption.IGNORE_CASE)
        private val NA_SLASH_REGEX = Regex("""\bn/a\b""", RegexOption.IGNORE_CASE)
        private val COMPARISON_TRIGGER_REGEX = Regex("""[<>≥≤≠]|!=""")
        private val ANGLES_REGEX = Regex(
            """(?<![\w)$END$IS_CHAR])<[A-Za-z0-9/!?][^<>(){}+*;|\n]*>|(?<=[\w$END$IS_CHAR])<[^<>(){}+*;|\n]{1,80}>(?![\w$])|</?[A-Za-z][\w-]+/?>"""
        )
        private val COMPARED_REGEX = Regex("""(?<gap>[ \t]?)(?<sign>>=|<=|!=|[<>≥≤≠])(?<gap2>[ \t]?)""")
        private val VALUE_BEFORE_REGEX = Regex("""(?:(?<![\w.,])\d[\d.,]*%?|(?<![\w'’.-])[A-Za-z]|[)\]])$""")
        private val VALUE_AFTER_REGEX = Regex("""(?:[-+]?[$£€¥₹]?\d[\d.,]*%?(?!\w)|\.\d|[A-Za-z](?![\w'’])|[(\[])""")
        private val TRAILING_WORD_REGEX = Regex("""[A-Za-z']+$""")
        private val CENTS_REGEX = Regex("""(?<![\w.])(\d[\d,]*(?:\.\d+)?)\s?¢""")
        private val CLOCK_ZONE_REGEX = Regex("""(\d{1,2}:[0-5]\d(?:\s?[AaPp]\.?[Mm]\.?)?|\b\d{1,2}\s?[AaPp]\.?[Mm]\.?)\s($ZONES)\b""")
        private val DOT_AMPM_TIME_REGEX = Regex("""(?<![\d.,:])(\d{1,2})\.([0-5]\d)(?=\s?[AaPp]\.?[Mm]\b)""")
        private val DOT_TIME_RANGE_REGEX = Regex("""(?<![\d.,:])(\d{1,2})\.(00|15|30|45)(\s?(?:to|until|till|and|[-—])\s?)(\d{1,2})\.(00|15|30|45)(?!\d|\.\d)""")
        private val CLOCK_RANGE_HYPHEN_REGEX = Regex("""(\d{1,2}:[0-5]\d(?:\s?[AaPp]\.?[Mm]\.?)?|\b\d{1,2}\s?[AaPp]\.?[Mm]\.?)\s?[-—]\s?(?=\d{1,2}(?::[0-5]\d|\s?[AaPp]\.?[Mm]\b))""")
        private val RATIO_REGEX = Regex("""(?<![\d:.,])(\d{1,3}):(\d{1,3}(?:,\d{3})+|\d+)(?![\d:]|[.,]\d)""")
        private val TIME_COLON_REGEX = Regex("""(?<![\d:])(\d{1,2}):([0-5]\d)(?::([0-5]\d))?$HALF_DAY?(?![\d:])""")
        private val TIME_SIMPLE_HALF_REGEX = Regex("""(?<![\d.:,])(\d{1,2})$HALF_DAY(?![A-Za-z])""")
        private val SLASH_PAIR_REGEX = Regex("""(?<![\d/.])(\d{1,2})/(\d{1,2})(?:/(?:\d{4}|\d{2}))?(?![\d/])""")
        private val SLASH_FULL_DATE_SCAN_REGEX = Regex("""(?<![\d/])\d{1,2}/\d{1,2}/(?:\d{4}|\d{2})(?![\d/])""")
        private val ISO_DASH_DATE_REGEX = Regex("""(?<![\d-])(\d{4})-(\d{1,2})-(\d{1,2})(?![\d-])""")
        private val ISO_SLASH_DATE_REGEX = Regex("""(?<![\d/])(\d{4})/(\d{1,2})/(\d{1,2})(?![\d/])""")
        private val DOT_DATE_REGEX = Regex("""(?<![\d.])(\d{1,2})\.(\d{1,2})\.(\d{4})(?!\d|\.\d)""")
        private val SLASH_DATE_REGEX = Regex("""(?<![\d/])(\d{1,2})/(\d{1,2})/(\d{4}|\d{2})(?![\d/])""")
        private val MONTH_DAY_RANGE_REGEX = Regex("""\b($MONTH_PATTERN)\.?\s+(\d{1,2})(?:st|nd|rd|th)?\s?[-—]\s?(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(\d{4}))?(?![\d:])""")
        private val DAY_MONTH_RANGE_REGEX = Regex("""(?<![\d.,/:-])(\d{1,2})(?:st|nd|rd|th)?\s?[-—]\s?(\d{1,2})(?:st|nd|rd|th)?\s+($MONTH_PATTERN)\b(?:,?\s+(\d{4}))?""")
        private val MONTH_DAY_REGEX = Regex("""\b($MONTH_PATTERN)\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(\d{4}))?(?![\d:])""")
        private val DAY_MONTH_REGEX = Regex("""(?<![\d.,/:-])(\d{1,2})(?:st|nd|rd|th)?\s+($MONTH_PATTERN)\b(\.(?=\s+[a-z\d]))?(?:,?\s+(\d{4}))?""")
        private val PHONE_FULL_REGEX = Regex("""(?<![\d-])(?:\+?(1)[-.\s])?\(?(\d{3})\)?[-.\s](\d{3})[-.\s](\d{4})(?![\d-])""")
        private val PHONE_SHORT_REGEX = Regex("""(?<![\w.,-])(\d{3})-(\d{4})(?![\w-])""")
        private val VERSION_DOTTED_REGEX = Regex("""(?<![\w.])([vV])?(\d+(?:\.\d+){2,})(?:-(\d+)(?![\w-]|\.\d))?(?![\w])""")
        private val VERSION_V_MINOR_REGEX = Regex("""(?<![\w.])([vV])(\d+)\.(\d{2,3})(?!\d|\.\d|\w)""")
        private val VERSIONED_SW_REGEX = Regex(
            """\b($VERSIONED)(\.?\s(?:(?:from|to)\s)?)(\d+)\.(\d{2,3})(?:(\s(?:to|or|and)\s)(\d+)\.(\d{2,3}))?(?!\d|\.\d|\s?%|\s(?:percent|million|billion)\b)""",
            RegexOption.IGNORE_CASE
        )
        private val CODE_REGEX = Regex("""(?<![\w.,/-])(#)?([A-Za-z0-9]+(?:-[A-Za-z0-9]+)+)(?![\w-]|[.,]\d)""")
        private val SLASHED_GROUPS_REGEX = Regex("""(?<![\w.,/-])(\d+(?:/\d+){2,})(?![\w/]|[.,]\d)""")
        private val GROUPED_REGEX = Regex(
            """(?<![\w.,:/#+-])(?<plus>\+)?(?:(?<lead>[A-Z]{2}) )?(?<core>[A-Z0-9]*\d[A-Z0-9]*(?: [A-Z0-9]*\d[A-Z0-9]*)+)(?![\w]|[.,:/-]\d|\s?[%°])"""
        )
        private val LEADING_MINUS_REGEX = Regex("""(?<![\w.])-(?=\d)""")
        private val BY_DIMENSION_REGEX = Regex("""(?:(?<=\d)\s?[xX×]|×)\s?(?=\d[\d.,]*\s?(?:$LENGTHS)\b)""")
        private val TIMES_X_REGEX = Regex("""(?<=\d)\s[xX×]\s(?=\d)""")
        private val CHAT_ALNUM_REGEX = Regex("""(?<![\w/'])[A-Za-z0-9/]*[0-9/][A-Za-z0-9/]*(?![\w/'])""")
        private val DECADE_PLURAL_REGEX = Regex("""(?<![\w.])'?(\d{2}|\d{4})'?s\b""")
        private val ORDINAL_REGEX = Regex("""(?<![\w.])(\d+)(?:st|nd|rd|th)\b""")
        private val VIDEO_RES_REGEX = Regex("""(?<![\w.])(144|240|360|480|540|576|720|900|1080|1440|2160|4320)([pi])\b""")
        private val PERCENT_REGEX = Regex("""(\d[\d,]*(?:\.\d+)?)\s?%""")
        private val MIXED_FRACTION_REGEX = Regex("""(?<![\d/.,-])(\d+) (\d)/(2|3|4|5|6|8|10|16)(?![\d/]|\.\d)""")
        private val FRACTION_REGEX = Regex("""(?<![\d/.])(\d+)/(\d+)(?![\d/]|\.\d)""")
        private val YEAR_RANGE_REGEX = Regex("""(?<![\w.,-])(\d{4})[-–](\d{4})(?![\w.,-])""")
        private val NUMBER_RANGE_REGEX = Regex("""(?<![\w.,-])(\d+)[-–](\d+)(?![\w-]|[.,]\d)""")
        private val MULT_X_REGEX = Regex("""(?<![\w.])(\d+)x\b""")
        private val POWER_CARET_REGEX = Regex("""(?<=\d)\^(?=\d)""")

        private const val SIGN = """[<>+*/^≤≥≠≈×÷±]"""
        private const val SPACED_SIGN = """ [<>+*≤≥≠≈×÷±] """
        private const val NO_PHRASE = """(?![\w'’-]|\s+(?!(?:and|or|then|if|when|where|while|for|is|are|was|but|so|in|to)\b)[A-Za-z])"""
        private val LETTER_PLACE_REGEXES = listOf(
            """(?<![\w'’.-])([Aakur])(?=$IS_CHAR?\s?[<>!=]?=)""",
            """[<>!=]?=\s?([Aakur])$NO_PHRASE""",
            """(?<![\w'’.-])([Aakur])(?=$IS_CHAR?$SIGN(?:[\w($]|\.\d))""",
            """(?<=[\w)$IS_CHAR]$SIGN)(?<![Ww]/)([Aakur])(?![\w'’-])""",
            """(?<![\w'’.-])([Aakur])(?=$IS_CHAR?$SPACED_SIGN(?:[A-Za-z]|\d[\d.,]*)(?![\w'’]))""",
            """(?<![\w'’.])(?:[A-Za-z]|\d[\d.,]*)$IS_CHAR?$SPACED_SIGN([Aakur])$NO_PHRASE""",
            """(?<=\()([Aakur])(?=\)|, )""",
            """(?<=, )([Aakur])(?=\))""",
            """(?:(?<=\s)|^)([akur])(?=\)\s)"""
        ).map { Regex(it) }

        private val JOINED_COMPARISON_REGEX = Regex("""(?<=[\w)$END$IS_CHAR])[<>](?=[\w($SPELL]|\.\d| minus \d)""")
        private val FIGURE_BEFORE_REGEX = Regex("""(?<![\w.,])\d[\d.,]*%?$""")
        private val FIGURE_AFTER_REGEX = Regex("""^(?:\d[\d.,]*%?(?!\w)|\.\d| minus \d)""")
        private val LETTER_BEFORE_REGEX = Regex("""(?:(?<![\w'’.])[A-Za-z]|[)$END])$""")
        private val LETTER_AFTER_REGEX = Regex("""^(?:[A-Za-z](?![\w'’])|[($SPELL])""")
        private val SIZE_RANGE_REGEX = Regex("""(?<![\w-])($SIZES)-($SIZES)(?![\w-])""")
        private val HASH_DIGIT_REGEX = Regex("""#(?=\d)""")
        private val HASH_CODE_REGEX = Regex("""#(?=[A-Z]{1,4}-?\d)""")
        private val HASH_WORD_REGEX = Regex("""#(?=[A-Za-z])""")
        private val TILDE_APPROX_REGEX = Regex("""~(?=\s?\d)""")
        private val ASCII_COMPARISON_REGEX = Regex("""(?<=[\w\s$END$IS_CHAR])(>=|<=|!=)(?=[\w\s$SPELL])""")
        private val TI_GRAPHICS_REGEX = Regex("""(?<=\d) Ti\b""")
        private val REF_NO_REGEX = Regex("""\b([Rr])ef\.\s?[Nn]o\.(?=\s)""")
        private val SPACED_DOTTED_REGEX = Regex("""(?<![\w.])(?:[A-Z]\.(?: [A-Z]\.)+|[Ee]\. g\.|[Ii]\. e\.)""")
        private val ABBREVIATION_TOKEN_REGEX = Regex("""\b([A-Za-z]{1,6})\b(\.?)(?![A-Za-z'’])""")
        private val GLUED_REGEX = Regex("""(?<![\w'.])(?=[A-Za-z0-9]*[A-Za-z])(?=[A-Za-z0-9]*\d)[A-Za-z0-9]+(?![\w']|\.\d)""")
        private val GENERAL_NUMBER_REGEX = Regex("""(?<![\w.])\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?|(?<![\w.])\.\d+""")
        private val ALPHA_SLASH_ALPHA_REGEX = Regex("""(?<=[A-Za-z])/(?=[A-Za-z])""")
        private val ANGLE_COMP_REGEX = Regex("""(?<=\d)$IS_CHAR?\s?[<>]\s?(?=\d)|(?<=\s)[<>](?=\s)""")
        private val SYMBOL_WORDS_REGEX = Regex(SYMBOL_WORDS.keys.joinToString("|") { Regex.escape(it) })

        private val TOKEN_SCAN_REGEX = Regex(
            """$SPELL([A-Za-z ]+)$END|$INLINE(.)$INLINE|('?[A-Za-z]+(?:'[A-Za-z]+)*)|(\d+)|(-)|(\S)"""
        )
        private val UPPER_RUN_REGEX = Regex("""[A-Za-z]{2,}""")
        private val TRAILING_ACRONYM_REGEX = Regex("""[a-z]+(?:[A-Z][a-z]+)*[A-Z]{2,}(?:'s)?""")
        private val CAMEL_PART_REGEX = Regex("""[A-Z]?[a-z']+|[A-Z]+(?![a-z])""")
        private val ALPHA_OR_DIGIT_REGEX = Regex("""[A-Za-z]+|\d+""")
        private val ADDRESS_PIECE_REGEX = Regex("""[A-Za-z]+|\d+|.""")
        private val ADDRESS_CAMEL_REGEX = Regex("""[A-Z]?[a-z]+|[A-Z]+(?![a-z])""")
        private val WORD_CHARS_REGEX = Regex("""[A-Za-z']+""")
        private val WORD_ONLY_REGEX = Regex("""[A-Za-z]+""")
        private val AFTER_WORD_REGEX = Regex("""\s*([A-Za-z]+)""")
        private val NEXT_ALNUM_REGEX = Regex("""\s*([A-Za-z]+|\d)""")
        private val CAP_BEFORE_REGEX = Regex("""[A-Z][a-z]+\s+$""")
        private val PREV_WORD_REGEX = Regex("""([A-Za-z]+)\.?\s+$""")
        private val CAP_CODE_BEFORE_REGEX = Regex("""(?<![A-Za-z])([A-Z]{2,5}) $""")
        private val COUNTED_PLURAL_END_REGEX = Regex("""(?:[^s]s|people|men|women|children|feet|miles)$""")
        private val DOT_DIGIT_AFTER_REGEX = Regex("""^\.\s?\d""")
        private val DIGIT_ALPHA_REGEX = Regex("""\d+[A-Za-z]+""")
        private val ORDINAL_SUFFIX_REGEX = Regex("""\d+(?:s|st|nd|rd|th)""")
        private val FOLLOWING_LETTER_REGEX = Regex("""^\s*[A-Za-z]""")
        private val TAIL_SOUND_END_REGEX = Regex("""^[.!?…,;:—"')]*(?:\s|$)""")
        private val REPLY_TAIL_REGEX = Regex("""^(?:[.?…,;—]*["']?(?:\s|$)|!+["']?\s*$)""")
        private val SENTENCE_CLAUSE_SPLIT_REGEX = Regex("""[.!?;…]\s|[()"]""")

        private fun splitFields(s: String): List<String> = s.trim().split(WHITESPACE_SPLIT_REGEX).filter { it.isNotEmpty() }

        private fun isAllUpper(s: String): Boolean = s.any { it.isLetter() } && s.all { !it.isLetter() || it.isUpperCase() }

        private fun isPunctuationMark(ch: Char): Boolean = ch in ",;:!?—….\"'"

        private fun plainLetter(ch: Char): String {
            if (ch.code < 128 || !ch.isLetter()) return ch.toString()
            LETTER_FORMS[ch]?.let { return it }
            val nfkd = Normalizer.normalize(ch.toString(), Normalizer.Form.NFKD)
            val base = buildString {
                for (c in nfkd) {
                    if (Character.getType(c) != Character.NON_SPACING_MARK.toInt() &&
                        Character.getType(c) != Character.COMBINING_SPACING_MARK.toInt()
                    ) {
                        append(c)
                    }
                }
            }
            return if (base.isNotEmpty() && base.all { it.code < 128 && it.isLetter() }) base else ch.toString()
        }

        private fun withoutAngles(text: String): String {
            var cur = text
            while ('<' in cur && '>' in cur) {
                val next = ANGLES_REGEX.replace(cur) { m -> "$ANGLE_MARK${m.value.substring(1, m.value.length - 1)}$ANGLE_MARK" }
                if (next == cur) break
                cur = next
            }
            return cur
        }

        private fun comparedText(text: String, start: Int, rawMatch: String, words: String): String {
            val marked = rawMatch.startsWith(IS_CHAR) ||
                text.substring(0, start).trimEnd(' ').endsWith(IS_CHAR)
            return " ${if (marked) "is " else ""}$words "
        }

        private fun formatHalfDay(text: String, endPos: Int, fullMatch: String, dotted: String?, plain: String?): String {
            val tag = dotted ?: plain ?: return ""
            val following = text.substring(endPos).trimStart()
            val firstWord = WORD_CHARS_REGEX.find(following)?.value
            val closes = dotted != null && fullMatch.endsWith('.') &&
                (following.isEmpty() || (following[0].isUpperCase() && firstWord != null && firstWord.lowercase() in SENTENCE_STARTERS))
            return "$SPELL${tag.uppercase()}M$END${if (closes) " ." else ""} "
        }

        private fun beforeWords(text: String, pos: Int, count: Int = 4): List<String> {
            val window = text.substring(0, pos).takeLast(80)
            val clause = SENTENCE_CLAUSE_SPLIT_REGEX.split(window).lastOrNull() ?: ""
            return WORD_ONLY_REGEX.findAll(clause).map { it.value.lowercase() }.toList().takeLast(count)
        }

        private fun identifierContext(text: String, pos: Int): String? {
            val words = beforeWords(text, pos)
            if (words.isEmpty()) return null
            val last = words.last()
            if (last in PHONE_WORDS || (last in PHONE_LINKS && words.dropLast(1).takeLast(2).any { it in PHONE_WORDS })) {
                return "phone"
            }
            var idx = words.lastIndex
            while (idx > 0 && words[idx] in LINK_WORDS) idx--
            val w = words[idx]
            return when {
                w in PHONE_WORDS -> "phone"
                w in PIN_WORDS -> "pin"
                w in STRONG_WORDS -> "strong"
                w in WEAK_WORDS -> "weak"
                last == "enter" -> "enter"
                else -> null
            }
        }

        private fun decimalComma(text: String): String {
            return if (Regex("""^\d+,\d{1,2}$""").matches(text)) text.replace(',', '.') else text
        }

        private fun spelled(letters: String): String = "$SPELL$letters$END"

        private fun shortNumber(text: String): Boolean {
            if (text.startsWith('0')) return false
            val rest = text.drop(1)
            return text.length <= 2 || (rest.isNotEmpty() && rest.all { it == '0' })
        }

        private fun alnum(group: String, zero: String = "zero"): String {
            return ALPHA_OR_DIGIT_REGEX.findAll(group).joinToString(" ") { m ->
                val run = m.value
                if (run[0].isDigit()) digits(run, zero) else spelled(run)
            }
        }

        private fun digitGroups(groups: List<String>, zero: String = "zero"): String {
            if (groups.all { shortNumber(it) && it.length <= 2 }) {
                return groups.joinToString(" , ") { cardinal(it.toLong()) }
            }
            return groups.joinToString(" , ") { digits(it, zero) }
        }

        private fun addressDigits(text: String): String {
            if (text.length <= 2 && !(text.length == 2 && text[0] == '0')) return cardinal(text.toLong())
            if (text.length == 4) {
                val n = text.toIntOrNull()
                if (n != null && n in 1900..2099) return year(n)
            }
            return digits(text)
        }

        private fun versionPart(part: String): String = if (part.length > 2) digits(part) else numberWords(part)

        private fun minorPart(part: String): String {
            return if (part.startsWith('0')) digits(part, "oh") else cardinal(part.toLong())
        }

        private fun unstretched(word: String): List<String> {
            val tripleRegex = Regex("""(.)\1\1""")
            if (!tripleRegex.containsMatchIn(word)) return emptyList()
            val runRegex = Regex("""(.)\1{2,}""")
            fun cut(doubleInside: Boolean, doubleFinal: Boolean): String {
                return runRegex.replace(word) { m ->
                    val isFinal = m.range.last + 1 == word.length
                    val keepDouble = if (isFinal) doubleFinal else doubleInside
                    val ch = m.groups[1]!!.value
                    if (keepDouble) "$ch$ch" else ch
                }
            }
            val liked = Regex("""([lfsz])\1\1+$""").containsMatchIn(word) ||
                word.all { it == 'm' } ||
                Regex("""(.)\1{2,}$""").replace(word, "$1") == "to"
            return listOf(cut(true, liked), cut(true, !liked), cut(false, liked), cut(false, !liked)).distinct()
        }

        private fun isReplyContext(out: List<NormalizedToken>, place: Int): Boolean {
            val marks = ArrayList<String>(2)
            for (step in intArrayOf(-1, 1)) {
                var idx = place + step
                while (idx in out.indices) {
                    val tok = out[idx]
                    if (tok is NormalizedPunct && tok.mark in "\"'()") idx += step else break
                }
                if (idx !in out.indices) {
                    marks.add("")
                } else {
                    val tok = out[idx]
                    if (tok !is NormalizedPunct) return false
                    marks.add(tok.mark)
                    val beyondIdx = idx + step
                    val beyond = if (beyondIdx in out.indices) out[beyondIdx] else null
                    if (tok.mark == "," && beyond is NormalizedWord && beyond.text.length == 1 && beyond.text != "i") {
                        return false
                    }
                }
            }
            return !(marks[0] == "," && marks[1] == ",")
        }

        fun cardinal(number: Int): String = cardinal(number.toLong())

        fun cardinal(number: Long): String {
            if (number < 0) return "minus ${cardinal(-number)}"
            if (number < 20) return ONES[number.toInt()]
            if (number < 100) {
                val tens = (number / 10).toInt()
                val ones = (number % 10).toInt()
                return TENS[tens - 2] + if (ones != 0) " ${ONES[ones]}" else ""
            }
            if (number < 1000) {
                val hundreds = (number / 100).toInt()
                val rest = number % 100
                return "${ONES[hundreds]} hundred" + if (rest != 0L) " ${cardinal(rest)}" else ""
            }
            return cardinalBig(BigInteger.valueOf(number))
        }

        fun cardinalBig(number: BigInteger): String {
            if (number < BigInteger.ZERO) return "minus ${cardinalBig(number.negate())}"
            if (number < BigInteger.valueOf(1000L)) return cardinal(number.toLong())
            val max = BigInteger.valueOf(1000L).pow(SCALES.size + 1)
            if (number >= max) return digits(number.toString())
            var left = number
            val parts = ArrayList<String>()
            for (power in SCALES.size downTo 1) {
                val divisor = BigInteger.valueOf(1000L).pow(power)
                val qr = left.divideAndRemainder(divisor)
                val count = qr[0].toLong()
                left = qr[1]
                if (count > 0L) parts.add("${cardinal(count)} ${SCALES[power - 1]}")
            }
            if (left > BigInteger.ZERO) parts.add(cardinal(left.toLong()))
            return parts.joinToString(" ")
        }

        fun ordinal(number: Int): String = ordinal(number.toLong())

        fun ordinal(number: Long): String {
            val words = cardinal(number).split(' ').toMutableList()
            val last = words.last()
            words[words.lastIndex] = ORDINAL_SPECIALS[last]
                ?: if (last.endsWith("y")) "${last.dropLast(1)}ieth" else "${last}th"
            return words.joinToString(" ")
        }

        fun digits(text: String, zero: String = "zero"): String {
            return text.filter { it.isDigit() }.map { ch ->
                if (ch == '0') zero else ONES[ch - '0']
            }.joinToString(" ")
        }

        fun year(number: Int): String {
            if (number !in 1000..2999) return cardinal(number.toLong())
            val high = number / 100
            val low = number % 100
            if (low == 0) {
                return if (high % 10 == 0) cardinal(number.toLong()) else "${cardinal(high.toLong())} hundred"
            }
            if (high == 20 && low < 10) return "two thousand ${ONES[low]}"
            return cardinal(high.toLong()) + if (low < 10) " oh ${ONES[low]}" else " ${cardinal(low.toLong())}"
        }

        fun pairs(number: Int): String {
            val high = number / 100
            val low = number % 100
            if (number !in 100..9999 || (low == 0 && (high < 10 || high % 10 == 0))) {
                return cardinal(number.toLong())
            }
            if (low == 0) return "${cardinal(high.toLong())} hundred"
            return cardinal(high.toLong()) + if (low < 10) " oh ${ONES[low]}" else " ${cardinal(low.toLong())}"
        }

        fun numberWords(text: String): String {
            val cleaned = text.replace(",", "")
            val dotIdx = cleaned.indexOf('.')
            val whole = if (dotIdx >= 0) cleaned.substring(0, dotIdx) else cleaned
            val fraction = if (dotIdx >= 0) cleaned.substring(dotIdx + 1) else ""
            if (fraction.isNotEmpty()) {
                val wholeWords = if (whole.isNotEmpty()) cardinalBig(whole.toBigIntegerOrNull() ?: BigInteger.ZERO) else ""
                return "$wholeWords point ${digits(fraction)}"
            }
            if (whole.isEmpty()) return "zero"
            if ((whole.length > 1 && whole.startsWith('0')) || whole.length > 18) return digits(whole)
            return cardinalBig(whole.toBigIntegerOrNull() ?: return digits(whole))
        }

        fun durationWords(hours: Int, minutes: Int, seconds: Int): String {
            val parts = listOf(hours to "hour", minutes to "minute", seconds to "second")
                .filter { it.first != 0 }
                .map { (count, name) -> "${cardinal(count.toLong())} ${if (count == 1) name else "${name}s"}" }
            return when {
                parts.isEmpty() -> "zero seconds"
                parts.size == 1 -> parts[0]
                else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
            }
        }

        private fun pluralOf(words: String): String {
            val sp = words.lastIndexOf(' ')
            val head = if (sp >= 0) words.substring(0, sp) else ""
            var last = if (sp >= 0) words.substring(sp + 1) else words
            last = if (last.endsWith('y')) "${last.dropLast(1)}ies" else "${last}s"
            return if (head.isNotEmpty()) "$head $last" else last
        }

        private fun fractionWords(top: Long, bottom: Long, article: Boolean = false): String {
            val special = FRACTION_SPECIALS[bottom]
            val (one, many) = special ?: (ordinal(bottom) to "${ordinal(bottom)}s")
            if (top != 1L) return "${cardinal(top)} $many"
            val prefix = if (article) (if (one.isNotEmpty() && one[0] in "aeiou") "an " else "a ") else "one "
            return "$prefix$one"
        }
    }
}
