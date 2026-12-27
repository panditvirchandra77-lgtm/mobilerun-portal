package com.mobilerun.portal.customprovider

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import com.mobilerun.portal.R
import com.mobilerun.portal.api.ApiResponse
import com.mobilerun.portal.model.ElementNode
import com.mobilerun.portal.service.ActionDispatcher
import com.mobilerun.portal.service.GestureController
import com.mobilerun.portal.service.MobilerunAccessibilityService
import com.mobilerun.portal.ui.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Foreground service running an on-device agent loop against a user-supplied
 * OpenAI-compatible endpoint ("own brain"). Each step: read the accessibility
 * tree (+ optional screenshot), ask the model for one JSON action, execute it
 * through the existing ActionDispatcher / GestureController.
 */
class CustomProviderAgentService : Service() {

    companion object {
        private const val TAG = "CustomProviderAgent"
        const val ACTION_START = "com.mobilerun.portal.customprovider.START"
        const val ACTION_STOP = "com.mobilerun.portal.customprovider.STOP"
        const val EXTRA_GOAL = "goal"
        private const val CHANNEL_ID = "custom_provider_agent"
        private const val NOTIFICATION_ID = 0x6C17
        const val MAX_STEPS = 30
        private const val SETTLE_MS = 1500L
        private const val MAX_ELEMENTS = 150

        fun start(context: Context, goal: String) {
            val i = Intent(context, CustomProviderAgentService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_GOAL, goal)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i) else context.startService(i)
        }

        fun stop(context: Context) {
            stopRequested = true
            activeClient?.cancel()
            CustomProviderAgentState.log("Stop requested")
            val i = Intent(context, CustomProviderAgentService::class.java).setAction(ACTION_STOP)
            try {
                context.startService(i)
            } catch (e: Exception) {
                Log.w(TAG, "stop intent failed: ${e.message}")
            }
        }

        @Volatile
        private var stopRequested = false

        @Volatile
        private var activeClient: CustomProviderClient? = null

