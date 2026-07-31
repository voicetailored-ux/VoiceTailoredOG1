package com.voiceassist.app

import android.content.Context

/**
 * Which trained wake-word model is active. "hey_tailor" is the default.
 * Alternate names are available to any subscriber as a small
 * customization.
 *
 * Each entry is an openWakeWord-trained .onnx classifier file, paired
 * with a detection threshold (openWakeWord thresholds behave
 * differently from Porcupine's sensitivity value — typically much
 * lower, start around 0.05-0.15 and tune per model against real
 * recordings; false-positive/negative balance varies by model).
 *
 * These model files aren't as turnkey to produce as Porcupine's cloud
 * console flow was — see the README's "Setting up the wake word"
 * section for the training pipeline
 * (https://github.com/dscripka/openWakeWord).
 */
object WakeWordPrefs {
    private const val PREFS = "tailor_prefs"
    private const val KEY_KEYWORD = "wake_keyword"
    const val DEFAULT_KEYWORD = "hey_tailor"

    data class KeywordConfig(val assetFileName: String, val threshold: Float)

    // name -> asset filename + detection threshold. Add more entries
    // here as you train additional .onnx wake-word models.
    val AVAILABLE_KEYWORDS = mapOf(
        "hey_tailor" to KeywordConfig("hey_tailor.onnx", threshold = 0.1f),
        "hey_buddy" to KeywordConfig("hey_buddy.onnx", threshold = 0.1f),
        "hey_assistant" to KeywordConfig("hey_assistant.onnx", threshold = 0.1f)
    )

    fun getSelected(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_KEYWORD, DEFAULT_KEYWORD) ?: DEFAULT_KEYWORD

    fun setSelected(context: Context, keyword: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_KEYWORD, keyword).apply()
    }

    fun configFor(context: Context): KeywordConfig =
        AVAILABLE_KEYWORDS[getSelected(context)] ?: AVAILABLE_KEYWORDS[DEFAULT_KEYWORD]!!
}
