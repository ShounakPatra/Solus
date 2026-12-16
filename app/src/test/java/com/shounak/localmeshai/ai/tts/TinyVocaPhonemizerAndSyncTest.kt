package com.shounak.localmeshai.ai.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.roundToLong

class TinyVocaPhonemizerAndSyncTest {

    // Exact IPA strings extracted from upstream n4ze3m/tiny-voca phonemizer/lexicon.tsv (v4).
    private val upstreamFixtureLexicon: Map<String, String> = mapOf(
        "hello" to "h ə l ˈoʊ",
        "world" to "w ˈɜː l d",
        "cost" to "k ˈɔ s t",
        "costs" to "k ˈɔ s t s",
        "save" to "s ˈeɪ v",
        "pi" to "p ˈaɪ",
        "doctor" to "d ˈɑː k t ɚ",
        "smith" to "s m ˈɪ θ",
        "live" to "l ˈaɪ v",
        "lives" to "l ˈɪ v z",
        "main" to "m ˈeɪ n",
        "street" to "s t ɹ ˈiː t",
        "know" to "n ˈoʊ",
        "go" to "ɡ ˈoʊ",
        "going" to "ɡ ˈoʊ ɪ ŋ",
        "cat" to "k ˈæ t",
        "cats" to "k ˈæ t s",
        "dog" to "d ˈɔ ɡ",
        "dogs" to "d ˈɑː ɡ z",
        "box" to "b ˈɑː k s",
        "boxes" to "b ˈɑː k s ᵻ z",
        "pack" to "p ˈæ k",
        "packs" to "p ˈæ k s",
        "stop" to "s t ˈɑː p",
        "stopped" to "s t ˈɑː p t",
        "play" to "p l ˈeɪ",
        "played" to "p l ˈeɪ d",
        "want" to "w ˈɔ n t",
        "wanted" to "w ˈɔ n t ᵻ d",
        "more" to "m ˈoːɹ",
        "book" to "b ˈʊ k",
        "yesterday" to "j ˈɛ s t ɚ d ˌeɪ",
        "near" to "n ˈɪɹ",
        "concert" to "k ˈɑː n s ɚ t",
        "toy" to "t ˈɔɪ",
        "please" to "p l ˈiː z",
        "run" to "ɹ ˈʌ n",
        "kilometer" to "k ɪ l ˈɑː m ə ɾ ɚ",
        "kilometers" to "k ɪ l ˈɑː m ʌ ɾ ɚ z",
        "ten" to "t ˈɛ n",
        "twelve" to "t w ˈɛ l v",
        "fifty" to "f ˈɪ f t i",
        "twenty" to "t w ˈɛ n t i",
        "six" to "s ˈɪ k s",
        "five" to "f ˈaɪ v",
        "forty" to "f ˈɔːɹ ɾ i",
        "four" to "f ˈoːɹ",
        "three" to "θ ɹ ˈiː",
        "two" to "t ˈuː",
        "one" to "w ˈʌ n",
        "hundred" to "h ˈʌ n d ɹ ɪ d",
        "point" to "p ˈɔɪ n t",
        "today" to "t ə d ˈeɪ",
        "apple" to "ˈæ p əl",
        "rose" to "ɹ ˈoʊ z",
        "percent" to "p ɚ s ˈɛ n t",
        "december" to "d ᵻ s ˈɛ m b ɚ",
        "sixteenth" to "s ɪ k s t ˈiː n θ",
        "second" to "s ˈɛ k ə n d",
        "first" to "f ˈɜː s t",
        "test" to "t ˈɛ s t",
        "tests" to "t ˈɛ s t s",
        "pass" to "p ˈæ s",
        "passed" to "p ˈæ s t",
        "dollar" to "d ˈɑː l ɚ",
        "dollars" to "d ˈɑː l ɚ z",
        "cent" to "s ˈɛ n t",
        "cents" to "s ˈɛ n t s",
        "fifteen" to "f ɪ f t ˈiː n",
        "eat" to "ˈiː t",
        "don't" to "d ˈoʊ n t",
        "you're" to "j ˈʊɹ",
        "api" to "ˌeɪ p iː ˈaɪ"
    )

