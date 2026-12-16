package com.shounak.localmeshai.rag

import com.shounak.localmeshai.models.state.WorkspaceCitation
import com.shounak.localmeshai.rag.embedding.SemanticEmbeddingEngine
import com.shounak.localmeshai.rag.embedding.UniversalSemanticEmbeddingEngine
import com.shounak.localmeshai.rag.parsing.ContentBlockType
import com.shounak.localmeshai.rag.parsing.HeaderFooterStripper
import com.shounak.localmeshai.rag.parsing.MultimodalBlockFormatter
import com.shounak.localmeshai.rag.parsing.MultimodalContentBlock
import com.shounak.localmeshai.rag.parsing.MultimodalDocumentExtractor
import com.shounak.localmeshai.rag.parsing.PdfMultimodalParser
import com.shounak.localmeshai.rag.parsing.StructuredContentAnalyzer
import com.shounak.localmeshai.rag.store.InMemoryRagVectorStore
import com.shounak.localmeshai.rag.store.RagChunkRecord
import com.shounak.localmeshai.rag.workspace.PersistentWorkspaceManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

class MultimodalRagPipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakePotionEngine : SemanticEmbeddingEngine {
        override val algorithmId: String = "potion-base-2M"
        override val dimension: Int = 64
        private val delegate = UniversalSemanticEmbeddingEngine("potion-base-2M", 64)
        override suspend fun embed(text: String): FloatArray = delegate.embed(text)
        override suspend fun embedBatch(texts: List<String>): List<FloatArray> = delegate.embedBatch(texts)
    }

    @Test
    fun headerFooterStripperRemovesRepeatingBoilerplateAcrossPages() {
        val pages = listOf(
            "ACME Confidential Telemetry\n1. Executive Summary\nBattery drain dropped by 18%.\nPage 1 of 3",
            "ACME Confidential Telemetry\n2. Thermal Profile\nPeak junction temperature stayed at 64C.\nPage 2 of 3",
            "ACME Confidential Telemetry\n3. Conclusion\nRecommended deployment config approved.\nPage 3 of 3"
        )
        val cleaned = HeaderFooterStripper.strip(pages)
        assertEquals(3, cleaned.size)
        cleaned.forEach { pageText ->
            assertFalse("Header leaked: $pageText", pageText.contains("ACME Confidential Telemetry"))
            assertFalse("Footer leaked: $pageText", pageText.contains("of 3"))
        }
        assertTrue(cleaned[0].contains("Battery drain dropped by 18%"))
        assertTrue(cleaned[1].contains("Peak junction temperature stayed at 64C"))
        assertTrue(cleaned[2].contains("Recommended deployment config approved"))
    }

    @Test
    fun structuredMarkdownExtractionProducesTypedBlocksWithSectionHeadingsAndLocalImages() {
        val docRoot = tempFolder.newFolder("md_src")
        val mediaOut = tempFolder.newFolder("md_media")
        val localImg = File(docRoot, "latency_chart.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val markdown = """
            # 2. Inference Latency

            Quantization reduces prefill memory footprint across edge GPUs.

            Table 1: Prefill latency comparison
            | Backend | TimeMs | MemoryMB |
            | --- | --- | --- |
            | Vulkan | 140 | 820 |
            | CPU | 390 | 910 |

            ![Figure 1: Quantization Latency Curve](${localImg.name})

            The speedup scales linearly with batch width:

            $$
            T_{\text{speedup}} = \frac{L_{\text{cpu}}}{L_{\text{gpu}}}
            $$
        """.trimIndent()

        val result = MultimodalDocumentExtractor.extractStructuredText(
            rawText = markdown,
            fileName = "architecture.md",
            baseDir = docRoot,
            mediaOutputDir = mediaOut
        )

        val types = result.blocks.map { it.blockType }
        assertTrue("Expected TEXT block", ContentBlockType.TEXT in types)
        assertTrue("Expected TABLE block", ContentBlockType.TABLE in types)
        assertTrue("Expected IMAGE block", ContentBlockType.IMAGE in types)
        assertTrue("Expected EQUATION block", ContentBlockType.EQUATION in types)

        val table = result.blocks.filterIsInstance<MultimodalContentBlock.TableBlock>().single()
        assertEquals("2. Inference Latency", table.sectionHeading)
        assertTrue(table.caption.orEmpty().contains("Table 1"))
        assertTrue(table.markdownTable.contains("Vulkan"))

        val image = result.blocks.filterIsInstance<MultimodalContentBlock.ImageBlock>().single()
        assertEquals("2. Inference Latency", image.sectionHeading)
        assertEquals("Figure 1: Quantization Latency Curve", image.caption)
        assertTrue(File(image.localImgPath).isFile)
        assertEquals(mediaOut.canonicalPath, File(image.localImgPath).parentFile?.canonicalPath)

        val equation = result.blocks.filterIsInstance<MultimodalContentBlock.EquationBlock>().single()
        assertEquals("2. Inference Latency", equation.sectionHeading)
        assertTrue(equation.latex.contains("T_{\\text{speedup}}"))
    }

    @Test
    fun pdfParserExtractsPagesWithoutRunningHeadersAndPreservesEquationsAndTables() {
        val rawPages = listOf(
            listOf(
                "SOLUS INTERNAL SPEC",
                "1. Memory Scaling",
                "Small mobile weights fit inside 4 GB LPDDR5.",
                "M_total = W_q4 + KV_cache   (1)",
                "Page 1 of 2"
            ).joinToString("\n"),
            listOf(
                "SOLUS INTERNAL SPEC",
                "2. Throughput Numbers",
                "Device          PrefillToks    DecodeToks",
                "Snapdragon8     420            38",
                "Dimensity9300   395            34",
                "Page 2 of 2"
            ).joinToString("\n")
        )

        val blocks = PdfMultimodalParser().parsePageTexts(rawPages)
        val joined = blocks.joinToString("\n") { MultimodalBlockFormatter.toIndexedText(it) }
        assertFalse("Header leaked: $joined", joined.contains("SOLUS INTERNAL SPEC"))
        assertFalse("Footer leaked: $joined", joined.contains("Page 1 of 2"))
        assertFalse("Footer leaked: $joined", joined.contains("Page 2 of 2"))
        assertTrue(blocks.any { it is MultimodalContentBlock.EquationBlock && it.sectionHeading == "1. Memory Scaling" })
        assertTrue(blocks.any { it is MultimodalContentBlock.TableBlock && it.markdownTable.contains("Snapdragon8") })
    }

    @Test
    fun modalityBoostAndSectionHeadingContextRankVisualAndTabularChunksAbovePlainText() = runBlocking {
        val wsDir = tempFolder.newFolder("ws_modality")
        val engine = FakePotionEngine()
        val manager = PersistentWorkspaceManager(
            context = null,
            workspacesDir = wsDir,
            engineProvider = { engine }
        )
        val ws = manager.createWorkspace("Multimodal Bench", "PDF benchmarks")

        val figDir = manager.documentMediaDir(ws.id, "doc_paper").apply { mkdirs() }
        val figFile = File(figDir, "page_2_fig_1.jpg").apply { writeBytes(byteArrayOf(9, 8, 7)) }

        val blocks = listOf(
            MultimodalContentBlock.TextBlock(
                text = "NPU quantization throughput remained steady across thermal runs in prose notes.",
                pageIdx = 0,
                sectionHeading = "3. Benchmark Evaluation"
            ),
            MultimodalContentBlock.ImageBlock(
                localImgPath = figFile.absolutePath,
                caption = "NPU quantization throughput thermal curve",
                surroundingText = "NPU quantization throughput visual plot",
                pageIdx = 1,
                sectionHeading = "3. Benchmark Evaluation"
            ),
            MultimodalContentBlock.TableBlock(
                markdownTable = "| Mode | NPU Quantization Throughput |\n| --- | --- |\n| INT4 | 44 tokens |\n",
                caption = "NPU quantization throughput summary",
                pageIdx = 1,
                sectionHeading = "3. Benchmark Evaluation"
            )
        )

        val ingestResult = manager.ingestMultimodalBlocks(ws.id, "paper.pdf", blocks, documentId = "doc_paper")
        assertTrue(ingestResult.isSuccess)
        assertEquals(3, ingestResult.getOrNull())

        val visualQuery = manager.queryWorkspaces(
            workspaceIds = listOf(ws.id),
            query = "figure showing NPU quantization throughput",
            topK = 3,
            minScore = 0.05f
        )
        assertTrue("Expected visual citations: $visualQuery", visualQuery.citations.isNotEmpty())
        assertEquals(
            "Expected image top rank but got ${visualQuery.citations.map { it.blockType to it.hybridScore }}",
            "image",
            visualQuery.citations.first().blockType
        )
        assertEquals("3. Benchmark Evaluation", visualQuery.citations.first().sectionHeading)
        assertEquals(1, visualQuery.citations.first().pageIdx)
        assertEquals(figFile.absolutePath, visualQuery.citations.first().mediaPath)

        val tableQuery = manager.queryWorkspaces(
            workspaceIds = listOf(ws.id),
            query = "table showing NPU quantization throughput",
            topK = 3,
            minScore = 0.05f
        )
        assertEquals(
            "Expected table top rank but got ${tableQuery.citations.map { it.blockType to it.hybridScore }}",
            "table",
            tableQuery.citations.first().blockType
        )

        // Direct ScoreRelevanceBatch modality ranking check
        ScoreRelevanceBatch(
            arrayOf(
                "Q4 battery consumption rose slowly.",
                "[Page 3, Figure] Q4 battery consumption curve",
                "| Quarter | Battery Consumption |\n| Q4 | 12% |"
            ),
            arrayOf("text", "image", "table")
        ).use { batch ->
            val figRanked = batch.rank("chart for Q4 battery consumption", 0.0)
            assertEquals(1, figRanked[0])
            val tblRanked = batch.rank("table for Q4 battery consumption", 0.0)
            assertEquals(2, tblRanked[0])
        }
    }

    @Test
    fun vlmQueryRouterAttachesTopTwoFiguresOnVisionModelAndFallsBackCleanlyOnTextOnlyModel() {
        val fig1 = tempFolder.newFile("fig1.jpg").apply { writeBytes(byteArrayOf(1, 2)) }
        val fig2 = tempFolder.newFile("fig2.jpg").apply { writeBytes(byteArrayOf(3, 4)) }
        val fig3 = tempFolder.newFile("fig3.jpg").apply { writeBytes(byteArrayOf(5, 6)) }

        val citations = listOf(
            WorkspaceCitation("ws1", "Spec", "d1", "doc.pdf", 0, "[Page 1, Figure] Caption: Architecture", 0.8f, 0.7f, 0.85f, "Intro", "image", 0, fig1.absolutePath),
            WorkspaceCitation("ws1", "Spec", "d1", "doc.pdf", 1, "[Page 2, Figure] Caption: Latency", 0.7f, 0.7f, 0.78f, "Results", "image", 1, fig2.absolutePath),
            WorkspaceCitation("ws1", "Spec", "d1", "doc.pdf", 2, "[Page 4, Figure] Caption: Power", 0.6f, 0.6f, 0.65f, "Power", "image", 3, fig3.absolutePath)
        )

        val basePrompt = "=== WORKSPACE KNOWLEDGE BASE CONTEXT ===\n[Page 1, Figure] Caption: Architecture\n=== END ==="

        // 1. Vision model + enabled: attaches top 2 figures and visual inspection hint
        val vlmRouted = VlmRagQueryRouter.route(
            prompt = basePrompt,
            workspaceCitations = citations,
            modelSupportsVision = true,
            enableVlmEnhancedRag = true
        )
        assertTrue(vlmRouted.usedVisualAttachments)
        assertEquals(listOf(fig1.absolutePath, fig2.absolutePath), vlmRouted.attachedFigureFiles.map { it.absolutePath })
        assertTrue(vlmRouted.effectivePrompt.contains("Visual RAG Inspection"))

        // 2. Text-only model: attaches zero images, preserves caption + [Page 1, Figure] context
        val textRouted = VlmRagQueryRouter.route(
            prompt = basePrompt,
            workspaceCitations = citations,
            modelSupportsVision = false,
            enableVlmEnhancedRag = true
        )
        assertFalse(textRouted.usedVisualAttachments)
        assertTrue(textRouted.attachedFigureFiles.isEmpty())
        assertEquals(basePrompt, textRouted.effectivePrompt)

        // 3. Vision model + user toggled off VLM-enhanced RAG: attaches zero images
        val disabledRouted = VlmRagQueryRouter.route(
            prompt = basePrompt,
            workspaceCitations = citations,
            modelSupportsVision = true,
            enableVlmEnhancedRag = false
        )
        assertFalse(disabledRouted.usedVisualAttachments)
        assertTrue(disabledRouted.attachedFigureFiles.isEmpty())
    }

    @Test
    fun cascadingDeleteByDocIdRemovesVectorsChunksAndMediaWithoutTouchingSiblings() = runBlocking {
        val wsDir = tempFolder.newFolder("ws_cascade")
        val engine = FakePotionEngine()
        val manager = PersistentWorkspaceManager(
            context = null,
            workspacesDir = wsDir,
            engineProvider = { engine }
        )
        val ws = manager.createWorkspace("Cascading Test", "")

        val docAMedia = manager.documentMediaDir(ws.id, "docA").apply { mkdirs() }
        val imgA = File(docAMedia, "page_1_fig_1.jpg").apply { writeBytes(byteArrayOf(11, 22, 33)) }
        val docBMedia = manager.documentMediaDir(ws.id, "docB").apply { mkdirs() }
        val imgB = File(docBMedia, "page_1_fig_1.jpg").apply { writeBytes(byteArrayOf(44, 55, 66)) }

        val alphaIngest = manager.ingestMultimodalBlocks(
            workspaceId = ws.id,
            documentName = "alpha.pdf",
            blocks = listOf(
                MultimodalContentBlock.ImageBlock(imgA.absolutePath, "Figure A", "Alpha chart context", 0, "Alpha"),
                MultimodalContentBlock.TextBlock("Alpha paragraph details.", 0, "Alpha")
            ),
            documentId = "docA"
        ).getOrThrow()
        assertTrue(alphaIngest > 0)

        val betaIngest = manager.ingestMultimodalBlocks(
            workspaceId = ws.id,
            documentName = "beta.pdf",
            blocks = listOf(
                MultimodalContentBlock.ImageBlock(imgB.absolutePath, "Figure B", "Beta diagram context", 0, "Beta"),
                MultimodalContentBlock.TextBlock("Beta paragraph details.", 0, "Beta")
            ),
            documentId = "docB"
        ).getOrThrow()
        assertTrue(betaIngest > 0)

        assertEquals(2, manager.listWorkspaceDocuments(ws.id).size)
        assertTrue(imgA.isFile && imgB.isFile)

        val deleted = manager.deleteByDocId(ws.id, "docA")
        assertTrue(deleted)

        val remainingDocs = manager.listWorkspaceDocuments(ws.id)
        assertEquals(1, remainingDocs.size)
        assertEquals("docB", remainingDocs.single().documentId)
        assertFalse("docA media directory should be removed", docAMedia.exists())
        assertTrue("docB media file must remain intact", imgB.isFile)

        // Confirm RagManager.deleteByDocId also cascades vectors without touching sibling documents
        val ragStore = InMemoryRagVectorStore(storageDir = tempFolder.newFolder("rag_store"), expectedDimension = engine.dimension)
        val ragManager = RagManager(context = null, embeddingEngine = engine, vectorStore = ragStore)
        assertTrue(ragManager.ingestText("first.md", "# Section A\nFirst document body", targetDocumentId = "r1").success)
        assertTrue(ragManager.ingestText("second.md", "# Section B\nSecond document body", targetDocumentId = "r2").success)
        assertEquals(2, ragManager.indexedDocuments.size)
        assertTrue(ragManager.deleteByDocId("r1").success)
        assertEquals(listOf("r2"), ragManager.indexedDocuments.map { it.documentId })
    }
}
