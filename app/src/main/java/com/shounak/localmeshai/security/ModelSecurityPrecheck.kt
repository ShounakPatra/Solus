package com.shounak.localmeshai.security

import com.shounak.localmeshai.models.ArtifactRole
import com.shounak.localmeshai.models.ModelInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.Locale

/**
 * Pre-download inputs for [ModelSecurityScanner]: the files Solus will actually fetch, plus an
 * optional bounded read of the GGUF header. Post-download SHA-256 is enforced by ModelDownloader.
 */
object ModelSecurityPrecheck {
    private const val HEADER_RANGE = "bytes=0-33554431"
    private const val HEADER_UNCHECKED_CODE = "HEADER_UNCHECKED"
    private const val HEADER_UNCHECKED_MESSAGE =
        "Could not read the file header before download; Solus will still validate it when loading."

    fun buildScanInput(model: ModelInfo, gguf: GgufHeaderFacts?): ScanInput {
        val artifacts = model.downloadSpec?.artifacts
        val files = if (artifacts != null) {
            artifacts.map { ScanFile(it.fileName, it.expectedSizeBytes, it.expectedSha256) }
        } else {
            listOf(ScanFile(model.fileName))
        }
        return ScanInput(
            repoFiles = files,
            selectedPaths = files.map { it.path }.toSet(),
            gguf = gguf,
        )
    }

    fun ggufHeaderUrl(model: ModelInfo): String? {
        val mainGguf = model.downloadSpec?.artifacts?.firstOrNull {
            it.role == ArtifactRole.Main && it.fileName.endsWith(".gguf", ignoreCase = true)
        }
        if (mainGguf != null) return mainGguf.downloadUrl
        if (!model.fileName.endsWith(".gguf", ignoreCase = true)) return null
        return model.url?.takeIf { it.isNotBlank() }
    }

    suspend fun run(
        model: ModelInfo,
        huggingFaceToken: String?,
        client: OkHttpClient = OkHttpClient(),
    ): SecurityReport = withContext(Dispatchers.IO) {
        val extra = mutableListOf<Finding>()
        val headerUrl = ggufHeaderUrl(model)
        val gguf = if (headerUrl == null) {
            null
        } else {
            try {
                readGgufHeader(client, headerUrl, huggingFaceToken)
            } catch (e: IOException) {
                extra += headerUncheckedFinding()
                null
            } catch (e: IllegalArgumentException) {
                extra += headerUncheckedFinding()
                null
            }
        }
        val scanned = ModelSecurityScanner.scan(buildScanInput(model, gguf))
        val all = scanned.findings + extra
        SecurityReport(verdict = verdictOf(all), findings = all, chatTemplate = scanned.chatTemplate)
    }

    /** Result used by the UI when the check itself fails unexpectedly. */
    internal fun unavailableReport(): SecurityReport =
        SecurityReport(verdict = Verdict.Review, findings = listOf(headerUncheckedFinding()))

    /**
     * Runs [ModelSecurityScanner] and bounded GGUF header inspection on a local file import
     * (`AppManaged` files or `PersistedUri` storage imports).
     */
    suspend fun runForLocalImport(
        context: android.content.Context,
        bundle: com.shounak.localmeshai.models.ModelBundle,
    ): SecurityReport = withContext(Dispatchers.IO) {
        val extra = mutableListOf<Finding>()
        val artifacts = bundle.allArtifacts
        val scanFiles = artifacts.map { ScanFile(it.displayName, it.sizeBytes) }
        val primaryGguf = artifacts.firstOrNull {
            it.role == ArtifactRole.Main && it.displayName.endsWith(".gguf", ignoreCase = true)
        }
        val gguf = if (primaryGguf == null) {
            null
        } else {
            try {
                when (val source = primaryGguf.source) {
                    is com.shounak.localmeshai.models.ArtifactSource.AppManaged -> {
                        java.io.File(source.path).inputStream().use { GgufHeaderProbe.read(it) }
                    }
                    is com.shounak.localmeshai.models.ArtifactSource.PersistedUri -> {
                        val uri = android.net.Uri.parse(source.uriString)
                        context.contentResolver.openInputStream(uri)?.use { GgufHeaderProbe.read(it) }
                            ?: throw IOException("Could not open imported file for security check")
                    }
                }
            } catch (_: IOException) {
                extra += Finding(
                    code = HEADER_UNCHECKED_CODE,
                    severity = Severity.Review,
                    message = "Could not inspect the imported GGUF header; Solus will still validate it when loading.",
                )
                null
            } catch (_: IllegalArgumentException) {
                extra += Finding(
                    code = HEADER_UNCHECKED_CODE,
                    severity = Severity.Review,
                    message = "Could not inspect the imported GGUF header; Solus will still validate it when loading.",
                )
                null
            }
        }
        val scanned = ModelSecurityScanner.scan(
            ScanInput(
                repoFiles = scanFiles,
                selectedPaths = scanFiles.map { it.path }.toSet(),
                gguf = gguf,
            )
        )
        val all = scanned.findings + extra
        SecurityReport(verdict = verdictOf(all), findings = all, chatTemplate = scanned.chatTemplate)
    }

    private fun headerUncheckedFinding(): Finding = Finding(
        code = HEADER_UNCHECKED_CODE,
        severity = Severity.Review,
        message = HEADER_UNCHECKED_MESSAGE,
    )

    private fun verdictOf(findings: List<Finding>): Verdict = when {
        findings.any { it.severity == Severity.Block } -> Verdict.Block
        findings.any { it.severity == Severity.Review } -> Verdict.Review
        else -> Verdict.Safe
    }

    private fun readGgufHeader(client: OkHttpClient, url: String, token: String?): GgufHeaderFacts {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/octet-stream")
            .header("Accept-Encoding", "identity")
            .header("Range", HEADER_RANGE)
            .header("User-Agent", "Solus/1.0 Android")
        if (!token.isNullOrBlank() && isHuggingFaceHost(url)) {
            builder.header("Authorization", "Bearer $token")
        }
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Header request failed with HTTP ${response.code}")
            }
            // A 200 means the server ignored Range; the probe stops at its byte budget anyway.
            return response.body.byteStream().use { GgufHeaderProbe.read(it) }
        }
    }

    private fun isHuggingFaceHost(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull().orEmpty().lowercase(Locale.ROOT)
        return host == "huggingface.co" || host.endsWith(".huggingface.co")
    }
}
