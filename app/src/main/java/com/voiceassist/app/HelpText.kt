package com.voiceassist.app

import java.util.Locale

object HelpText {
    fun matches(command: String): Boolean {
        val c = command.trim().lowercase(Locale.getDefault())
        return listOf("what can you do", "help", "what can i say", "what can i ask you").any { c.contains(it) }
    }

    fun spokenSummary(): String {
        return "Ask me anything — questions, advice, just talking something through — " +
            "and I can also read your screen, open apps, and tap or type things for you. " +
            "I can describe your surroundings with the camera and translate the screen too. " +
            "\"Stop\" interrupts me, and \"say that again\" repeats my last answer."
    }
}
