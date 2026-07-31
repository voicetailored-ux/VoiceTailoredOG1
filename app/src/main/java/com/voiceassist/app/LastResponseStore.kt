package com.voiceassist.app

import java.util.Locale

/**
 * Shared across MainActivity and TailorWakeService so "say that again"
 * works no matter which one most recently spoke — useful for a blind
 * user who missed something over background noise or a phone call.
 */
object LastResponseStore {
    @Volatile private var lastText: String? = null

    fun record(text: String) {
        lastText = text
    }

    fun isRepeatRequest(command: String): Boolean {
        val c = command.trim().lowercase(Locale.getDefault())
        return listOf(
            "say that again", "repeat that", "what did you say", "say again", "repeat"
        ).any { c == it || c.contains(it) }
    }

    fun get(): String = lastText ?: "I haven't said anything yet."
}
