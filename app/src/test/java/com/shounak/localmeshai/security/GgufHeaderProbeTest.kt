package com.shounak.localmeshai.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Builds little-endian GGUF bytes for tests; shared with ModelSecurityScannerTest. */
internal class GgufTestBytes {
    private val out = ByteArrayOutputStream()

    fun magic(text: String = "GGUF"): GgufTestBytes {
        out.write(text.toByteArray(Charsets.US_ASCII))
        return this
    }

    fun u32(value: Long): GgufTestBytes = writeLittleEndian(4) { it.putInt(value.toInt()) }

    fun u64(value: Long): GgufTestBytes = writeLittleEndian(8) { it.putLong(value) }

    /** Raw UTF-8 bytes with no length prefix. */
    fun raw(text: String): GgufTestBytes {
        out.write(text.toByteArray(Charsets.UTF_8))
        return this
    }

    /** A GGUF string: u64 length followed by the UTF-8 bytes. */
    fun string(text: String): GgufTestBytes {
        val bytes = text.toByteArray(Charsets.UTF_8)
        u64(bytes.size.toLong())
        out.write(bytes)
        return this
    }

    fun toBytes(): ByteArray = out.toByteArray()

    fun toStream(): ByteArrayInputStream = ByteArrayInputStream(toBytes())

    private fun writeLittleEndian(size: Int, fill: (ByteBuffer) -> Unit): GgufTestBytes {
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        fill(buffer)
        out.write(buffer.array())
        return this
    }
}

class GgufHeaderProbeTest {

    @Test
    fun readsValidV3HeaderWithChatTemplate() {
        val facts = GgufHeaderProbe.read(
            GgufTestBytes()
                .magic()
                .u32(3L)
                .u64(0L)
                .u64(2L)
                .string("general.architecture").u32(8L).string("llama")
                .string("tokenizer.chat_template").u32(8L).string("{{ messages }}")
                .toStream(),
        )

        assertTrue(facts.magicOk)
        assertEquals(3L, facts.version)
        assertEquals(2L, facts.kvCount)
        assertEquals("{{ messages }}", facts.chatTemplate)
        assertNull(facts.boundsViolation)
        assertFalse(facts.truncated)
    }

    @Test
    fun wrongMagicIsRejected() {
        val facts = GgufHeaderProbe.read(
            GgufTestBytes().magic("GGUX").u32(3L).u64(0L).u64(0L).toStream(),
        )

        assertFalse(facts.magicOk)
    }

    @Test
    fun truncatedAfterTensorCountSetsTruncated() {
        val facts = GgufHeaderProbe.read(
            GgufTestBytes().magic().u32(3L).u64(5L).toStream(),
        )

        assertTrue(facts.truncated)
        assertEquals(5L, facts.tensorCount)
    }

    @Test
    fun tensorCountAboveLimitSetsBoundsViolation() {
        val facts = GgufHeaderProbe.read(
            GgufTestBytes().magic().u32(3L).u64(2_000_000L).u64(0L).toStream(),
        )

        assertNotNull(facts.boundsViolation)
    }

    @Test
    fun declaredStringOver16MiBSetsBoundsViolationWithoutAllocating() {
        val facts = GgufHeaderProbe.read(
            GgufTestBytes()
                .magic()
                .u32(3L)
                .u64(0L)
                .u64(1L)
                .u64(1L).raw("k")
                .u32(8L)
                .u64(20L * 1024 * 1024)
                .toStream(),
        )

        assertNotNull(facts.boundsViolation)
    }
}
