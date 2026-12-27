package com.mobilerun.portal.customprovider

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Minimal OpenAI-compatible client (GET /models, POST /chat/completions). */
class CustomProviderClient(
    private val baseUrl: String,
    private val apiKey: String,
    timeoutSeconds: Long = 60,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var currentCall: Call? = null

    fun cancel() {
        currentCall?.cancel()
    }

    private fun url(path: String) = baseUrl.trim().trimEnd('/') + path

    private fun Request.Builder.auth(): Request.Builder {
        if (apiKey.isNotEmpty()) header("Authorization", "Bearer $apiKey")
        return this
    }

    /** Returns a human-readable result; throws on transport errors. */
    fun testModels(): Pair<Boolean, String> {
        val req = Request.Builder().url(url("/models")).auth().get().build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) return false to "HTTP ${resp.code}: ${body.take(200)}"
            val ids = try {
                val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }
            } catch (_: Exception) {
                emptyList()
            }
            return true to if (ids.isEmpty()) "OK (HTTP ${resp.code})" else "OK: ${ids.size} model(s): ${ids.take(5).joinToString()}"
        }
    }

    /** Sends a chat completion and returns the assistant message content. */
    fun chat(model: String, messages: JSONArray): String {
        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.2)
            put("stream", false)
        }
        val req = Request.Builder()
            .url(url("/chat/completions"))
            .auth()
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val call = http.newCall(req)
        currentCall = call
        try {
            call.execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${body.take(300)}")
                val json = JSONObject(body)
                val choice = json.optJSONArray("choices")?.optJSONObject(0)
                    ?: throw IllegalStateException("No choices in response: ${body.take(300)}")
                val msg = choice.optJSONObject("message")
                val content = msg?.opt("content")
                return when (content) {
                    is String -> content
                    is JSONArray -> (0 until content.length()).joinToString("") {
                        content.optJSONObject(it)?.optString("text").orEmpty()
                    }
                    else -> ""
                }
            }
        } finally {
            currentCall = null
        }
    }
}
