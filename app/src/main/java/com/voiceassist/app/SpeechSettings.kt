package com.voiceassist.app

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Lets a blind user say "speak faster" / "speak slower" and have it
 * stick, and gives Tailor a consistent voice character: measured,
 * lower-pitched, unhurried — closer to Jarvis or Alfred than a
 * default phone assistant voice.
 */
object SpeechSettings {
    private const val PREFS = "tailor_prefs"
    private const val KEY_RATE = "speech_rate"
    private const val DEFAULT_RATE = 1.0f
    private const val STEP = 0.15f
    private const val MIN_RATE = 0.5f
    private const val MAX_RATE = 2.5f

    // A slightly lower pitch than the TTS default (1.0) reads as calmer
    // and more measured — part of the "unflappable butler" character
    // rather than a chirpy assistant voice. Modest on purpose: too low
    // sounds artificial or comedic rather than dignified.
    private const val BUTLER_PITCH = 0.92f

    fun getRate(context: Context): Float =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY_RATE, DEFAULT_RATE)

    fun apply(context: Context, tts: TextToSpeech) {
        tts.setSpeechRate(getRate(context))
        tts.setPitch(BUTLER_PITCH)
        tryUseRefinedVoice(tts)
    }

    /**
     * Best-effort only: Android voice quality and available voices vary
     * a lot by device and installed TTS engine, and there's no reliable
     * cross-device API for "give me a distinguished-sounding voice."
     * This looks for a higher-quality network/local voice in the same
     * language rather than the engine's bare default, which tends to
     * sound noticeably better if one is available — but on many devices
     * the default is all there is, and that's fine; pitch/rate above do
     * most of the actual character work.
     */
    private fun tryUseRefinedVoice(tts: TextToSpeech) {
        try {
            val locale = Locale.getDefault()
            val candidate = tts.voices
                ?.filter { it.locale.language == locale.language && !it.isNetworkConnectionRequired }
                ?.maxByOrNull { it.quality }
            candidate?.let { tts.voice = it }
        } catch (e: Exception) {
            // Fall back to whatever the engine's default voice is.
        }
    }

    /** Returns true if it handled the command (faster/slower/normal speed). */
    fun handleIfSpeedCommand(context: Context, tts: TextToSpeech, command: String): Boolean {
        val c = command.trim().lowercase()
        val current = getRate(context)
        val newRate = when {
            c.contains("speak faster") || c.contains("talk faster") || c == "faster" ->
                (current + STEP).coerceAtMost(MAX_RATE)
            c.contains("speak slower") || c.contains("talk slower") || c == "slower" ->
                (current - STEP).coerceAtLeast(MIN_RATE)
            c.contains("normal speed") || c.contains("reset speed") -> DEFAULT_RATE
            else -> return false
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(KEY_RATE, newRate).apply()
        tts.setSpeechRate(newRate)
        tts.speak("Very well.", TextToSpeech.QUEUE_FLUSH, null, null)
        return true
    }
}
