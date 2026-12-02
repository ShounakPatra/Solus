package com.shounak.localmeshai.ai.voice

import android.app.Application
import com.shounak.localmeshai.ai.RequestTerminalStatus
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
        assertEquals("First sentence arrives. Second sentence follows. Third tail!", controller.uiState.value.streamingAssistantText)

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
}
