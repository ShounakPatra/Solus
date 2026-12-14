// Copyright 2026 Daisuke Majima. All Rights Reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
// =============================================================================

package com.shounak.localmeshai.ai.image.bonsai

import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Sequential three-stage LiteRT CompiledModel execution pipeline for Bonsai Image 4B
 * (text encoder -> DiT Euler loop -> VAE decoder), releasing each graph before opening
 * the next so peak memory stays within 8 GB+ Android phones.
 */
class BonsaiPipeline(private val modelsDir: File, private val meta: JSONObject) {

    class MissingModels(val files: List<String>) : Exception("Missing Bonsai model files: ${files.joinToString()}")
    class Cancelled : Exception("Image generation cancelled.")

    private val textencFile = meta.getJSONObject("files").getString("textenc")
    private val bnScale = meta.getJSONArray("latent_bn_scale").let { a ->
        FloatArray(a.length()) { a.getDouble(it).toFloat() }
    }
    private val bnShift = meta.getJSONArray("latent_bn_shift").let { a ->
        FloatArray(a.length()) { a.getDouble(it).toFloat() }
    }

    @Volatile var cancelled = false

    companion object {
        val DEFAULT_THREADS = Runtime.getRuntime().availableProcessors().coerceIn(4, 6)

        fun sizes(meta: JSONObject): List<Int> {
            val out = mutableListOf(512)
            meta.optJSONObject("variants")?.keys()?.forEach { k -> k.toIntOrNull()?.let { out.add(it) } }
            return out.distinct().sorted()
        }

        fun graphFiles(meta: JSONObject, size: Int): Pair<String, String> {
            val entry = if (size == 512) meta.getJSONObject("files")
            else meta.optJSONObject("variants")?.optJSONObject(size.toString())
                ?: throw IllegalArgumentException("No ${size}x$size graphs in pipeline_meta.json")
            return entry.getString("dit") to entry.getString("vae")
        }

        fun resolveModel(name: String, dir: File): File? =
            listOf(name, name.replace(".tflite", "_fixed.tflite"))
                .map { File(dir, it) }.firstOrNull { it.exists() && it.isFile && it.length() > 0L }

        fun missingFilesForSize(modelsDir: File, meta: JSONObject, size: Int): List<String> {
            val textenc = meta.getJSONObject("files").getString("textenc")
            val (dit, vae) = graphFiles(meta, size)
            return listOf(textenc, dit, vae).filter { resolveModel(it, modelsDir) == null }
        }

        fun missingFiles(modelsDir: File, meta: JSONObject): List<String> {
            val names = listOf(meta.getJSONObject("files").getString("textenc")) +
                sizes(meta).flatMap { graphFiles(meta, it).toList() }
            return names.distinct().filter { resolveModel(it, modelsDir) == null }
        }

        fun readySizes(modelsDir: File, meta: JSONObject): List<Int> {
            val missing = missingFiles(modelsDir, meta).toSet()
            if (meta.getJSONObject("files").getString("textenc") in missing) return emptyList()
            return sizes(meta).filter { s -> graphFiles(meta, s).toList().none { it in missing } }
        }

        private fun msSince(t0: Long) = (System.nanoTime() - t0) / 1e6
    }

    class Timings {
        var tokenizeMs = 0.0
        var textencLoadMs = 0.0
        var textencRunMs = 0.0
        var textencCloseMs = 0.0
        var noiseMs = 0.0
        var ditLoadMs = 0.0
        val stepMs = mutableListOf<Double>()
        var ditCloseMs = 0.0
        var unpatchifyMs = 0.0
        var vaeLoadMs = 0.0
        var vaeRunMs = 0.0
        var vaeCloseMs = 0.0
        var rgbMs = 0.0

        val ditStepsTotalMs: Double get() = stepMs.sum()
        val totalMs: Double
            get() = tokenizeMs + textencLoadMs + textencRunMs + textencCloseMs +
                noiseMs + ditLoadMs + ditStepsTotalMs + ditCloseMs +
                unpatchifyMs + vaeLoadMs + vaeRunMs + vaeCloseMs + rgbMs

        fun formatSummary(): String = buildString {
            append(String.format(Locale.US, "TE %.1fs", (textencLoadMs + textencRunMs) / 1000.0))
            if (stepMs.isNotEmpty()) {
                val avgStep = ditStepsTotalMs / stepMs.size / 1000.0
                append(String.format(Locale.US, " • DiT %d×%.1fs", stepMs.size, avgStep))
            }
            append(String.format(Locale.US, " • VAE %.1fs", (vaeLoadMs + vaeRunMs) / 1000.0))
        }
    }

