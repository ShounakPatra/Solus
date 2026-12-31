package com.shounak.localmeshai.ai.image

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SdModelRequirementsTest {
    @Test
    fun `flux and krea style models get companion hint`() {
        assertNotNull(SdModelRequirements.companionHint("krea1-dev-Q4_0.gguf"))
        assertNotNull(SdModelRequirements.companionHint("flux1-schnell"))
    }

    @Test
    fun `sd15 models need no companion hint and errors never promise NPU`() {
        assertNull(SdModelRequirements.companionHint("dreamshaper-7-lcm-q4_0.gguf"))
        val msg = SdModelRequirements.enrichInitError("failed", "dreamshaper")
        assertTrue(msg.contains("CPU") && msg.contains("NPU"))
    }
}
