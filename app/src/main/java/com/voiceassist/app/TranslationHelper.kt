package com.voiceassist.app

import java.util.Locale

/**
 * Premium feature: "read this in Spanish," "what does this say in
 * French?" — detects the requested language so AiActionPlanner can ask
 * the AI to translate its spoken reply. Kept as simple phrase-matching
 * rather than a fixed list of app languages, since the AI does the
 * actual translation — this just needs to notice the request.
 */
object TranslationHelper {
    private val LANGUAGES = listOf(
        "spanish", "french", "german", "italian", "portuguese", "mandarin", "chinese",
        "japanese", "korean", "arabic", "russian", "hindi", "vietnamese", "tagalog", "polish"
    )

    /** Returns the requested language name, or null if none was mentioned. */
    fun extractRequestedLanguage(command: String): String? {
        val c = command.trim().lowercase(Locale.getDefault())
        if (!c.contains(" in ") && !c.startsWith("translate")) return null
        return LANGUAGES.firstOrNull { c.contains(it) }
    }
}