    sealed class Progress {
        object TextEncoder : Progress()
        class TextEncoderDone(val loadMs: Double, val runMs: Double) : Progress()
        class DitLoaded(val loadMs: Double) : Progress()
        class Step(val k: Int, val steps: Int) : Progress()
        class StepDone(val k: Int, val steps: Int, val ms: Double) : Progress()
        object Decode : Progress()
        class DecodeDone(val loadMs: Double, val runMs: Double) : Progress()
    }

    class Result(
        val rgb: ByteArray,
        val size: Int,
        val sigmas: FloatArray,
        val attentionTokens: Int,
        val openedFiles: List<String>,
        val timings: Timings
    )

    private class Graph(file: File, threads: Int, argCount: Int) : AutoCloseable {
        private val model: CompiledModel
        private val inputs: Map<String, TensorBuffer>
        private val inBytes: IntArray
        private val outputs: Map<String, TensorBuffer>
        private val outBytes: Int
        val loadMs: Double

        init {
            val t = System.nanoTime()
            model = CompiledModel.create(
                file.path,
                CompiledModel.Options(Accelerator.CPU).apply {
                    cpuOptions = CompiledModel.CpuOptions(threads, null, null)
                }
            )
            val created = ArrayList<TensorBuffer>()
            try {
                inputs = (0 until argCount).associate { k ->
                    val name = "args_$k"
                    name to model.createInputBuffer(inputName = name, signature = SIGNATURE).also { created.add(it) }
                }
                inBytes = IntArray(argCount) { k ->
                    model.getInputBufferRequirements(inputName = "args_$k", signature = SIGNATURE).bufferSize
                }
                outputs = mapOf(
                    OUTPUT to model.createOutputBuffer(outputName = OUTPUT, signature = SIGNATURE).also { created.add(it) }
                )
                outBytes = model.getOutputBufferRequirements(outputName = OUTPUT, signature = SIGNATURE).bufferSize
            } catch (e: Exception) {
                created.forEach { it.close() }
                model.close()
                throw e
            }
            loadMs = msSince(t)
        }

        fun run(args: List<Any>, outCount: Int): FloatArray {
            require(args.size == inputs.size) { "inputCount ${args.size} != ${inputs.size}" }
            require(outBytes == outCount * 4) { "byteSize output_0: graph $outBytes != host ${outCount * 4}" }
            for ((k, a) in args.withIndex()) {
                val buf = inputs.getValue("args_$k")
                val n = when (a) {
                    is FloatArray -> a.size
                    is IntArray -> a.size
                    else -> throw IllegalArgumentException("args_$k: ${a.javaClass.simpleName}")
                }
                require(inBytes[k] == n * 4) { "byteSize args_$k: graph ${inBytes[k]} != host ${n * 4}" }
                if (a is FloatArray) buf.writeFloat(a) else buf.writeInt(a as IntArray)
            }
            model.run(inputs, outputs, signature = SIGNATURE)
            val y = outputs.getValue(OUTPUT).readFloat()
            require(y.size == outCount) { "output_0: ${y.size} floats != host $outCount" }
            return y
        }

        override fun close() {
            inputs.values.forEach { try { it.close() } catch (_: Throwable) {} }
            outputs.values.forEach { try { it.close() } catch (_: Throwable) {} }
            try { model.close() } catch (_: Throwable) {}
        }

        companion object {
            const val SIGNATURE = "serving_default"
            const val OUTPUT = "output_0"
        }
    }

    private inline fun <R> Graph.runThenClose(onClosed: (Double) -> Unit, block: (Graph) -> R): R {
        try {
            return block(this)
        } finally {
            val t = System.nanoTime()
            close()
            onClosed(msSince(t))
        }
    }

    private fun checkCancel() {
        if (cancelled) throw Cancelled()
    }

