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

/**
 * Free fallback for screens whose accessibility tree is too sparse to
 * read as text (WebViews, games, custom UI toolkits). This is
 * distinct from the premium "what am I looking at?" camera feature —
 * this one describes the phone's own screen, not the world around the
 * user, and it's a core reliability fix rather than a paid extra.
 */
object VisionScreenDescriber {
    // See AiActionPlanner for why the 10s default read timeout isn't
    // used here — image description calls routinely take longer.
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    fun describe(base64Jpeg: String, callback: (String) -> Unit) {
        val body = JSONObject().apply {
            put("image_base64", base64Jpeg)
            put(
                "prompt",
                "This is a screenshot of an Android app screen for a blind user's voice " +
                    "assistant. List the visible buttons, fields, and text content plainly " +
                    "so the assistant can decide what to tap or read aloud."
            )
        }.toString().toRequestBody("application/json".toMediaType())

        client.newCall(Request.Builder().url(BackendConfig.DESCRIBE_URL).post(body).build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback("Couldn't get a visual description of this screen.")
            }

            override fun onResponse(call: Call, response: Response) {
                val description = try {
                    JSONObject(response.body?.string() ?: "{}").optString("description", "Couldn't describe this screen.")
                } catch (e: Exception) {
                    "Couldn't describe this screen."
                }
                callback(description)
            }
        })
    }
}
