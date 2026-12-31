package com.shounak.localmeshai.services

import android.content.Context
import com.shounak.localmeshai.ai.ApiChatCompletionRequest
import com.shounak.localmeshai.ai.ApiChatCompletionResult
import com.shounak.localmeshai.ai.ApiChatMessage
import com.shounak.localmeshai.ai.ApiEmbeddingResult
import com.shounak.localmeshai.ai.LocalApiInferenceDelegate
import com.shounak.localmeshai.ai.LocalModelDescriptor
import com.shounak.localmeshai.ai.SharedRequestCoordinator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LocalOpenAiHttpServerTest {

    private var server: LocalOpenAiHttpServer? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @After
    fun tearDown() {
        server?.stop()
    }

    private fun startFakeServer(
        token: String = "solus-secret-token",
        embeddingMissing: Boolean = false
    ): Pair<Int, AtomicInteger> {
        val activeCalls = AtomicInteger(0)
        val maxConcurrentCalls = AtomicInteger(0)

        val delegate = object : LocalApiInferenceDelegate {
            override fun listModels(context: Context?): List<LocalModelDescriptor> = listOf(
                LocalModelDescriptor(id = "llama32_1b_gguf", name = "Llama 3.2 1B", isLoaded = true),
                LocalModelDescriptor(id = "potion-base-2M", name = "Potion Base 2M", ownedBy = "solus-embeddings")
            )

            override suspend fun completeChat(
                request: ApiChatCompletionRequest,
                onDelta: (String) -> Unit
            ): ApiChatCompletionResult {
                val nowActive = activeCalls.incrementAndGet()
                maxConcurrentCalls.updateAndGet { prev -> maxOf(prev, nowActive) }
                return try {
                    delay(40)
                    val lastUser = request.messages.lastOrNull { it.role == "user" }?.content.orEmpty()
                    val tokens = listOf("Hello ", "from ", "Solus: ", lastUser)
                    val sb = StringBuilder()
                    tokens.forEach { tok ->
                        sb.append(tok)
                        onDelta(tok)
                    }
                    ApiChatCompletionResult(
                        modelId = request.model ?: "llama32_1b_gguf",
                        content = sb.toString(),
                        promptTokens = 12,
                        completionTokens = 4,
                        finishReason = "stop"
                    )
                } finally {
                    activeCalls.decrementAndGet()
                }
            }

            override suspend fun createEmbeddings(
                inputs: List<String>,
                requestedModel: String?
            ): ApiEmbeddingResult {
                if (embeddingMissing) {
                    return ApiEmbeddingResult(
                        modelId = "potion-base-2M",
                        error = "Local embedding model 'potion-base-2M' is not downloaded.",
                        errorStatusCode = 503
                    )
                }
                return ApiEmbeddingResult(
                    modelId = requestedModel ?: "potion-base-2M",
                    vectors = inputs.mapIndexed { idx, _ -> floatArrayOf(0.5f + idx, -0.25f) },
                    promptTokens = inputs.sumOf { it.length }
                )
            }
        }

        val srv = LocalOpenAiHttpServer(
            bindHost = "127.0.0.1",
            requestedPort = 0,
            bearerToken = token,
            requireAuth = true,
            delegate = delegate
        )
        val port = srv.start()
        server = srv
        return port to maxConcurrentCalls
    }

    @Test
    fun authAndModelsEndpointEnforcesBearerToken() {
        val (port, _) = startFakeServer("test-token-123")

        // Unauthorized without token
        http.newCall(
            Request.Builder().url("http://127.0.0.1:$port/v1/models").get().build()
        ).execute().use { resp ->
            assertEquals(401, resp.code)
        }

        // Wrong token rejected
        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/v1/models")
                .header("Authorization", "Bearer wrong-token")
                .get()
                .build()
        ).execute().use { resp ->
            assertEquals(401, resp.code)
        }

        // Authorized succeeds with OpenAI list schema
        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/v1/models")
                .header("Authorization", "Bearer test-token-123")
                .get()
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body.string())
            assertEquals("list", json.getString("object"))
            val data = json.getJSONArray("data")
            assertEquals(2, data.length())
            assertEquals("llama32_1b_gguf", data.getJSONObject(0).getString("id"))
            assertTrue(data.getJSONObject(0).getBoolean("solus_loaded"))
        }
    }

    @Test
    fun chatCompletionsNonStreamingAndMultipartMessages() {
        val (port, _) = startFakeServer("tok")
        val body = JSONObject().apply {
            put("model", "llama32_1b_gguf")
            put("stream", false)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Be concise."))
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "content",
                                JSONArray().put(JSONObject().put("type", "text").put("text", "ping"))
                            )
                    )
            )
        }.toString().toRequestBody("application/json".toMediaType())

        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/v1/chat/completions")
                .header("Authorization", "Bearer tok")
                .post(body)
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body.string())
            assertEquals("chat.completion", json.getString("object"))
            assertEquals("llama32_1b_gguf", json.getString("model"))
            val choice = json.getJSONArray("choices").getJSONObject(0)
            assertEquals("stop", choice.getString("finish_reason"))
            assertEquals("Hello from Solus: ping", choice.getJSONObject("message").getString("content"))
            assertEquals(16, json.getJSONObject("usage").getInt("total_tokens"))
        }
    }

    @Test
    fun chatCompletionsStreamingSseFramesEndWithDone() {
        val (port, _) = startFakeServer("tok")
        val body = JSONObject().apply {
            put("model", "llama32_1b_gguf")
            put("stream", true)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "sse")))
        }.toString().toRequestBody("application/json".toMediaType())

        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/v1/chat/completions")
                .header("Authorization", "Bearer tok")
                .post(body)
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            assertTrue(resp.header("Content-Type").orEmpty().contains("text/event-stream"))
            val raw = resp.body.string()
            val dataLines = raw.lines().filter { it.startsWith("data: ") }.map { it.removePrefix("data: ") }
            assertEquals("[DONE]", dataLines.last())
            val chunks = dataLines.dropLast(1).map { JSONObject(it) }
            assertTrue(chunks.all { it.getString("object") == "chat.completion.chunk" })
            val assembled = chunks.joinToString("") { chunk ->
                chunk.getJSONArray("choices").getJSONObject(0).getJSONObject("delta").optString("content", "")
            }
            assertEquals("Hello from Solus: sse", assembled)
        }
    }

    @Test
    fun concurrentChatCompletionsSerializeStrictly() = runBlocking {
        val (port, maxConcurrent) = startFakeServer("tok")
        val jobs = (1..3).map { idx ->
            async(kotlinx.coroutines.Dispatchers.IO) {
                val payload = JSONObject().apply {
                    put("model", "llama32_1b_gguf")
                    put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "req-$idx")))
                }.toString().toRequestBody("application/json".toMediaType())

                http.newCall(
                    Request.Builder()
                        .url("http://127.0.0.1:$port/v1/chat/completions")
                        .header("Authorization", "Bearer tok")
                        .post(payload)
                        .build()
                ).execute().use { resp ->
                    assertEquals(200, resp.code)
                    JSONObject(resp.body.string())
                        .getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                }
            }
        }
        val outputs = jobs.awaitAll()
        assertEquals(3, outputs.size)
        assertEquals(1, maxConcurrent.get())
    }

    @Test
    fun embeddingsSuccessAndMissingModelError() {
        val (okPort, _) = startFakeServer("tok", embeddingMissing = false)
        val body = JSONObject().apply {
            put("model", "potion-base-2M")
            put("input", JSONArray().put("hello").put("world"))
        }.toString().toRequestBody("application/json".toMediaType())

        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$okPort/v1/embeddings")
                .header("Authorization", "Bearer tok")
                .post(body)
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body.string())
            assertEquals("list", json.getString("object"))
            assertEquals(2, json.getJSONArray("data").length())
            assertEquals(0.5, json.getJSONArray("data").getJSONObject(0).getJSONArray("embedding").getDouble(0), 1e-4)
        }

        server?.stop()
        val (missingPort, _) = startFakeServer("tok", embeddingMissing = true)
        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$missingPort/v1/embeddings")
                .header("Authorization", "Bearer tok")
                .post(body)
                .build()
        ).execute().use { resp ->
            assertEquals(503, resp.code)
            val err = JSONObject(resp.body.string()).getJSONObject("error")
            assertTrue(err.getString("message").contains("potion-base-2M"))
        }
    }

    @Test
    fun messagePromptFormattingHelpersWork() {
        val msgs = listOf(
            ApiChatMessage("system", "You are Solus."),
            ApiChatMessage("user", "Hi"),
            ApiChatMessage("assistant", "Hello!"),
            ApiChatMessage("user", "Status?")
        )
        val turns = SharedRequestCoordinator.buildStructuredTurns(msgs)
        assertEquals(4, turns.size)
        assertEquals("system" to "You are Solus.", turns[0])
        val legacy = SharedRequestCoordinator.formatLegacyPrompt(msgs)
        assertTrue(legacy.startsWith("You are Solus."))
        assertTrue(legacy.endsWith("User: Status?\nAssistant:"))
    }

    @Test
    fun isAuthorizedFailsClosedOnBlankTokenAndStartRejectsBlankWhenAuthRequired() {
        assertEquals(false, LocalOpenAiHttpServer.isAuthorized("Bearer anything", ""))
        assertEquals(false, LocalOpenAiHttpServer.isAuthorized(null, "   "))
        assertEquals(true, LocalOpenAiHttpServer.isAuthorized("Bearer solus-test", "solus-test"))

        var failed = false
        try {
            startFakeServer(token = "   ")
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue("Expected start() to reject blank bearer token when requireAuth=true", failed)
    }

    @Test
    fun hostAndCorsAllowlistRejectsRebindingAndArbitraryOrigins() {
        val (port, _) = startFakeServer("tok")

        // Disallowed Host header rejected with 403
        java.net.Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 3000
            socket.getOutputStream().write(
                "GET /health HTTP/1.1\r\nHost: evil.example.com\r\nConnection: close\r\n\r\n".toByteArray()
            )
            socket.getOutputStream().flush()
            val response = socket.getInputStream().bufferedReader().readText()
            assertTrue("Expected 403 Forbidden, got: $response", response.startsWith("HTTP/1.1 403 "))
        }

        // Disallowed Origin receives no Access-Control-Allow-Origin
        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/health")
                .header("Origin", "https://evil.example.com")
                .get()
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals(null, resp.header("Access-Control-Allow-Origin"))
        }

        // Loopback Origin is echoed with Vary: Origin
        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/health")
                .header("Origin", "http://127.0.0.1:5173")
                .get()
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals("http://127.0.0.1:5173", resp.header("Access-Control-Allow-Origin"))
            assertEquals("Origin", resp.header("Vary"))
        }
    }

    @Test
    fun admissionCapReturns429WhenQueueIsFull() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val delegate = object : LocalApiInferenceDelegate {
            override fun listModels(context: Context?): List<LocalModelDescriptor> = emptyList()
            override suspend fun completeChat(
                request: ApiChatCompletionRequest,
                onDelta: (String) -> Unit
            ): ApiChatCompletionResult {
                gate.await()
                return ApiChatCompletionResult(modelId = "m", content = "ok", finishReason = "stop")
            }
            override suspend fun createEmbeddings(inputs: List<String>, requestedModel: String?) =
                ApiEmbeddingResult(modelId = "e", error = "unsupported", errorStatusCode = 501)
        }
        val srv = LocalOpenAiHttpServer("127.0.0.1", 0, "tok", requireAuth = true, delegate = delegate)
        val port = srv.start()
        server = srv

        val payload = JSONObject()
            .put("model", "m")
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
            .toString()

        val jobs = (1..8).map {
            async(kotlinx.coroutines.Dispatchers.IO) {
                http.newCall(
                    Request.Builder()
                        .url("http://127.0.0.1:$port/v1/chat/completions")
                        .header("Authorization", "Bearer tok")
                        .post(payload.toRequestBody("application/json".toMediaType()))
                        .build()
                ).execute().use { it.code }
            }
        }
        delay(250)
        gate.complete(Unit)
        val codes = jobs.awaitAll()
        assertTrue("Expected at least one 429 Too Many Requests, got: $codes", codes.any { it == 429 })
        assertTrue("Expected some requests to succeed with 200, got: $codes", codes.any { it == 200 })
    }
}