    fun generate(
        tokenizer: QwenTokenizer,
        prompt: String,
        seed: Long,
        steps: Int = 4,
        size: Int = 256,
        threads: Int = DEFAULT_THREADS,
        status: (String) -> Unit = {},
        progress: (Progress) -> Unit = {}
    ): Result {
        require(steps >= 1) { "steps must be >= 1: $steps" }
        val grid = BonsaiMath.gridFor(size)
        val tokens = grid * grid
        val (ditName, vaeName) = graphFiles(meta, size)

        val names = listOf(textencFile, ditName, vaeName)
        val files = names.map { resolveModel(it, modelsDir) }
        val missing = files.indices.filter { files[it] == null }.map { names[it] }
        if (missing.isNotEmpty()) throw MissingModels(missing)

        val (textencPath, ditPath, vaePath) = files
        val tm = Timings()

        // Stage 1: Tokenize + Text Encoder
        progress(Progress.TextEncoder)
        var t = System.nanoTime()
        val enc = tokenizer.encodePrompt(prompt)
        tm.tokenizeMs = msSince(t)
        val attentionTokens = enc.mask.sum()
        status("Tokens: ${enc.promptTokenCount} / ${PromptRules.MAX_BODY_TOKENS} ($attentionTokens attended)")
        checkCancel()

        val embeds = Graph(textencPath!!, threads, 2).runThenClose({ tm.textencCloseMs = it }) { te ->
            tm.textencLoadMs = te.loadMs
            checkCancel()
            val tr = System.nanoTime()
            val e = te.run(listOf(enc.ids, enc.mask), BonsaiMath.SEQ * 7680)
            tm.textencRunMs = msSince(tr)
            e
        }
        status(String.format(Locale.US, "Text encoder %.1fs (load %.1fs)", tm.textencRunMs / 1e3, tm.textencLoadMs / 1e3))
        progress(Progress.TextEncoderDone(tm.textencLoadMs, tm.textencRunMs))
        checkCancel()

        // Stage 2: DiT Euler denoising loop
        val sigmas = BonsaiMath.sigmas(steps, tokens)
        t = System.nanoTime()
        val lat = BonsaiMath.noise(seed, tokens)
        tm.noiseMs = msSince(t)
        val imgIds = BonsaiMath.imgIds(grid)
        val txtIds = BonsaiMath.txtIds()

        Graph(ditPath!!, threads, 5).runThenClose({ tm.ditCloseMs = it }) { dit ->
            tm.ditLoadMs = dit.loadMs
            status(String.format(Locale.US, "DiT loaded %.1fs (%s)", dit.loadMs / 1e3, ditPath.name))
            progress(Progress.DitLoaded(dit.loadMs))
            for (k in 0 until steps) {
                checkCancel()
                progress(Progress.Step(k + 1, steps))
                val ts = System.nanoTime()
                val v = dit.run(
                    listOf(lat, embeds, floatArrayOf(sigmas[k]), imgIds, txtIds),
                    tokens * BonsaiMath.PACKED_CHANNELS
                )
                val ds = sigmas[k + 1] - sigmas[k]
                for (i in lat.indices) lat[i] += ds * v[i]
                val ms = msSince(ts)
                tm.stepMs.add(ms)
                status(String.format(Locale.US, "Step %d/%d (%.1fs)", k + 1, steps, ms / 1e3))
                progress(Progress.StepDone(k + 1, steps, ms))
            }
        }
        checkCancel()

        // Stage 3: Unpatchify + VAE decode
        progress(Progress.Decode)
        t = System.nanoTime()
        val z = BonsaiMath.unpatchify(lat, bnScale, bnShift, grid)
        tm.unpatchifyMs = msSince(t)
        val plane = size * size
        val rgb = ByteArray(plane * 3)
        Graph(vaePath!!, threads, 1).runThenClose({ tm.vaeCloseMs = it }) { vae ->
            tm.vaeLoadMs = vae.loadMs
            val tv = System.nanoTime()
            val y = vae.run(listOf(z), 3 * plane)
            tm.vaeRunMs = msSince(tv)
            val tr = System.nanoTime()
            for (c in 0 until 3) for (p in 0 until plane) {
                val v = ((y[c * plane + p] / 2f + 0.5f) * 255f).coerceIn(0f, 255f)
                rgb[p * 3 + c] = Math.round(v).toByte()
            }
            tm.rgbMs = msSince(tr)
        }
        status(String.format(Locale.US, "VAE decode %.1fs (load %.1fs)", tm.vaeRunMs / 1e3, tm.vaeLoadMs / 1e3))
        progress(Progress.DecodeDone(tm.vaeLoadMs, tm.vaeRunMs))

        val opened = listOf(textencPath.name, ditPath.name, vaePath.name)
        return Result(rgb, size, sigmas, attentionTokens, opened, tm)
    }
}
