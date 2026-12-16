package com.shounak.localmeshai.ai.tts

import android.app.Application
import androidx.compose.ui.graphics.Color
import com.shounak.localmeshai.ui.components.applyAuroraSpeechHighlight
import com.shounak.localmeshai.ui.components.computeSegmentRangesInDisplayText
import com.shounak.localmeshai.ui.components.formatMarkdownSegmentWithOffsetMap
import com.shounak.localmeshai.utils.ModelAnswerFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class TinyVocaManagerTest {

    @Test
    fun testCleanTextForSpeech_stripsThinkingTags() {
        val input = "<think>\nThinking about life...\n</think>Hello world! How are you?"
        val cleaned = TinyVocaManager.cleanTextForSpeech(input)
        assertEquals("Hello world! How are you?", cleaned)
        assertFalse(cleaned.contains("Thinking"))
    }

    @Test
    fun testCleanTextForSpeech_stripsCodeBlocks() {
        val input = "Here is the code:\n```python\nprint('hello')\n```\nIt works!"
        val cleaned = TinyVocaManager.cleanTextForSpeech(input)
        assertTrue(cleaned.contains("Code block omitted"))
        assertFalse(cleaned.contains("print('hello')"))
        assertTrue(cleaned.contains("It works!"))
    }

    @Test
    fun testCleanTextForSpeech_stripsMarkdownAndUrls() {
        val input = "# Title\nCheck this **bold** and *italic* link: https://huggingface.co/n4ze3m/tiny-voca"
        val cleaned = TinyVocaManager.cleanTextForSpeech(input)
        assertEquals("Title Check this bold and italic link:", cleaned)
        assertFalse(cleaned.contains("#"))
        assertFalse(cleaned.contains("**"))
        assertFalse(cleaned.contains("https://"))
    }

    @Test
    fun testCleanTextForSpeech_emptyOrBlank() {
        val input = "   <think>foo</think>   "
        val cleaned = TinyVocaManager.cleanTextForSpeech(input)
        assertTrue(cleaned.isBlank())
    }

    @Test
    fun testSpeechTextMapper_preservesExactDisplayOffsetsAroundMarkdownCodeAndLinks() {
        val raw = "Check **bold** words, `inlineCode`, and [Solus Docs](https://github.com/ShounakPatra/Solus) now."
        val prepared = SpeechTextMapper.map(raw)

        val wordsByText = prepared.words.associateBy { it.word }
        val bold = wordsByText.getValue("bold")
        assertEquals("bold", raw.substring(bold.displayStart, bold.displayEnd))

        val inline = wordsByText.getValue("inlineCode")
        assertEquals("inlineCode", raw.substring(inline.displayStart, inline.displayEnd))

        val solus = wordsByText.getValue("Solus")
        val docs = wordsByText.getValue("Docs")
        val now = wordsByText.getValue("now")
        assertEquals("Solus", raw.substring(solus.displayStart, solus.displayEnd))
        assertEquals("Docs", raw.substring(docs.displayStart, docs.displayEnd))
        assertEquals("now", raw.substring(now.displayStart, now.displayEnd))
        assertFalse(prepared.cleanText.contains("https://"))
        assertFalse(prepared.cleanText.contains("**"))
    }

    @Test
    fun testSpeechTextMapper_multiSentenceDisplayRangesAfterCodeFence() {
        val raw = "First sentence.\n```kotlin\nval x = 1\n```\nSecond **important** sentence!"
        val prepared = SpeechTextMapper.map(raw)

        val second = prepared.words.first { it.word == "Second" }
        val important = prepared.words.first { it.word == "important" }
        val sentenceWord = prepared.words.last { it.word == "sentence" }

        assertEquals("Second", raw.substring(second.displayStart, second.displayEnd))
        assertEquals("important", raw.substring(important.displayStart, important.displayEnd))
        assertEquals("sentence", raw.substring(sentenceWord.displayStart, sentenceWord.displayEnd))

        val lastSentence = prepared.sentences.last()
        assertTrue(lastSentence.displayRange.first <= second.displayStart)
        assertTrue(lastSentence.displayRange.last >= sentenceWord.displayEnd - 1)
    }

    @Test
    fun testPhonemizerAndDurationsTimeline_exact256HopAndMultiSentenceCumulativeOffsets() {
        val raw = "Hello Solus. Private AI!"
        val prepared = SpeechTextMapper.map(raw)
        val phonemizer = TinyVocaPhonemizer()
        val utterances = phonemizer.phonemizePrepared(prepared)
        assertEquals(2, utterances.size)
        assertTrue(utterances.all { it.tokenIds.size <= TinyVocaPhonemizer.MAX_MODEL_TOKENS })
        assertEquals(TinyVocaPhonemizer.BOS_ID, utterances[0].tokenIds.first())
        assertEquals(TinyVocaPhonemizer.EOS_ID, utterances[0].tokenIds.last())

        // Assign deterministic 2 frames per token for utterance 0, 3 frames per token for utterance 1.
        val dur0 = LongArray(utterances[0].tokenIds.size) { 2L }
        val audioSamples0 = dur0.sum() * SpeechTimelineBuilder.HOP_SAMPLES
        val dur1 = LongArray(utterances[1].tokenIds.size) { 3L }
        val audioSamples1 = dur1.sum() * SpeechTimelineBuilder.HOP_SAMPLES

        val timeline = SpeechTimelineBuilder.buildMessageTimeline(
            listOf(
                Triple(utterances[0], dur0, audioSamples0),
                Triple(utterances[1], dur1, audioSamples1)
            )
        )
        assertEquals(4, timeline.size)

        // Utterance 0 word 0 ("Hello") starts right after <bos> (index 1 -> 2 * 256 = 512)
        val w0 = timeline[0]
        assertEquals("Hello", w0.word.word)
        assertEquals(utterances[0].wordRanges[0].phonemeStart * 2L * 256L, w0.startSample)
        assertEquals(utterances[0].wordRanges[0].phonemeEnd * 2L * 256L, w0.endSample)

        // Utterance 1 word 0 ("Private") is offset by audioSamples0!
        val w2 = timeline[2]
        assertEquals("Private", w2.word.word)
        assertEquals(audioSamples0 + utterances[1].wordRanges[0].phonemeStart * 3L * 256L, w2.startSample)
        assertEquals(audioSamples0 + utterances[1].wordRanges[0].phonemeEnd * 3L * 256L, w2.endSample)
    }

    @Test
    fun testBuildUtteranceSpans_omittedDurationsFallsBackProportionallyOverAudioSize() {
        val prepared = SpeechTextMapper.map("Hello world.")
        val utterances = TinyVocaPhonemizer().phonemizePrepared(prepared)
        assertEquals(1, utterances.size)
        val utt = utterances[0]
        val totalAudioSamples = utt.tokenIds.size * 512L

        val spans = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = utt,
            durations = null, // Simulates custom checkpoint without durations output
            audioSampleCount = totalAudioSamples,
            cumulativeSampleOffset = 1000L
        )
        assertEquals(2, spans.size)
        assertTrue(spans[0].startSample >= 1000L)
        assertTrue(spans[0].endSample <= spans[1].startSample)
        assertTrue(spans[1].endSample <= 1000L + totalAudioSamples)
    }

    @Test
    fun testBinarySearchLookup_handlesBoundariesAndInterWordSilences() {
        val dummyWords = listOf(
            MappedSpokenWord(0, "Alpha", 0, 5, 0, 5, "", 0),
            MappedSpokenWord(1, "Beta", 6, 10, 6, 10, ",", 0),
            MappedSpokenWord(2, "Gamma", 12, 17, 12, 17, ".", 0)
        )
        val timeline = listOf(
            WordSampleSpan(dummyWords[0], 0, 18, startSample = 256L, endSample = 1024L),
            WordSampleSpan(dummyWords[1], 0, 18, startSample = 1536L, endSample = 2560L),
            WordSampleSpan(dummyWords[2], 0, 18, startSample = 2560L, endSample = 4096L)
        )

        // Leading <bos> silence
        assertNull(SpeechTimelineBuilder.findWordAtSample(timeline, 0L))
        assertNull(SpeechTimelineBuilder.findWordAtSample(timeline, 255L))

        // Word 0 [256, 1024)
        assertEquals("Alpha", SpeechTimelineBuilder.findWordAtSample(timeline, 256L)?.word?.word)
        assertEquals("Alpha", SpeechTimelineBuilder.findWordAtSample(timeline, 1023L)?.word?.word)

        // Inter-word <sp> silence [1024, 1536)
        assertNull(SpeechTimelineBuilder.findWordAtSample(timeline, 1024L))
        assertNull(SpeechTimelineBuilder.findWordAtSample(timeline, 1535L))

        // Contiguous boundary between Beta [1536, 2560) and Gamma [2560, 4096)
        assertEquals("Beta", SpeechTimelineBuilder.findWordAtSample(timeline, 2559L)?.word?.word)
        assertEquals("Gamma", SpeechTimelineBuilder.findWordAtSample(timeline, 2560L)?.word?.word)

        // Trailing <eos> silence
        assertNull(SpeechTimelineBuilder.findWordAtSample(timeline, 4096L))
        assertNull(SpeechTimelineBuilder.findWordAtSample(timeline, 9000L))
    }

    @Test
    fun testAuroraHighlightOverlay_preservesMarkdownAndMapsExactActiveWord() {
        val raw = "Check **fast** and [Solus](https://example.com) sync."
        val segments = ModelAnswerFormatter.parseSafely(raw)
        val ranges = computeSegmentRangesInDisplayText(raw, segments)
        val prepared = SpeechTextMapper.map(raw)
        val fastWord = prepared.words.first { it.word == "fast" }

        val state = SpeechHighlightState(
            messageId = "m1",
            activeWordStart = fastWord.displayStart,
            activeWordEnd = fastWord.displayEnd,
            activeSentenceRange = prepared.sentences.first().displayRange,
            wordIndex = fastWord.wordIndex,
            word = fastWord.word
        )

        val formatted = formatMarkdownSegmentWithOffsetMap(raw, Color.Cyan)
        val highlighted = applyAuroraSpeechHighlight(formatted, ranges.first(), state, reduceMotion = false)
        assertEquals("Check fast and Solus sync.", highlighted.text)

        val fastAnnStart = highlighted.text.indexOf("fast")
        val fastAnnEnd = fastAnnStart + 4
        val activeWordSpan = highlighted.spanStyles.firstOrNull {
            it.start == fastAnnStart && it.end == fastAnnEnd && it.item.color == Color.White
        }
        assertNotNull(activeWordSpan)
        assertEquals(Color(0xFF38BDF8).copy(alpha = 0.28f), activeWordSpan!!.item.background)
        // Must preserve bold span without overriding weight on the highlight span itself.
        assertNull(activeWordSpan.item.fontWeight)
    }

    @Test
    fun testLazyInitializationDoesNotLoadOnConstructionAndUnloadsOnTrim() = kotlinx.coroutines.runBlocking {
        val tempFile = java.io.File.createTempFile("tiny_voca_test", ".onnx").apply {
            writeBytes(ByteArray(1_100_000))
            deleteOnExit()
        }
        var initCalls = 0
        var unloadCalls = 0
        var speakCalls = 0
        val manager = TinyVocaManager(
            appContext = android.app.Application(),
            modelFileOverride = tempFile,
            idleTimeoutMs = 0L,
            customInitializer = {
                initCalls++
                true
            },
            customUnloader = {
                unloadCalls++
            },
            customSpeaker = { _, _, _, _ ->
                speakCalls++
                true
            }
        )

        // Construction must NOT initialize ONNX/TTS in RAM
        assertEquals(0, initCalls)
        assertFalse(manager.isModelResidentInRam.value)
        assertTrue(manager.isModelDownloaded.value)

        // Explicit speak triggers on-demand init once
        val spoke = manager.speakOnDemand("Hello offline world", id = "msg-1")
        assertTrue(spoke)
        assertEquals(1, initCalls)
        assertEquals(1, speakCalls)
        assertTrue(manager.isModelResidentInRam.value)

        // Second speak reuses resident session without re-initializing
        val spokeAgain = manager.speakOnDemand("Second sentence", id = "msg-2")
        assertTrue(spokeAgain)
        assertEquals(1, initCalls)
        assertEquals(2, speakCalls)

        // Memory trim / unload releases session cleanly
        manager.unloadFromMemory("test_trim")
        assertFalse(manager.isModelResidentInRam.value)
        assertEquals(1, unloadCalls)

        // Safe suspending unload (used when LLM readiness drops during voice switch)
        assertTrue(manager.speakOnDemand("Third sentence", id = "msg-3"))
        assertTrue(manager.isModelResidentInRam.value)
        manager.unloadSafely("voice_waiting_for_llm")
        assertFalse(manager.isModelResidentInRam.value)
        assertEquals(2, unloadCalls)
    }

    @Test
    fun testTimelineScalesDurationsToActualAudioAndAdvancesStrictlyByAudioSamples() {
        val raw = "First word. Second word!"
        val prepared = SpeechTextMapper.map(raw)
        val utterances = TinyVocaPhonemizer().phonemizePrepared(prepared)
        assertEquals(2, utterances.size)

        // durations predict predicted0 samples, while actual PCM is 1.5x (trailing period token sits after last word)
        val dur0 = LongArray(utterances[0].tokenIds.size) { 0L }.also {
            for (i in 1 until it.size - 1) it[i] = 1L
        }
        val predicted0 = dur0.sum() * SpeechTimelineBuilder.HOP_SAMPLES
        val rawUnscaledSpans = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = utterances[0],
            durations = dur0,
            audioSampleCount = predicted0,
            cumulativeSampleOffset = 0L,
            utteranceId = "u0"
        )
        val actual0 = (predicted0 * 3) / 2
        val spans0 = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = utterances[0],
            durations = dur0,
            audioSampleCount = actual0,
            cumulativeSampleOffset = 0L,
            utteranceId = "u1"
        )
        assertTrue(spans0.isNotEmpty())
        assertEquals("u1", spans0.first().utteranceId)
        val expectedScaledLastEnd = ((rawUnscaledSpans.last().endSample.toDouble() / predicted0.toDouble()) * actual0.toDouble()).toLong()
        assertEquals(expectedScaledLastEnd, spans0.last().endSample)
        assertTrue(spans0.last().endSample > rawUnscaledSpans.last().endSample)

        // When no non-zero duration trails after the last word, it ends cleanly at actual0
        val noTrailingPeriod = SpeechTextMapper.map("Alpha")
        val uttAlpha = TinyVocaPhonemizer().phonemizePrepared(noTrailingPeriod).single()
        val lastWordEndTok = uttAlpha.wordRanges.last().phonemeEnd
        val alphaDur = LongArray(uttAlpha.tokenIds.size) { i -> if (i in 1 until lastWordEndTok) 1L else 0L }
        val alphaActual = (alphaDur.sum() * SpeechTimelineBuilder.HOP_SAMPLES) + 512L
        val alphaSpans = SpeechTimelineBuilder.buildUtteranceSpans(uttAlpha, alphaDur, alphaActual, 0L, "alpha")
        assertEquals(alphaActual, alphaSpans.last().endSample)

        // When durations overshoot actual PCM samples, buildMessageTimeline must still advance
        // strictly by audioSamples (NOT maxOf(audioSamples, predictedSamples)).
        val overPredictedDur = LongArray(utterances[0].tokenIds.size) { 20L }
        val smallActual0 = 1024L
        val dur1 = LongArray(utterances[1].tokenIds.size) { 2L }
        val actual1 = dur1.sum() * SpeechTimelineBuilder.HOP_SAMPLES

        val timeline = SpeechTimelineBuilder.buildMessageTimeline(
            listOf(
                Triple(utterances[0], overPredictedDur, smallActual0),
                Triple(utterances[1], dur1, actual1)
            )
        )
        val firstSentenceEnd = timeline.filter { it.word.sentenceIndex == 0 }.maxOf { it.endSample }
        val secondSentenceStart = timeline.first { it.word.sentenceIndex == 1 }.startSample
        assertTrue(firstSentenceEnd <= smallActual0)
        assertTrue(secondSentenceStart >= smallActual0)
        assertTrue(secondSentenceStart < smallActual0 + actual1)
    }

    @Test
    fun testPlaybackHeadHighlightStaysOnSentenceNWhileSentenceNPlusOneIsBuffered() {
        val u1 = SpeechTextMapper.map("Hello world.")
        val u2 = SpeechTextMapper.map("Next sentence.")
        val p = TinyVocaPhonemizer()
        val utt1 = p.phonemizePrepared(u1).single()
        val utt2 = p.phonemizePrepared(u2).single()

        val dur1 = LongArray(utt1.tokenIds.size) { 2L }
        val pcm1 = dur1.sum() * SpeechTimelineBuilder.HOP_SAMPLES
        val dur2 = LongArray(utt2.tokenIds.size) { 2L }
        val pcm2 = dur2.sum() * SpeechTimelineBuilder.HOP_SAMPLES

        val spans1 = SpeechTimelineBuilder.buildUtteranceSpans(utt1, dur1, pcm1, 0L, utteranceId = "msg-N")
        val spans2 = SpeechTimelineBuilder.buildUtteranceSpans(utt2, dur2, pcm2, pcm1, utteranceId = "msg-N+1")
        val timeline = spans1 + spans2
        val segments = listOf(
            PlaybackUtteranceSegment(0L, pcm1, "msg-N"),
            PlaybackUtteranceSegment(pcm1, pcm1 + pcm2, "msg-N+1")
        )

        val headInSentenceN = spans1.first().startSample + 10L
        val (activeIdDuringN, highlightDuringN) = TinyVocaManager.resolvePlaybackHighlightState(
            timeline = timeline,
            segments = segments,
            currentSample = headInSentenceN,
            fallbackMessageId = "msg-N+1" // Simulates eagerly buffered N+1 fallback
        )
        assertEquals("msg-N", activeIdDuringN)
        assertEquals("msg-N", highlightDuringN?.messageId)
        assertEquals(spans1.first().word.word, highlightDuringN?.word)

        val headInSentenceNPlusOne = spans2.first().startSample + 10L
        val (activeIdDuringNPlusOne, highlightDuringNPlusOne) = TinyVocaManager.resolvePlaybackHighlightState(
            timeline = timeline,
            segments = segments,
            currentSample = headInSentenceNPlusOne,
            fallbackMessageId = "msg-N+1"
        )
        assertEquals("msg-N+1", activeIdDuringNPlusOne)
        assertEquals("msg-N+1", highlightDuringNPlusOne?.messageId)
        assertEquals(spans2.first().word.word, highlightDuringNPlusOne?.word)
    }

    @Test
    fun testCurrencyDollarsArePreservedAndNormalizedSegmentRangesDoNotDrift() {
        val currency = "Save \$5 and \$10 or \$15.50 today."
        val preparedCurrency = SpeechTextMapper.map(currency)
        assertTrue(preparedCurrency.cleanText.contains("\$5"))
        assertTrue(preparedCurrency.cleanText.contains("\$10"))
        assertTrue(preparedCurrency.cleanText.contains("\$15.50"))
        val w5 = preparedCurrency.words.first { it.word == "\$5" }
        val w10 = preparedCurrency.words.first { it.word == "\$10" }
        val w15 = preparedCurrency.words.first { it.word == "\$15.50" }
        assertEquals("\$5", currency.substring(w5.displayStart, w5.displayEnd))
        assertEquals("\$10", currency.substring(w10.displayStart, w10.displayEnd))
        assertEquals("\$15.50", currency.substring(w15.displayStart, w15.displayEnd))

        // Real inline math without currency shape still strips delimiters cleanly
        val mathText = "Compute \$x^2\$ now."
        val preparedMath = SpeechTextMapper.map(mathText)
        assertEquals("Compute x^2 now.", preparedMath.cleanText)

        // Normalized inline math before a code block and trailing text must not shrink/shift ranges.
        val raw = "Value $\\alpha$ equals beta here.\n```kotlin\nval a = 1\n```\nAfter code works."
        val segments = ModelAnswerFormatter.parseSafely(raw)
        val ranges = computeSegmentRangesInDisplayText(raw, segments)
        val firstRange = ranges.first()
        val lastRange = ranges.last()
        assertFalse(firstRange.isEmpty())
        assertFalse(lastRange.isEmpty())
        val firstSlice = raw.substring(firstRange.first, firstRange.last + 1)
        assertTrue("Expected end of first segment to include 'here.' but got '$firstSlice'", firstSlice.endsWith("here."))
        assertEquals("After code works.", raw.substring(lastRange.first, lastRange.last + 1))
    }

    private fun testContextAndFakeModel(): Pair<Application, File> {
        val tempDir = Files.createTempDirectory("solus_tinyvoca_test").toFile().apply { deleteOnExit() }
        val modelFile = File(tempDir, "tiny_voca.onnx").apply {
            outputStream().use { out ->
                val chunk = ByteArray(64 * 1024)
                repeat(17) { out.write(chunk) } // > 1 MB threshold for checkModelStatus()
            }
            deleteOnExit()
        }
        val app = object : Application() {
            override fun getApplicationContext() = this
            override fun getFilesDir(): File = tempDir
        }
        return app to modelFile
    }

    @Test
    fun testTinyVocaStaysInitialized_afterSpeechAndStop() = runBlocking {
        val (app, modelFile) = testContextAndFakeModel()
        val unloaded = AtomicBoolean(false)
        val initCalls = AtomicInteger(0)

        assertEquals(0L, TinyVocaManager.IDLE_UNLOAD_DELAY_MS)
        val manager = TinyVocaManager(
            appContext = app,
            modelFileOverride = modelFile,
            customInitializer = {
                initCalls.incrementAndGet()
                true
            },
            customUnloader = { unloaded.set(true) },
            customSpeaker = { _, _, _, _ -> true }
        )

        val job = manager.scheduleWarmupAfterAppStart(delayMs = 50L)
        job?.join()

        assertTrue("TinyVoca must be resident in RAM after startup warmup", manager.isModelResidentInRam.value)
        assertEquals(1, initCalls.get())

        manager.stop()
        assertFalse("Stopping speech must not unload TinyVoca from RAM", unloaded.get())
        assertTrue("TinyVoca must remain initialized after stop()", manager.isModelResidentInRam.value)
    }

    @Test
    fun testTinyVocaWarmup_neverCrashesWhenInitializerThrowsError() = runBlocking {
        val (app, modelFile) = testContextAndFakeModel()
        val manager = TinyVocaManager(
            appContext = app,
            modelFileOverride = modelFile,
            customInitializer = { throw UnsatisfiedLinkError("simulated native link error") }
        )

        val job = manager.scheduleWarmupAfterAppStart(delayMs = 20L)
        job?.join()

        assertFalse(manager.isModelResidentInRam.value)
        assertFalse(manager.isInitializing.value)
    }

    @Test
    fun testStopIfInitialized_pausesActivePlaybackWithoutBreakingLazyInit() = runBlocking {
        // When TinyVocaManager singleton has never been touched in this process, stopIfInitialized must be a safe no-op.
        TinyVocaManager.stopIfInitialized("chat_switched")
        TinyVocaManager.stopIfInitialized("app_exited")

        val (app, modelFile) = testContextAndFakeModel()
        val manager = TinyVocaManager.getInstance(app)
        assertFalse("stopIfInitialized must not mark un-warmed engine resident", manager.isModelResidentInRam.value)
        // Ensure fake model path check doesn't throw after singleton initialization
        assertTrue(modelFile.exists())
        TinyVocaManager.stopIfInitialized("chat_switched")
        assertFalse(manager.isSpeaking.value)
        assertEquals(null, manager.currentSpeakingId.value)
        assertEquals(null, manager.speechHighlightState.value)
    }
}