        val SYSTEM_PROMPT = """
You are an Android phone-control agent running on the user's device. You get a GOAL, the history of your previous steps, and the CURRENT SCREEN as a list of UI elements:
  [index] Class "text" @(centerX,centerY) flags
Reply with EXACTLY ONE JSON object and nothing else (no markdown), shape:
{"thought": "<short reasoning>", "action": {"type": "<type>", ...params}}
Allowed actions:
  {"type":"tap","index":N}                 tap element by its [index]
  {"type":"tap","x":X,"y":Y}               tap screen coordinates (pixels)
  {"type":"type","text":"...","clear":true} type into the focused field (tap the field first)
  {"type":"swipe","direction":"up|down|left|right"}  scroll/swipe the screen ("up" moves content up = scroll down)
  {"type":"swipe","x1":X,"y1":Y,"x2":X,"y2":Y,"duration":300}
  {"type":"key","key":"back|home|enter|recents"}
  {"type":"open_app","package":"com.example.app"}
  {"type":"wait","seconds":2}
  {"type":"done","summary":"<what was achieved or why it cannot be done>"}
Rules: one action per reply; prefer tap by index; use open_app when you know the package; when the goal is complete or impossible, reply with done. Never ask the user questions.
""".trimIndent()
    }

    @Volatile
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRequested = true
                activeClient?.cancel()
                if (worker?.isAlive != true) {
                    finish()
                }
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startInForeground()
                if (worker?.isAlive == true) {
                    CustomProviderAgentState.log("Agent already running")
                    return START_NOT_STICKY
                }
                val goal = intent.getStringExtra(EXTRA_GOAL).orEmpty().trim()
                stopRequested = false
                val t = Thread({ runLoop(goal) }, "custom-provider-agent")
                worker = t
                CustomProviderAgentState.setRunning(true)
                t.start()
            }
            else -> {
                startInForeground()
                finish()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopRequested = true
        activeClient?.cancel()
        CustomProviderAgentState.setRunning(false)
        super.onDestroy()
    }

    private fun finish() {
        CustomProviderAgentState.setRunning(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun startInForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Custom Provider agent", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val stopPi = PendingIntent.getService(
            this, 1,
            Intent(this, CustomProviderAgentService::class.java).setAction(ACTION_STOP),
            piFlags,
        )
        val openPi = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            piFlags,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Custom Provider agent running")
            .setContentText("Own-brain agent is controlling the device")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, "Stop", stopPi)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---------------------------------------------------------------- loop

    private fun runLoop(goal: String) {
        val log = CustomProviderAgentState::log
        try {
            val config = CustomProviderConfig(this)
            if (goal.isEmpty()) {
                log("No goal given"); return
            }
            val base = config.baseUrl
            if (base.isBlank()) {
                log("Base URL is empty"); return
            }
            val client = CustomProviderClient(base, config.apiKey, 60)
            activeClient = client
            val model = config.model
            val wantScreenshot = config.sendScreenshot
            log("Run: model=$model, goal=\"${goal.take(120)}\"")

            val history = mutableListOf<String>()
            for (step in 1..MAX_STEPS) {
                if (stopRequested) { log("Stopped"); return }

                val service = MobilerunAccessibilityService.getInstance()
                if (service == null) {
                    log("Accessibility service is not enabled - enable Portal accessibility and retry")
                    return
                }

                val elements = try {
                    flatten(service.getVisibleElements())
                } catch (e: Exception) {
                    log("Step $step: could not read screen: ${e.message}")
                    emptyList()
                }
                val screen = describeScreen(service, elements)

                var screenshotB64: String? = null
                if (wantScreenshot) {
                    screenshotB64 = takeScreenshot(service)
                    if (screenshotB64 == null) log("Step $step: screenshot unavailable, continuing with tree only")
                }

                val userText = buildString {
                    append("GOAL: ").append(goal).append("\n\n")
                    append("STEP ").append(step).append(" of ").append(MAX_STEPS).append("\n")
                    if (history.isNotEmpty()) {
                        append("PREVIOUS STEPS:\n")
                        history.takeLast(12).forEach { append("- ").append(it).append('\n') }
                        append('\n')
                    }
                    append("CURRENT SCREEN:\n").append(screen)
                }
                val messages = JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                    if (screenshotB64 != null) {
                        val parts = JSONArray()
                            .put(JSONObject().put("type", "text").put("text", userText))
                            .put(
                                JSONObject().put("type", "image_url").put(
                                    "image_url",
                                    JSONObject().put("url", "data:image/png;base64,$screenshotB64"),
                                )
                            )
                        put(JSONObject().put("role", "user").put("content", parts))
                    } else {
                        put(JSONObject().put("role", "user").put("content", userText))
                    }
                }

                log("Step $step: thinking… (${elements.size} elements)")
                val reply = try {
                    client.chat(model, messages)
                } catch (e: Exception) {
                    if (stopRequested) { log("Stopped"); return }
                    log("Step $step: model call failed: ${e.message}")
                    history.add("step $step: model call failed")
                    if (step >= 2 && history.takeLast(3).count { it.contains("model call failed") } >= 3) {
                        log("Giving up after 3 consecutive model errors"); return
                    }
                    continue
                }
                if (stopRequested) { log("Stopped"); return }

                val parsed = parseAction(reply)
                if (parsed == null) {
                    log("Step $step: could not parse reply: ${reply.take(160)}")
                    history.add("step $step: invalid reply (must be one JSON object)")
                    continue
                }
                val (thought, action) = parsed
                if (thought.isNotBlank()) log("Step $step: ${thought.take(200)}")
                val type = action.optString("type").lowercase()
                if (type == "done") {
                    log("DONE: ${action.optString("summary").take(400)}")
                    return
                }
                val result = execute(service, action, elements)
                log("Step $step: $type ${action.toCompactParams()} -> $result")
                history.add("step $step: $type ${action.toCompactParams()} -> $result")
                sleepInterruptibly(SETTLE_MS)
            }
            log("Reached max steps ($MAX_STEPS)")
        } catch (e: Throwable) {
            Log.e(TAG, "agent loop crashed", e)
            log("Agent error: ${e.message}")
        } finally {
            activeClient = null
            val main = android.os.Handler(mainLooper)
            main.post { finish() }
        }
    }

    private fun sleepInterruptibly(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (!stopRequested && System.currentTimeMillis() < end) {
            try { Thread.sleep(100) } catch (_: InterruptedException) { return }
        }
    }

    private fun JSONObject.toCompactParams(): String {
        val copy = JSONObject(this.toString())
        copy.remove("type")
        val s = copy.toString()
        return if (s.length > 120) s.take(117) + "..." else s
    }

    // ---------------------------------------------------------------- screen

    private fun flatten(roots: List<ElementNode>): List<ElementNode> {
        val out = mutableListOf<ElementNode>()
        val seen = Collections.newSetFromMap(IdentityHashMap<ElementNode, Boolean>())
        fun walk(n: ElementNode) {
            if (!seen.add(n)) return
            out.add(n)
            n.children.forEach { walk(it) }
        }
        roots.forEach { walk(it) }
        return out
    }

    private fun describeScreen(service: MobilerunAccessibilityService, elements: List<ElementNode>): String {
        val sb = StringBuilder()
        try {
            val st = service.getPhoneState()
            sb.append("app: ").append(st.appName ?: "?").append(" (").append(st.packageName ?: "?").append(")")
            sb.append(", keyboard: ").append(if (st.keyboardVisible) "visible" else "hidden")
            val b = service.getScreenBounds()
            sb.append(", screen: ").append(b.width()).append('x').append(b.height()).append('\n')
        } catch (_: Exception) {
        }
        var count = 0
        for (e in elements) {
            if (e.overlayIndex <= 0) continue
            val info = e.nodeInfo
            val clickable = try { info.isClickable || info.isLongClickable } catch (_: Exception) { false }
            val editable = try { info.isEditable } catch (_: Exception) { false }
            val scrollable = try { info.isScrollable } catch (_: Exception) { false }
            val checked = try { if (info.isCheckable) (if (info.isChecked) " checked" else " unchecked") else "" } catch (_: Exception) { "" }
            val text = e.text.replace('\n', ' ').take(60)
            if (!clickable && !editable && !scrollable && text.isBlank()) continue
            sb.append('[').append(e.overlayIndex).append("] ")
                .append(e.className.substringAfterLast('.'))
                .append(" \"").append(text).append("\" @(")
                .append(e.rect.centerX()).append(',').append(e.rect.centerY()).append(')')
            if (clickable) sb.append(" clickable")
            if (editable) sb.append(" editable")
            if (scrollable) sb.append(" scrollable")
            sb.append(checked).append('\n')
            if (++count >= MAX_ELEMENTS) { sb.append("… (truncated)\n"); break }
        }
        if (count == 0) sb.append("(no accessible elements; consider a screenshot or coordinates)\n")
        return sb.toString()
    }

    private fun takeScreenshot(service: MobilerunAccessibilityService): String? {
        return try {
            val r = service.takeScreenshotBase64(true).get(8, java.util.concurrent.TimeUnit.SECONDS)
            if (r.isNullOrEmpty() || r.startsWith("error")) null else r
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- actions

    internal fun parseAction(reply: String): Pair<String, JSONObject>? {
        val text = reply.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            val obj = JSONObject(text.substring(start, end + 1))
            val action = obj.optJSONObject("action")
                ?: if (obj.has("type")) obj else return null
            obj.optString("thought", "") to action
        } catch (_: Exception) {
            null
        }
    }

    private fun dispatcher(service: MobilerunAccessibilityService): ActionDispatcher? =
        try { service.getActionDispatcher() } catch (_: Exception) { null }

    private fun describe(r: ApiResponse?): String = when (r) {
        null -> "no dispatcher"
        is ApiResponse.Error -> "error: ${r.message.take(120)}"
        else -> "ok"
    }

    private fun execute(
        service: MobilerunAccessibilityService,
        action: JSONObject,
        elements: List<ElementNode>,
    ): String {
        val d = dispatcher(service)
        return when (action.optString("type").lowercase()) {
            "tap", "click" -> {
                val (x, y) = if (action.has("index")) {
                    val idx = action.optInt("index", -1)
                    val el = elements.firstOrNull { it.overlayIndex == idx }
                        ?: return "error: no element with index $idx"
                    el.rect.centerX() to el.rect.centerY()
                } else if (action.has("x") && action.has("y")) {
                    action.optInt("x") to action.optInt("y")
                } else return "error: tap needs index or x,y"
                if (d != null) describe(d.dispatch("tap", JSONObject().put("x", x).put("y", y), ActionDispatcher.Origin.HTTP))
                else if (GestureController.tap(x, y)) "ok" else "error: tap failed"
            }
            "type", "input" -> {
                val text = action.optString("text")
                val clear = action.optBoolean("clear", true)
                val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val r = d?.dispatch("keyboard/input", JSONObject().put("base64_text", b64).put("clear", clear), ActionDispatcher.Origin.HTTP)
                if (r == null || r is ApiResponse.Error) {
                    if (service.inputText(text, clear)) "ok (a11y fallback)" else describe(r)
                } else "ok"
            }
            "swipe", "scroll" -> {
                val b: Rect = service.getScreenBounds()
                val cx = b.centerX(); val cy = b.centerY()
                val dx = (b.width() * 0.35).toInt(); val dy = (b.height() * 0.3).toInt()
                val dir = action.optString("direction").lowercase()
                val coords = when {
                    action.has("x1") -> listOf(action.optInt("x1"), action.optInt("y1"), action.optInt("x2"), action.optInt("y2"))
                    dir == "up" -> listOf(cx, cy + dy, cx, cy - dy)
                    dir == "down" -> listOf(cx, cy - dy, cx, cy + dy)
                    dir == "left" -> listOf(cx + dx, cy, cx - dx, cy)
                    dir == "right" -> listOf(cx - dx, cy, cx + dx, cy)
                    else -> return "error: swipe needs direction or x1,y1,x2,y2"
                }
                val dur = action.optInt("duration", 400)
                if (d != null) describe(
                    d.dispatch(
                        "swipe",
                        JSONObject().put("startX", coords[0]).put("startY", coords[1])
                            .put("endX", coords[2]).put("endY", coords[3]).put("duration", dur),
                        ActionDispatcher.Origin.HTTP,
                    )
                ) else if (GestureController.swipe(coords[0], coords[1], coords[2], coords[3], dur)) "ok" else "error: swipe failed"
            }
            "key", "press" -> {
                val code = when (action.optString("key").lowercase()) {
                    "back" -> KeyEvent.KEYCODE_BACK
                    "home" -> KeyEvent.KEYCODE_HOME
                    "enter" -> KeyEvent.KEYCODE_ENTER
                    "recents", "app_switch" -> KeyEvent.KEYCODE_APP_SWITCH
                    else -> return "error: unknown key ${action.optString("key")}"
                }
                describe(d?.dispatch("keyboard/key", JSONObject().put("key_code", code), ActionDispatcher.Origin.HTTP))
            }
            "open_app", "app" -> {
                val pkg = action.optString("package")
                if (pkg.isBlank()) return "error: open_app needs package"
                describe(d?.dispatch("app", JSONObject().put("package", pkg), ActionDispatcher.Origin.HTTP))
            }
            "wait" -> {
                sleepInterruptibly((action.optDouble("seconds", 2.0).coerceIn(0.0, 10.0) * 1000).toLong())
                "ok"
            }
            else -> "error: unknown action type"
        }
    }
}
