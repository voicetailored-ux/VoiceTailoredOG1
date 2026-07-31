package com.voiceassist.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Base64
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * "Hey Tailor, what am I looking at?" / "describe my surroundings"
 *
 * This is a real, working capture-and-describe flow, but ships as a
 * plain PreviewView with no shutter countdown or framing guidance —
 * genuinely useful accessibility apps in this space (e.g. Be My Eyes,
 * Seeing AI) put a lot of design work into helping a blind user aim
 * the camera correctly. Consider that the next investment here.
 */
class DescribeSurroundingsActivity : AppCompatActivity() {

    private lateinit var tts: TextToSpeech
    private var imageCapture: ImageCapture? = null

    // Shared, longer-timeout client (see AiActionPlanner for why the
    // 10s OkHttp default is too tight for an AI image-description call)
    // instead of a fresh short-timeout OkHttpClient() built per request.
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_describe)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts.language = Locale.getDefault()
                SpeechSettings.apply(this, tts)
                tts.speak("Hold your phone up. Taking a picture now.", TextToSpeech.QUEUE_FLUSH, null, null)
            }
        }
        startCamera()
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = androidx.camera.core.Preview.Builder().build().also {
                it.setSurfaceProvider(findViewById<PreviewView>(R.id.previewView).surfaceProvider)
            }
            imageCapture = ImageCapture.Builder().build()
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                // Give the camera a moment to focus/expose before capturing.
                findViewById<PreviewView>(R.id.previewView).postDelayed({ capture() }, 1200)
            } catch (e: Exception) {
                finishWithMessage("Sorry, I couldn't open the camera.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun capture() {
        val capture = imageCapture ?: return finishWithMessage("Camera wasn't ready.")
        capture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val base64 = imageProxyToBase64(image)
                image.close()
                describeImage(base64)
            }

            override fun onError(exception: ImageCaptureException) {
                finishWithMessage("Sorry, I couldn't take the picture.")
            }
        })
    }

    private fun imageProxyToBase64(image: ImageProxy): String {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        // NOTE: this is the raw JPEG bytes from ImageCapture's default
        // output format; re-encode/resize here if your backend needs a
        // smaller payload.
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun describeImage(base64Jpeg: String) {
        val body = JSONObject().apply {
            put("image_base64", base64Jpeg)
            put(
                "prompt",
                "Describe this scene concisely for a blind person: what's in front of " +
                    "them, any text or signs, and anything relevant to their safety " +
                    "(e.g. steps, obstacles, traffic)."
            )
        }.toString().toRequestBody("application/json".toMediaType())

        val request = Request.Builder().url(BackendConfig.DESCRIBE_URL).post(body).build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                finishWithMessage("Sorry, I couldn't reach the AI to describe that.")
            }

            override fun onResponse(call: Call, response: Response) {
                val description = try {
                    JSONObject(response.body?.string() ?: "{}").optString("description", "I couldn't describe that.")
                } catch (e: Exception) {
                    "I couldn't describe that."
                }
                finishWithMessage(description)
            }
        })
    }

    private fun finishWithMessage(message: String) {
        runOnUiThread {
            tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, null)
        }
        // Give TTS a moment to actually say it before the activity closes.
        findViewById<PreviewView>(R.id.previewView).postDelayed({ finish() }, 6000)
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }

    companion object {
        fun launch(context: Context) {
            context.startActivity(
                Intent(context, DescribeSurroundingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
