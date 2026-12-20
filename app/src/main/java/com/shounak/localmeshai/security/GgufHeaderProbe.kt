package com.shounak.localmeshai.security

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bounded reader for the start of a GGUF file. Never allocates more than one
 * capture buffer (at most [CAPTURE_CAP] bytes) and never trusts declared lengths.
 */
object GgufHeaderProbe {
    internal const val MAX_TENSOR_COUNT = 1_000_000L
    internal const val MAX_METADATA_COUNT = 100_000L
    internal const val MAX_STRING_BYTES = 16_777_216L
    internal const val MAX_ARRAY_LENGTH = 50_000_000L
    internal const val CAPTURE_CAP = 1_048_576L

    private const val MAX_ARRAY_NESTING = 2
    private const val SKIP_CHUNK = 8192
    private const val STRING_TYPE = 8L
    private const val ARRAY_TYPE = 9L
    private const val TEMPLATE_KEY = "tokenizer.chat_template"
    private val MAGIC = "GGUF".toByteArray(Charsets.US_ASCII)

    fun read(input: InputStream, maxBytes: Long = 32L shl 20): GgufHeaderFacts {
        val probe = Probe(input, maxBytes)
        probe.execute()
        return probe.toFacts()
    }

    private class Halt(val truncated: Boolean, val violation: String? = null) : RuntimeException()

    private class Probe(private val input: InputStream, private val maxBytes: Long) {
        private var consumed = 0L
        private val scratch = ByteArray(SKIP_CHUNK)
        private var magicOk = false
        private var version = 0L
        private var tensorCount = 0L
        private var kvCount = 0L
        private var maxStringBytes = 0L
        private var maxArrayLength = 0L
        private var truncated = false
        private var violation: String? = null
        private var chatTemplate: String? = null

        fun execute() {
            try {
                parseHeader()
            } catch (halt: Halt) {
                truncated = halt.truncated
                violation = halt.violation
            }
        }

        fun toFacts(): GgufHeaderFacts = GgufHeaderFacts(
            magicOk = magicOk,
            version = version,
            tensorCount = tensorCount,
            kvCount = kvCount,
            maxStringBytes = maxStringBytes,
            maxArrayLength = maxArrayLength,
            truncated = truncated,
            boundsViolation = violation,
            chatTemplate = chatTemplate,
        )

        private fun parseHeader() {
            val magic = readRaw(4)
            if (!magic.contentEquals(MAGIC)) return
            magicOk = true

            version = readU32()
            // v1 used 32-bit counts and is not loadable by current llama.cpp; treat as unsupported.
            if (version !in 2L..3L) violate("unsupported GGUF version $version")

            tensorCount = readU64()
            if (tensorCount < 0 || tensorCount > MAX_TENSOR_COUNT) {
                violate("tensor count is above 1000000")
            }

            kvCount = readU64()
            if (kvCount < 0 || kvCount > MAX_METADATA_COUNT) {
                violate("metadata count is above 100000")
            }

            var index = 0L
            while (index < kvCount) {
                val key = readString(keep = true)
                val type = readU32()
                val isTemplate = String(key, Charsets.UTF_8) == TEMPLATE_KEY
                val value = readValue(type, keep = isTemplate)
                if (isTemplate && type == STRING_TYPE && value != null) {
                    chatTemplate = String(value, Charsets.UTF_8)
                }
                index++
            }
        }

        private fun readValue(type: Long, keep: Boolean): ByteArray? {
            if (type == STRING_TYPE) return readString(keep)
            if (type == ARRAY_TYPE) {
                readArray(1)
                return null
            }
            val size = fixedSize(type)
            if (size == 0) violate("unknown value type $type")
            skipRaw(size.toLong())
            return null
        }

        private fun readArray(nesting: Int) {
            if (nesting > MAX_ARRAY_NESTING) violate("arrays are nested too deeply")
            val elementType = readU32()
            val count = readU64()
            val recorded = if (count < 0) Long.MAX_VALUE else count
            if (recorded > maxArrayLength) maxArrayLength = recorded
            if (count < 0 || count > MAX_ARRAY_LENGTH) violate("array length is above 50000000")

            val size = fixedSize(elementType)
            when {
                elementType == STRING_TYPE -> {
                    var i = 0L
                    while (i < count) {
                        readString(keep = false)
                        i++
                    }
                }
                elementType == ARRAY_TYPE -> {
                    var i = 0L
                    while (i < count) {
                        readArray(nesting + 1)
                        i++
                    }
                }
                size > 0 -> {
                    if (count > Long.MAX_VALUE / size) violate("array size overflows")
                    skipRaw(count * size)
                }
                else -> violate("unknown array element type $elementType")
            }
        }

        /** Reads a string; keeps at most [CAPTURE_CAP] bytes when [keep] is true, skips the rest. */
        private fun readString(keep: Boolean): ByteArray {
            val length = readU64()
            val recorded = if (length < 0) Long.MAX_VALUE else length
            if (recorded > maxStringBytes) maxStringBytes = recorded
            if (length < 0 || length > MAX_STRING_BYTES) violate("string length is above 16 MiB")

            val captured = if (keep) minOf(length, CAPTURE_CAP).toInt() else 0
            val bytes = readRaw(captured)
            skipRaw(length - captured)
            return bytes
        }

        private fun fixedSize(type: Long): Int = when (type) {
            0L, 1L, 7L -> 1
            2L, 3L -> 2
            4L, 5L, 6L -> 4
            10L, 11L, 12L -> 8
            else -> 0
        }

        private fun readU32(): Long =
            ByteBuffer.wrap(readRaw(4)).order(ByteOrder.LITTLE_ENDIAN).getInt().toLong() and 0xFFFFFFFFL

        private fun readU64(): Long =
            ByteBuffer.wrap(readRaw(8)).order(ByteOrder.LITTLE_ENDIAN).getLong()

        private fun charge(bytes: Long) {
            if (bytes < 0 || bytes > maxBytes - consumed) throw Halt(truncated = true)
            consumed += bytes
        }

        private fun readRaw(count: Int): ByteArray {
            charge(count.toLong())
            val out = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val got = input.read(out, offset, count - offset)
                if (got < 0) throw Halt(truncated = true)
                offset += got
            }
            return out
        }

        private fun skipRaw(count: Long) {
            charge(count)
            var left = count
            while (left > 0) {
                val chunk = minOf(left, SKIP_CHUNK.toLong()).toInt()
                val got = input.read(scratch, 0, chunk)
                if (got < 0) throw Halt(truncated = true)
                left -= got
            }
        }

        private fun violate(message: String): Nothing = throw Halt(truncated = false, violation = message)
    }
}
