package com.voiceassist.app

import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/**
 * Phone number + password account creation and sign-in, with SMS
 * verification on sign-up. This gates everything else in the app —
 * see MainActivity.onCreate(), which redirects here first if
 * AccountManager.isLoggedIn() is false, before it even gets to the
 * subscription paywall.
 *
 * Two steps, shown/hidden in the same layout (matching how
 * activity_main.xml toggles its paywall/subscribed sections):
 *  1. CREDENTIALS — phone + password, doubles as both sign-in and
 *     sign-up depending on Mode, toggled by the person themselves.
 *  2. VERIFY — only reached after a successful sign-up; the backend
 *     has texted a 6-digit code and the account isn't usable until
 *     it's entered correctly.
 *
 * Spoken feedback (not just on-screen text) for every outcome here,
 * since this is often the very first screen a blind or low-vision user
 * hits before anything else in the app is available to them.
 */
class SignInActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private enum class Mode { SIGN_IN, SIGN_UP }

    private lateinit var tts: TextToSpeech
    private lateinit var statusText: TextView
    private lateinit var credentialsStep: View
    private lateinit var verifyStep: View
    private lateinit var phoneInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var codeInput: EditText
    private lateinit var primaryAuthButton: Button
    private lateinit var toggleModeButton: Button
    private lateinit var verifyButton: Button
    private lateinit var resendCodeButton: Button
    private lateinit var devBypassButton: Button
    private var mode = Mode.SIGN_IN
    private var pendingPhone: String? = null // set once sign-up succeeds and we're waiting on a code
    private var requestInFlight = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sign_in)

        tts = TextToSpeech(this, this)

        statusText = findViewById(R.id.authStatusText)
        credentialsStep = findViewById(R.id.credentialsStep)
        verifyStep = findViewById(R.id.verifyStep)
        phoneInput = findViewById(R.id.phoneInput)
        passwordInput = findViewById(R.id.passwordInput)
        codeInput = findViewById(R.id.codeInput)
        primaryAuthButton = findViewById(R.id.primaryAuthButton)
        toggleModeButton = findViewById(R.id.toggleModeButton)
        verifyButton = findViewById(R.id.verifyButton)
        resendCodeButton = findViewById(R.id.resendCodeButton)
        devBypassButton = findViewById(R.id.devBypassButton)

        applyModeToUi()
        setUpDevBypass()

        primaryAuthButton.setOnClickListener { onPrimaryAuthClicked() }
        toggleModeButton.setOnClickListener {
            mode = if (mode == Mode.SIGN_IN) Mode.SIGN_UP else Mode.SIGN_IN
            applyModeToUi()
        }
        verifyButton.setOnClickListener { onVerifyClicked() }
        resendCodeButton.setOnClickListener { onResendClicked() }
    }

    /**
     * Debug-build-only bypass, gone entirely from release builds (the
     * ones that get signed and published to Play) since
     * BuildConfig.DEBUG is a compile-time constant baked to `false`
     * there — this whole branch is unreachable dead code in that build,
     * not something a decompiled release APK would even contain.
     *
     * Deliberately local-only: no password, no backend call. It just
     * sets a session and marks the account subscribed directly on this
     * device, so there's no shared secret anywhere for this to leak —
     * even someone who somehow got hold of a debug build would only be
     * bypassing their own device's gate, not learning anything that
     * grants access anywhere else.
     */
    private fun setUpDevBypass() {
        if (!BuildConfig.DEBUG) return
        devBypassButton.visibility = View.VISIBLE
        devBypassButton.setOnClickListener {
            AccountManager.setSession(this, phone = "+10000000000", token = "dev-local-bypass")
            SubscriptionManager.setSubscribed(this, true)
            speak("Dev bypass — signed in with full access, no subscription charged.")
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.getDefault()
            SpeechSettings.apply(this, tts)
        }
    }

    private fun speak(text: String) {
        statusText.text = text
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
    }

    private fun applyModeToUi() {
        primaryAuthButton.text = if (mode == Mode.SIGN_IN) "Sign In" else "Create Account"
        toggleModeButton.text = if (mode == Mode.SIGN_IN) "New here? Create an account" else "Already have an account? Sign in"
    }

    private fun setRequestInFlight(inFlight: Boolean) {
        requestInFlight = inFlight
        primaryAuthButton.isEnabled = !inFlight
        toggleModeButton.isEnabled = !inFlight
        verifyButton.isEnabled = !inFlight
        resendCodeButton.isEnabled = !inFlight
    }

    // --- Step 1: sign in / sign up ------------------------------------------

    private fun onPrimaryAuthClicked() {
        if (requestInFlight) return

        val phone = phoneInput.text.toString().trim()
        val password = passwordInput.text.toString()

        if (!PhoneValidation.isValid(phone)) {
            speak("That doesn't look like a valid phone number. ${PhoneValidation.hint()}")
            return
        }
        if (password.isBlank()) {
            speak("Please enter a password.")
            return
        }
        if (mode == Mode.SIGN_UP && password.length < 8) {
            speak("Please choose a password with at least 8 characters.")
            return
        }

        setRequestInFlight(true)
        speak("One moment.")

        if (mode == Mode.SIGN_IN) {
            AuthApiClient.logIn(phone, password) { result -> runOnUiThread { handleLoginResult(phone, result) } }
        } else {
            AuthApiClient.signUp(phone, password) { result -> runOnUiThread { handleSignUpResult(phone, result) } }
        }
    }

    private fun handleLoginResult(phone: String, result: AuthResult) {
        setRequestInFlight(false)
        when (result) {
            is AuthResult.Success -> {
                val token = result.token
                if (token.isNullOrBlank()) {
                    speak("Something went wrong signing you in. Please try again.")
                    return
                }
                AccountManager.setSession(this, phone, token)
                speak("Welcome back.")
                goToMainActivity()
            }
            is AuthResult.Failure -> speak(result.message)
        }
    }

    private fun handleSignUpResult(phone: String, result: AuthResult) {
        setRequestInFlight(false)
        when (result) {
            is AuthResult.Success -> {
                pendingPhone = phone
                credentialsStep.visibility = View.GONE
                verifyStep.visibility = View.VISIBLE
                speak("We've texted a 6-digit code to $phone. Enter it below to finish creating your account.")
            }
            is AuthResult.Failure -> speak(result.message)
        }
    }

    // --- Step 2: verification code ------------------------------------------

    private fun onVerifyClicked() {
        if (requestInFlight) return
        val phone = pendingPhone ?: return
        val code = codeInput.text.toString().trim()

        if (code.length != 6 || code.any { !it.isDigit() }) {
            speak("Please enter the 6-digit code we texted you.")
            return
        }

        setRequestInFlight(true)
        speak("Checking that code.")
        AuthApiClient.verifyCode(phone, code) { result ->
            runOnUiThread {
                setRequestInFlight(false)
                when (result) {
                    is AuthResult.Success -> {
                        val token = result.token
                        if (token.isNullOrBlank()) {
                            speak("Something went wrong finishing your sign-up. Please try again.")
                            return@runOnUiThread
                        }
                        AccountManager.setSession(this, phone, token)
                        speak("Your account is verified. Welcome to Tailor.")
                        goToMainActivity()
                    }
                    is AuthResult.Failure -> speak(result.message)
                }
            }
        }
    }

    private fun onResendClicked() {
        if (requestInFlight) return
        val phone = pendingPhone ?: return
        setRequestInFlight(true)
        speak("Sending a new code.")
        AuthApiClient.resendCode(phone) { result ->
            runOnUiThread {
                setRequestInFlight(false)
                when (result) {
                    is AuthResult.Success -> speak("A new code is on its way.")
                    is AuthResult.Failure -> speak(result.message)
                }
            }
        }
    }

    private fun goToMainActivity() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}
