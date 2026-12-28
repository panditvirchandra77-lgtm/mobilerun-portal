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
        /** 1.1.3: no fixed 1.5 s sleep any more; wait until the screen changes and settles (cap). */
        private const val SETTLE_MIN_MS = 250L
        private const val SETTLE_MAX_MS = 1500L
        private const val SETTLE_POLL_MS = 120L
        private const val SETTLE_IDLE_MS = 700L
        private const val BATCH_GAP_MS = 350L
        private const val MAX_BATCH = 5
        private const val MAX_ELEMENTS = 60
        private const val HISTORY_STEPS = 6
        private const val RETRY_NUDGE =
            "Your last reply was cut off or was not valid JSON. Reply again with ONE short JSON object only, " +
                "no prose, no markdown: {\"t\":\"<=8 words\",\"a\":[<1-3 actions>]}"

        fun start(context: Context, goal: String) {
            val i = Intent(context, CustomProviderAgentService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_GOAL, goal)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i) else context.startService(i)
            } catch (e: Exception) {
                // 1.1.3: started from the background (e.g. by Kore while another app is on top):
                // Kore's microphone foreground service keeps the process in the foreground, so a
                // plain start works; the loop then runs without its own notification.
                Log.w(TAG, "startForegroundService refused (${e.javaClass.simpleName}), using startService")
                try { context.startService(i) } catch (e2: Exception) {
                    CustomProviderAgentState.log("Could not start brain: ${e2.javaClass.simpleName}")
                }
            }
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
Android phone agent. Input: GOAL, recent STEPS, SCREEN as lines `[i] Kind "text" x,y flags` (flags: c=clickable e=editable s=scrollable on/off=checkbox).
Reply ONLY one compact JSON object, no markdown:
{"t":"<=10 words","a":[<1-5 actions>]}
Actions:
 {"type":"tap","index":N} | {"type":"tap","x":X,"y":Y}
 {"type":"type","text":"..","clear":true}  (types into the focused field)
 {"type":"swipe","direction":"up|down|left|right"}  (up = scroll down)
 {"type":"key","key":"back|home|enter|recents"}
 {"type":"open_app","package":"com.x.y"}
 {"type":"wait","seconds":1}
 {"type":"done","summary":".."}
