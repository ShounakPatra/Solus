package com.shounak.localmeshai.ai.tts

/** Languages offered above the read-aloud voice menu, most used first. */
enum class ReadAloudLanguage(
    val label: String,
    /** Piper `language.family` in rhasspy/piper-voices, when Solus can phonemize it. */
    val piperFamily: String?,
    /** ISO 639-3 code used by Meta MMS-TTS repos (`mms-tts-xxx`). */
    val mmsCode: String?,
    /** Short preview sentence for "Test voice". */
    val sample: String
) {
    ENGLISH("English", null, "eng", "Hello! I am Solus, your private on-device AI assistant."),
    SPANISH("Español", "es", "spa", "Hola, soy Solus, tu asistente privado que funciona en tu teléfono."),
    PORTUGUESE("Português", null, "por", "Olá! Eu sou o Solus, o seu assistente privado no telefone."),
    FRENCH("Français", null, "fra", "Bonjour ! Je suis Solus, votre assistant privé sur votre téléphone."),
    GERMAN("Deutsch", null, "deu", "Hallo! Ich bin Solus, dein privater Assistent auf dem Telefon."),
    ITALIAN("Italiano", "it", null, "Ciao! Sono Solus, il tuo assistente privato sul telefono."),
    /** MMS voices from the Hub in any other language. */
    OTHER("Other languages", null, null, "Solus.");

    companion object {
        /** Languages shown in the menu, in this order. */
        val menu: List<ReadAloudLanguage> = listOf(ENGLISH, SPANISH, PORTUGUESE, FRENCH, GERMAN, ITALIAN, OTHER)

        fun fromFamily(family: String): ReadAloudLanguage? =
            entries.firstOrNull { it.piperFamily != null && it.piperFamily.equals(family, ignoreCase = true) }

        fun fromMmsCode(code: String): ReadAloudLanguage? =
            entries.firstOrNull { it.mmsCode != null && it.mmsCode.equals(code, ignoreCase = true) }
    }
}
