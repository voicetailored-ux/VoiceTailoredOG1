package com.voiceassist.app

import java.util.Locale

/**
 * Small shared state for the "are you sure?" flow. Both the in-app
 * button (MainActivity) and the always-on "Hey Tailor" service share
 * this, since a pending confirmation should carry over between them —
 * e.g. Tailor asks a question through the background listener, and the
 * user answers by tapping the button, or vice versa.
 */
object PendingActionStore {

    data class Pending(val description: String, val action: AssistAction?)

    @Volatile
    private var pending: Pending? = null

    fun set(description: String, action: AssistAction?) {
        pending = Pending(description, action)
    }

    fun clear() {
        pending = null
    }

    fun current(): Pending? = pending

    private val CONFIRM_WORDS = listOf("yes", "yeah", "yep", "confirm", "go ahead", "do it", "sure")
    private val CANCEL_WORDS = listOf("no", "nope", "cancel", "stop", "never mind", "don't")

    fun isConfirmation(command: String): Boolean {
        val c = command.trim().lowercase(Locale.getDefault())
        return CONFIRM_WORDS.any { c == it || c.startsWith("$it ") }
    }

    fun isCancellation(command: String): Boolean {
        val c = command.trim().lowercase(Locale.getDefault())
        return CANCEL_WORDS.any { c == it || c.startsWith("$it ") }
    }
}
