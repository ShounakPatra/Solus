package com.shounak.localmeshai.ai.tts

import org.json.JSONObject

/** The parts of a Piper voice `.onnx.json` file that inference needs. */
class PiperVoiceConfig(
    val sampleRate: Int,
    val espeakVoice: String,
    val phonemeType: String,
    val noiseScale: Float,
    val lengthScale: Float,
    val noiseW: Float,
    val numSpeakers: Int,
    /** Single phoneme symbol to its id list, exactly as written in the file. */
    val phonemeIdMap: Map<String, LongArray>,
    /** Speaker name to speaker id for multi-speaker voices (`speaker_id_map`); empty otherwise. */
    val speakerIdMap: Map<String, Int> = emptyMap()
) {
    companion object {
        /** Parses a Piper voice config. Throws [IllegalArgumentException] when required fields are missing. */
        fun parse(json: String): PiperVoiceConfig {
            val root = try {
                JSONObject(json)
            } catch (e: Exception) {
                throw IllegalArgumentException("Not a valid Piper voice config (JSON parse failed).", e)
            }
            val audio = root.optJSONObject("audio")
                ?: throw IllegalArgumentException("Piper voice config has no \"audio\" section.")
            val sampleRate = audio.optInt("sample_rate", 0)
            require(sampleRate in 8_000..96_000) { "Piper voice config has an unsupported sample rate: $sampleRate" }

            val idMapJson = root.optJSONObject("phoneme_id_map")
                ?: throw IllegalArgumentException("Piper voice config has no \"phoneme_id_map\".")
            val idMap = LinkedHashMap<String, LongArray>(idMapJson.length())
            val keys = idMapJson.keys()
            while (keys.hasNext()) {
                val symbol = keys.next()
                val ids = idMapJson.optJSONArray(symbol) ?: continue
                idMap[symbol] = LongArray(ids.length()) { index -> ids.optLong(index) }
            }
            require(idMap.isNotEmpty()) { "Piper voice config has an empty phoneme_id_map." }

            val speakerJson = root.optJSONObject("speaker_id_map")
            val speakers = LinkedHashMap<String, Int>()
            if (speakerJson != null) {
                val names = speakerJson.keys()
                while (names.hasNext()) {
                    val name = names.next()
                    speakers[name] = speakerJson.optInt(name, speakers.size)
                }
            }

            val espeak = root.optJSONObject("espeak")
            val inference = root.optJSONObject("inference")
            return PiperVoiceConfig(
                sampleRate = sampleRate,
                espeakVoice = espeak?.optString("voice", "").orEmpty(),
                phonemeType = root.optString("phoneme_type", "espeak"),
                noiseScale = inference?.optDouble("noise_scale", 0.667)?.toFloat() ?: 0.667f,
                lengthScale = inference?.optDouble("length_scale", 1.0)?.toFloat() ?: 1f,
                noiseW = inference?.optDouble("noise_w", 0.8)?.toFloat() ?: 0.8f,
                numSpeakers = root.optInt("num_speakers", 1),
                phonemeIdMap = idMap,
                speakerIdMap = speakers
            )
        }
    }
}

/**
 * Encodes an IPA string into Piper phoneme ids using the voice's `phoneme_id_map`.
 *
 * Layout: BOS (`^`), then for every phoneme symbol its ids followed by the pad id (`_`), then EOS (`$`).
 * Symbols that are not in the map are skipped, together with their pad.
 */
object PiperPhonemeEncoder {
    const val PAD = "_"
    const val BOS = "^"
    const val EOS = "$"

    fun encode(phonemes: String, idMap: Map<String, LongArray>): LongArray {
        val ids = ArrayList<Long>(phonemes.length * 2 + 2)
        idMap[BOS]?.let { bos -> bos.forEach { ids.add(it) } }
        val pad = idMap[PAD]
        var index = 0
        while (index < phonemes.length) {
            val codePoint = phonemes.codePointAt(index)
            index += Character.charCount(codePoint)
            val symbol = String(Character.toChars(codePoint))
            val mapped = idMap[symbol] ?: continue
            mapped.forEach { ids.add(it) }
            pad?.forEach { ids.add(it) }
        }
        idMap[EOS]?.let { eos -> eos.forEach { ids.add(it) } }
        return ids.toLongArray()
    }
}