    private fun fixturePhonemizer(): TinyVocaPhonemizer = TinyVocaPhonemizer(upstreamFixtureLexicon)

    private fun wordSymbols(phones: List<Pair<Long, Long>>): List<String> =
        phones.map { (id, _) -> TinyVocaPhonemizer.VOCAB_SYMBOLS[id.toInt()] }

    // -------------------------------------------------------------------------
    // 1. Upstream Dizione v4 Golden-Reference Exact Token ID & Stress Tests
    // -------------------------------------------------------------------------

    @Test
    fun testGoldenReference_matchesUpstreamDizioneV4TokenIdsAndStress() {
        val phonemizer = fixturePhonemizer()

        data class GoldenCase(val text: String, val ids: LongArray, val stress: LongArray)

        val goldenCases = listOf(
            GoldenCase(
                text = "Hello world.",
                ids = longArrayOf(1, 31, 43, 35, 62, 3, 38, 58, 35, 20, 6, 2),
                stress = longArrayOf(0, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0, 0)
            ),
            GoldenCase(
                text = "Hello, it costs \$3.50.",
                ids = longArrayOf(
                    1, 31, 43, 35, 62, 5, 47, 19, 3, 21, 54, 27, 19, 27, 3, 25, 36, 49, 3,
                    20, 53, 35, 45, 28, 3, 51, 33, 20, 3, 23, 47, 23, 19, 48, 3, 27, 50, 33, 19, 27, 6, 2
                ),
                stress = longArrayOf(
                    0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0,
                    0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0
                )
            ),
            GoldenCase(
                text = "Save \$12.50 today.",
                ids = longArrayOf(
                    1, 27, 59, 24, 3, 19, 38, 50, 35, 24, 3, 20, 53, 35, 45, 28, 3,
                    51, 33, 20, 3, 23, 47, 23, 19, 48, 3, 27, 50, 33, 19, 27, 3, 19, 43, 20, 59, 6, 2
                ),
                stress = longArrayOf(
                    0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0,
                    0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0
                )
            ),
            GoldenCase(
                text = "Pi is 3.14.",
                ids = longArrayOf(1, 17, 60, 3, 47, 28, 3, 25, 36, 49, 3, 17, 61, 33, 19, 3, 38, 52, 33, 3, 23, 68, 6, 2),
                stress = longArrayOf(0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0)
            ),
            GoldenCase(
                text = "Dr. Smith lives at 10 Main St.",
                ids = longArrayOf(
                    1, 20, 53, 21, 19, 45, 3, 27, 32, 47, 25, 3, 35, 47, 24, 28, 3,
                    51, 19, 3, 19, 50, 33, 3, 32, 59, 33, 3, 27, 19, 36, 49, 19, 6, 2
                ),
                stress = longArrayOf(
                    0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0,
                    0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0
                )
            ),
            GoldenCase(
                text = "The apple and the book to eat and to go.",
                ids = longArrayOf(
                    1, 26, 47, 3, 51, 17, 74, 3, 51, 33, 20, 3, 26, 43, 3, 18, 56, 21, 3,
                    19, 56, 3, 49, 19, 3, 51, 33, 20, 3, 19, 43, 3, 22, 62, 6, 2
                ),
                stress = longArrayOf(
                    0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0,
                    0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0
                )
            ),
            GoldenCase(
                text = "I will read the book I read yesterday.",
                ids = longArrayOf(
                    1, 60, 3, 38, 47, 35, 3, 36, 49, 20, 3, 26, 43, 3, 18, 56, 21, 3,
                    60, 3, 36, 50, 20, 3, 37, 50, 27, 19, 45, 20, 59, 6, 2
                ),
                stress = longArrayOf(
                    0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0,
                    0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 2, 0, 0
                )
            ),
            GoldenCase(
                text = "They live near a live concert.",
                ids = longArrayOf(
                    1, 26, 59, 3, 35, 47, 24, 3, 33, 47, 36, 3, 44, 3,
                    35, 60, 24, 3, 21, 53, 33, 27, 45, 19, 6, 2
                ),
                stress = longArrayOf(
                    0, 0, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 0,
                    0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0
                )
            ),
            GoldenCase(
                text = "Please present the present.",
                ids = longArrayOf(
                    1, 17, 35, 49, 28, 3, 17, 36, 46, 28, 50, 33, 19, 3,
                    26, 43, 3, 17, 36, 50, 28, 43, 33, 19, 6, 2
                ),
                stress = longArrayOf(
                    0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0,
                    0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0
                )
            ),
            GoldenCase(
                text = "On 2026-12-16, it rose 25%.",
                ids = longArrayOf(
                    1, 54, 33, 3, 20, 46, 27, 50, 32, 18, 45, 3, 27, 47, 21, 27, 19, 49, 33, 25, 3,
                    19, 38, 50, 33, 19, 48, 3, 19, 38, 50, 33, 19, 48, 3, 27, 47, 21, 27, 5, 47, 19, 3,
                    36, 62, 28, 3, 19, 38, 50, 33, 19, 48, 3, 23, 60, 24, 3, 17, 45, 27, 50, 33, 19, 6, 2
                ),
                stress = longArrayOf(
                    0, 2, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0,
                    0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0,
                    0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0
                )
            )
        )

        for (case in goldenCases) {
            val res = phonemizer.phonemizeDirect(case.text)
            assertArrayEquals("Token IDs mismatch for '${case.text}' (got ${res.symbols})", case.ids, res.tokenIds)
            assertArrayEquals("Stress mismatch for '${case.text}'", case.stress, res.stress)
        }
    }

