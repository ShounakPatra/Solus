package com.shounak.localmeshai.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class NetworkUtilsTest {

    @Test
    fun detectsNetworkExceptions() {
        assertTrue(NetworkUtils.isNetworkException(UnknownHostException("Unable to resolve host")))
        assertTrue(NetworkUtils.isNetworkException(ConnectException("Connection refused")))
        assertTrue(NetworkUtils.isNetworkException(NoRouteToHostException("No route to host")))
        assertTrue(NetworkUtils.isNetworkException(SocketException("Connection reset")))
        assertTrue(NetworkUtils.isNetworkException(SocketTimeoutException("Read timed out")))
        assertTrue(NetworkUtils.isNetworkException(IOException("Software caused connection abort")))
        assertTrue(NetworkUtils.isNetworkException(IOException("broken pipe")))

        // Nested cause
        val wrapped = RuntimeException("Wrapper", UnknownHostException("Unable to resolve host"))
        assertTrue(NetworkUtils.isNetworkException(wrapped))

        // Non-network exceptions
        assertFalse(NetworkUtils.isNetworkException(IllegalArgumentException("Invalid argument")))
        assertFalse(NetworkUtils.isNetworkException(IllegalStateException("Bad state")))
        assertFalse(NetworkUtils.isNetworkException(IOException("File not found on local disk")))
    }

    @Test
    fun detectsOfflineExceptions() {
        assertTrue(NetworkUtils.isOfflineException(UnknownHostException("Unable to resolve host")))
        assertTrue(NetworkUtils.isOfflineException(IOException("no internet connection")))
        assertTrue(NetworkUtils.isOfflineException(IOException("Network is unreachable")))
        assertTrue(NetworkUtils.isOfflineException(ConnectException("Failed to connect")))

        // Timeout is not an offline/no-host exception
        assertFalse(NetworkUtils.isOfflineException(SocketTimeoutException("Read timed out")))
        assertFalse(NetworkUtils.isOfflineException(IOException("Checksum mismatch")))
    }

    @Test
    fun formatsFriendlyMessagesForCommonNetworkFailures() {
        val dnsMsg = NetworkUtils.friendlyErrorMessage(
            UnknownHostException("Unable to resolve host \"huggingface.co\": No address associated with hostname"),
            target = "Hugging Face"
        )
        assertTrue(dnsMsg.contains("Hugging Face"))
        assertFalse(dnsMsg.contains("No address associated with hostname"))

        val rawDns = NetworkUtils.friendlyErrorMessage(
            "Unable to resolve host \"huggingface.co\": No address associated with hostname",
            target = "Hugging Face"
        )
        assertTrue(rawDns.contains("Wi-Fi or mobile data"))
        assertFalse(rawDns.contains("Unable to resolve host"))

        val timeoutMsg = NetworkUtils.friendlyErrorMessage(SocketTimeoutException("Read timed out"), target = "Hugging Face")
        assertTrue(timeoutMsg.contains("timed out"))

        val wrappedAbort = RuntimeException("Request failed", IOException("Software caused connection abort"))
        val abortMsg = NetworkUtils.friendlyErrorMessage(wrappedAbort, target = "Hugging Face")
        assertTrue(abortMsg.contains("interrupted"))

        val connectMsg = NetworkUtils.friendlyErrorMessage(ConnectException("Connection refused"), target = "Hugging Face")
        assertTrue(connectMsg.contains("Couldn't connect to Hugging Face"))
    }
}
