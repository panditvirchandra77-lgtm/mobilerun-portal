package com.mobilerun.portal.customprovider

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Minimal OpenAI-compatible client (GET /models, POST /chat/completions).
 *
 * 1.1.3 speed: one process-wide OkHttpClient with a keep-alive connection pool, so every step
 * reuses the same TLS connection to the gateway instead of a fresh handshake; [warmUp] opens it
 * while the first screen is being read. Short-answer params (max_tokens, low reasoning) are sent
 * and dropped automatically if the gateway rejects them.
 */
class CustomProviderClient(
    private val baseUrl: String,
    private val apiKey: String,
    timeoutSeconds: Long = 60,
) {
    companion object {
        private val shared: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
                .retryOnConnectionFailure(true)
                .build()
        }

        /** Set once a gateway answered 400 to the extra short-answer params. */
        @Volatile
        private var extrasRejected = false
    }

    private val http = shared.newBuilder()
        .connectTimeout(minOf(timeoutSeconds, 15), TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var currentCall: Call? = null

    /** finish_reason of the last chat ("stop", "length", …; "" if the gateway sent none). */
    @Volatile
    var lastFinishReason: String = ""
        private set

    fun cancel() {
        currentCall?.cancel()
    }

    private fun url(path: String) = baseUrl.trim().trimEnd('/') + path

    private fun Request.Builder.auth(): Request.Builder {
        if (apiKey.isNotEmpty()) header("Authorization", "Bearer $apiKey")
        return this
    }

    /** Opens the keep-alive connection in the background (result ignored). */
    fun warmUp() {
        Thread({
            try {
                http.newCall(Request.Builder().url(url("/models")).auth().get().build()).execute().close()
            } catch (_: Exception) {
            }
        }, "custom-provider-warmup").start()
    }

    /** Model ids from GET /models (empty on error). */
    fun listModels(): List<String> {
        try {
            val req = Request.Builder().url(url("/models")).auth().get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: JSONArray()
                return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotBlank() } }
            }
        } catch (_: Exception) {
            return emptyList()
        }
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

    /** Round-trip time of a 1-token chat for [model], or -1 on error. Used by the model picker. */
    fun ping(model: String): Long {
        val t0 = System.currentTimeMillis()
        return try {
            val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with: OK"))
            chat(model, msgs, maxTokens = 5)
            System.currentTimeMillis() - t0
        } catch (_: Exception) {
            -1
        }
    }

    /** Sends a chat completion and returns the assistant message content. */
    fun chat(model: String, messages: JSONArray, maxTokens: Int = 0): String {
        return try {
            chatOnce(model, messages, maxTokens, withExtras = !extrasRejected)
        } catch (e: HttpError) {
            if (e.code == 400 && !extrasRejected && maxTokens > 0) {
                extrasRejected = true
                chatOnce(model, messages, maxTokens, withExtras = false)
            } else throw e
        }
    }

    private class HttpError(val code: Int, msg: String) : IllegalStateException(msg)

    private fun chatOnce(model: String, messages: JSONArray, maxTokens: Int, withExtras: Boolean): String {
        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.1)
            put("stream", false)
            if (maxTokens > 0) {
                put("max_tokens", maxTokens)
                if (withExtras) put("reasoning_effort", "low")
            }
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
                if (!resp.isSuccessful) throw HttpError(resp.code, "HTTP ${resp.code}: ${body.take(300)}")
                val json = JSONObject(body)
                val choice = json.optJSONArray("choices")?.optJSONObject(0)
                    ?: throw IllegalStateException("No choices in response: ${body.take(300)}")
                lastFinishReason = choice.optString("finish_reason", "")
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
