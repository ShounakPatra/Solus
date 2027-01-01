package com.shounak.localmeshai.ai.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SdCompanionResolverTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `finds flux companions next to model and ignores the model itself`() {
        val dir = tmp.newFolder("flux")
        val model = File(dir, "krea1-dev-Q4_0.gguf").apply { writeText("x") }
        listOf("ae.safetensors", "clip_l.safetensors", "t5xxl_fp16.safetensors").forEach { File(dir, it).writeText("x") }
        val c = SdCompanionResolver.resolve(model)
        assertNotNull(c.vae); assertNotNull(c.clipL); assertNotNull(c.t5xxl)
        assertNull(c.clipG); assertNull(c.llm)
        assertEquals(File(dir, "ae.safetensors").absolutePath, c.vae)
    }

    @Test
    fun `self-contained model ignores companions of other models in the shared folder`() {
        val dir = tmp.newFolder("shared")
        val model = File(dir, "dreamshaper-7-lcm-q4_0.gguf").apply { writeText("x") }
        listOf("ae.safetensors", "clip_l.safetensors", "t5xxl_fp16.safetensors").forEach { File(dir, it).writeText("x") }
        assertEquals(SdCompanions(), SdCompanionResolver.resolve(model))
    }

    @Test
    fun `lone model has no companions`() {
        val model = File(tmp.newFolder("sd15"), "dreamshaper.gguf").apply { writeText("x") }
        assertEquals(SdCompanions(), SdCompanionResolver.resolve(model))
    }
}
