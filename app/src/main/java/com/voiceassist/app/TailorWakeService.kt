package com.voiceassist.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import com.rementia.openwakeword.lib.WakeWordEngine
import com.rementia.openwakeword.lib.model.WakeWordModel
import com.rementia.openwakeword.lib.model.WakeWordDetection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import java.util.Locale

/**
 * Always-running background service: listens for "Hey Tailor" using
 * openWakeWord (an on-device wake-word engine built for exactly this —
 * low battery use, no network, no false-triggering on normal speech
 * the way a generic speech recognizer does), then captures the actual
 * command through Android's SpeechRecognizer and routes it through the
 * same AiActionPlanner + VoiceAccessibilityService pipeline as the
 * in-app "Speak" button.
 *
 * This service should only ever be started for a subscribed user — see
 * MainActivity/BootReceiver, which check SubscriptionManager.isSubscribed()
 * before calling startForegroundService. There is no free/unsubscribed
 * mode for this service to fall back to.
 *
 * SETUP REQUIRED — this will not run as-is:
 * 1. Train a "Hey Tailor" wake word using the openWakeWord training
 *    pipeline (https://github.com/dscripka/openWakeWord — see the
 *    Colab notebook linked from its README), export as .onnx, and
 *    place it at app/src/main/assets/hey_tailor.onnx
 * 2. Also place the two shared feature-extraction models openWakeWord
 *    needs alongside it: app/src/main/assets/melspectrogram.onnx and
 *    app/src/main/assets/embedding_model.onnx (same files regardless
 *    of which wake word is active — see the library's README).
 * 3. See WakeWordPrefs.kt for the alternate-name feature, which needs
 *    additional .onnx files trained the same way.
 *
 * Unlike Porcupine, there's no vendor account or access key — the
 * engine runs entirely from the bundled model files.
 */
class TailorWakeService : Service(), TextToSpeech.OnInitListener {

    private var wakeWordEngine: WakeWordEngine? = null
    private var recognizer: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private var listeningForCommand = false
    private var utteranceCounter = 0

