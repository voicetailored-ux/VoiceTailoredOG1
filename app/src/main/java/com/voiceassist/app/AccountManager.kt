package com.voiceassist.app

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Local session state for the phone-number + password account system —
 * SignInActivity is the only thing that writes here, but the phone
 * number/session token are read wherever the app needs to know "is
 * someone signed in" (currently just MainActivity's launch gate).
 *
 * This is a separate concept from SubscriptionManager: an account is an
 * identity (who's using the app), a subscription is an entitlement
 * (whether they've paid). Right now nothing on the backend ties the two
 * together server-side — see the README's "still genuinely open" list —
 * so for now they're just two independent gates MainActivity checks in
 * sequence: signed in, then subscribed.
 *
 * Storage is encrypted (EncryptedSharedPreferences) rather than plain
 * SharedPreferences like most of this app's other prefs, since a phone
 * number + session token is meaningfully more sensitive than a UI
 * toggle like speech rate. If key-store-backed encryption genuinely
 * isn't available on a device (some emulators, some very old/broken
 * OEM images), this falls back to plain SharedPreferences rather than
 * making sign-in impossible — an availability/confidentiality tradeoff
 * worth reconsidering if that fallback path ever actually gets hit in
 * practice; logged loudly so it's not a silent downgrade.
 */
object AccountManager {
    private const val PREFS_FILE = "tailor_account_secure"
    private const val KEY_PHONE = "phone_number"
    private const val KEY_TOKEN = "session_token"

    // Building this involves an Android Keystore round-trip (MasterKey)
    // plus setting up Tink's keysets (EncryptedSharedPreferences) — real
    // work, not free like a plain SharedPreferences lookup. isLoggedIn()
    // gets called from MainActivity's onCreate() on the main thread on
    // every cold start, so redoing that work on every single call instead
    // of once per process would be an avoidable stutter. applicationContext
    // is stable for the process's lifetime, so caching per-process is safe.
    @Volatile private var cachedPrefs: SharedPreferences? = null

    private fun prefs(context: Context): SharedPreferences {
        cachedPrefs?.let { return it }
        return synchronized(this) {
            cachedPrefs?.let { return it }
            val built = try {
                val masterKey = MasterKey.Builder(context.applicationContext)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context.applicationContext,
                    PREFS_FILE,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                Log.e(
                    "AccountManager",
                    "EncryptedSharedPreferences unavailable, falling back to unencrypted storage for the session", e
                )
                context.applicationContext.getSharedPreferences("tailor_account_fallback", Context.MODE_PRIVATE)
            }
            cachedPrefs = built
            built
        }
    }

    fun isLoggedIn(context: Context): Boolean =
        !prefs(context).getString(KEY_TOKEN, null).isNullOrBlank()

    fun currentPhone(context: Context): String? = prefs(context).getString(KEY_PHONE, null)

    fun sessionToken(context: Context): String? = prefs(context).getString(KEY_TOKEN, null)

    /** Call once sign-up verification or sign-in succeeds and the backend has returned a session token. */
    fun setSession(context: Context, phone: String, token: String) {
        prefs(context).edit()
            .putString(KEY_PHONE, phone)
            .putString(KEY_TOKEN, token)
            .apply()
    }

    /** Signs out on this device. The backend session token itself isn't revoked server-side yet — see README. */
    fun clearSession(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
