package com.shounak.localmeshai.services

import com.shounak.localmeshai.ai.RequestTerminalStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResponseReadyNotifierTest {
    @Test
    fun completedReplyShowsFirstLineUnderResponseReady() {
        val content = ResponseReadyNotifier.contentFor(
            RequestTerminalStatus.Completed, "\n\nSure, here you go.\nSecond line", null
        )
        assertEquals("Response ready" to "Sure, here you go.", content)
    }

    @Test
    fun controlTokensNeverReachTheNotification() {
        val content = ResponseReadyNotifier.contentFor(
            RequestTerminalStatus.Completed, "Hello there<|eot_id|>", null
        )
        assertEquals("Hello there", content?.second)
    }

    @Test
    fun longFirstLineIsTruncated() {
        val line = ResponseReadyNotifier.firstLine("x".repeat(400))
        assertEquals(140, line.length)
    }

    @Test
    fun failedReplyReportsTheError() {
        val content = ResponseReadyNotifier.contentFor(RequestTerminalStatus.Failed, "", "Out of memory")
        assertEquals("Response failed" to "Out of memory", content)
    }

    @Test
    fun stoppedOrEmptyRepliesDoNotNotify() {
        assertNull(ResponseReadyNotifier.contentFor(RequestTerminalStatus.Stopped, "partial", null))
        assertNull(ResponseReadyNotifier.contentFor(RequestTerminalStatus.Completed, "   ", null))
    }
}
