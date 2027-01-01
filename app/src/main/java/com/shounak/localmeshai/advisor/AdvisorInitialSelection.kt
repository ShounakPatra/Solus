package com.shounak.localmeshai.advisor

import android.content.Context

/**
 * The use case and style the Model Advisor card opens with. A starter profile writes it; the card reads it once when
 * it first appears, and the user can still change both. Empty values mean "no preference".
 */
object AdvisorInitialSelection {
    const val PREFS = "model_advisor_prefs"
    private const val KEY_USE_CASE = "initial_use_case"
    private const val KEY_STYLE = "initial_style"

    fun write(context: Context, useCase: String, style: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_USE_CASE, useCase).putString(KEY_STYLE, style).apply()
    }

    /** The stored use case if it is a valid [UseCase], else null. */
    fun readUseCase(context: Context): String? {
        val value = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_USE_CASE, null)
        return value?.takeIf { name -> UseCase.entries.any { it.name == name } }
    }

    /** The stored style if it is a valid [ModelStyle], else null. */
    fun readStyle(context: Context): String? {
        val value = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STYLE, null)
        return value?.takeIf { name -> ModelStyle.entries.any { it.name == name } }
    }
}
