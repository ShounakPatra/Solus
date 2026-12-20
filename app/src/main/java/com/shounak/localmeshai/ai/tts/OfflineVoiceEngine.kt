package com.shounak.localmeshai.ai.tts

import java.io.File

/** An installed offline read-aloud voice other than TinyVoca (Piper or MMS-TTS). */
interface OfflineVoiceEngine {
    val voiceDir: File
    val isLoaded: Boolean

    /**
     * True when [synthesize] applies the speed itself. When false the player changes playback
     * speed instead (pitch kept), as MMS ONNX exports have no length-scale input.
     */
    val appliesSpeed: Boolean

    suspend fun synthesize(text: String, speed: Float = 1f, speakerId: Int = 0): PiperAudio

    suspend fun unload()

    companion object {
        /** Picks the engine from the files in [voiceDir]. */
        fun forDirectory(voiceDir: File): OfflineVoiceEngine =
            if (MmsTtsVoices.isMmsDirectory(voiceDir)) MmsTtsEngine(voiceDir) else PiperTtsEngine(voiceDir)

        /** Size of the voice's ONNX model, for the free-RAM guard. */
        fun modelBytes(voiceDir: File): Long =
            voiceDir.listFiles { f -> f.isFile && f.name.endsWith(".onnx") }?.maxOfOrNull { it.length() } ?: 0L
    }
}
