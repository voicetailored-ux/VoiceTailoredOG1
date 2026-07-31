package com.voiceassist.app

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class AuthResult {
    /** token is null for signUp (account isn't verified/session-worthy yet), present for verifyCode/logIn. */
    data class Success(val token: String? = null) : AuthResult()
    data class Failure(val message: String) : AuthResult()
}

/**
 * Talks to backend-example/server.js's auth endpoints. Kept separate
 * from AiActionPlanner/VisionScreenDescriber since this is a different
 * concern (identity, not the assistant itself) even though it's the
 * same backend deployment.
 *
 * Phone numbers are sent/expected in E.164 format (e.g. +15551234567);
 * PhoneValidation below is the single source of truth for that format
 * on the client side, matching what the backend validates too.
 */
object AuthApiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun signUp(phone: String, password: String, onResult: (AuthResult) -> Unit) {
        post(BackendConfig.AUTH_SIGNUP_URL, JSONObject().apply {
            put("phone", phone)
            put("password", password)
        }, onResult)
    }

    fun verifyCode(phone: String, code: String, onResult: (AuthResult) -> Unit) {
        post(BackendConfig.AUTH_VERIFY_URL, JSONObject().apply {
            put("phone", phone)
            put("code", code)
        }, onResult)
    }

    fun resendCode(phone: String, onResult: (AuthResult) -> Unit) {
        post(BackendConfig.AUTH_RESEND_URL, JSONObject().apply {
            put("phone", phone)
        }, onResult)
    }

    fun logIn(phone: String, password: String, onResult: (AuthResult) -> Unit) {
        post(BackendConfig.AUTH_LOGIN_URL, JSONObject().apply {
            put("phone", phone)
            put("password", password)
        }, onResult)
    }

    private fun post(url: String, body: JSONObject, onResult: (AuthResult) -> Unit) {
        val request = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onResult(AuthResult.Failure("Couldn't reach Tailor's servers — check your connection and try again."))
            }

            override fun onResponse(call: Call, response: Response) {
                val json = try {
                    JSONObject(response.body?.string() ?: "{}")
                } catch (e: Exception) {
                    onResult(AuthResult.Failure("Something went wrong on Tailor's end."))
                    return
                }
                if (response.isSuccessful && json.optBoolean("ok", false)) {
                    onResult(AuthResult.Success(json.optString("token").ifBlank { null }))
                } else {
                    onResult(AuthResult.Failure(json.optString("error", "Something went wrong. Please try again.")))
                }
            }
        })
    }
}

/**
 * Client-side phone number validation, mirroring what the backend
 * checks — kept in sync manually since there's no shared code between
 * the app and backend-example/server.js. E.164: a leading +, then
 * 8-15 digits, first digit non-zero.
 */
object PhoneValidation {
    private val E164 = Regex("^\\+[1-9]\\d{7,14}$")

    fun isValid(phone: String): Boolean = E164.matches(phone.trim())

    /** Loose "did you forget your country code" nudge — not a hard requirement beyond isValid(). */
    fun hint(): String = "Include your country code, e.g. +15551234567."
}
