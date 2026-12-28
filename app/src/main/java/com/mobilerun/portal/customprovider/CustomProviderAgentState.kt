package com.mobilerun.portal.customprovider

import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/** Process-wide state shared between the agent service and the UI card. */
object CustomProviderAgentState {
    private const val MAX_LOG_LINES = 300

    fun interface Listener {
        fun onStateChanged(running: Boolean, log: List<String>)
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val lines = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile
    var running: Boolean = false
        private set

    fun setRunning(value: Boolean) {
        running = value
        notifyListeners()
    }

    /** Called with the final summary of every run (done text, "stopped", error). Any thread. */
    fun interface ResultListener {
        fun onResult(summary: String)
    }

    private val resultListeners = CopyOnWriteArraySet<ResultListener>()

    @Volatile
    private var reported = true

    @Volatile
    var lastResult: String = ""
        private set

    fun addResultListener(l: ResultListener) { resultListeners.add(l) }
    fun removeResultListener(l: ResultListener) { resultListeners.remove(l) }

    fun beginRun() { reported = false; lastResult = "" }

    fun finishedWith(summary: String) {
        if (reported) return
        reported = true
        lastResult = summary
        resultListeners.forEach { runCatching { it.onResult(summary) } }
    }

    /** Ends a run; reports "stopped" if the loop ended without a result. */
    fun endRun() { finishedWith("stopped before finishing") }

    /** Latest log lines (for short spoken progress). */
    fun tail(n: Int): List<String> = synchronized(lines) { lines.toList().takeLast(n) }

    fun log(line: String) {
        synchronized(lines) {
            lines.addLast("${timeFmt.format(Date())} $line")
            while (lines.size > MAX_LOG_LINES) lines.removeFirst()
        }
        notifyListeners()
    }

    fun clear() {
        synchronized(lines) { lines.clear() }
        lastResult = ""
        notifyListeners()
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    fun addListener(l: Listener) {
        listeners.add(l)
        val r = running
        val s = snapshot()
        main.post { l.onStateChanged(r, s) }
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    private fun notifyListeners() {
        val r = running
        val s = snapshot()
        main.post { listeners.forEach { it.onStateChanged(r, s) } }
    }
}
