package com.voiceassist.app

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/**
 * A blind user gets no visual "thinking..." spinner, so the silence
 * during a network round-trip to the AI can feel like the app froze or
 * didn't hear them. These short tones fill that gap without requiring
 * a full spoken phrase every time — quicker and less repetitive than
 * saying "let me check" out loud on every single command.
 */
object EarconPlayer {
    private val handler = Handler(Looper.getMainLooper())

    // ToneGenerator.startTone() is asynchronous — it schedules the tone
    // and returns immediately. Releasing the generator right after
    // calling it (as opposed to after the tone has actually finished)
    // is a race: on many devices this cuts the tone off before it's
    // audible at all. Release after the tone's requested duration plus
    // a small margin instead.
    private fun playAndRelease(tone: Int, durationMs: Int) {
        try {
            val gen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            gen.startTone(tone, durationMs)
            handler.postDelayed({
                try { gen.release() } catch (e: Exception) { /* already released */ }
            }, (durationMs + 50).toLong())
        } catch (e: Exception) {
            // Non-critical UX flourish — never let it crash a command.
        }
    }

    /** Short beep: "I heard you, working on it." */
    fun playThinking() = playAndRelease(ToneGenerator.TONE_PROP_BEEP, 80)

    /** Acknowledgment tone: wake word recognized, listening for the command now. */
    fun playWakeAck() = playAndRelease(ToneGenerator.TONE_PROP_ACK, 100)

    /** Low buzz: something went wrong. */
    fun playError() = playAndRelease(ToneGenerator.TONE_PROP_NACK, 150)
}
