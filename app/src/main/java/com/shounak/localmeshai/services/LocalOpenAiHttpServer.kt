package com.shounak.localmeshai.services

import com.shounak.localmeshai.ai.ApiChatCompletionRequest
import com.shounak.localmeshai.ai.ApiChatMessage
import com.shounak.localmeshai.ai.LocalApiInferenceDelegate
import com.shounak.localmeshai.ai.SharedRequestCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class HttpServerMetrics(
    val activeRequests: Int = 0,
    val totalRequests: Long = 0L,
    val lastLatencyMs: Long = 0L
)

/**
 * Lightweight zero-dependency OpenAI-compatible HTTP/1.1 + SSE server.
 * Binds strictly to 127.0.0.1 by default, or 0.0.0.0 only when explicitly configured.
 */
class LocalOpenAiHttpServer(
    private val bindHost: String = "127.0.0.1",
    private val requestedPort: Int = 11434,
    private val bearerToken: String,
    private val requireAuth: Boolean = true,
    private val delegate: LocalApiInferenceDelegate = SharedRequestCoordinator,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onMetricsChanged: (HttpServerMetrics) -> Unit = {}
) {
    private val serverScope = CoroutineScope(SupervisorJob() + dispatcher)
    private val httpInferenceMutex = Mutex()
    private val activeRequests = AtomicInteger(0)
    private val totalRequests = AtomicLong(0L)
    private val lastLatencyMs = AtomicLong(0L)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null
    private val activeSockets: MutableSet<Socket> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    val boundPort: Int
        get() = serverSocket?.localPort ?: requestedPort

    val isRunning: Boolean
        get() = serverSocket?.let { !it.isClosed } == true

    fun start(): Int {
        if (isRunning) return boundPort
        require(!requireAuth || bearerToken.isNotBlank()) {
            "Local API server requires a non-blank Bearer token when authentication is enabled"
        }
        val address = InetAddress.getByName(bindHost)
        val socket = ServerSocket(requestedPort, 32, address)
        serverSocket = socket
        acceptJob = serverScope.launch {
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                } catch (_: IOException) {
                    break
                }
                launch {
                    handleConnectionSafely(client)
                }
            }
        }
        return socket.localPort
    }

    fun stop() {
        try { serverSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        activeSockets.toList().forEach { socket ->
            try { socket.close() } catch (_: Throwable) {}
        }
        activeSockets.clear()
        acceptJob?.cancel()
        acceptJob = null
        serverScope.cancel()
    }

    private fun publishMetrics() {
        onMetricsChanged(
            HttpServerMetrics(
                activeRequests = activeRequests.get(),
                totalRequests = totalRequests.get(),
                lastLatencyMs = lastLatencyMs.get()
            )
        )
    }

    private suspend fun handleConnectionSafely(client: Socket) {
        activeSockets.add(client)
        val startedMs = System.currentTimeMillis()
        val concurrent = activeRequests.incrementAndGet()
        publishMetrics()
        var requestOrigin: String? = null
        try {
            if (concurrent > MAX_PENDING_REQUESTS) {
                val output = BufferedOutputStream(client.getOutputStream())
                writeOpenAiError(
                    output = output,
                    statusCode = 429,
                    statusText = "Too Many Requests",
                    message = "Local API server queue is full; please retry shortly.",
                    type = "rate_limit_error"
                )
                return
            }
            client.soTimeout = HEADER_READ_TIMEOUT_MS
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())
            val request = readHttpRequest(input) ?: return
            requestOrigin = request.headers["origin"]
            client.soTimeout = INFERENCE_READ_TIMEOUT_MS

            if (!isAllowedHost(request.headers["host"], bindHost)) {
                writeOpenAiError(
                    output = output,
                    statusCode = 403,
                    statusText = "Forbidden",
                    message = "Invalid Host header.",
                    type = "invalid_request_error",
                    origin = requestOrigin
                )
                return
            }

            if (request.method.equals("OPTIONS", ignoreCase = true)) {
                writeEmptyResponse(output, 204, "No Content", origin = requestOrigin)
                return
            }

            if (request.path == "/health" || request.path == "/v1/health") {
                writeJsonResponse(output, 200, "OK", JSONObject().put("status", "ok"), origin = requestOrigin)
                return
            }

            if (requireAuth && !isAuthorized(request.headers["authorization"], bearerToken)) {
                writeOpenAiError(
                    output = output,
                    statusCode = 401,
                    statusText = "Unauthorized",
                    message = "Missing or invalid Bearer token.",
                    type = "authentication_error",
                    origin = requestOrigin
                )
                return
            }

            when {
                request.method == "GET" && request.path == "/v1/models" -> {
                    totalRequests.incrementAndGet()
                    handleModels(output, requestOrigin)
                }
                request.method == "POST" && request.path == "/v1/chat/completions" -> {
                    totalRequests.incrementAndGet()
                    handleChatCompletions(request.body, output, requestOrigin)
                }
                request.method == "POST" && request.path == "/v1/embeddings" -> {
                    totalRequests.incrementAndGet()
                    handleEmbeddings(request.body, output, requestOrigin)
                }
                else -> {
                    writeOpenAiError(
                        output = output,
                        statusCode = 404,
                        statusText = "Not Found",
                        message = "Unknown endpoint: ${request.method} ${request.path}",
                        type = "invalid_request_error",
                        origin = requestOrigin
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (tooLarge: PayloadTooLargeException) {
            try {
                writeOpenAiError(
                    BufferedOutputStream(client.getOutputStream()),
                    413,
                    "Payload Too Large",
                    tooLarge.message ?: "Request body exceeds limit",
                    "invalid_request_error",
                    origin = requestOrigin
                )
            } catch (_: Throwable) {}
        } catch (malformed: BadRequestException) {
            try {
                writeOpenAiError(
                    BufferedOutputStream(client.getOutputStream()),
                    400,
                    "Bad Request",
                    malformed.message ?: "Malformed HTTP request",
                    "invalid_request_error",
                    origin = requestOrigin
                )
            } catch (_: Throwable) {}
        } catch (_: Throwable) {
            try {
                writeOpenAiError(
                    BufferedOutputStream(client.getOutputStream()),
                    500,
                    "Internal Server Error",
                    "Internal error processing local API request",
                    "server_error",
                    origin = requestOrigin
                )
            } catch (_: Throwable) {}
        } finally {
            activeSockets.remove(client)
            lastLatencyMs.set((System.currentTimeMillis() - startedMs).coerceAtLeast(0L))
            activeRequests.decrementAndGet()
            publishMetrics()
            try { client.close() } catch (_: Throwable) {}
        }
    }

    private fun handleModels(output: OutputStream, origin: String? = null) {
        val models = delegate.listModels()
        val created = System.currentTimeMillis() / 1000L
        val dataArray = JSONArray()
        models.forEach { model ->
            dataArray.put(
                JSONObject().apply {
                    put("id", model.id)
                    put("object", "model")
                    put("created", created)
                    put("owned_by", model.ownedBy)
                    put("solus_name", model.name)
                    put("solus_loaded", model.isLoaded)
                }
            )
        }
        val payload = JSONObject()
            .put("object", "list")
            .put("data", dataArray)
        writeJsonResponse(output, 200, "OK", payload, origin = origin)
    }

    private suspend fun handleChatCompletions(body: String, output: OutputStream, origin: String? = null) {
        val json = parseJsonBody(body)
        val rawMessages = json.optJSONArray("messages")
            ?: throw BadRequestException("messages array is required")
        val messages = parseChatMessages(rawMessages)
        if (messages.isEmpty()) {
            throw BadRequestException("messages must contain at least one non-empty message")
        }

        val requestedModel = json.optString("model", "").trim().ifBlank { null }
        val stream = json.optBoolean("stream", false)
        val temperature = if (json.has("temperature") && !json.isNull("temperature")) {
            json.optDouble("temperature").takeIf { it.isFinite() }?.toFloat()
        } else null
        val maxTokens = if (json.has("max_tokens") && !json.isNull("max_tokens")) {
            json.optInt("max_tokens").takeIf { it > 0 }
        } else null

        val request = ApiChatCompletionRequest(
            model = requestedModel,
            messages = messages,
            stream = stream,
            temperature = temperature,
            maxTokens = maxTokens
        )

        val completionId = "chatcmpl-${UUID.randomUUID().toString().replace("-", "").take(24)}"
        val created = System.currentTimeMillis() / 1000L

        if (!stream) {
            val result = httpInferenceMutex.withLock {
                delegate.completeChat(request) { }
            }
            if (result.error != null) {
                writeOpenAiError(
                    output = output,
                    statusCode = result.errorStatusCode,
                    statusText = httpStatusText(result.errorStatusCode),
                    message = result.error,
                    type = if (result.errorStatusCode >= 500) "server_error" else "invalid_request_error",
                    origin = origin
                )
                return
            }
            val payload = JSONObject().apply {
                put("id", completionId)
                put("object", "chat.completion")
                put("created", created)
                put("model", result.modelId)
                put(
                    "choices",
                    JSONArray().put(
                        JSONObject().apply {
                            put("index", 0)
                            put(
                                "message",
                                JSONObject()
                                    .put("role", "assistant")
                                    .put("content", result.content)
                            )
                            put("finish_reason", result.finishReason)
                        }
                    )
                )
                put(
                    "usage",
                    JSONObject()
                        .put("prompt_tokens", result.promptTokens)
                        .put("completion_tokens", result.completionTokens)
                        .put("total_tokens", result.promptTokens + result.completionTokens)
                )
            }
            writeJsonResponse(output, 200, "OK", payload, origin = origin)
            return
        }

        // Streaming SSE mode: serialize against other completions before emitting headers if error,
        // or stream deltas immediately as tokens arrive.
        httpInferenceMutex.withLock {
            var sseStarted = false
            val streamModel = requestedModel ?: delegate.listModels().firstOrNull()?.id ?: "solus-local"
            fun ensureSseHeaders(modelId: String) {
                if (sseStarted) return
                sseStarted = true
                writeSseHeaders(output, origin = origin)
                writeSseChunk(
                    output = output,
                    id = completionId,
                    created = created,
                    model = modelId,
                    delta = JSONObject().put("role", "assistant").put("content", ""),
                    finishReason = JSONObject.NULL
                )
            }

            val result = delegate.completeChat(request) { delta ->
                if (delta.isNotEmpty()) {
                    ensureSseHeaders(streamModel)
                    writeSseChunk(
                        output = output,
                        id = completionId,
                        created = created,
                        model = streamModel,
                        delta = JSONObject().put("content", delta),
                        finishReason = JSONObject.NULL
                    )
                }
            }

            if (result.error != null) {
                if (!sseStarted) {
                    writeOpenAiError(
                        output = output,
                        statusCode = result.errorStatusCode,
                        statusText = httpStatusText(result.errorStatusCode),
                        message = result.error,
                        type = if (result.errorStatusCode >= 500) "server_error" else "invalid_request_error",
                        origin = origin
                    )
                } else {
                    writeSseRawData(
                        output,
                        JSONObject().put("error", JSONObject().put("message", result.error)).toString()
                    )
                    writeSseRawData(output, "[DONE]")
                }
                return@withLock
            }

            ensureSseHeaders(result.modelId)
            writeSseChunk(
                output = output,
                id = completionId,
                created = created,
                model = result.modelId,
                delta = JSONObject(),
                finishReason = result.finishReason
            )
            writeSseRawData(output, "[DONE]")
        }
    }

    private suspend fun handleEmbeddings(body: String, output: OutputStream, origin: String? = null) {
        val json = parseJsonBody(body)
        if (!json.has("input") || json.isNull("input")) {
            throw BadRequestException("input is required")
        }
        val inputs = when (val raw = json.get("input")) {
            is String -> listOf(raw)
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    val value = raw.optString(i, "")
                    add(value)
                }
            }
            else -> throw BadRequestException("input must be a string or array of strings")
        }
        val requestedModel = json.optString("model", "").trim().ifBlank { null }
        val result = delegate.createEmbeddings(inputs, requestedModel)
        if (result.error != null) {
            writeOpenAiError(
                output = output,
                statusCode = result.errorStatusCode,
                statusText = httpStatusText(result.errorStatusCode),
                message = result.error,
                type = if (result.errorStatusCode >= 500) "server_error" else "invalid_request_error",
                origin = origin
            )
            return
        }

        val dataArray = JSONArray()
        result.vectors.forEachIndexed { index, vec ->
            val vecArray = JSONArray()
            vec.forEach { value -> vecArray.put(value.toDouble()) }
            dataArray.put(
                JSONObject()
                    .put("object", "embedding")
                    .put("index", index)
                    .put("embedding", vecArray)
            )
        }
        val payload = JSONObject()
            .put("object", "list")
            .put("data", dataArray)
            .put("model", result.modelId)
            .put(
                "usage",
                JSONObject()
                    .put("prompt_tokens", result.promptTokens)
                    .put("total_tokens", result.promptTokens)
            )
        writeJsonResponse(output, 200, "OK", payload, origin = origin)
    }

    private fun parseJsonBody(body: String): JSONObject =
        try {
            JSONObject(body)
        } catch (e: Exception) {
            throw BadRequestException("Invalid JSON body: ${e.message}")
        }

    private fun parseChatMessages(array: JSONArray): List<ApiChatMessage> = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val role = item.optString("role", "user").trim().ifBlank { "user" }
            val content = when (val rawContent = item.opt("content")) {
                null, JSONObject.NULL -> ""
                is String -> rawContent
                is JSONArray -> buildString {
                    for (j in 0 until rawContent.length()) {
                        val part = rawContent.optJSONObject(j) ?: continue
                        if (part.optString("type") == "text") {
                            if (isNotEmpty()) append('\n')
                            append(part.optString("text", ""))
                        }
                    }
                }
                else -> item.optString("content", "")
            }
            if (content.isNotEmpty()) {
                add(ApiChatMessage(role = role, content = content))
            }
        }
    }

    private class PayloadTooLargeException(message: String) : Exception(message)
    private class BadRequestException(message: String) : Exception(message)

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private fun readHttpRequest(input: BufferedInputStream): ParsedHttpRequest? {
        val requestLine = readLineCrlf(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(' ', limit = 3)
        if (parts.size < 2) throw BadRequestException("Malformed HTTP request line")
        val method = parts[0].trim().uppercase()
        val rawTarget = parts[1].trim()
        val path = rawTarget.substringBefore('?')

        val headers = linkedMapOf<String, String>()
        var lineCount = 0
        while (true) {
            val line = readLineCrlf(input) ?: break
            if (line.isEmpty()) break
            lineCount++
            if (lineCount > MAX_HEADER_LINES) throw BadRequestException("Too many HTTP headers")
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }

        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            throw BadRequestException("Chunked Transfer-Encoding is not supported")
        }
        val contentLengthHeader = headers["content-length"]
        val contentLengthLong = if (contentLengthHeader != null) {
            contentLengthHeader.toLongOrNull() ?: throw BadRequestException("Invalid Content-Length")
        } else 0L
        if (contentLengthLong < 0L) throw BadRequestException("Negative Content-Length")
        if (contentLengthLong > MAX_REQUEST_BYTES.toLong()) {
            throw PayloadTooLargeException("Request exceeds $MAX_REQUEST_BYTES bytes")
        }
        val contentLength = contentLengthLong.toInt()

        val bodyBytes = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val n = input.read(buf, offset, contentLength - offset)
                if (n < 0) throw EOFException("Unexpected EOF while reading HTTP body")
                offset += n
            }
            buf
        } else ByteArray(0)

        return ParsedHttpRequest(
            method = method,
            path = path,
            headers = headers,
            body = String(bodyBytes, StandardCharsets.UTF_8)
        )
    }

    private fun readLineCrlf(input: BufferedInputStream): String? {
        val out = java.io.ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString(StandardCharsets.US_ASCII.name())
            }
            if (b == '\n'.code) {
                val arr = out.toByteArray()
                val len = if (arr.isNotEmpty() && arr[arr.size - 1] == '\r'.code.toByte()) arr.size - 1 else arr.size
                return String(arr, 0, len, StandardCharsets.US_ASCII)
            }
            out.write(b)
            if (out.size() > MAX_HEADER_LINE_BYTES) {
                throw BadRequestException("HTTP header line too long")
            }
        }
    }

    private fun writeJsonResponse(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        json: JSONObject,
        origin: String? = null
    ) {
        val bodyBytes = json.toString().toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            appendCorsHeaders(this, origin)
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(headers)
        output.write(bodyBytes)
        output.flush()
    }

    private fun writeEmptyResponse(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        origin: String? = null
    ) {
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
            append("Content-Length: 0\r\n")
            appendCorsHeaders(this, origin)
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(headers)
        output.flush()
    }

    private fun writeOpenAiError(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        message: String,
        type: String,
        origin: String? = null
    ) {
        val body = JSONObject().put(
            "error",
            JSONObject()
                .put("message", message)
                .put("type", type)
                .put("code", statusCode)
        )
        writeJsonResponse(output, statusCode, statusText, body, origin = origin)
    }

    private fun writeSseHeaders(output: OutputStream, origin: String? = null) {
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache\r\n")
            appendCorsHeaders(this, origin)
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(headers)
        output.flush()
    }

    private fun writeSseChunk(
        output: OutputStream,
        id: String,
        created: Long,
        model: String,
        delta: JSONObject,
        finishReason: Any
    ) {
        val payload = JSONObject().apply {
            put("id", id)
            put("object", "chat.completion.chunk")
            put("created", created)
            put("model", model)
            put(
                "choices",
                JSONArray().put(
                    JSONObject()
                        .put("index", 0)
                        .put("delta", delta)
                        .put("finish_reason", finishReason)
                )
            )
        }
        writeSseRawData(output, payload.toString())
    }

    private fun writeSseRawData(output: OutputStream, data: String) {
        val frame = "data: $data\n\n".toByteArray(StandardCharsets.UTF_8)
        output.write(frame)
        output.flush()
    }

    private fun appendCorsHeaders(builder: StringBuilder, origin: String? = null) {
        val allowed = resolveAllowedOrigin(origin, bindHost)
        if (allowed != null) {
            builder.append("Access-Control-Allow-Origin: ").append(allowed).append("\r\n")
            builder.append("Vary: Origin\r\n")
        }
        builder.append("Access-Control-Allow-Headers: Authorization, Content-Type\r\n")
        builder.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
    }

    companion object {
        private const val HEADER_READ_TIMEOUT_MS = 30_000
        private const val INFERENCE_READ_TIMEOUT_MS = 300_000
        private const val MAX_HEADER_LINES = 64
        private const val MAX_HEADER_LINE_BYTES = 16 * 1024
        private const val MAX_REQUEST_BYTES = 1024 * 1024
        internal const val MAX_PENDING_REQUESTS = 4

        private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1")

        internal fun isRfc1918Host(host: String): Boolean {
            val parts = host.split('.')
            if (parts.size != 4) return false
            val octets = parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            return octets[0] == 10 ||
                (octets[0] == 172 && octets[1] in 16..31) ||
                (octets[0] == 192 && octets[1] == 168)
        }

        private fun stripPort(hostHeader: String): String {
            val trimmed = hostHeader.trim()
            return if (trimmed.startsWith("[")) {
                trimmed.substringAfter('[').substringBefore(']').lowercase()
            } else {
                trimmed.substringBefore(':').lowercase()
            }
        }

        internal fun isAllowedHost(hostHeader: String?, bindHost: String): Boolean {
            if (hostHeader.isNullOrBlank()) return true
            val host = stripPort(hostHeader)
            if (host in LOOPBACK_HOSTS || host == bindHost.lowercase()) return true
            if (bindHost == "0.0.0.0" && isRfc1918Host(host)) return true
            return false
        }

        internal fun resolveAllowedOrigin(originHeader: String?, bindHost: String): String? {
            if (originHeader.isNullOrBlank()) return null
            val trimmed = originHeader.trim()
            val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase().orEmpty()
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.trim('[', ']')?.lowercase().orEmpty()
            if (host.isEmpty()) return null
            val allowed = host in LOOPBACK_HOSTS ||
                host == bindHost.lowercase() ||
                (bindHost == "0.0.0.0" && isRfc1918Host(host))
            return if (allowed) trimmed else null
        }

        fun isAuthorized(authorizationHeader: String?, expectedToken: String): Boolean {
            if (expectedToken.isBlank()) return false
            val header = authorizationHeader?.trim().orEmpty()
            if (!header.startsWith("Bearer ", ignoreCase = true)) return false
            val supplied = header.substring(7).trim()
            return MessageDigest.isEqual(
                supplied.toByteArray(StandardCharsets.UTF_8),
                expectedToken.toByteArray(StandardCharsets.UTF_8)
            )
        }

        private fun httpStatusText(code: Int): String = when (code) {
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            503 -> "Service Unavailable"
            else -> "Internal Server Error"
        }
    }
}
