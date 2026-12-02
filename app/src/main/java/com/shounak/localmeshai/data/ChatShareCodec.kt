package com.shounak.localmeshai.data

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class SharedChatMessage(
    val isUser: Boolean,
    val text: String
)

data class SharedChatPayload(
    val version: Int = ChatShareCodec.SCHEMA_VERSION,
    val sid: String,
    val title: String,
    val model: String? = null,
    val messages: List<SharedChatMessage>
)

sealed interface ShareEncodeResult {
    data class UrlReady(val url: String, val payloadLength: Int) : ShareEncodeResult
    data class TooLargeForUrl(val estimatedUrlLength: Int, val reason: String) : ShareEncodeResult
}

/**
 * Zero-server codec for encoding and decoding shared Solus conversations inside URL `#v1=`
 * fragments or `.soluschat` files, with bounded gzip bomb protection and strict JSON validation.
 */
object ChatShareCodec {
    const val SCHEMA_VERSION = 1
    const val SHARE_HOST = "shounakpatra.github.io"
    const val SHARE_PATH_PREFIX = "/Solus/s"
    const val SHARE_BASE_URL = "https://$SHARE_HOST$SHARE_PATH_PREFIX/#v1="
    const val CUSTOM_SCHEME_BASE = "solus://share#v1="
    const val MAX_URL_LENGTH = 6_000
    const val MAX_DECOMPRESSED_BYTES = 2 * 1024 * 1024 // 2 MiB hard cap against gzip bombs
    const val MAX_MESSAGES = 5_000
    private const val MAX_TITLE_CHARS = 240
    private const val MAX_SID_CHARS = 128
    private const val MAX_MODEL_CHARS = 160
    private const val MAX_MESSAGE_CHARS = 1_000_000
    private const val MAX_COMPRESSED_FRAGMENT_BYTES = 2 * 1024 * 1024

    fun encodeToUrl(
        sessionId: String,
        title: String,
        model: String? = null,
        messages: List<SharedChatMessage>,
        hasMediaOrAttachments: Boolean = false
    ): ShareEncodeResult {
        val normalizedSid = sessionId.trim().take(MAX_SID_CHARS)
        require(normalizedSid.isNotEmpty()) { "Session ID is required" }
        val nonEmptyMessages = messages.filter { it.text.isNotBlank() }
        if (hasMediaOrAttachments) {
            return ShareEncodeResult.TooLargeForUrl(
                estimatedUrlLength = MAX_URL_LENGTH + 1,
                reason = "This chat contains image or document attachments, so it should be shared as a .soluschat file."
            )
        }
        val payload = SharedChatPayload(
            version = SCHEMA_VERSION,
            sid = normalizedSid,
            title = title.trim().ifBlank { "Shared Solus Chat" }.take(MAX_TITLE_CHARS),
            model = model?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_MODEL_CHARS),
            messages = nonEmptyMessages
        )
        val jsonBytes = buildCompactJson(payload).toByteArray(StandardCharsets.UTF_8)
        val gzipped = gzip(jsonBytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(gzipped)
        val url = "$SHARE_BASE_URL$encoded"
        return if (url.length > MAX_URL_LENGTH) {
            ShareEncodeResult.TooLargeForUrl(
                estimatedUrlLength = url.length,
                reason = "Encoded link (${url.length} chars) exceeds the $MAX_URL_LENGTH character link budget."
            )
        } else {
            ShareEncodeResult.UrlReady(url = url, payloadLength = encoded.length)
        }
    }

    fun buildCustomSchemeUri(url: String): String? {
        val payload = extractV1Token(url) ?: return null
        return "$CUSTOM_SCHEME_BASE$payload"
    }

    fun encodeToSolusChatBytes(payload: SharedChatPayload): ByteArray {
        val jsonBytes = buildCompactJson(payload).toByteArray(StandardCharsets.UTF_8)
        return gzip(jsonBytes)
    }

    fun decodeFromSolusChatStream(input: InputStream, maxInputBytes: Int = MAX_COMPRESSED_FRAGMENT_BYTES): SharedChatPayload? {
        val raw = readBounded(input, maxInputBytes) ?: return null
        return decodeFromSolusChatBytes(raw)
    }

    fun decodeFromSolusChatBytes(bytes: ByteArray): SharedChatPayload? {
        if (bytes.isEmpty() || bytes.size > MAX_COMPRESSED_FRAGMENT_BYTES) return null
        val jsonText = if (isGzipStream(bytes)) {
            gunzipBounded(bytes, MAX_DECOMPRESSED_BYTES) ?: return null
        } else {
            if (bytes.size > MAX_DECOMPRESSED_BYTES) return null
            String(bytes, StandardCharsets.UTF_8)
        }
        return parseAndValidateJson(jsonText)
    }

    fun decodeFromUri(uri: Uri?): SharedChatPayload? {
        if (uri == null) return null
        return decodeFromUri(uri.toString())
    }

