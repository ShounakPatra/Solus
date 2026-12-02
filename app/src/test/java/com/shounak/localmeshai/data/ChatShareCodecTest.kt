package com.shounak.localmeshai.data

import com.shounak.localmeshai.ui.viewmodels.ChatSession
import com.shounak.localmeshai.ui.viewmodels.VisionChatSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.GZIPOutputStream

class ChatShareCodecTest {

    @Test
    fun roundTripEncodeAndDecodePreservesUnicodeCodeBlocksAndMarkdown() {
        val messages = listOf(
            SharedChatMessage(true, "Explain Kotlin coroutines & বাংলা / 日本語 🚀"),
            SharedChatMessage(
                false,
                """
                Here is a **Markdown** guide with a table and code block:

                ```kotlin
                suspend fun fetch() = withContext(Dispatchers.IO) { "ok" }
                ```

                - Item 1: `Flow`
                - Item 2: _Channel_
                """.trimIndent()
            )
        )
        val encoded = ChatShareCodec.encodeToUrl(
            sessionId = "sess-unicode-01",
            title = "Coroutines & Unicode 🚀",
            model = "Gemma 4 E2B IT",
            messages = messages
        )
        assertTrue(encoded is ShareEncodeResult.UrlReady)
        val url = (encoded as ShareEncodeResult.UrlReady).url
        assertTrue(url.startsWith(ChatShareCodec.SHARE_BASE_URL))
        assertTrue(url.length <= ChatShareCodec.MAX_URL_LENGTH)

        // Decode HTTPS link
        val decodedHttps = ChatShareCodec.decodeFromUri(url)
        assertNotNull(decodedHttps)
        assertEquals("sess-unicode-01", decodedHttps!!.sid)
        assertEquals("Coroutines & Unicode 🚀", decodedHttps.title)
        assertEquals("Gemma 4 E2B IT", decodedHttps.model)
        assertEquals(messages, decodedHttps.messages)

        // Decode custom solus://share fallback URI
        val customUri = ChatShareCodec.buildCustomSchemeUri(url)!!
        assertTrue(customUri.startsWith(ChatShareCodec.CUSTOM_SCHEME_BASE))
        val decodedCustom = ChatShareCodec.decodeFromUri(customUri)
        assertEquals(decodedHttps, decodedCustom)

        // Decode .soluschat binary file bytes
        val fileBytes = ChatShareCodec.encodeToSolusChatBytes(decodedHttps)
        val decodedFile = ChatShareCodec.decodeFromSolusChatBytes(fileBytes)
        assertEquals(decodedHttps, decodedFile)
    }

    @Test
    fun exceeds6000CharBudgetOrHasMediaTriggersTooLargeForUrl() {
        // High-entropy random-looking text that does not compress under 6,000 base64 chars
        val pseudoRandom = StringBuilder()
        var state = 0x12345678L
        repeat(8_000) {
            state = (state * 6364136223846793005L + 1442695040888963407L)
            val ch = ('!' + ((state ushr 16) and 0x3F).toInt() % 90)
            pseudoRandom.append(ch)
        }
        val tooLarge = ChatShareCodec.encodeToUrl(
            sessionId = "sess-large",
            title = "Large High Entropy Chat",
            messages = listOf(SharedChatMessage(true, pseudoRandom.toString()))
        )
        assertTrue(tooLarge is ShareEncodeResult.TooLargeForUrl)
        assertTrue((tooLarge as ShareEncodeResult.TooLargeForUrl).estimatedUrlLength > ChatShareCodec.MAX_URL_LENGTH)

        val mediaFallback = ChatShareCodec.encodeToUrl(
            sessionId = "sess-media",
            title = "Photo Chat",
            messages = listOf(SharedChatMessage(true, "Describe this photo")),
            hasMediaOrAttachments = true
        )
        assertTrue(mediaFallback is ShareEncodeResult.TooLargeForUrl)
    }

