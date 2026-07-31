package com.voiceassist.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * This service is the "eyes and hands" of the assistant:
 *  - describeCurrentScreen() turns the on-screen view hierarchy into plain
 *    text the AI can reason about (button labels, text fields, etc).
 *  - performAction() carries out what the AI decides: tap a labeled
 *    element, type text into a field, scroll, or go back.
 *
 * This is a starting skeleton, not a finished product. Real-world screens
 * are messy (custom views, WebViews, unlabeled icons) so a production
 * version needs a lot more robustness — see the README for next steps.
 */
class VoiceAccessibilityService : AccessibilityService() {

    companion object {
        var instance: VoiceAccessibilityService? = null
        private const val PREFS = "tailor_prefs"
        private const val KEY_ANNOUNCE = "announce_notifications"

        fun setAnnounceNotifications(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ANNOUNCE, enabled).apply()
        }

        fun announceNotificationsEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ANNOUNCE, true)
    }

    private var announcer: TextToSpeech? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        announcer = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                announcer?.language = Locale.getDefault()
                SpeechSettings.apply(this, announcer!!)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // A blind user can't glance at the status bar, so read new
        // notifications aloud as they arrive. Skip Tailor's own
        // persistent "listening" notification so it doesn't announce
        // itself in a loop.
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            if (!announceNotificationsEnabled(this)) return
            val text = event.text?.joinToString(" ") ?: return
            if (text.contains("Tailor is listening")) return
            if (text.isNotBlank()) {
                announcer?.speak("New notification: $text", TextToSpeech.QUEUE_ADD, null, null)
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        announcer?.shutdown()
        super.onDestroy()
    }

    /**
     * AccessibilityNodeInfo instances are backed by a limited system
     * object pool pre-API 33 (recycle() is a documented no-op from API
     * 33 onward, where the framework manages this automatically) — on
     * older versions, walking a deep tree repeatedly without recycling
     * exhausted nodes can exhaust that pool and start failing lookups.
     * Wrapped in try/catch since double-recycling (or recycling a node
     * whose window has already gone away) throws IllegalStateException,
     * and a failed recycle should never take down a real action.
     */
    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        if (node == null) return
        try {
            @Suppress("DEPRECATION")
            node.recycle()
        } catch (e: Exception) {
            // Already recycled, or its window is gone — nothing to do.
        }
    }

    /** Walks the visible view tree and produces a readable summary. */
    fun describeCurrentScreen(): String {
        val root = rootInActiveWindow ?: return "Nothing readable is on screen right now."
        val lines = mutableListOf<String>()
        try {
            collectNodeText(root, lines)
        } finally {
            safeRecycle(root)
        }
        return if (lines.isEmpty()) "Screen has no readable text." else lines.joinToString("\n")
    }

    /**
     * Same as describeCurrentScreen(), but falls back to sending a
     * screenshot to the AI vision endpoint when the accessibility tree
     * comes back too sparse to be useful — common in WebViews, games,
     * and custom-drawn UI toolkits that don't expose text labels.
     * Requires API 30+ (AccessibilityService.takeScreenshot); below
     * that, silently falls back to text-only.
     */
    fun describeCurrentScreenWithVisionFallback(context: Context, callback: (String) -> Unit) {
        val textSummary = describeCurrentScreen()
        val lineCount = textSummary.lines().size
        val sparseThreshold = 3

        val richEnough = lineCount >= sparseThreshold &&
            textSummary != "Nothing readable is on screen right now." &&
            textSummary != "Screen has no readable text."

        if (richEnough || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            callback(textSummary)
            return
        }

        // Screen-vision fallback is a free feature — it's a robustness
        // fix, not a paid extra, since a blind user shouldn't lose core
        // screen-reading just because an app has unlabeled UI.
        takeScreenshot(
            android.view.Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val bitmap = try {
                        android.graphics.Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    } catch (e: Exception) {
                        null
                    }
                    result.hardwareBuffer.close()
                    if (bitmap == null) {
                        callback(textSummary)
                        return
                    }
                    val output = java.io.ByteArrayOutputStream()
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, output)
                    val base64 = android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP)
                    VisionScreenDescriber.describe(base64) { visionDescription ->
                        callback(
                            "The app's on-screen text labels were too sparse to read directly, " +
                                "so here's a visual description instead:\n$visionDescription"
                        )
                    }
                }

                override fun onFailure(errorCode: Int) {
                    callback(textSummary)
                }
            }
        )
    }

    private fun collectNodeText(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int = 0) {
        // Never surface password/PIN fields to the AI — not their content,
        // not even their existence. Screen readers get told these exist
        // ("password field") without exposing what's typed; we go further
        // and omit the node entirely, since this app can also type into
        // fields it can see.
        if (!node.isPassword) {
            val label = node.text?.toString() ?: node.contentDescription?.toString()
            if (!label.isNullOrBlank()) {
                val role = when {
                    node.isClickable -> "button/link"
                    node.className?.contains("EditText") == true -> "text field"
                    else -> "text"
                }
                out.add("[$role] $label")
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodeText(child, out, depth + 1)
            safeRecycle(child)
        }
    }

    /**
     * A very simple action model. Extend AiActionPlanner's prompt + this
     * "when" block together as you add more capabilities (long-press,
     * swipe gestures, etc). Returns optional feedback to speak back —
     * most actions succeed silently (the AI's own "say" already covers
     * it), but failures (target not found) need to surface somehow so
     * the multi-step agent loop in AgentRunner knows to stop or retry
     * rather than silently doing nothing.
     */
    fun performAction(action: AssistAction): String? {
        return when (action) {
            is AssistAction.TapByLabel -> {
                val node = findNodeByLabel(action.label)
                if (node == null) {
                    "I couldn't find \"${action.label}\" on this screen."
                } else {
                    val target = findClickableAncestorOrSelf(node)
                    target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    // findClickableAncestorOrSelf never recycles the node we
                    // passed it (that's this function's responsibility), so
                    // if it climbed to a different ancestor, the original
                    // match is now unused and needs recycling too.
                    if (target !== node) safeRecycle(node)
                    safeRecycle(target)
                    null
                }
            }
            is AssistAction.TypeText -> {
                val node = findNodeByLabel(action.fieldLabel)
                when {
                    node == null -> "I couldn't find a field called \"${action.fieldLabel}\" on this screen."
                    node.isPassword -> { safeRecycle(node); null } // never type into a password field on the AI's behalf
                    else -> {
                        val arguments = android.os.Bundle()
                        arguments.putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text
                        )
                        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
                        safeRecycle(node)
                        null
                    }
                }
            }
            is AssistAction.GoBack -> { performGlobalAction(GLOBAL_ACTION_BACK); null }
            is AssistAction.GoHome -> { performGlobalAction(GLOBAL_ACTION_HOME); null }
            is AssistAction.Scroll -> {
                val scrollNode = findScrollableNode()
                scrollNode?.performAction(
                    if (action.down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                )
                safeRecycle(scrollNode)
                null
            }
            is AssistAction.Swipe -> { performSwipeGesture(action.startX, action.startY, action.endX, action.endY); null }
            is AssistAction.OpenSettingsPage -> { openSettingsPage(action.page); null }
            is AssistAction.OpenApp -> AppLauncher.launch(this, action.appName)
        }
    }

    /**
     * Opens a specific settings screen directly. Android exposes these
     * as safe, user-facing shortcuts (this is the same mechanism apps
     * use for a "change your Wi-Fi" button) — it does NOT flip the
     * setting itself. From here, Tailor reads the screen and taps
     * through it like a person would, via TapByLabel, which is the
     * only way a third-party app is allowed to actually change most
     * settings — Android intentionally blocks silent, invisible
     * toggling of things like Wi-Fi/Bluetooth/airplane mode for
     * security reasons.
     */
    private fun openSettingsPage(page: String) {
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "date_time" -> Settings.ACTION_DATE_SETTINGS
            "notifications" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun findNodeByLabel(label: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val result = findNodeRecursive(root, label)
        // If nothing matched, findNodeRecursive has already recycled every
        // child it visited, but root itself (the argument, never touched by
        // the callee) is still ours to release. If something DID match,
        // root is left alone even when the match is a descendant, not root
        // itself — recycling an ancestor doesn't affect a separately
        // obtained descendant instance, but we only need to free root here
        // when we're discarding the whole search with nothing to show for it.
        if (result == null) safeRecycle(root)
        return result
    }

    private fun findNodeRecursive(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (node.isPassword) return null // never match into a password field
        val text = node.text?.toString() ?: node.contentDescription?.toString()
        if (text != null && text.contains(label, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = findNodeRecursive(child, label)
            if (result != null) return result
            safeRecycle(child) // no match anywhere in this child's subtree
        }
        return null
    }

    /**
     * Many "buttons" are really an icon + text wrapped in a clickable
     * parent view, with the text/icon nodes themselves not clickable.
     * Climb up until we find something that actually responds to a tap,
     * so labels like "Send" on an icon-only button still work.
     */
    private fun findClickableAncestorOrSelf(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isClickable) return node
        // node.parent obtains a fresh instance on every call, distinct from
        // node itself — climb through them, recycling each one we pass over
        // that isn't the one we end up returning. node (the argument) is
        // never recycled here; its lifecycle belongs to the caller.
        var current: AccessibilityNodeInfo? = node.parent
        var hops = 0
        while (current != null && hops < 8) {
            if (current.isClickable) return current
            val next = current.parent
            safeRecycle(current)
            current = next
            hops++
        }
        safeRecycle(current)
        return node // fall back to the original node if nothing clickable was found
    }

    private fun findScrollableNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val result = findScrollableRecursive(root)
        if (result == null) safeRecycle(root) // see findNodeByLabel for why this is conditional
        return result
    }

    private fun findScrollableRecursive(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = findScrollableRecursive(child)
            if (result != null) return result
            safeRecycle(child)
        }
        return null
    }

    private fun performSwipeGesture(x1: Float, y1: Float, x2: Float, y2: Float) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
            .build()
        dispatchGesture(gesture, null, null)
    }
}

sealed class AssistAction {
    data class TapByLabel(val label: String) : AssistAction()
    data class TypeText(val fieldLabel: String, val text: String) : AssistAction()
    object GoBack : AssistAction()
    object GoHome : AssistAction()
    data class Scroll(val down: Boolean) : AssistAction()
    data class Swipe(val startX: Float, val startY: Float, val endX: Float, val endY: Float) : AssistAction()
    data class OpenSettingsPage(val page: String) : AssistAction()
    data class OpenApp(val appName: String) : AssistAction()
}
