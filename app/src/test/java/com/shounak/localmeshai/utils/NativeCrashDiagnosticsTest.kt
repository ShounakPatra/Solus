package com.shounak.localmeshai.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class NativeCrashDiagnosticsTest {
    @Test
    fun `sanitizeModelName preserves display titles containing slashes`() {
        assertEquals(
            "MiniT2I B/16 (512×512 Flow)",
            CrashLogSanitizer.sanitizeModelName("MiniT2I B/16 (512×512 Flow)")
        )
        assertEquals(
            "MiniT2I B/16",
            CrashLogSanitizer.sanitizeModelName("MiniT2I B/16")
        )
        assertEquals(
            "Qwen/Qwen2.5-1.5B",
            CrashLogSanitizer.sanitizeModelName("Qwen/Qwen2.5-1.5B")
        )
    }

    @Test
    fun `sanitizeModelName strips filesystem paths and URIs to basename`() {
        assertEquals(
            "minit2i.onnx",
            CrashLogSanitizer.sanitizeModelName("/data/user/0/com.shounak.localmeshai/files/models/minit2i/minit2i.onnx")
        )
        assertEquals(
            "dreamshaper-7-lcm-q4_0.gguf",
            CrashLogSanitizer.sanitizeModelName("content://com.android.externalstorage.documents/document/dreamshaper-7-lcm-q4_0.gguf")
        )
        assertEquals(
            "model.gguf",
            CrashLogSanitizer.sanitizeModelName("""C:\Users\dev\models\model.gguf""")
        )
    }

    @Test
    fun `tombstone parser ignores SELinux contexts and extracts genuine abort message`() {
        val textWithSeLinuxAndRealAbort = """
            *** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***
            pid: 4100, tid: 4150, name: DefaultDispatch  >>> com.shounak.localmeshai <<<
            signal 6 (SIGABRT), code -1 (SI_QUEUE), fault addr --------
            Abort message: u:r:untrusted_app:s0:c70,c258,c512,c768
            Abort message: 'Check failed: buffer != nullptr'
            backtrace:
                  #00 pc 0000000000051234  /apex/com.android.runtime/lib64/bionic/libc.so (abort+164)
                  #01 pc 0000000000123456  /data/app/~~abc==/com.shounak.localmeshai/lib/arm64/liblitert_jni.so (LiteRtCreate+88)
        """.trimIndent()

        val parsed = NativeTombstoneParser.parseText(textWithSeLinuxAndRealAbort)
        assertEquals("SIGABRT (SI_QUEUE)", parsed.signal)
        assertEquals("liblitert_jni.so", parsed.crashingLibrary)
        assertEquals("Check failed: buffer != nullptr", parsed.abortMessage)

        val textWithOnlySeLinux = """
            signal 6 (SIGABRT), code -1 (SI_QUEUE)
            Abort message: u:r:untrusted_app:s0:c70,c258,c512,c768
        """.trimIndent()
        val onlySeLinuxParsed = NativeTombstoneParser.parseText(textWithOnlySeLinux)
        assertEquals("", onlySeLinuxParsed.abortMessage)
        assertFalse(onlySeLinuxParsed.summaryCause.contains("u:r:untrusted_app"))
    }

    @Test
    fun `proto tombstone parser reads selinux_label field 8 separately from abort_message field 14`() {
        fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (true) {
                if ((v and 0x7FL.inv()) == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v.toInt() and 0x7F) or 0x80))
                v = v ushr 7
            }
        }
        fun writeLenField(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
            writeVarint(out, ((field shl 3) or 2).toLong())
            writeVarint(out, bytes.size.toLong())
            out.write(bytes)
        }
        fun writeVarintField(out: ByteArrayOutputStream, field: Int, value: Long) {
            writeVarint(out, (field shl 3).toLong())
            writeVarint(out, value)
        }

        val signalBytes = ByteArrayOutputStream().apply {
            writeVarintField(this, 1, 6L)
            writeLenField(this, 2, "SIGABRT".toByteArray())
            writeLenField(this, 4, "SI_TKILL".toByteArray())
        }.toByteArray()

        val frameBytes = ByteArrayOutputStream().apply {
            writeVarintField(this, 1, 0x1234L)
            writeLenField(this, 4, "CreateCompiledModel".toByteArray())
            writeVarintField(this, 5, 0x20L)
            writeLenField(this, 6, "/data/app/lib/arm64/liblitert_jni.so".toByteArray())
        }.toByteArray()

        val threadBytes = ByteArrayOutputStream().apply {
            writeVarintField(this, 1, 4150L)
            writeLenField(this, 4, frameBytes)
        }.toByteArray()

        val threadMapEntry = ByteArrayOutputStream().apply {
            writeVarintField(this, 1, 4150L)
            writeLenField(this, 2, threadBytes)
        }.toByteArray()

        val protoWithNoAbortOnlySeLinux = ByteArrayOutputStream().apply {
            writeVarintField(this, 5, 4100L) // pid
            writeVarintField(this, 6, 4150L) // tid
            writeLenField(this, 8, "u:r:untrusted_app:s0:c70,c258,c512,c768".toByteArray()) // selinux_label
            writeLenField(this, 10, signalBytes) // signal_info
            writeLenField(this, 16, threadMapEntry) // threads
        }.toByteArray()

        val parsedNoAbort = NativeTombstoneParser.parseBytes(protoWithNoAbortOnlySeLinux)
        assertEquals("SIGABRT (SI_TKILL)", parsedNoAbort.signal)
        assertEquals("", parsedNoAbort.abortMessage)
        assertEquals("liblitert_jni.so", parsedNoAbort.crashingLibrary)
        assertTrue(parsedNoAbort.frames.first().contains("CreateCompiledModel"))

        val protoWithRealAbort = ByteArrayOutputStream().apply {
            write(protoWithNoAbortOnlySeLinux)
            writeLenField(this, 14, "Allocation failed in XNNPACK delegate".toByteArray()) // abort_message
        }.toByteArray()

        val parsedWithAbort = NativeTombstoneParser.parseBytes(protoWithRealAbort)
        assertEquals("Allocation failed in XNNPACK delegate", parsedWithAbort.abortMessage)
    }

    @Test
    fun `mergeContextSegments deduplicates redundant model backend and ctx around action`() {
        val merged = CompactCrashIssueBuilder.mergeContextSegments(
            "Action: bonsai_t2i_256 | Model: Bonsai Image 4B (LiteRT) | Backend: XNNPACK CPU | Ctx: 512 | FreeRAM: 3176MiB",
            "Model: Bonsai Image 4B (LiteRT) | Backend: XNNPACK CPU | Ctx: 512"
        )
        assertEquals(
            "Action: bonsai_t2i_256 | Model: Bonsai Image 4B (LiteRT) | Backend: XNNPACK CPU | Ctx: 512 | FreeRAM: 3176MiB",
            merged
        )
    }
}
