package com.shounak.localmeshai.security

import com.shounak.localmeshai.models.ArtifactRole
import com.shounak.localmeshai.models.DownloadArtifactSpec
import com.shounak.localmeshai.models.ModelDownloadSpec
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelSecurityPrecheckTest {
    private fun model(
        fileName: String = "model.gguf",
        url: String? = null,
        spec: ModelDownloadSpec? = null,
    ) = ModelInfo(
        id = "test",
        name = "test",
        size = "1 GB",
        status = ModelStatus.NotDownloaded,
        type = ModelType.Text,
        fileName = fileName,
        description = "",
        backend = "",
        deviceTarget = "",
        url = url,
        downloadSpec = spec,
    )

    private fun spec(vararg artifacts: DownloadArtifactSpec) = ModelDownloadSpec(
        modelId = "test",
        artifacts = artifacts.toList(),
    )

    @Test
    fun buildScanInputMapsEverySpecArtifactAndSelectsAll() {
        val spec = spec(
            DownloadArtifactSpec(
                downloadUrl = "https://huggingface.co/o/r/resolve/main/a.gguf",
                fileName = "a.gguf",
                expectedSizeBytes = 100L,
                expectedSha256 = "aa",
            ),
            DownloadArtifactSpec(
                downloadUrl = "https://huggingface.co/o/r/resolve/main/tokenizer.json",
                fileName = "tokenizer.json",
                expectedSizeBytes = 5L,
                expectedSha256 = null,
            ),
        )

        val input = ModelSecurityPrecheck.buildScanInput(model(spec = spec), null)

        assertEquals(
            listOf(ScanFile("a.gguf", 100L, "aa"), ScanFile("tokenizer.json", 5L, null)),
            input.repoFiles,
        )
        assertEquals(setOf("a.gguf", "tokenizer.json"), input.selectedPaths)
        assertNull(input.gguf)
    }

    @Test
    fun buildScanInputForDirectModelUsesFileName() {
        val input = ModelSecurityPrecheck.buildScanInput(
            model(fileName = "model.gguf", url = "https://example.com/model.gguf"),
            null,
        )

        assertEquals(listOf(ScanFile("model.gguf")), input.repoFiles)
        assertEquals(setOf("model.gguf"), input.selectedPaths)
    }

    @Test
    fun ggufHeaderUrlPicksFirstMainGgufArtifactCaseInsensitively() {
        val spec = spec(
            DownloadArtifactSpec(
                downloadUrl = "https://huggingface.co/o/r/resolve/main/README.md",
                fileName = "README.md",
            ),
            DownloadArtifactSpec(
                downloadUrl = "https://huggingface.co/o/r/resolve/main/Model.GGUF",
                fileName = "Model.GGUF",
                role = ArtifactRole.Main,
            ),
        )

        assertEquals(
            "https://huggingface.co/o/r/resolve/main/Model.GGUF",
            ModelSecurityPrecheck.ggufHeaderUrl(model(spec = spec)),
        )
    }

    @Test
    fun ggufHeaderUrlIsNullForLiteRtModel() {
        val spec = spec(
            DownloadArtifactSpec(
                downloadUrl = "https://huggingface.co/o/r/resolve/main/model.litertlm",
                fileName = "model.litertlm",
            ),
        )

        assertNull(ModelSecurityPrecheck.ggufHeaderUrl(model(fileName = "model.litertlm", spec = spec)))
    }

    @Test
    fun traversalArtifactMakesPrecheckInputBlock() {
        val spec = spec(
            DownloadArtifactSpec(
                downloadUrl = "https://huggingface.co/o/r/resolve/main/evil.gguf",
                fileName = "../evil.gguf",
            ),
        )

        val report = ModelSecurityScanner.scan(ModelSecurityPrecheck.buildScanInput(model(spec = spec), null))

        assertEquals(Verdict.Block, report.verdict)
    }
}
