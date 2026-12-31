package com.shounak.localmeshai.utils

import com.shounak.localmeshai.models.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ModelImportPreflightTest {
    @Test fun unsupportedOnnxMetadataIsRejectedWithoutRequestingTheGraph() = runBlocking {
        val server = MockWebServer()
        val paths = java.util.Collections.synchronizedList(mutableListOf<String>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                paths.add(path)
                return when (path) {
                    "/config.json" -> MockResponse().setBody("""{"model_type":"bert","architectures":["BertModel"]}""")
                    "/model.onnx" -> MockResponse().setResponseCode(503)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val spec = ModelDownloadSpec("unsupported-bert", artifacts = listOf(
                DownloadArtifactSpec(server.url("/model.onnx").toString(), "model.onnx"),
                DownloadArtifactSpec(server.url("/config.json").toString(), "config.json")
            ), format = ModelFormat.Onnx)
            try {
                ModelImportPreflight.check(spec, null)
                fail("Unsupported BERT must not be admitted as a supported pipeline")
            } catch (failure: IllegalArgumentException) {
                val msg = failure.message.orEmpty()
                assertTrue(msg, msg.contains("Unsupported model architecture") && msg.contains("bert"))
            }
            assertTrue(paths.contains("/config.json"))
            assertFalse("Do not probe graph bytes for an already unsupported architecture", paths.contains("/model.onnx"))
        } finally { server.shutdown() }
    }

    private fun weights(): ByteArray {
        val header = """{"w":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""".toByteArray()
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(header.size.toLong()).array() + header + ByteArray(4)
    }
    private fun check(format: ModelFormat, model: ByteArray, files: Map<String, String> = emptyMap(),
        expectedError: String? = null, optionalCompanions: Boolean = false, denyHead: Boolean = false) = runBlocking {
        val server = MockWebServer()
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests.add(request) }
                val path = request.requestUrl!!.encodedPath.removePrefix("/")
                if (path == "model.${when(format) { ModelFormat.Safetensors -> "safetensors"; ModelFormat.TensorFlowLite -> "tflite"; ModelFormat.Onnx -> "onnx"; ModelFormat.GGUF -> "gguf"; ModelFormat.LiteRtLm -> "litertlm"; else -> "task" }}") {
                    assertNotNull("Weights must only be probed using Range", request.getHeader("Range"))
                    val bounds = request.getHeader("Range")!!.removePrefix("bytes=").split("-")
                    val start = bounds[0].toInt()
                    val end = minOf(bounds[1].toInt(), model.lastIndex)
                    return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/${model.size}")
                        .setBody(Buffer().write(model.copyOfRange(start, end + 1)))
                }
                if (denyHead && request.method == "HEAD") return MockResponse().setResponseCode(405)
                return files[path]?.let { MockResponse().setBody(if (request.method == "HEAD") "" else it) }
                    ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val extension = when(format) { ModelFormat.Safetensors -> "safetensors"; ModelFormat.TensorFlowLite -> "tflite"; ModelFormat.Onnx -> "onnx"; ModelFormat.GGUF -> "gguf"; ModelFormat.LiteRtLm -> "litertlm"; else -> "task" }
            val name = "model.$extension"
            val spec = ModelDownloadSpec("test", artifacts = listOf(DownloadArtifactSpec(server.url("/$name").toString(), name)) +
                files.keys.map { DownloadArtifactSpec(server.url("/$it").toString(), it, optional = optionalCompanions) }, format = format)
            try {
                ModelImportPreflight.check(spec, null)
                if (expectedError != null) fail("Expected $expectedError")
            } catch (failure: IllegalArgumentException) {
                if (expectedError == null) throw failure
                assertTrue(failure.message, failure.message.orEmpty().contains(expectedError))
            }
            assertTrue(requests.any { it.getHeader("Range") != null })
            assertTrue(requests.filter { it.requestUrl!!.encodedPath == "/$name" }.all { it.getHeader("Range") != null })
        } finally { server.shutdown() }
    }

    @Test fun embeddedOnnxWeightsCannotHideFixedSequence() = check(ModelFormat.Onnx,
        OnnxAdmissionFixture.model(128), mapOf("config.json" to """{"model_type":"gpt2","eos_token_id":2}""", "tokenizer.json" to "{}"),
        expectedError = "padding/cache")
    @Test fun dynamicEmbeddedOnnxCanBeAdmittedUsingBoundedRanges() = check(ModelFormat.Onnx,
        OnnxAdmissionFixture.model(-1), mapOf("config.json" to """{"model_type":"gpt2","eos_token_id":2}""", "tokenizer.json" to "{}"))
    @Test fun embeddedClassifierNeedsNoConfigOrTokenizer() = check(ModelFormat.TensorFlowLite, TfliteFixture.classifier())
    @Test fun tfliteCustomKernelReportsItsRealRequirement() = check(ModelFormat.TensorFlowLite,
        TfliteFixture.text(custom = true), expectedError = "custom operators")
    @Test fun rawGenAiCacheExportReportsAdapterBeforeLookingForConfig() = check(ModelFormat.TensorFlowLite,
        TfliteFixture.cachedText(), expectedError = "external KV-cache inputs")
    @Test fun unlabelledTextTfliteExplainsPackagingInsteadOfMandatoryConfig() = check(ModelFormat.TensorFlowLite,
        TfliteFixture.text(), expectedError = "packaged .task/.litertlm")
    @Test fun supportedSafetensorsNeedsItsTokenizerBeforeWeightsDownload() = check(ModelFormat.Safetensors, weights(),
        mapOf("config.json" to """{"model_type":"llama","eos_token_id":2}"""), "tokenizer.json")
    @Test fun unsupportedArchitectureIsDetectedBeforeFetchingWeights() = check(ModelFormat.Safetensors, weights(),
        mapOf("config.json" to """{"model_type":"openelm","architectures":["OpenELMForCausalLM"]}"""), "needs its own inference adapter")
    @Test fun supportedTextBundlePasses() = check(ModelFormat.Safetensors, weights(),
        mapOf("config.json" to """{"model_type":"llama","eos_token_id":2}""", "tokenizer.json" to "{}"))
    @Test fun directServerWithoutHeadUsesBoundedGetForRequiredCompanions() = check(ModelFormat.Safetensors, weights(),
        mapOf("config.json" to """{"model_type":"llama","eos_token_id":2}""", "tokenizer.json" to "{}"),
        optionalCompanions = true, denyHead = true)
    @Test fun packagedFormatsNeedNoHuggingFaceConfig() {
        check(ModelFormat.GGUF, "GGUFtest".toByteArray())
        check(ModelFormat.LiteRtLm, "LITERTLM".toByteArray())
        check(ModelFormat.MediaPipeTask, byteArrayOf(0,0,0,0,80,75,3,4))
    }
    @Test fun renamedWebPagesAreRejected() = check(ModelFormat.LiteRtLm, "<html>not a model".toByteArray(), expectedError = "not a LiteRtLm")

    @Test fun singleGraphMiniT2iOnnxBypassesConfigJsonRequirement() = runBlocking {
        fun num(v: Int): ByteArray {
            var x = v
            return java.io.ByteArrayOutputStream().apply {
                do { val b = x and 127; x = x ushr 7; write(b or if (x > 0) 128 else 0) } while (x > 0)
            }.toByteArray()
        }
        fun fld(id: Int, bytes: ByteArray) = num(id * 8 + 2) + num(bytes.size) + bytes
        fun scl(id: Int, value: Int) = num(id * 8) + num(value)
        fun tensorInfo(name: String, elemType: Int, dims: List<Int>): ByteArray {
            val shape = dims.fold(ByteArray(0)) { acc, d -> acc + fld(1, scl(1, d)) }
            return fld(1, name.toByteArray()) + fld(2, fld(1, scl(1, elemType) + fld(2, shape)))
        }
        val graph = java.io.ByteArrayOutputStream().apply {
            write(fld(11, tensorInfo("input_ids", 7, listOf(1, 256))))
            write(fld(11, tensorInfo("attention_mask", 7, listOf(1, 256))))
            write(fld(11, tensorInfo("noise", 1, listOf(1, 3, 512, 512))))
            write(fld(12, tensorInfo("image", 1, listOf(1, 3, 512, 512))))
        }.toByteArray()
        val onnxBytes = scl(1, 9) + fld(7, graph)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.removePrefix("/")
                if (path == "minit2i.onnx") {
                    val range = request.getHeader("Range") ?: return MockResponse().setResponseCode(200).setBody(Buffer().write(onnxBytes))
                    val bounds = range.removePrefix("bytes=").split("-")
                    val start = bounds[0].toInt()
                    val end = minOf(bounds[1].toInt(), onnxBytes.lastIndex)
                    return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/${onnxBytes.size}")
                        .setBody(Buffer().write(onnxBytes.copyOfRange(start, end + 1)))
                }
                if (path == "vocab.json") {
                    return MockResponse().setBody(if (request.method == "HEAD") "" else """[["<pad>",0.0]]""")
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val spec = ModelDownloadSpec(
                modelId = com.shounak.localmeshai.ai.image.OnnxT2iCatalog.MINIT2I_MODEL_ID,
                artifacts = listOf(
                    DownloadArtifactSpec(server.url("/minit2i.onnx").toString(), "minit2i.onnx"),
                    DownloadArtifactSpec(server.url("/vocab.json").toString(), "vocab.json")
                ),
                format = ModelFormat.Onnx
            )
            ModelImportPreflight.check(spec, null)
        } finally {
            server.shutdown()
        }
    }
}