    // -------------------------------------------------------------------------
    // 2. Morphology, Contractions, OOV G2P, Numbers/Dates/Units & Homographs
    // -------------------------------------------------------------------------

    @Test
    fun testMorphologyRules_pluralsPossessivesPastAndParticiplesWithOnlyBaseForms() {
        val baseOnlyLexicon = mapOf(
            "cat" to "k ˈæ t",
            "dog" to "d ˈɑː ɡ",
            "box" to "b ˈɑː k s",
            "bus" to "b ˈʌ s",
            "stop" to "s t ˈɑː p",
            "play" to "p l ˈeɪ",
            "want" to "w ˈɔ n t",
            "run" to "ɹ ˈʌ n",
            "make" to "m ˈeɪ k"
        )
        val p = TinyVocaPhonemizer(baseOnlyLexicon)

        // Plurals conditioned on voicing/sibilant rather than blind 's'
        assertEquals("s", wordSymbols(p.wordToPhonemes("cats")).last())
        assertEquals("z", wordSymbols(p.wordToPhonemes("dogs")).last())
        assertEquals(listOf("b", "ɑː", "k", "s", "ᵻ", "z"), wordSymbols(p.wordToPhonemes("boxes")))

        // Possessives conditioned on voicing/sibilant
        assertEquals("s", wordSymbols(p.wordToPhonemes("cat's")).last())
        assertEquals("z", wordSymbols(p.wordToPhonemes("dog's")).last())
        assertEquals(listOf("b", "ʌ", "s", "ᵻ", "z"), wordSymbols(p.wordToPhonemes("bus's")))

        // Past-tense -ed (/t/, /d/, /ᵻd/)
        assertEquals("t", wordSymbols(p.wordToPhonemes("stopped")).last())
        assertEquals("d", wordSymbols(p.wordToPhonemes("played")).last())
        assertEquals(listOf("w", "ɔ", "n", "t", "ᵻ", "d"), wordSymbols(p.wordToPhonemes("wanted")))

        // Participles -ing
        assertEquals(listOf("ɹ", "ʌ", "n", "ɪ", "ŋ"), wordSymbols(p.wordToPhonemes("running")))
        assertEquals(listOf("m", "eɪ", "k", "ɪ", "ŋ"), wordSymbols(p.wordToPhonemes("making")))
    }

