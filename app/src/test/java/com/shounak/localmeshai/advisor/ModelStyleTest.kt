package com.shounak.localmeshai.advisor

import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelStyleTest {

    private fun model(name: String, fileName: String = "model.gguf", description: String = "") = ModelInfo(
        id = name,
        name = name,
        size = "1 GB",
        status = ModelStatus.Available,
        type = ModelType.Text,
        fileName = fileName,
        description = description,
        backend = "llama.cpp GGUF",
        deviceTarget = "arm64-v8a"
    )

    @Test
    fun abliteratedInstructModelHasBothStyles() {
        val styles = ModelStyle.detect(model("Llama-3.2-3B-Instruct-abliterated"))
        assertTrue(styles.contains(ModelStyle.Abliterated))
        assertTrue(styles.contains(ModelStyle.Instruct))
    }

    @Test
    fun ptSuffixIsBase() {
        assertTrue(ModelStyle.detect(model("gemma-3-1b-pt")).contains(ModelStyle.Base))
    }

    @Test
    fun coderNameIsCoder() {
        assertTrue(ModelStyle.detect(model("Qwen2.5-Coder-1.5B")).contains(ModelStyle.Coder))
    }

    @Test
    fun plainChatModelFallsBackToInstruct() {
        assertEquals(setOf(ModelStyle.Instruct), ModelStyle.detect(model("Phi-3-mini")))
    }

    @Test
    fun distilledR1ModelIsReasoningAndDistill() {
        val styles = ModelStyle.detect(model("DeepSeek-R1-Distill-Qwen-1.5B"))
        assertTrue(styles.contains(ModelStyle.Reasoning))
        assertTrue(styles.contains(ModelStyle.Distill))
    }

    @Test
    fun descriptionIsIgnored() {
        val styles = ModelStyle.detect(model("Plain Model", description = "an abliterated instruct tune"))
        assertEquals(setOf(ModelStyle.Instruct), styles)
    }
}
