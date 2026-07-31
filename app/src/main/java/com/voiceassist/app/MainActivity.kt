package com.voiceassist.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var speechRecognizer: SpeechRecognizer
    private lateinit var tts: TextToSpeech
    private lateinit var statusText: TextView
    private lateinit var billingManager: BillingManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Account gate comes before the subscription paywall: an account
        // (phone number + password, verified by SMS) is identity, a
        // subscription is entitlement, and identity has to exist first.
        // Nothing server-side ties the two together yet — see the
        // README — so for now this is just two independent checks in
        // sequence rather than one combined gate.
        if (!AccountManager.isLoggedIn(this)) {
            startActivity(Intent(this, SignInActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        tts = TextToSpeech(this, this)

        val neededPermissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA // needed for "what am I looking at?"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // POST_NOTIFICATIONS is only a runtime permission from API 33
            // onward; without it, the foreground wake-word service can
            // still run but its required persistent notification won't
            // actually be visible to the user.
            neededPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val toRequest = neededPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
        if (toRequest.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, toRequest, 1)
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)

        findViewById<Button>(R.id.listenButton).setOnClickListener { startListening() }

        // Screen-reading and tapping only works once the user has manually
        // enabled the Accessibility Service — Android requires this to be
        // an explicit, informed choice, which matters a lot for a tool
        // this powerful.
        findViewById<Button>(R.id.enableServiceButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        setUpWakeWordPicker()
        setUpBilling()
        updateUiForSubscriptionState()

        // Sign-out is available regardless of subscription state — someone
        // stuck on the paywall screen should still be able to switch
        // accounts, not just someone who's subscribed.
        findViewById<Button>(R.id.signOutButton).apply {
            visibility = View.VISIBLE
            setOnClickListener { signOut() }
        }
    }

    private fun signOut() {
        AccountManager.clearSession(this)
        // The wake service is gated on subscription, not account login —
        // signing out doesn't revoke a subscription — but leaving it
        // running for a signed-out session is confusing (it'd still
        // respond to "Hey Tailor" with no one signed in), so stop it here
        // and let it restart the normal way if someone signs back in.
        stopService(Intent(this, TailorWakeService::class.java))
        PendingActionStore.clear()
        startActivity(Intent(this, SignInActivity::class.java))
        finish()
    }

    // --- Paywall / subscription -------------------------------------------------

    private fun setUpBilling() {
        // Captured before the billing connection resolves, so the very
        // first onStateChanged callback (which fires on every app launch
        // as part of syncing existing purchases, not just on a fresh
        // purchase) can tell "was already subscribed" apart from "just
        // subscribed." Without this, an existing subscriber hears "You're
        // now subscribed" and gets greeted again every time they open the
        // app, not only the first time they actually subscribe.
        val wasSubscribedAtLaunch = SubscriptionManager.isSubscribed(this)

        billingManager = BillingManager(this)
        billingManager.connect(onStateChanged = {
            runOnUiThread {
                updateUiForSubscriptionState()
                if (SubscriptionManager.isSubscribed(this)) {
                    startWakeService()
                    if (!wasSubscribedAtLaunch) {
                        speak("You're now subscribed. A pleasure to be of service.")
                        maybeGreetFirstTime()
                    }
                }
            }
        })

        findViewById<Button>(R.id.upgradeMonthlyButton).setOnClickListener { purchase(SubscriptionManager.PRODUCT_ID_MONTHLY) }
        findViewById<Button>(R.id.upgradeYearlyButton).setOnClickListener { purchase(SubscriptionManager.PRODUCT_ID_YEARLY) }
    }

    private fun purchase(productId: String) {
        if (SubscriptionManager.isSubscribed(this)) return
        billingManager.launchPurchaseFlow(this, productId) { errorMessage -> runOnUiThread { speak(errorMessage) } }
    }

    /**
     * Tailor requires an active subscription for everything — this is the
     * single gate. Unsubscribed users see only the pricing/subscribe
     * buttons; every other control (Speak, accessibility setup, wake word
     * picker) is hidden until SubscriptionManager.isSubscribed() is true.
     */
    private fun updateUiForSubscriptionState() {
        val subscribed = SubscriptionManager.isSubscribed(this)

        findViewById<TextView>(R.id.subscriptionStatusText).text = if (subscribed) {
            "At your service — thank you for subscribing."
        } else {
            "Subscribe to start using Tailor."
        }

        val appControlsVisibility = if (subscribed) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.statusText).visibility = appControlsVisibility
        findViewById<Button>(R.id.listenButton).visibility = appControlsVisibility
        findViewById<Button>(R.id.enableServiceButton).visibility = appControlsVisibility
        findViewById<Button>(R.id.wakeWordButton).visibility = appControlsVisibility

        val paywallVisibility = if (subscribed) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.paywallMessage).visibility = paywallVisibility
        findViewById<Button>(R.id.upgradeMonthlyButton).visibility = View.VISIBLE
        findViewById<Button>(R.id.upgradeYearlyButton).visibility = View.VISIBLE
    }

    private fun startWakeService() {
        // Only ever started for a subscribed user — TailorWakeService also
        // double-checks this itself and stops immediately if not.
        if (SubscriptionManager.isSubscribed(this)) {
            ContextCompat.startForegroundService(this, Intent(this, TailorWakeService::class.java))
        }
    }

    /**
     * A blind or elderly first-time user has no visual onboarding to
     * fall back on, so a short spoken orientation right after
     * subscribing matters more here than in most apps.
     */
    private fun maybeGreetFirstTime() {
        val prefs = getSharedPreferences("tailor_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("has_greeted", false)) return
        prefs.edit().putBoolean("has_greeted", true).apply()
        statusText.postDelayed({
            speak(
                "Good day. I'm Tailor — consider me at your service. Say \"Hey Tailor\" any time, " +
                    "or tap the button below and speak. Ask me anything, or ask for help using your " +
                    "phone. Say \"what can you do\" whenever you'd like a reminder. " +
                    "Let's start by turning on screen access below."
            )
        }, 800)
    }

    // --- Wake word picker ---------------------------------------------------

    private fun setUpWakeWordPicker() {
        val button = findViewById<Button>(R.id.wakeWordButton)
        updateWakeWordButtonText(button)
        button.setOnClickListener {
            val names = WakeWordPrefs.AVAILABLE_KEYWORDS.keys.toList()
            val current = names.indexOf(WakeWordPrefs.getSelected(this))
            val next = names[(current + 1) % names.size]
            WakeWordPrefs.setSelected(this, next)
            updateWakeWordButtonText(button)
            speak("Wake word set to \"${next.replace("_", " ")}.\" I'll need a restart for that to take effect.")
        }
    }

    private fun updateWakeWordButtonText(button: Button) {
        val current = WakeWordPrefs.getSelected(this).replace("_", " ")
        button.text = "Wake word: $current (tap to change)"
    }

    // --- Core speech loop ----------------------------------------------------

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.getDefault()
            SpeechSettings.apply(this, tts)
        }
    }

    /** Central place to speak, update the on-screen status, AND remember it for "say that again." */
    private fun speak(text: String) {
        statusText.text = text
        LastResponseStore.record(text)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
    }

    private fun startListening() {
        if (!SubscriptionManager.isSubscribed(this)) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
        }

        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                val matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val command = matches?.firstOrNull() ?: return
                handleCommand(command)
            }

            override fun onError(error: Int) {
                EarconPlayer.playError()
                speak("I beg your pardon, I didn't quite catch that.")
            }

            // Unused callbacks required by the interface
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        EarconPlayer.playWakeAck()
        speak("Listening...")
        speechRecognizer.startListening(intent)
    }

    private fun handleCommand(command: String) {
        if (LastResponseStore.isRepeatRequest(command)) {
            speak(LastResponseStore.get())
            return
        }

        if (HelpText.matches(command)) {
            speak(HelpText.spokenSummary())
            return
        }

        if (SpeechSettings.handleIfSpeedCommand(this, tts, command)) return

        val lc = command.trim().lowercase()
        if (lc.contains("stop reading notifications") || lc.contains("turn off notifications")) {
            VoiceAccessibilityService.setAnnounceNotifications(this, false)
            speak("I'll stay quiet about notifications.")
            return
        }
        if (lc.contains("read my notifications") && lc.contains("start") || lc.contains("turn on notifications")) {
            VoiceAccessibilityService.setAnnounceNotifications(this, true)
            speak("I'll announce new notifications.")
            return
        }

        if (lc.contains("what am i looking at") || lc.contains("describe my surroundings") ||
            lc.contains("what's in front of me") || lc.contains("what is in front of me")
        ) {
            speak("Right away.")
            DescribeSurroundingsActivity.launch(this)
            return
        }

        // "Stop" always wins immediately, even mid-speech, regardless of
        // any pending confirmation — an interrupt should never be blocked
        // by something else Tailor was waiting on.
        if (command.trim().equals("stop", ignoreCase = true)) {
            tts.stop()
            AgentRunner.cancelAll()
            PendingActionStore.clear()
            speak("Stopped.")
            return
        }

        // A pending "are you sure?" takes priority over asking the AI again.
        val pending = PendingActionStore.current()
        if (pending != null) {
            when {
                PendingActionStore.isConfirmation(command) -> {
                    PendingActionStore.clear()
                    speak("Right away.")
                    pending.action?.let { action ->
                        VoiceAccessibilityService.instance?.performAction(action)?.let { speak(it) }
                    }
                    return
                }
                PendingActionStore.isCancellation(command) -> {
                    PendingActionStore.clear()
                    speak("Very well, cancelled.")
                    return
                }
                // If they said something else entirely, drop the pending
                // action rather than silently carrying it forward, and
                // treat this as a fresh command.
                else -> PendingActionStore.clear()
            }
        }

        statusText.text = "You said: \"$command\" — thinking..."

        val translateTo = TranslationHelper.extractRequestedLanguage(command)

        // Fill the silence of the network round-trip with a quick tone
        // rather than leaving a blind user wondering if anything happened.
        EarconPlayer.playThinking()

        // Cancel any previous in-flight multi-step task before starting a
        // new one, so two chains never run at once. AgentRunner's callback
        // can fire from a background network thread, so hop back to the
        // UI thread before touching views/TTS.
        AgentRunner.cancelAll()
        AgentRunner.run(this, { text -> runOnUiThread { speak(text) } }, command, translateTo)
    }

    override fun onDestroy() {
        // If onCreate returned early (redirected to SignInActivity because
        // no one's signed in yet), none of these lateinit fields were ever
        // initialized — calling them unconditionally would crash on the
        // way out. isInitialized guards each one individually.
        if (::speechRecognizer.isInitialized) speechRecognizer.destroy()
        if (::billingManager.isInitialized) billingManager.disconnect()
        if (::tts.isInitialized) tts.shutdown()
        super.onDestroy()
    }
}