Batch several actions in "a" ONLY when sure the screen will not change between them (e.g. tap field, type, enter). Index taps refer to THIS screen, so put at most one index tap and put it first. Prefer open_app when the package is known. When finished or impossible: done. Never ask questions.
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
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "startForeground refused: ${e.javaClass.simpleName}")
        }
    }

    // ---------------------------------------------------------------- loop

    private fun runLoop(goal: String) {
        val log = CustomProviderAgentState::log
        CustomProviderAgentState.beginRun()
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
            client.warmUp() // keep-alive TLS connection opens while the first screen is read
            val model = config.model
            val wantScreenshot = config.sendScreenshot
            val maxTokens = config.maxTokens
            val allowBatch = config.allowBatch
            log("Run: model=$model, goal=\"${goal.take(120)}\"")

            val history = mutableListOf<String>()
            var prevSig: String? = null
            var cachedShot: String? = null
            val runStart = System.currentTimeMillis()
            for (step in 1..MAX_STEPS) {
                if (stopRequested) { log("Stopped"); return }

                val service = MobilerunAccessibilityService.getInstance()
                if (service == null) {
                    log("Accessibility service is not enabled - enable Portal accessibility and retry")
                    return
                }

                val tScreen = System.currentTimeMillis()
                val elements = readElements(service, step)
                val sig = signature(elements)
                val unchanged = prevSig != null && sig == prevSig
                val screen = describeScreen(service, elements)

                var screenshotB64: String? = null
                if (wantScreenshot) {
                    // Same screen as last step: reuse the last screenshot instead of capturing again.
                    screenshotB64 = if (unchanged && cachedShot != null) cachedShot else takeScreenshot(service)
                    cachedShot = screenshotB64
                    if (screenshotB64 == null) log("Step $step: screenshot unavailable, continuing with tree only")
                }
                val screenMs = System.currentTimeMillis() - tScreen

                val userText = buildString {
                    append("GOAL: ").append(goal).append('\n')
                    append("STEP ").append(step).append('/').append(MAX_STEPS).append('\n')
                    if (history.isNotEmpty()) {
                        append("STEPS:\n")
                        history.takeLast(HISTORY_STEPS).forEach { append(it).append('\n') }
                    }
                    if (unchanged) append("NOTE: last action did not change the screen; try something else.\n")
                    append("SCREEN:\n").append(screen)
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

                log("Step $step: thinking… (${elements.size} el → ${screen.length} chars)")
                val tModel = System.currentTimeMillis()
                val reply = try {
                    client.chat(model, messages, maxTokens)
                } catch (e: Exception) {
                    if (stopRequested) { log("Stopped"); return }
                    log("Step $step: model call failed after ${System.currentTimeMillis() - tModel} ms: ${e.message}")
                    history.add("$step: model call failed")
                    if (step >= 2 && history.takeLast(3).count { it.contains("model call failed") } >= 3) {
                        log("Giving up after 3 consecutive model errors"); return
                    }
                    continue
                }
                var modelMs = System.currentTimeMillis() - tModel
                if (stopRequested) { log("Stopped"); return }

                // 1.1.3-fix: cut-off / messy replies are salvaged (complete actions kept) or retried once
                // with a "one short JSON" nudge instead of wasting the step.
                val cutOff = client.lastFinishReason == "length" || reply.contains("length limit", ignoreCase = true)
                var parsed = ReplyParser.parse(reply)
                if (parsed == null) {
                    log("Step $step: reply ${if (cutOff) "cut off" else "not JSON"} (${modelMs} ms), retrying once: ${reply.take(120)}")
                    val retryMessages = JSONArray(messages.toString()).apply {
                        put(JSONObject().put("role", "assistant").put("content", reply.take(300)))
                        put(JSONObject().put("role", "user").put("content", RETRY_NUDGE))
                    }
                    val retryTokens = if (maxTokens <= 0) 0 else maxOf(maxTokens, CustomProviderConfig.DEFAULT_MAX_TOKENS)
                    val t2 = System.currentTimeMillis()
                    val reply2 = try {
                        client.chat(model, retryMessages, retryTokens)
                    } catch (e: Exception) {
                        if (stopRequested) { log("Stopped"); return }
                        log("Step $step: retry failed: ${e.message}")
                        ""
                    }
                    modelMs += System.currentTimeMillis() - t2
                    if (stopRequested) { log("Stopped"); return }
                    parsed = ReplyParser.parse(reply2)
                    if (parsed == null) {
                        log("Step $step: could not parse reply after retry (${modelMs} ms): ${reply2.take(160)}")
                        history.add("$step: invalid reply (must be ONE short JSON object)")
                        continue
                    }
                } else if (parsed.salvaged) {
                    log("Step $step: reply ${if (cutOff) "cut off" else "had extra text"}; using ${parsed.actions.size} complete action(s)")
                }
                val thought = parsed.thought
                val all = parsed.actions
                val actions = if (allowBatch) all.take(MAX_BATCH) else all.take(1)
                if (thought.isNotBlank()) log("Step $step: ${thought.take(200)}")

                val tAct = System.currentTimeMillis()
                var finished = false
                val results = mutableListOf<String>()
                for ((i, action) in actions.withIndex()) {
                    if (stopRequested) break
                    val type = action.optString("type").lowercase()
                    if (type == "done") {
                        log("DONE: ${action.optString("summary").take(400)}")
                        CustomProviderAgentState.finishedWith(action.optString("summary").take(400))
                        finished = true
                        break
                    }
                    // Index taps belong to the screen the model saw; skip them once the screen moved.
                    if (i > 0 && action.has("index") && signature(readElements(service, step)) != sig) {
                        results.add("$type skipped (screen changed)")
                        break
                    }
                    val result = execute(service, action, elements)
                    results.add("$type ${action.toCompactParams()} -> $result")
                    if (result.startsWith("error")) break
                    if (i < actions.size - 1) sleepInterruptibly(BATCH_GAP_MS)
                }
                if (finished) {
                    log("Total ${(System.currentTimeMillis() - runStart) / 1000.0}s in $step step(s)")
                    return
                }
                val settleMs = waitForSettle(service, sig)
                val actMs = System.currentTimeMillis() - tAct
                val line = results.joinToString("; ")
                log("Step $step: $line")
                log("Step $step ⏱ model ${modelMs}ms · device ${screenMs + actMs}ms (screen ${screenMs}, act ${actMs - settleMs}, settle ${settleMs})")
                history.add("$step: ${line.take(160)}")
                prevSig = sig
            }
            log("Reached max steps ($MAX_STEPS)")
            CustomProviderAgentState.finishedWith("max steps reached")
        } catch (e: Throwable) {
            Log.e(TAG, "agent loop crashed", e)
            log("Agent error: ${e.message}")
            CustomProviderAgentState.finishedWith("error: ${e.message}")
        } finally {
            CustomProviderAgentState.endRun()
            activeClient = null
            val main = android.os.Handler(mainLooper)
            main.post { finish() }
        }
    }

    private fun readElements(service: MobilerunAccessibilityService, step: Int): List<ElementNode> =
        try {
            flatten(service.getVisibleElements())
        } catch (e: Exception) {
            CustomProviderAgentState.log("Step $step: could not read screen: ${e.message}")
            emptyList()
        }

    /** Cheap fingerprint of what is on screen (index, text, position of every listed node). */
    private fun signature(elements: List<ElementNode>): String {
        var h = 17L
        for (e in elements) {
            if (e.overlayIndex <= 0) continue
            h = h * 31 + e.overlayIndex
            h = h * 31 + e.text.hashCode()
            h = h * 31 + e.rect.centerX()
            h = h * 31 + e.rect.centerY()
        }
        return "${elements.size}:$h"
    }

    /**
     * Replaces the old fixed 1.5 s sleep: returns as soon as the screen differs from [before] and
     * stays the same for one poll, or after SETTLE_MAX_MS. Returns the time waited.
     */
    private fun waitForSettle(service: MobilerunAccessibilityService, before: String): Long {
        val t0 = System.currentTimeMillis()
        sleepInterruptibly(SETTLE_MIN_MS)
        var last: String? = null
        while (!stopRequested && System.currentTimeMillis() - t0 < SETTLE_MAX_MS) {
            val now = try { signature(flatten(service.getVisibleElements())) } catch (_: Exception) { break }
            if (now != before && now == last) break
            // Nothing moved for a while (e.g. typing into a field that keeps the same layout): go on.
            if (now == before && last == before && System.currentTimeMillis() - t0 >= SETTLE_IDLE_MS) break
            last = now
            sleepInterruptibly(SETTLE_POLL_MS)
        }
        return System.currentTimeMillis() - t0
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

    private fun shortKind(className: String): String {
        val c = className.substringAfterLast('.')
        return when {
            c.contains("Button") -> "Btn"
            c.contains("EditText") -> "Edit"
            c.contains("CheckBox") || c.contains("Switch") || c.contains("Toggle") -> "Chk"
            c.contains("Image") -> "Img"
            c.contains("TextView") -> "Txt"
            c.contains("RecyclerView") || c.contains("ListView") || c.contains("ScrollView") -> "List"
            c.contains("Layout") || c == "View" || c.contains("ViewGroup") -> "View"
            else -> c.take(12)
        }
    }

    /**
     * 1.1.3 compact screen: only visible nodes that are interactive or carry text, short kind names,
     * one-letter flags, text cut to 40 chars, duplicate labels dropped, max MAX_ELEMENTS lines.
     */
    private fun describeScreen(service: MobilerunAccessibilityService, elements: List<ElementNode>): String {
        val sb = StringBuilder()
        try {
            val st = service.getPhoneState()
            sb.append("app ").append(st.packageName ?: "?")
            if (st.keyboardVisible) sb.append(", keyboard up")
            val b = service.getScreenBounds()
            sb.append(", ").append(b.width()).append('x').append(b.height()).append('\n')
        } catch (_: Exception) {
        }
        val seenText = HashSet<String>()
        var count = 0
        var skipped = 0
        for (e in elements) {
            if (e.overlayIndex <= 0) continue
            val info = e.nodeInfo
            val clickable = try { info.isClickable || info.isLongClickable } catch (_: Exception) { false }
            val editable = try { info.isEditable } catch (_: Exception) { false }
            val scrollable = try { info.isScrollable } catch (_: Exception) { false }
            val visible = try { info.isVisibleToUser } catch (_: Exception) { true }
            if (!visible) continue
            val checked = try { if (info.isCheckable) (if (info.isChecked) " on" else " off") else "" } catch (_: Exception) { "" }
            val text = e.text.replace('\n', ' ').trim().take(40)
            val interactive = clickable || editable || scrollable
            if (!interactive && text.isBlank()) continue
            // A plain label repeating text already listed (usually the child of a button) adds nothing.
            if (!interactive && !seenText.add(text)) continue
            if (interactive && text.isNotBlank()) seenText.add(text)
            if (count >= MAX_ELEMENTS) { skipped++; continue }
            sb.append('[').append(e.overlayIndex).append("] ").append(shortKind(e.className))
            if (text.isNotBlank()) sb.append(" \"").append(text).append('"')
            sb.append(' ').append(e.rect.centerX()).append(',').append(e.rect.centerY())
            val flags = (if (clickable) "c" else "") + (if (editable) "e" else "") + (if (scrollable) "s" else "")
            if (flags.isNotEmpty()) sb.append(' ').append(flags)
            sb.append(checked).append('\n')
            count++
        }
        if (skipped > 0) sb.append("(+").append(skipped).append(" more, scroll to see)\n")
        if (count == 0) sb.append("(no accessible elements; use coordinates or a screenshot)\n")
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

    /** Kept for callers/tests of 1.1.3; see [ReplyParser]. */
    internal fun parseActions(reply: String): Pair<String, List<JSONObject>>? =
        ReplyParser.parse(reply)?.let { it.thought to it.actions }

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