    @Test
    fun testOovSilentLettersVowelDigraphsAndProperNames() {
        val p = TinyVocaPhonemizer() // Empty lexicon: forces G2P + morphology

        val knight = wordSymbols(p.wordToPhonemes("knight"))
        assertEquals("Silent 'k' and 'gh' in knight", "n", knight.first())
        assertFalse(knight.contains("k"))

        val gnome = wordSymbols(p.wordToPhonemes("gnome"))
        assertEquals("Silent 'g' in gnome", "n", gnome.first())

        val thumb = wordSymbols(p.wordToPhonemes("thumb"))
        assertEquals("Silent final 'b' in thumb", "m", thumb.last())

        val make = wordSymbols(p.wordToPhonemes("make"))
        assertTrue("Magic silent-e diphthong in make -> $make", make.contains("eɪ"))

        val nation = wordSymbols(p.wordToPhonemes("nation"))
        assertTrue("Suffix '-tion' -> 'ʃ ə n' in nation -> $nation", nation.contains("ʃ"))

        val zephyr = p.wordToPhonemes("Zephyr")
        assertTrue("Proper name should have non-empty stressed phones", zephyr.isNotEmpty() && zephyr.any { it.second == 1L })
    }

    @Test
    fun testContractionsAcronymsAndNumbersDatesUnits() {
        val p = fixturePhonemizer()

        assertEquals(listOf("d", "oʊ", "n", "t"), wordSymbols(p.wordToPhonemes("don't")))
        assertEquals(listOf("w", "oʊ", "n", "t"), wordSymbols(p.wordToPhonemes("won't")))

        // Acronyms spelled letter-by-letter
        val api = wordSymbols(p.wordToPhonemes("API"))
        assertEquals(listOf("eɪ", "p", "iː", "aɪ"), api)

        val gpu = wordSymbols(p.wordToPhonemes("GPU"))
        assertEquals(listOf("dʒ", "iː", "p", "iː", "j", "uː"), gpu)

        // Larger numbers & currency & ordinal & time without mid-token period pauses
        val y2026 = p.phonemizeDirect("2026.")
        assertFalse("Year 2026 should not emit <unk>", TinyVocaPhonemizer.UNK_ID in y2026.tokenIds)
        assertTrue("2026 -> twenty twenty six", y2026.symbols.contains("t"))

        val dec = p.phonemizeDirect("Pi is 3.14.")
        assertEquals("Period between digits in 3.14 must become 'point', not period punct", 1, dec.tokenIds.count { it == TinyVocaPhonemizer.PUNCT_PERIOD_ID })

        val ord = p.phonemizeDirect("The 1st and 2nd tests passed.")
        assertFalse(TinyVocaPhonemizer.UNK_ID in ord.tokenIds)

        val unit = p.phonemizeDirect("24kHz and 50km.")
        assertFalse(TinyVocaPhonemizer.UNK_ID in unit.tokenIds)
        assertTrue("kilohertz should be spoken naturally, not <unk>", unit.symbols.contains("h"))
    }

    @Test
    fun testHomographsAndLiaisonContextSensitivity() {
        val p = fixturePhonemizer()

        val readFuture = p.phonemizeDirect("I will read the book.")
        val readPast = p.phonemizeDirect("I read yesterday.")
        // Present tense "read" = /ɹ iː d/, Past tense "read" = /ɹ ɛ d/
        assertTrue("Future 'read' should use /iː/ -> ${readFuture.symbols}", readFuture.symbols.contains("iː"))
        assertTrue("Past 'read' should use /ɛ/ -> ${readPast.symbols}", readPast.symbols.contains("ɛ"))

        val liveVerb = p.phonemizeDirect("They live here.")
        val liveAdj = p.phonemizeDirect("A live concert.")
        assertTrue("Verb 'live' uses /ɪ/ -> ${liveVerb.symbols}", liveVerb.symbols.contains("ɪ"))
        assertTrue("Adj 'live' uses /aɪ/ -> ${liveAdj.symbols}", liveAdj.symbols.contains("aɪ"))

        val windSentence = p.phonemizeDirect("Wind up the toy in the wind.")
        val windAiCount = windSentence.symbols.count { it == "aɪ" }
        val windShortICount = windSentence.symbols.count { it == "ɪ" }
        assertTrue(
            "Verb 'Wind up' uses /w aɪ n d/ and noun 'wind' uses /w ɪ n d/ -> ${windSentence.symbols}",
            windAiCount >= 1 && windShortICount >= 2
        )

        // Liaison: "the" + vowel -> ð ɪ, "the" + consonant -> ð ə; "to" + vowel -> t ʊ, "to" + consonant -> t ə
        val theApple = p.phonemizeDirect("the apple")
        val theBook = p.phonemizeDirect("the book")
        assertEquals("ɪ", theApple.symbols[2])
        assertEquals("ə", theBook.symbols[2])
    }

