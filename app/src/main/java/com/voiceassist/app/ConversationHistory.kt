package com.voiceassist.app

/**
 * A small rolling conversation memory — NOT full chat history forever,
 * just enough recent turns for natural follow-ups. Kept in memory only
 * (cleared on process death), which is the right tradeoff here: this
 * is conversational context for the AI prompt, not a saved transcript
 * the user would expect to persist or review later.
 */
object ConversationHistory {
    private const val MAX_TURNS = 6
    private val turns = ArrayDeque<Pair<String, String>>()

    @Synchronized
    fun record(userSaid: String, tailorReplied: String) {
        turns.addLast(userSaid to tailorReplied)
        while (turns.size > MAX_TURNS) turns.removeFirst()
    }

    @Synchronized
    fun asPromptContext(): String {
        if (turns.isEmpty()) return ""
        val lines = turns.joinToString("\n") { (user, tailor) -> "User: $user\nTailor: $tailor" }
        return "\n\nRecent conversation, for context on follow-up questions:\n$lines"
    }

    @Synchronized
    fun clear() {
        turns.clear()
    }
}
