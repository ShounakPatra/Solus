package com.shounak.localmeshai.ai.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceStartupGateTest {

    @Test
    fun `keeps hearing and speaking engines idle when voice assets ready but llm not initialized`() {
        assertEquals(
            VoiceStartupDecision.WAIT_IDLE_FOR_LLM,
            VoiceStartupGate.evaluate(allVoiceAssetsReady = true, isLlmInitialized = false)
        )
    }

    @Test
    fun `requires missing assets download before considering llm state`() {
        assertEquals(
            VoiceStartupDecision.MISSING_ASSETS,
            VoiceStartupGate.evaluate(allVoiceAssetsReady = false, isLlmInitialized = false)
        )
        assertEquals(
            VoiceStartupDecision.MISSING_ASSETS,
            VoiceStartupGate.evaluate(allVoiceAssetsReady = false, isLlmInitialized = true)
        )
    }

    @Test
    fun `allows starting voice engines only once both voice assets and llm are initialized`() {
        assertEquals(
            VoiceStartupDecision.START_PIPELINE,
            VoiceStartupGate.evaluate(allVoiceAssetsReady = true, isLlmInitialized = true)
        )
    }
}