    @Test
    fun testCustomOverridesUnsupportedPhonemeAndCorruptedLexiconHandling() {
        val p = TinyVocaPhonemizer(initialOverrides = mapOf("solus" to "SH OW1 N AE2 K"))
        val custom = p.phonemizeDirect("Solus works.")
        assertTrue("Override should emit ʃ for Solus -> ${custom.symbols}", custom.symbols.contains("ʃ"))

        // Unsupported IPA symbol maps cleanly to <unk> without crashing
        val weird = TinyVocaPhonemizer(initialOverrides = mapOf("xyzzy" to "q̃"))
        val weirdRes = weird.phonemizeDirect("xyzzy")
        assertTrue(TinyVocaPhonemizer.UNK_ID in weirdRes.tokenIds)

        // Missing or HTML-corrupted lexicon files must be flagged invalid cleanly
        val missingFile = File("non_existent_lexicon_12345.tsv")
        val (missingMap, missingReport) = TinyVocaPhonemizer.validateAndLoadLexiconFile(missingFile)
        assertTrue(missingMap.isEmpty())
        assertFalse(missingReport.isValid)
        assertNotNull(missingReport.errorReason)

        val tempDir = Files.createTempDirectory("solus_lex_test").toFile().apply { deleteOnExit() }
        val htmlLex = File(tempDir, "html_lex.tsv").apply {
            writeText("<!DOCTYPE html><html><body>502 Bad Gateway</body></html>")
            deleteOnExit()
        }
        val (htmlMap, htmlReport) = TinyVocaPhonemizer.validateAndLoadLexiconFile(htmlLex)
        assertTrue(htmlMap.isEmpty())
        assertFalse(htmlReport.isValid)
        assertTrue(htmlReport.errorReason!!.contains("HTML", ignoreCase = true))

        val validLex = File(tempDir, "valid_lex.tsv").apply {
            writeText("hello\th ə l ˈoʊ\nworld\tw ˈɜː l d\n")
            deleteOnExit()
        }
        val (validMap, validReport) = TinyVocaPhonemizer.validateAndLoadLexiconFile(validLex)
        assertTrue(validReport.isValid)
        assertEquals(2, validMap.size)
    }

    // -------------------------------------------------------------------------
    // 3. Highlight Sync, Fractional Durations, Silence Trim & Clock Tracker Tests
    // -------------------------------------------------------------------------

    @Test
    fun testFractionalDoubleDurationsAndNonWordTokensPreventMidSentenceDrift() {
        val phonemizer = fixturePhonemizer()
        val prepared = SpeechTextMapper.map("Hello, world today.")
        val utt = phonemizer.phonemizePrepared(prepared).first()
        val tokenCount = utt.tokenIds.size

        // Fractional durations around 2.4 frames/token. Per-token truncation to 2L would lose 0.4 frames * N,
        // causing cumulative timeline drift mid-sentence!
        val fractional = DoubleArray(tokenCount) { 2.4 }
        val totalRawSamples = (fractional.sum() * SpeechTimelineBuilder.HOP_SAMPLES.toDouble()).roundToLong()

        val spans = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = utt,
            durations = fractional,
            audioSampleCount = totalRawSamples,
            cumulativeSampleOffset = 0L,
            utteranceId = "u-frac"
        )
        assertEquals(3, spans.size)
        // Punctuation and <sp> tokens MUST occupy samples between word spans (spans not jammed adjacent without gaps)
        assertTrue("First word start should reflect <bos> duration", spans[0].startSample >= (2.4 * 256).roundToLong() - 1)
        assertTrue("Comma + pause should separate Hello and world", spans[1].startSample > spans[0].endSample)
        assertTrue("Trailing period + <eos> must keep last word ending strictly before totalRawSamples", spans[2].endSample < totalRawSamples)

