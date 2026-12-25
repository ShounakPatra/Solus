package com.shounak.localmeshai.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLException

object NetworkUtils {
    /**
     * Checks if the device has an active internet connection.
     */
    fun isConnected(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return false
                val capabilities = cm.getNetworkCapabilities(network) ?: return false
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
            } else {
                @Suppress("DEPRECATION")
                val activeNetworkInfo = cm.activeNetworkInfo
                @Suppress("DEPRECATION")
                activeNetworkInfo != null && activeNetworkInfo.isConnected
            }
        } catch (_: Exception) {
            true // Fail open to avoid blocking if connectivity service query fails
        }
    }

    /**
     * Identifies if a Throwable is related to network failure (offline, DNS failure, connection refused, or timeout).
     */
    fun isNetworkException(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            if (current is UnknownHostException ||
                current is ConnectException ||
                current is NoRouteToHostException ||
                current is SocketException ||
                current is SocketTimeoutException ||
                current is SSLException
            ) {
                return true
            }
            val msg = current.message.orEmpty().lowercase(Locale.US)
            if (msg.contains("unable to resolve host") ||
                msg.contains("no address associated with hostname") ||
                msg.contains("network is unreachable") ||
                msg.contains("connection refused") ||
                msg.contains("software caused connection abort") ||
                msg.contains("connection reset") ||
                msg.contains("failed to connect") ||
                msg.contains("timed out") ||
                msg.contains("timeout") ||
                msg.contains("broken pipe") ||
                msg.contains("unexpected end of stream") ||
                msg.contains("sslhandshake") ||
                msg.contains("certpathvalidatorexception")
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    /**
     * Specifically identifies if a Throwable indicates that the device has NO internet connection or DNS resolution failed.
     */
    fun isOfflineException(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            if (current is UnknownHostException ||
                current is NoRouteToHostException ||
                current is ConnectException
            ) {
                return true
            }
            val msg = current.message.orEmpty().lowercase(Locale.US)
            if (msg.contains("unable to resolve host") ||
                msg.contains("no address associated with hostname") ||
                msg.contains("network is unreachable") ||
                msg.contains("no internet connection") ||
                msg.contains("failed to connect")
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    /**
     * Converts raw Java/OkHttp network errors (DNS, offline, timeout, TLS, reset) into clear,
     * actionable user messages without leaking host lookup internals.
     */
    fun friendlyErrorMessage(
        throwable: Throwable,
        target: String = "the server",
        fallback: String = "Couldn't reach $target. Please try again."
    ): String {
        var current: Throwable? = throwable
        while (current != null) {
            when (current) {
                is UnknownHostException, is NoRouteToHostException ->
                    return "No internet connection or couldn't reach $target. Check your Wi-Fi or mobile data and try again."
                is SocketTimeoutException ->
                    return "Connection to $target timed out. Check your internet speed and try again."
                is ConnectException ->
                    return "Couldn't connect to $target. Check your network and try again."
                is SSLException ->
                    return "Secure connection to $target failed. Check your device date/time or network proxy and try again."
                is EOFException ->
                    return "Connection to $target was interrupted. Please try again."
            }
            current = current.cause
        }
        var msgNode: Throwable? = throwable
        while (msgNode != null) {
            val raw = msgNode.message?.trim().orEmpty()
            if (raw.isNotBlank()) {
                val mapped = friendlyErrorMessage(raw, target)
                if (mapped != raw) return mapped
            }
            msgNode = msgNode.cause
        }
        val raw = throwable.message?.trim().orEmpty()
        return if (raw.isBlank()) fallback else raw
    }

    /** Sanitizes a raw error string containing DNS, socket, timeout, or TLS failure text. */
    fun friendlyErrorMessage(rawMessage: String, target: String = "the server"): String {
        val trimmed = rawMessage.trim()
        val lower = trimmed.lowercase(Locale.US)
        return when {
            lower.contains("unable to resolve host") ||
                lower.contains("no address associated with hostname") ||
                lower.contains("network is unreachable") ||
                lower.contains("unknownhostexception") ||
                lower.contains("noroutetohostexception") ||
                lower.contains("no internet connection") ||
                lower.contains("eai_nodata") ||
                lower.contains("eai_again") ->
                "No internet connection or couldn't reach $target. Check your Wi-Fi or mobile data and try again."
            lower.contains("sockettimeoutexception") ||
                lower.contains("timed out") ||
                lower.contains("timeout") ->
                "Connection to $target timed out. Check your internet speed and try again."
            lower.contains("connectexception") ||
                lower.contains("failed to connect") ||
                lower.contains("connection refused") ->
                "Couldn't connect to $target. Check your network and try again."
            lower.contains("sslexception") ||
                lower.contains("sslhandshake") ||
                lower.contains("certpathvalidatorexception") ||
                lower.contains("trust anchor") ->
                "Secure connection to $target failed. Check your device date/time or network proxy and try again."
            lower.contains("connection reset") ||
                lower.contains("software caused connection abort") ||
                lower.contains("broken pipe") ||
                lower.contains("unexpected end of stream") ->
                "Connection to $target was interrupted. Please try again."
            else -> trimmed
        }
    }
}
