package com.shounak.localmeshai.ai.voice

import android.app.Application
import com.shounak.localmeshai.ai.RequestTerminalStatus
import com.shounak.localmeshai.ai.tts.PhonemizedUtterance
import com.shounak.localmeshai.ai.tts.PhonemizedWordRange
import com.shounak.localmeshai.ai.tts.PlaybackUtteranceSegment
import com.shounak.localmeshai.ai.tts.PreparedSpeechText
import com.shounak.localmeshai.ai.tts.SpeechTextMapper
import com.shounak.localmeshai.ai.tts.SpeechTimelineBuilder
import com.shounak.localmeshai.ai.tts.TinyVocaManager
import com.shounak.localmeshai.models.state.VoiceModePhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VoiceControllerAndDecoderTest {

    private fun testContextWithTempFiles(): Application {
        val tempDir = Files.createTempDirectory("solus_voice_test").toFile().apply { deleteOnExit() }
        return object : Application() {
            override fun getApplicationContext() = this
            override fun getFilesDir(): File = tempDir
        }
    }

    @Test
    fun `pumpPcmFrames accumulates partial reads into full 512-sample frames without dropping samples`() = runBlocking {
        val totalSamples = 512 * 2
        val inputStream = ShortArray(totalSamples) { idx -> (idx + 1).toShort() }
        val chunkSizes = intArrayOf(200, 0, 200, 112, 300, 212, -1)
        var readPos = 0
        var chunkIdx = 0

        val frames = mutableListOf<ShortArray>()
        pumpPcmFrames(
            frameSamples = 512,
            source = PcmReadSource { dst, offsetInShorts, sizeInShorts ->
                val chunk = chunkSizes[chunkIdx++]
                if (chunk <= 0) return@PcmReadSource chunk
                val toCopy = minOf(chunk, sizeInShorts, inputStream.size - readPos)
                System.arraycopy(inputStream, readPos, dst, offsetInShorts, toCopy)
                readPos += toCopy
                toCopy
            },
            shouldContinue = { chunkIdx < chunkSizes.size },
            onZeroReadDelay = {}
        ) { frame ->
            frames.add(frame.copyOf())
        }

        assertEquals(2, frames.size)
        for (i in 0 until 512) {
            assertEquals((i + 1).toShort(), frames[0][i])
            assertEquals((512 + i + 1).toShort(), frames[1][i])
        }
    }

    @Test
    fun `muting mid-utterance resets vadTurnState cleanly before unmuting`() {
        val ctx = testContextWithTempFiles()
        val controller = VoiceConversationController(
            appContext = ctx,
            hasChatModelReadyOrSelected = { true },
            sendTranscriptToChat = { "req-1" },
            abortActiveChatTurn = {},
            ttsVoiceProvider = { "F2" },
            ttsSpeedProvider = { 1.0f },
            hfTokenProvider = { null },
            sendDispatcher = Dispatchers.Unconfined
        )

        val speechFrame = FloatArray(512) { 0.2f }
        val silenceFrame = FloatArray(512) { 0f }

        // Enter active speech state
        val started = controller.feedVadFrameForTest(speechFrame, speechProbability = 0.9f, assistantBusy = false)
        assertTrue(started.contains(VadTurnEvent.SpeechStarted))

        // Mute mid-sentence: must clear in-flight speech state so post-unmute speech starts fresh.
        controller.setMuted(true)
        assertTrue(controller.uiState.value.isMuted)

        controller.setMuted(false)
        assertFalse(controller.uiState.value.isMuted)

        // If VAD had remained stuck in-speech, feeding silence would wrongly commit the stale segment;
        // after reset it must stay idle and not emit SpeechCommitted, and new speech emits SpeechStarted cleanly.
        val afterSilence = controller.feedVadFrameForTest(silenceFrame, speechProbability = 0.05f, assistantBusy = false)
        assertTrue(afterSilence.none { it is VadTurnEvent.SpeechCommitted })

        val restarted = controller.feedVadFrameForTest(speechFrame, speechProbability = 0.9f, assistantBusy = false)
        assertTrue(restarted.contains(VadTurnEvent.SpeechStarted))

        controller.destroy()
    }

    @Test
    fun `rapid sentence callbacks are queued in strict FIFO order and accept synchronous dispatch callbacks`() = runBlocking {
        val ctx = testContextWithTempFiles()
        val dispatched = mutableListOf<String>()
        lateinit var controller: VoiceConversationController
        controller = VoiceConversationController(
            appContext = ctx,
            hasChatModelReadyOrSelected = { true },
            sendTranscriptToChat = {
                // Fast synchronous callbacks inside sendTranscriptToChat before returning reqId
                controller.onStreamingAnswerSnapshot("req-fast", "First sentence arrives. ")
                controller.onStreamingAnswerSnapshot("req-fast", "First sentence arrives. Second sentence follows. ")
                controller.onLlmTurnFinished(
                    requestId = "req-fast",
                    status = RequestTerminalStatus.Completed,
                    finalAnswerText = "First sentence arrives. Second sentence follows. Third tail!",
                    errorMessage = null
                )
                "req-fast"
            },
            abortActiveChatTurn = {},
            ttsVoiceProvider = { "F2" },
            ttsSpeedProvider = { 1.0f },
            hfTokenProvider = { null },
            sendDispatcher = Dispatchers.Unconfined
        )
        controller.setSessionOpenForTest(true)
        controller.setSpeechDispatcherForTest { item ->
            // Invert timing: first sentence takes longer than later ones to prove no overtaking.
            if (item.sentence.startsWith("First")) delay(45L) else delay(5L)
            synchronized(dispatched) { dispatched.add(item.sentence) }
        }

        val ok = controller.submitCleanTranscriptForTurn("hello")
        assertTrue(ok)

        val deadline = System.currentTimeMillis() + 2_000L
        while (synchronized(dispatched) { dispatched.size } < 3 && System.currentTimeMillis() < deadline) {
            delay(10L)
        }

        assertEquals(
            listOf("First sentence arrives.", "Second sentence follows.", "Third tail!"),
            dispatched
        )
        // Raw LLM tokens ahead of hardware TinyVoca playback must never leak into the Voice caption box.
        assertEquals("", controller.uiState.value.spokenDisplayText)
        assertEquals("", controller.uiState.value.streamingAssistantText)
        assertEquals(VoiceModePhase.Thinking, controller.uiState.value.phase)

        controller.destroy()
    }

    @Test
    fun `audio-paced captions follow WordSampleSpan playbackHeadPosition and freeze cleanly on interrupt`() = runBlocking {
        val ctx = testContextWithTempFiles()
        val dispatchedItems = mutableListOf<QueuedVoiceSpeechItem>()
        var abortedCount = 0
        lateinit var controller: VoiceConversationController
        controller = VoiceConversationController(
            appContext = ctx,
            hasChatModelReadyOrSelected = { true },
            sendTranscriptToChat = {
                controller.onStreamingAnswerSnapshot("req-sync", "First sentence arrives. ")
                controller.onStreamingAnswerSnapshot(
                    "req-sync",
                    "First sentence arrives. Second sentence plays longer now. Third unspoken tail!"
                )
                controller.onLlmTurnFinished(
                    requestId = "req-sync",
                    status = RequestTerminalStatus.Completed,
                    finalAnswerText = "First sentence arrives. Second sentence plays longer now. Third unspoken tail!",
                    errorMessage = null
                )
                "req-sync"
            },
            abortActiveChatTurn = { abortedCount++ },
            ttsVoiceProvider = { "F2" },
            ttsSpeedProvider = { 1.0f },
            hfTokenProvider = { null },
            sendDispatcher = Dispatchers.Unconfined
        )
        controller.setSessionOpenForTest(true)
        controller.setSpeechDispatcherForTest { item ->
            synchronized(dispatchedItems) { dispatchedItems.add(item) }
        }

        assertTrue(controller.submitCleanTranscriptForTurn("tell me a story"))
        val deadline = System.currentTimeMillis() + 2_000L
        while (synchronized(dispatchedItems) { dispatchedItems.size } < 3 && System.currentTimeMillis() < deadline) {
            delay(10L)
        }

        val items = synchronized(dispatchedItems) { dispatchedItems.toList() }
        assertEquals(3, items.size)

        // Before TinyVoca starts speaking, caption stays blank in Thinking phase (unspoken tokens hidden)
        assertEquals(VoiceModePhase.Thinking, controller.uiState.value.phase)
        assertEquals("", controller.uiState.value.spokenDisplayText)

        // Build real WordSampleSpans via SpeechTextMapper + SpeechTimelineBuilder for utterance 1 & 2
        fun buildTestUtterance(prep: PreparedSpeechText): PhonemizedUtterance {
            val tokenCount = prep.words.size * 4
            val wordRanges = prep.words.mapIndexed { idx, w ->
                PhonemizedWordRange(word = w, phonemeStart = idx * 4, phonemeEnd = (idx + 1) * 4)
            }
            return PhonemizedUtterance(
                tokenIds = LongArray(tokenCount) { 1L },
                stress = LongArray(tokenCount),
                wordRanges = wordRanges,
                sentenceDisplayStart = 0,
                sentenceDisplayEnd = prep.displayText.length
            )
        }
        val u1Utt = buildTestUtterance(SpeechTextMapper.map(items[0].displayText))
        val u2Utt = buildTestUtterance(SpeechTextMapper.map(items[1].displayText))

        val u1Samples = 12_000L
        val u2Samples = 24_000L
        val timeline = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = u1Utt,
            durations = null,
            audioSampleCount = u1Samples,
            cumulativeSampleOffset = 0L,
            utteranceId = items[0].utteranceId
        ) + SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = u2Utt,
            durations = null,
            audioSampleCount = u2Samples,
            cumulativeSampleOffset = u1Samples,
            utteranceId = items[1].utteranceId
        )
        val segments = listOf(
            PlaybackUtteranceSegment(0L, u1Samples, items[0].utteranceId),
            PlaybackUtteranceSegment(u1Samples, u1Samples + u2Samples, items[1].utteranceId)
        )

        // Word 0 of utterance 1 reached by playbackHeadPosition
        val hl1 = TinyVocaManager.resolvePlaybackHighlightState(
            timeline = timeline,
            segments = segments,
            currentSample = 1_000L,
            fallbackMessageId = items[0].utteranceId
        ).second!!
        controller.onTtsWordHighlightForSync(hl1)
        assertEquals(VoiceModePhase.Speaking, controller.uiState.value.phase)
        assertEquals("First", controller.uiState.value.spokenDisplayText)
        assertEquals("First sentence arrives.", controller.uiState.value.activeSentenceText)
        assertEquals(0 until 5, controller.uiState.value.activeWordRange)

        // Utterance 1 finishes -> full first sentence committed cleanly
        controller.onTtsUtteranceCompletedForSync(items[0].utteranceId)
        assertEquals("First sentence arrives.", controller.uiState.value.spokenDisplayText)
        assertEquals(IntRange.EMPTY, controller.uiState.value.activeWordRange)

        // Utterance 2 advances partway (second word "sentence")
        val u2Word2Span = timeline.filter { it.utteranceId == items[1].utteranceId }[1]
        val hl2 = TinyVocaManager.resolvePlaybackHighlightState(
            timeline = timeline,
            segments = segments,
            currentSample = u2Word2Span.startSample + 10L,
            fallbackMessageId = items[1].utteranceId
        ).second!!
        controller.onTtsWordHighlightForSync(hl2)
        assertEquals("First sentence arrives. Second sentence", controller.uiState.value.spokenDisplayText)

        // Interrupt / Barge-in cuts off mid-sentence 2 -> freezes at last reached word with '…'
        controller.manualBargeInOrInterrupt()
        assertEquals(VoiceModePhase.Listening, controller.uiState.value.phase)
        assertEquals("First sentence arrives. Second sentence…", controller.uiState.value.spokenDisplayText)
        assertEquals(IntRange.EMPTY, controller.uiState.value.activeWordRange)
        assertEquals("", controller.uiState.value.activeSentenceText)
        assertEquals(1, abortedCount)

        controller.destroy()
    }

    @Test
    fun `whisper greedy decoder excludes control tokens above eos and skips noSpeech silence`() {
        val eos = 50256
        val noSpeech = 50361
        val noTimestamps = 50362

        val logits = FloatArray(50365) { -10f }
        logits[42] = 5.0f // valid text token < eos
        logits[noSpeech] = 20.0f // special token > eos
        logits[noTimestamps] = 25.0f // special token > eos

        // On step > 0, tokens strictly > eos are ignored and best text token < eos is chosen.
        val step1Token = WhisperGreedyDecoder.selectNextToken(
            logits = logits,
            eosTokenId = eos,
            step = 1,
            noSpeechTokenId = noSpeech
        )
        assertEquals(42, step1Token)

        // On step 0 with overwhelming noSpeech probability, decoder aborts cleanly with -1
        // and never appends <|nospeech|> or <|notimestamps|>.
        val silenceStep0 = WhisperGreedyDecoder.selectNextToken(
            logits = logits,
            eosTokenId = eos,
            step = 0,
            noSpeechTokenId = noSpeech
        )
        assertEquals(-1, silenceStep0)

        // Real speech on step 0: text token dominates noSpeech and is selected cleanly.
        logits[100] = 24.0f
        logits[noSpeech] = 1.0f
        val speechStep0 = WhisperGreedyDecoder.selectNextToken(
            logits = logits,
            eosTokenId = eos,
            step = 0,
            noSpeechTokenId = noSpeech
        )
        assertEquals(100, speechStep0)
    }

    @Test
    fun `muting during active LLM and TinyVoca playback pauses only listening and preserves completion without auto-resuming mic`() = runBlocking {
        val ctx = testContextWithTempFiles()
        val dispatchedItems = mutableListOf<QueuedVoiceSpeechItem>()
        var abortedCount = 0
        lateinit var controller: VoiceConversationController
        controller = VoiceConversationController(
            appContext = ctx,
            hasChatModelReadyOrSelected = { true },
            sendTranscriptToChat = { "req-mute" },
            abortActiveChatTurn = { abortedCount++ },
            ttsVoiceProvider = { "F2" },
            ttsSpeedProvider = { 1.0f },
            hfTokenProvider = { null },
            sendDispatcher = Dispatchers.Unconfined
        )
        controller.setSessionOpenForTest(true)
        controller.setSpeechDispatcherForTest { item ->
            synchronized(dispatchedItems) { dispatchedItems.add(item) }
        }

        // Start turn -> Thinking phase
        assertTrue(controller.submitCleanTranscriptForTurn("tell me a joke"))
        assertEquals(VoiceModePhase.Thinking, controller.uiState.value.phase)

        // Mute while LLM is still thinking: must NOT abort LLM or leave Thinking phase
        controller.setMuted(true)
        assertTrue(controller.uiState.value.isMuted)
        assertTrue(controller.isCaptureLoopPausedForMute())
        assertEquals(VoiceModePhase.Thinking, controller.uiState.value.phase)
        assertEquals(0, abortedCount)

        // Stream LLM tokens and finish turn while muted -> sentences must still queue cleanly
        controller.onStreamingAnswerSnapshot("req-mute", "First muted sentence. ")
        controller.onLlmTurnFinished(
            requestId = "req-mute",
            status = RequestTerminalStatus.Completed,
            finalAnswerText = "First muted sentence. Second muted sentence.",
            errorMessage = null
        )

        val deadline = System.currentTimeMillis() + 2_000L
        while (synchronized(dispatchedItems) { dispatchedItems.size } < 2 && System.currentTimeMillis() < deadline) {
            delay(10L)
        }
        val items = synchronized(dispatchedItems) { dispatchedItems.toList() }
        assertEquals(2, items.size)

        // TinyVoca playback highlights advance captions and transition Thinking -> Speaking even while muted
        val u1Prep = SpeechTextMapper.map(items[0].displayText)
        val u1Utt = PhonemizedUtterance(
            tokenIds = LongArray(u1Prep.words.size * 4) { 1L },
            stress = LongArray(u1Prep.words.size * 4),
            wordRanges = u1Prep.words.mapIndexed { idx, w -> PhonemizedWordRange(w, idx * 4, (idx + 1) * 4) },
            sentenceDisplayStart = 0,
            sentenceDisplayEnd = u1Prep.displayText.length
        )
        val timeline = SpeechTimelineBuilder.buildUtteranceSpans(
            utterance = u1Utt,
            durations = null,
            audioSampleCount = 12_000L,
            cumulativeSampleOffset = 0L,
            utteranceId = items[0].utteranceId
        )
        val hl1 = TinyVocaManager.resolvePlaybackHighlightState(
            timeline = timeline,
            segments = listOf(PlaybackUtteranceSegment(0L, 12_000L, items[0].utteranceId)),
            currentSample = 500L,
            fallbackMessageId = items[0].utteranceId
        ).second!!
        controller.onTtsWordHighlightForSync(hl1)
        assertEquals(VoiceModePhase.Speaking, controller.uiState.value.phase)
        assertTrue(controller.uiState.value.isMuted)
        assertEquals("First", controller.uiState.value.spokenDisplayText)

        // Sustained speech frames while muted must NOT trigger barge-in or abort LLM/TTS
        val speechFrame = FloatArray(512) { 0.3f }
        repeat(8) {
            val events = controller.processVadFrameAndDispatchForTest(speechFrame, speechProbability = 0.95f)
            assertTrue(events.isEmpty())
        }
        assertEquals(0, abortedCount)
        assertEquals(VoiceModePhase.Speaking, controller.uiState.value.phase)

        // Complete all utterances while muted -> phase returns to Listening, captions preserved, mic stays muted
        controller.onTtsUtteranceCompletedForSync(items[0].utteranceId)
        controller.onTtsUtteranceCompletedForSync(items[1].utteranceId)
        assertEquals(VoiceModePhase.Listening, controller.uiState.value.phase)
        assertTrue(controller.uiState.value.isMuted)
        assertTrue(controller.isCaptureLoopPausedForMute())
        assertEquals("First muted sentence. Second muted sentence.", controller.uiState.value.spokenDisplayText)

        // Unmuting re-enables VAD listening cleanly
        controller.setMuted(false)
        assertFalse(controller.uiState.value.isMuted)
        assertFalse(controller.isCaptureLoopPausedForMute())
        val postUnmuteEvents = controller.processVadFrameAndDispatchForTest(speechFrame, speechProbability = 0.95f)
        assertTrue(postUnmuteEvents.contains(VadTurnEvent.SpeechStarted))

        controller.destroy()
    }
}