        // Exact fractional expectation vs true cumulative sample boundary (within 1 sample rounding)
        val expectedWorldStart = (utt.wordRanges[1].phonemeStart * 2.4 * 256.0).roundToLong()
        assertEquals(expectedWorldStart, spans[1].startSample)
    }

    @Test
    fun testLeadingSilenceTrimShiftsWordSampleSpansExactly() {
        val phonemizer = fixturePhonemizer()
        val prepared = SpeechTextMapper.map("Hello world.")
        val utt = phonemizer.phonemizePrepared(prepared).first()
        val rawSamples = FloatArray(10_000)
        // First 2,000 samples silent, speech in 2000..8999, last 1,000 silent
        for (i in 2_000 until 9_000) rawSamples[i] = 0.25f

        val trim = SpeechTimelineBuilder.trimSilenceWithOffset(
            samples = rawSamples,
            thresholdAbs = 0.01f,
            preservePaddingSamples = 200
        )
        assertEquals(1_800L, trim.leadingTrimmedSamples)
        assertEquals(10_000L, trim.untrimmedSampleCount)
        assertEquals(7_400, trim.samples.size)

        val durPerTok = 10_000.0 / (utt.tokenIds.size * 256.0)
        val durations = DoubleArray(utt.tokenIds.size) { durPerTok }

        val untrimmedSpans = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = utt,
            durations = durations,
            audioSampleCount = 10_000L
        )
        val trimmedSpans = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = utt,
            durations = durations,
            audioSampleCount = trim.samples.size.toLong(),
            cumulativeSampleOffset = 0L,
            utteranceId = "u-trim",
            leadingTrimmedSamples = trim.leadingTrimmedSamples,
            untrimmedAudioSampleCount = trim.untrimmedSampleCount
        )

        assertEquals(untrimmedSpans.size, trimmedSpans.size)
        for (idx in trimmedSpans.indices) {
            val expectedStart = (untrimmedSpans[idx].startSample - trim.leadingTrimmedSamples).coerceAtLeast(0L)
            val expectedEnd = (untrimmedSpans[idx].endSample - trim.leadingTrimmedSamples).coerceAtMost(trim.samples.size.toLong())
            assertEquals(expectedStart, trimmedSpans[idx].startSample)
            assertEquals(expectedEnd, trimmedSpans[idx].endSample)
        }
    }

    @Test
    fun testNormalizedTokensMapCleanlyToExactOriginalUiWordSpans() {
        val raw = "Dr. Smith paid \$12.50 in 2026 for 24kHz on-device audio."
        val prepared = SpeechTextMapper.map(raw)
        val phonemizer = fixturePhonemizer()
        val utt = phonemizer.phonemizePrepared(prepared).first()
        val dur = DoubleArray(utt.tokenIds.size) { 6.0 }
        val pcmSamples = utt.tokenIds.size * 6L * SpeechTimelineBuilder.HOP_SAMPLES
        val spans = SpeechTimelineBuilder.buildUtteranceSpans(utt, dur, pcmSamples)

        fun spanText(target: String): WordSampleSpan {
            val s = spans.firstOrNull { it.word.word == target }
            assertNotNull("Expected WordSampleSpan for '$target' in ${spans.map { it.word.word }}", s)
            return s!!
        }

        val drSpan = spanText("Dr.")
        val moneySpan = spanText("\$12.50")
        val yearSpan = spanText("2026")
        val khzSpan = spanText("24kHz")
        val hyphenSpan = spanText("on-device")

        assertEquals("Dr.", raw.substring(drSpan.word.displayStart, drSpan.word.displayEnd))
        assertEquals("\$12.50", raw.substring(moneySpan.word.displayStart, moneySpan.word.displayEnd))
        assertEquals("2026", raw.substring(yearSpan.word.displayStart, yearSpan.word.displayEnd))
        assertEquals("24kHz", raw.substring(khzSpan.word.displayStart, khzSpan.word.displayEnd))
        assertEquals("on-device", raw.substring(hyphenSpan.word.displayStart, hyphenSpan.word.displayEnd))

        // Mid-word samples inside "$12.50" (covering "twelve dollars and fifty cents") highlight "$12.50" only
        val midMoneySample = (moneySpan.startSample + moneySpan.endSample) / 2L
        val foundAtMid = SpeechTimelineBuilder.findWordAtSample(spans, midMoneySample)
        assertEquals("\$12.50", foundAtMid?.word?.word)
    }

    @Test
    fun testSpeedAdjustedAndMultiChunkQueueContinuity() {
        val phonemizer = fixturePhonemizer()
        val msg = "First sentence here. Second sentence next."
        val prepared = SpeechTextMapper.map(msg)
        val utts = phonemizer.phonemizePrepared(prepared)
        assertEquals(2, utts.size)

        // Simulate speed = 1.5f where ONNX returns shorter durations matching shorter PCM audio.
        val dur1 = DoubleArray(utts[0].tokenIds.size) { 4.0 }
        val pcm1 = (dur1.sum() * 256.0).roundToLong()
        val dur2 = DoubleArray(utts[1].tokenIds.size) { 4.5 }
        val pcm2 = (dur2.sum() * 256.0).roundToLong()

        val timeline = SpeechTimelineBuilder.buildMessageTimelineDoubles(
            listOf(
                Triple(utts[0], dur1, pcm1),
                Triple(utts[1], dur2, pcm2)
            )
        )
        val lastOfFirst = timeline.filter { it.word.sentenceIndex == 0 }.maxBy { it.endSample }
        val firstOfSecond = timeline.filter { it.word.sentenceIndex == 1 }.minBy { it.startSample }
        assertTrue("Second chunk must begin cleanly >= chunk1 pcmSamples", firstOfSecond.startSample >= pcm1)
        assertTrue("Strict monotonicity across chunk boundary", firstOfSecond.startSample > lastOfFirst.endSample)
        assertTrue("Timeline must never exceed total combined PCM", timeline.maxOf { it.endSample } <= pcm1 + pcm2)
    }

    @Test
    fun testPlaybackClockTracker_ignoresInitialPrerollAndMidSentenceGetTimestampGlitches() {
        val tracker = PlaybackClockTracker(sampleRate = 24_000)

        // 1. Startup HAL pre-roll: AudioTrack write head advances to 3,600 samples while getTimestamp is still false.
        // Cursor MUST stay at 0 so highlights do not race through words 1..2 before speaker audio begins!
        assertEquals(0L, tracker.update(hasTs = false, tsFramePosition = -1L, tsNanoTime = 0L, headFrames = 2_400L, nowNanoTime = 10_000_000L))
        assertEquals(0L, tracker.update(hasTs = false, tsFramePosition = -1L, tsNanoTime = 0L, headFrames = 3_600L, nowNanoTime = 20_000_000L))

        // 2. First valid hardware AudioTimestamp arrives: write head is 14,400, speaker position is 9,600 (200ms HAL latency).
        val s2 = tracker.update(hasTs = true, tsFramePosition = 9_600L, tsNanoTime = 50_000_000L, headFrames = 14_400L, nowNanoTime = 55_000_000L)
        assertTrue("Should align near speaker position 9,600..10,000, not head 14,400 (got $s2)", s2 in 9_600L..10_000L)

        // 3. Mid-sentence AudioTrack.getTimestamp() intermittently returns false while head jumps to 16,000.
        // Previously this snapped forward to 16,000 (+250 ms ahead of speaker)!
        val s3 = tracker.update(hasTs = false, tsFramePosition = -1L, tsNanoTime = 0L, headFrames = 16_000L, nowNanoTime = 70_000_000L)
        assertNotEquals(16_000L, s3)
        assertTrue("Mid-sentence glitch must remain below 11,500 (not jump to 16,000), got $s3", s3 < 11_500L)

        // 4. Subsequent valid timestamp resumes smoothly and monotonically without jumping backward.
        val s4 = tracker.update(hasTs = true, tsFramePosition = 11_200L, tsNanoTime = 110_000_000L, headFrames = 16_000L, nowNanoTime = 115_000_000L)
        assertTrue(s4 >= s3)
        assertTrue(s4 in 11_200L..11_500L)
    }
}
