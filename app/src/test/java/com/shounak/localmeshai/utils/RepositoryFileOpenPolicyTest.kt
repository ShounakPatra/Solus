package com.shounak.localmeshai.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryFileOpenPolicyTest {
    @Test
    fun modelWeightsAndProjectorsCannotBeOpened() {
        listOf(
            "Qwen3.5-4B-mmproj-Q8_0.gguf", "model.safetensors", "unet.onnx", "weights.onnx_data",
            "model.tflite", "gemma.litertlm", "pytorch_model.bin", "model.gguf.part1", "mmproj-F16"
        ).forEach { assertFalse(it, RepositoryFileOpenPolicy.canOpen(it)) }
    }

    @Test
    fun readableFilesKeepOpen() {
        listOf("README.md", "notes.txt", "config.json", "tokenizer_config.json", "chat_template.jinja", "generation_config.yaml")
            .forEach { assertTrue(it, RepositoryFileOpenPolicy.canOpen(it)) }
    }
}