    // Background scope for the engine's coroutine-based audio capture
    // and for collecting its detection Flow. Cancelled in onDestroy.
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)

    // True while TTS is actively speaking. Without this, the mic (already
    // re-armed for the next wake word right after capturing a command)
    // can pick up Tailor's own voice through the speaker on devices
    // without hardware echo cancellation and falsely "hear" the wake
    // word again mid-response.
    @Volatile private var isSpeaking = false

    companion object {
        const val CHANNEL_ID = "tailor_wake_channel"
        const val NOTIFICATION_ID = 1001
    }

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        startForeground(NOTIFICATION_ID, buildNotification())
        startWakeWordDetection()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.getDefault()
            SpeechSettings.apply(this, tts)
            tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { isSpeaking = true }
                override fun onDone(utteranceId: String?) { isSpeaking = false }
                @Deprecated("required override") override fun onError(utteranceId: String?) { isSpeaking = false }
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Defense in depth: even if something starts this service without
        // going through the normal checks, stop immediately rather than
        // run for a signed-out or unsubscribed user. Both checks matter
        // independently — signing out (AccountManager) doesn't touch the
        // subscription flag, and vice versa, so either one alone being
        // false should be enough to refuse to run.
        if (!AccountManager.isLoggedIn(this) || !SubscriptionManager.isSubscribed(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY // ask the OS to restart this service if it's killed
    }

    /** Central place to speak AND remember it for "say that again." */
    private fun say(text: String, interrupt: Boolean = true) {
        LastResponseStore.record(text)
        val utteranceId = "tailor_${utteranceCounter++}"
        tts.speak(text, if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, utteranceId)
    }

    private fun vibrateShort() {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Tailor is listening", NotificationManager.IMPORTANCE_LOW)
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Tailor is listening")
            .setContentText("Say \"Hey Tailor\" any time — I'm at your service")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    private fun startWakeWordDetection() {
        try {
            val config = WakeWordPrefs.configFor(this)
            val model = WakeWordModel(
                name = WakeWordPrefs.getSelected(this),
                modelPath = config.assetFileName,
                threshold = config.threshold
            )
            val engine = WakeWordEngine(
                context = this,
                models = listOf(model),
                scope = serviceScope
            )
            wakeWordEngine = engine
            engine.detections
                .onEach { detection -> onWakeWordDetected(detection) }
                .catch { _ ->
                    // Wake-word engine failed mid-stream (e.g. missing/
                    // malformed .onnx asset) — fail visibly rather than
                    // silently doing nothing forever.
                    say("Tailor's wake word listener couldn't start. Voice commands still work from the app.")
                }
                .launchIn(serviceScope)
            engine.start()
        } catch (e: Exception) {
            // Most likely cause: the .onnx model files aren't present in
            // assets yet (see the setup steps in this file's class doc).
            say("Tailor's wake word listener couldn't start. Voice commands still work from the app.")
        }
    }

    private fun onWakeWordDetected(detection: WakeWordDetection) {
        if (listeningForCommand) return
        if (isSpeaking) return // likely Tailor's own voice being picked up, not a real wake word
        listeningForCommand = true
        // Pause wake-word listening while we record the actual command —
        // both would otherwise compete for the microphone.
        wakeWordEngine?.stop()
        // Immediate, wordless feedback (vibration + tone) confirms Tailor
        // heard the wake word faster than waiting for TTS to spin up —
        // matters most in a noisy room where speech is easy to miss.
        vibrateShort()
        EarconPlayer.playWakeAck()
        say("Yes?")
        listenForCommand()
    }

    private fun listenForCommand() {
        recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                val heard = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull() ?: ""
                finishCommandCapture()
                if (heard.isNotBlank()) handleCommand(heard)
            }

            override fun onError(error: Int) {
                finishCommandCapture()
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
        }
        recognizer?.startListening(intent)
    }

    private fun finishCommandCapture() {
        recognizer?.destroy()
        recognizer = null
        listeningForCommand = false
        // Resume listening for the wake word.
        try {
            wakeWordEngine?.start()
        } catch (e: Exception) {
            // Already started, or engine unavailable — ignore.
        }
    }

    private fun handleCommand(command: String) {
        if (LastResponseStore.isRepeatRequest(command)) {
            say(LastResponseStore.get())
            return
        }

        if (HelpText.matches(command)) {
            say(HelpText.spokenSummary())
            return
        }

        if (SpeechSettings.handleIfSpeedCommand(this, tts, command)) return

        val lc = command.trim().lowercase()
        if (lc.contains("stop reading notifications") || lc.contains("turn off notifications")) {
            VoiceAccessibilityService.setAnnounceNotifications(this, false)
            say("I'll stay quiet about notifications.")
            return
        }
        if (lc.contains("turn on notifications")) {
            VoiceAccessibilityService.setAnnounceNotifications(this, true)
            say("I'll announce new notifications.")
            return
        }

        if (lc.contains("what am i looking at") || lc.contains("describe my surroundings") ||
            lc.contains("what's in front of me") || lc.contains("what is in front of me")
        ) {
            say("Right away.")
            DescribeSurroundingsActivity.launch(this)
            return
        }

        if (command.trim().equals("stop", ignoreCase = true)) {
            tts.stop()
            AgentRunner.cancelAll()
            PendingActionStore.clear()
            say("Stopped.")
            return
        }

        val pending = PendingActionStore.current()
        if (pending != null) {
            when {
                PendingActionStore.isConfirmation(command) -> {
                    PendingActionStore.clear()
                    say("Right away.")
                    pending.action?.let { action ->
                        VoiceAccessibilityService.instance?.performAction(action)?.let { say(it, interrupt = false) }
                    }
                    return
                }
                PendingActionStore.isCancellation(command) -> {
                    PendingActionStore.clear()
                    say("Very well, cancelled.")
                    return
                }
                else -> PendingActionStore.clear()
            }
        }

        val translateTo = TranslationHelper.extractRequestedLanguage(command)

        // Fill the silence of the network round-trip with a quick tone
        // rather than leaving a blind user wondering if anything happened.
        EarconPlayer.playThinking()

        AgentRunner.cancelAll()
        AgentRunner.run(
            this,
            { text -> say(text) },
            command,
            translateTo
        )
    }

    override fun onDestroy() {
        wakeWordEngine?.stop()
        wakeWordEngine?.release()
        recognizer?.destroy()
        tts.shutdown()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
