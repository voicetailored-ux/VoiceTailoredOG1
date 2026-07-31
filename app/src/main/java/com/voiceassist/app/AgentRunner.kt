package com.voiceassist.app

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Turns a single spoken request into a short sequence of screen
 * actions instead of one tap per command — e.g. "open Spotify and
 * play some jazz" opens the app, waits for it to load, looks at the
 * new screen, taps search, types "jazz," taps a result, without the
 * user repeating themselves at each step.
 *
 * Bounded and cancellable on purpose: MAX_STEPS stops runaway loops if
 * the AI can't make progress, and a "generation" counter lets a new
 * command (or "stop") supersede an in-flight chain immediately rather
 * than having two tasks running at once.
 */
object AgentRunner {
    private const val MAX_STEPS = 6
    private const val STEP_DELAY_MS = 1400L
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var generation = 0

    /** Call on "stop" or before starting a new unrelated command. */
    fun cancelAll() {
        generation++
    }

    fun run(context: Context, speak: (String) -> Unit, originalCommand: String, translateTo: String?) {
        val myGeneration = ++generation
        step(context, speak, originalCommand, translateTo, myGeneration, stepNumber = 0, lastFeedback = null)
    }

    private fun step(
        context: Context,
        speak: (String) -> Unit,
        originalCommand: String,
        translateTo: String?,
        myGeneration: Int,
        stepNumber: Int,
        lastFeedback: String?
    ) {
        if (myGeneration != generation) return // superseded by a newer command or "stop"

        if (stepNumber >= MAX_STEPS) {
            val message = "I've been at this a few steps without finishing — let me know if you'd like me to keep going."
            speak(message)
            ConversationHistory.record(originalCommand, message)
            return
        }

        val accessibilityService = VoiceAccessibilityService.instance
        if (accessibilityService == null) {
            speak("Screen access isn't turned on, so I can't see or control the screen.")
            return
        }

        accessibilityService.describeCurrentScreenWithVisionFallback(context) { screenSummary ->
            if (myGeneration != generation) return@describeCurrentScreenWithVisionFallback

            AiActionPlanner.decideNextAction(
                userCommand = originalCommand,
                screenSummary = screenSummary,
                translateTo = translateTo,
                stepNumber = stepNumber,
                lastActionFeedback = lastFeedback,
                onResult = { say, action, needsConfirmation, taskComplete ->
                    // AiActionPlanner's callback fires on OkHttp's background
                    // dispatcher thread, not the main thread. Accessibility
                    // actions and anything UI-adjacent (speak(), which some
                    // callers route to Activity views) should run on the
                    // main thread, so hop over via the handler we already
                    // have rather than acting directly from here.
                    handler.post {
                        if (myGeneration != generation) return@post

                        speak(say)

                        if (needsConfirmation) {
                            // Hold the whole chain here; PendingActionStore only
                            // performs the single confirmed action rather than
                            // continuing the loop, so risky steps always end
                            // with a human decision, not more automation.
                            PendingActionStore.set(say, action)
                            ConversationHistory.record(originalCommand, say)
                            return@post
                        }

                        val feedback = action?.let { accessibilityService.performAction(it) }
                        feedback?.let { speak(it) }

                        if (!taskComplete && action != null) {
                            handler.postDelayed({
                                step(context, speak, originalCommand, translateTo, myGeneration, stepNumber + 1, feedback)
                            }, STEP_DELAY_MS)
                        } else {
                            // Chain is actually done — this is the point to
                            // remember for follow-up questions like "what about
                            // tomorrow?", not every intermediate step along the way.
                            val fullReply = if (feedback != null) "$say $feedback" else say
                            ConversationHistory.record(originalCommand, fullReply)
                        }
                    }
                },
                onError = { err ->
                    handler.post {
                        if (myGeneration == generation) {
                            EarconPlayer.playError()
                            speak("Sorry, something went wrong: $err")
                        }
                    }
                }
            )
        }
    }
}
