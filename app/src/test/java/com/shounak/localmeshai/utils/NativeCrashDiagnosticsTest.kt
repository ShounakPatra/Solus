package com.shounak.localmeshai.utils

import org.junit.Assert.assertEquals
import org.junit.Test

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
}
