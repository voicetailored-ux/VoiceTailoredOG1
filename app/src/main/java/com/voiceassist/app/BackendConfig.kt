package com.voiceassist.app

/**
 * Update ONLY this one value once you've deployed backend-example/server.js
 * somewhere real. Previously the backend URL was hardcoded separately in
 * several files — easy to update some but not all and end up with a silent
 * mismatch. Now there's exactly one place to change.
 */
object BackendConfig {
    private const val BASE_URL = "https://your-backend.example.com"
    const val PLAN_URL = "$BASE_URL/plan"
    const val DESCRIBE_URL = "$BASE_URL/describe"

    // Account sign-up/sign-in — see AuthApiClient.kt and the "Setting up
    // accounts" section of the README for what backend-example/server.js
    // needs (Twilio credentials) before these actually work.
    const val AUTH_SIGNUP_URL = "$BASE_URL/auth/signup"
    const val AUTH_VERIFY_URL = "$BASE_URL/auth/verify"
    const val AUTH_RESEND_URL = "$BASE_URL/auth/resend"
    const val AUTH_LOGIN_URL = "$BASE_URL/auth/login"
}