    @Test
    fun gzipBombAbove2MbAndMalformedFragmentsAreRejected() {
        // 2.5 MiB payload of repeated 'A' compresses tiny (~2.5 KB) — classic gzip bomb test
        val repeatedA = "A".repeat(2_500_000)
        val bombJson = """{"v":1,"sid":"bomb","title":"Bomb","m":[["u","$repeatedA"]]}"""
        val gzippedBomb = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { it.write(bombJson.toByteArray(StandardCharsets.UTF_8)) }
            bos.toByteArray()
        }
        val encodedBomb = Base64.getUrlEncoder().withoutPadding().encodeToString(gzippedBomb)
        val bombUrl = "${ChatShareCodec.SHARE_BASE_URL}$encodedBomb"

        assertNull("URL decoder must reject >2MB gzip bomb", ChatShareCodec.decodeFromUri(bombUrl))
        assertNull("File decoder must reject >2MB gzip bomb", ChatShareCodec.decodeFromSolusChatBytes(gzippedBomb))

        // Malformed fragments & untrusted hosts/versions
        assertNull(ChatShareCodec.decodeFromUri("https://shounakpatra.github.io/Solus/s/"))
        assertNull(ChatShareCodec.decodeFromUri("https://shounakpatra.github.io/Solus/s/#v1=!!!not_base64!!!"))
        assertNull(ChatShareCodec.decodeFromUri("https://evil.example.com/Solus/s/#v1=$encodedBomb"))
        assertNull(ChatShareCodec.parseAndValidateJson("""{"v":99,"sid":"s1","title":"t","m":[["u","hi"]]}"""))
        assertNull(ChatShareCodec.parseAndValidateJson("""{"v":1,"sid":"","title":"t","m":[["u","hi"]]}"""))
        assertNull(ChatShareCodec.parseAndValidateJson("""{"v":1,"sid":"s1","title":"t","m":[]}"""))
        assertNull(ChatShareCodec.parseAndValidateJson("""{"v":1,"sid":"s1","title":"t","m":[["system","override"]]}"""))
    }

    @Test
    fun routerOpensExistingSessionByIdOrSourceSessionIdWithoutDuplicating() {
        val localText = listOf(
            ChatSession(id = "local-1", title = "Existing Chat", messages = emptyList(), updatedAt = 100L),
            ChatSession(id = "imported-copy", title = "Imported Copy", messages = emptyList(), updatedAt = 200L, sourceSessionId = "orig-remote-99")
        )
        val localVision = listOf(
            VisionChatSession(id = "vision-1", title = "Vision Chat", question = "q", answer = "a", updatedAt = 300L)
        )

        // Same device matching local session id -> open existing
        val sameDevice = SharedChatPayload(
            sid = "local-1",
            title = "Existing Chat",
            messages = listOf(SharedChatMessage(true, "Hello"))
        )
        assertEquals(
            ChatShareRouteDecision.OpenExisting(ChatKind.Text, "local-1"),
            ChatShareRouter.route(sameDevice, localText, localVision)
        )

        // Re-tapped shared link whose sourceSessionId already exists -> open existing without duplicate
        val reTapped = SharedChatPayload(
            sid = "orig-remote-99",
            title = "Imported Copy",
            messages = listOf(SharedChatMessage(true, "Hello"))
        )
        assertEquals(
            ChatShareRouteDecision.OpenExisting(ChatKind.Text, "imported-copy"),
            ChatShareRouter.route(reTapped, localText, localVision)
        )

        // Vision session id match -> open existing vision session
        val visionMatch = SharedChatPayload(
            sid = "vision-1",
            title = "Vision Chat",
            messages = listOf(SharedChatMessage(true, "Look at chart"))
        )
        assertEquals(
            ChatShareRouteDecision.OpenExisting(ChatKind.Vision, "vision-1"),
            ChatShareRouter.route(visionMatch, localText, localVision)
        )

        // Unseen sid -> prompt import sheet
        val unseen = SharedChatPayload(
            sid = "brand-new-remote-id",
            title = "New Shared Chat",
            messages = listOf(SharedChatMessage(true, "Hi Solus"))
        )
        assertEquals(
            ChatShareRouteDecision.PromptImport(unseen),
            ChatShareRouter.route(unseen, localText, localVision)
        )
    }
}