    fun decodeFromUri(uriString: String?): SharedChatPayload? {
        if (uriString.isNullOrBlank()) return null
        val parsed = runCatching { java.net.URI(uriString.trim()) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val host = parsed.host?.lowercase() ?: ""
        val path = parsed.path ?: ""

        val validOrigin = when (scheme) {
            "https" -> host == SHARE_HOST && (path == SHARE_PATH_PREFIX || path == "$SHARE_PATH_PREFIX/" || path.startsWith("$SHARE_PATH_PREFIX/"))
            "solus" -> host == "share"
            else -> false
        }
        if (!validOrigin) return null

        val token = extractV1Token(uriString) ?: return null
        val compressed = runCatching { Base64.getUrlDecoder().decode(token) }.getOrNull() ?: return null
        if (compressed.isEmpty() || compressed.size > MAX_COMPRESSED_FRAGMENT_BYTES) return null
        val jsonText = gunzipBounded(compressed, MAX_DECOMPRESSED_BYTES) ?: return null
        return parseAndValidateJson(jsonText)
    }

    internal fun extractV1Token(rawUri: String): String? {
        val hashIndex = rawUri.indexOf('#')
        if (hashIndex < 0 || hashIndex + 1 >= rawUri.length) return null
        val fragment = rawUri.substring(hashIndex + 1)
        for (part in fragment.split('&')) {
            if (part.startsWith("v1=")) {
                val token = part.removePrefix("v1=").trim()
                if (token.isNotEmpty() && token.matches(Regex("[A-Za-z0-9_-]+"))) {
                    return token
                }
            }
        }
        return null
    }

    private fun buildCompactJson(payload: SharedChatPayload): String {
        val root = JSONObject()
        root.put("v", SCHEMA_VERSION)
        root.put("sid", payload.sid)
        root.put("title", payload.title.ifBlank { "Shared Solus Chat" })
        payload.model?.takeIf { it.isNotBlank() }?.let { root.put("model", it) }
        val msgs = JSONArray()
        for (msg in payload.messages) {
            val pair = JSONArray()
            pair.put(if (msg.isUser) "u" else "a")
            pair.put(msg.text)
            msgs.put(pair)
        }
        root.put("m", msgs)
        return root.toString()
    }

    internal fun parseAndValidateJson(rawJson: String): SharedChatPayload? {
        return runCatching {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return null
            val tokenizer = org.json.JSONTokener(trimmed)
            val rootAny = tokenizer.nextValue()
            if (tokenizer.nextClean() != 0.toChar() || rootAny !is JSONObject) return null

            val versionVal = rootAny.opt("v")
            if (versionVal !is Int && versionVal !is Long) return null
            if ((versionVal as Number).toInt() != SCHEMA_VERSION) return null

            val sidAny = rootAny.opt("sid") as? String ?: return null
            val sid = sidAny.trim()
            if (sid.isEmpty() || sid.length > MAX_SID_CHARS) return null

            val titleAny = rootAny.opt("title") as? String ?: return null
            val title = titleAny.trim().ifBlank { "Shared Solus Chat" }.take(MAX_TITLE_CHARS)

            val model = if (rootAny.has("model") && !rootAny.isNull("model")) {
                val modelAny = rootAny.opt("model") as? String ?: return null
                modelAny.trim().take(MAX_MODEL_CHARS).ifEmpty { null }
            } else null

            val mArray = rootAny.optJSONArray("m") ?: return null
            if (mArray.length() == 0 || mArray.length() > MAX_MESSAGES) return null
            val messages = ArrayList<SharedChatMessage>(mArray.length())
            for (i in 0 until mArray.length()) {
                val entry = mArray.optJSONArray(i) ?: return null
                if (entry.length() < 2) return null
                val role = (entry.opt(0) as? String)?.trim()?.lowercase() ?: return null
                val isUser = when (role) {
                    "u", "user" -> true
                    "a", "assistant", "model" -> false
                    else -> return null
                }
                val text = entry.opt(1) as? String ?: return null
                if (text.length > MAX_MESSAGE_CHARS) return null
                messages.add(SharedChatMessage(isUser = isUser, text = text))
            }
            SharedChatPayload(
                version = SCHEMA_VERSION,
                sid = sid,
                title = title,
                model = model,
                messages = messages
            )
        }.getOrNull()
    }

    private fun gzip(input: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(input) }
        return bos.toByteArray()
    }

    private fun isGzipStream(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()

    internal fun gunzipBounded(compressed: ByteArray, maxBytes: Int = MAX_DECOMPRESSED_BYTES): String? {
        return runCatching {
            GZIPInputStream(ByteArrayInputStream(compressed)).use { gzipIn ->
                val raw = readBounded(gzipIn, maxBytes) ?: return null
                String(raw, StandardCharsets.UTF_8)
            }
        }.getOrNull()
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
