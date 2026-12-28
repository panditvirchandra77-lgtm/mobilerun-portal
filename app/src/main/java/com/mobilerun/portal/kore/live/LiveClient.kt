package com.mobilerun.portal.kore.live

import android.util.Log
import com.mobilerun.portal.kore.KoreLog
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** One Gemini Live WebSocket session. Callbacks arrive on OkHttp's thread. */
class LiveClient(private val http: OkHttpClient) {

    interface Listener {
        fun onEvent(event: LiveEvent)

        /** [problem] is null when we closed it ourselves. */
        fun onClosed(problem: String?)
    }

    @Volatile private var socket: WebSocket? = null
    /** True only after the server's setupComplete; nothing but setup may go out before it. */
    @Volatile private var ready = false

    fun connect(apiKey: String, setup: LiveProtocol.Setup, listener: Listener) {
        close()
        // The key goes in a header, not the URL, so it never shows up in logs.
        val request = Request.Builder()
            .url(URL)
            .header("x-goog-api-key", apiKey)
            .build()
        ready = false
        val ws = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(KoreLog.TAG, "live socket open")
            }

            override fun onMessage(webSocket: WebSocket, text: String) = deliver(text)

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = deliver(bytes.utf8())

            private fun deliver(text: String) {
                if (socket == null) return
                val events = LiveProtocol.parse(text)
                if (events.any { it is LiveEvent.SetupComplete }) ready = true
                events.forEach(listener::onEvent)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                report(webSocket, code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = report(webSocket, code, reason)

            private fun report(webSocket: WebSocket, code: Int, reason: String) {
                if (socket !== webSocket) return
                socket = null
                val problem = LiveProtocol.describeClose(code, reason)
                Log.w(KoreLog.TAG, "live socket closed: $problem")
                listener.onClosed(problem)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket !== webSocket) return
                socket = null
                val body = runCatching { response?.peekBody(400)?.string() }.getOrNull().orEmpty()
                    .replace(Regex("\\s+"), " ")
                var problem = LiveProtocol.describeFailure(response?.code, t)
                if (body.isNotBlank()) problem += " body: $body"
                Log.w(KoreLog.TAG, "live socket failed: $problem")
                listener.onClosed(problem)
            }
        })
        socket = ws
        // Queued first, so setup is the first frame on the wire (WS 1007 otherwise).
        ws.send(LiveProtocol.setupMessage(setup))
    }

    fun send(message: String) {
        if (!ready) return
        socket?.send(message)
    }

    fun sendImage(jpeg: ByteArray) {
        if (!ready) return
        socket?.send(LiveProtocol.imageMessage(jpeg))
    }

    fun sendAudio(pcm: ByteArray) {
        if (!ready) return
        socket?.send(LiveProtocol.audioMessage(pcm))
    }

    fun close() {
        ready = false
        val current = socket ?: return
        socket = null
        current.close(1000, null)
    }

    private companion object {
        const val URL = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }
}
