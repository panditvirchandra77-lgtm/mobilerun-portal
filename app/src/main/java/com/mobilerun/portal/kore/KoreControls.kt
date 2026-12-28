package com.mobilerun.portal.kore

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.mobilerun.portal.R
import com.mobilerun.portal.ui.PressFeedback

/**
 * "🎤 Kore se bolo" controls shown inside the Nebula card: Gemini key field (saved encrypted,
 * never shown back), Live model id, and the talk/stop button with a status line.
 */
class KoreControls(private val activity: Activity) {
    private val app = activity.applicationContext
    private val vault = KoreVault(app)
    private lateinit var keyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var talk: MaterialButton
    private lateinit var status: TextView
    private lateinit var save: MaterialButton
    private val main = Handler(Looper.getMainLooper())
    /** Set while we wait for the permission dialog, so a grant starts Kore without a 2nd tap. */
    private var startAfterPermission = false
    /** "Starting…" shown right after a tap until the session reports something. */
    private var starting = false
    val view: View = build()

    private val listener = KoreSession.Listener { s -> render(s) }

    init {
        KoreSession.get(app).addListener(listener)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    private fun color(id: Int) = ContextCompat.getColor(activity, id)

    private fun field(hint: String, value: String, type: Int) = EditText(activity).apply {
        this.hint = hint
        setText(value)
        inputType = type
        isSingleLine = true
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(color(R.color.text_white))
        setHintTextColor(color(R.color.text_gray))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun build(): View {
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        talk = MaterialButton(activity).apply {
            text = "🎤 Kore se bolo"
            isAllCaps = false
            setOnClickListener { toggle() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        PressFeedback.apply(talk)
        col.addView(talk)
        status = TextView(activity).apply {
            setTextColor(color(R.color.text_gray))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        col.addView(status)

        val keyRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        keyInput = field(
            if (vault.hasKey()) "Gemini key •••••• (saved)" else "Gemini API key",
            "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        keyRow.addView(keyInput)
        save = PressFeedback.apply(MaterialButton(activity).apply {
            text = "Save"
            isAllCaps = false
            setOnClickListener { saveSettings(); PressFeedback.flash(this, "Saved ✓", "Save") }
        })
        keyRow.addView(save)
        col.addView(keyRow)

        val modelRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        modelRow.addView(TextView(activity).apply {
            text = "Live model "
            setTextColor(color(R.color.text_gray))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        modelInput = field(KoreSettings.DEFAULT_MODEL, KoreSettings.model(app), InputType.TYPE_CLASS_TEXT)
        modelRow.addView(modelInput)
        col.addView(modelRow)
        return col
    }

    private fun saveSettings() {
        val k = keyInput.text.toString().trim()
        if (k.isNotEmpty()) {
            vault.saveKey(k)
            keyInput.setText("")
            keyInput.hint = "Gemini key •••••• (saved)"
        }
        KoreSettings.setModel(app, modelInput.text.toString())
        Toast.makeText(app, "Kore settings saved", Toast.LENGTH_SHORT).show()
        render(KoreSession.get(app).state)
    }

    private fun toggle() {
        val session = KoreSession.get(app)
        if (starting || KoreService.running || session.state.phase != KoreSession.Phase.Off) {
            starting = false
            KoreService.stop(activity)
            render(session.state.copy(phase = KoreSession.Phase.Off))
            return
        }
        if (keyInput.text.isNotBlank() || modelInput.text.toString().trim() != KoreSettings.model(app)) saveSettings()
        if (!vault.hasKey()) {
            showError("Gemini key nahi hai. Key daalo aur Save dabao.")
            return
        }
        val missing = neededPermissions()
        if (missing.isNotEmpty()) {
            startAfterPermission = true
            status.text = "Mic permission maang rahe hain…"
            ActivityCompat.requestPermissions(activity, missing.toTypedArray(), MIC_REQUEST)
            return
        }
        startService()
    }

    private fun neededPermissions(): List<String> {
        val out = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            out.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            out.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return out
    }

    /** Forwarded from MainActivity.onRequestPermissionsResult. */
    fun onPermissionResult(requestCode: Int) {
        if (requestCode != MIC_REQUEST || !startAfterPermission) return
        startAfterPermission = false
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showError("mic permission denied. Settings > Apps > Portal (Glasswing) > Permissions > Microphone = Allow.")
            return
        }
        // Notification permission is optional (only the ongoing notification); start either way.
        startService()
    }

    private fun startService() {
        starting = true
        KoreSession.get(app).clearProblem()
        PressFeedback.setActive(talk, true, "Starting… tap to stop")
        status.text = "Starting Kore (${KoreSettings.model(app)})…"
        try {
            KoreService.start(activity)
        } catch (e: Exception) {
            starting = false
            showError("service start failed: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(160)}")
            return
        }
        // Watchdog: if nothing at all happened, say so instead of sitting on "Kore off".
        main.postDelayed({
            val s = KoreSession.get(app).state
            if (starting && s.phase == KoreSession.Phase.Off && s.problem == null) {
                starting = false
                showError("service did not start within 5 s (Android blocked the microphone service?)")
            }
        }, 5000)
    }

    private fun showError(msg: String) {
        KoreSession.get(app).reportProblem(msg)
        render(KoreSession.get(app).state)
    }

    private fun render(s: KoreSession.UiState) {
        if (!::talk.isInitialized) return
        if (s.phase != KoreSession.Phase.Off || s.problem != null) starting = false
        val (active, label) = when (s.phase) {
            KoreSession.Phase.Off -> if (starting) (true to "Starting… tap to stop") else (false to "🎤 Kore se bolo")
            KoreSession.Phase.Connecting -> true to "Connecting… tap to stop"
            KoreSession.Phase.Listening -> true to "🎙 Listening… tap to stop"
            KoreSession.Phase.Speaking -> true to "🔊 Kore bol rahi hai… tap to stop"
            KoreSession.Phase.Working -> true to "⚙ Brain working… tap to stop"
        }
        PressFeedback.setActive(talk, active, label)
        val phase = when (s.phase) {
            KoreSession.Phase.Off -> if (starting) "Starting…" else "Kore off"
            KoreSession.Phase.Connecting -> "Connecting to Gemini (${KoreSettings.model(app)})…"
            KoreSession.Phase.Listening -> "Sun rahi hoon… goal bolo"
            KoreSession.Phase.Speaking -> "Kore bol rahi hai"
            KoreSession.Phase.Working -> "Glasswing brain kaam kar raha hai…"
        }
        val lines = mutableListOf(phase)
        if (s.userText.isNotBlank()) lines.add("Aap: ${s.userText.take(120)}")
        if (s.assistantText.isNotBlank()) lines.add("Kore: ${s.assistantText.take(160)}")
        s.problem?.let { lines.add("Kore error: ${it.take(220)}") }
        if (s.phase != KoreSession.Phase.Off && s.micSource != "-") lines.add("mic: ${s.micSource}")
        status.text = lines.joinToString("\n")
        status.setTextColor(
            if (s.problem != null && s.phase == KoreSession.Phase.Off) color(R.color.mobilerun_destructive) else color(R.color.text_gray)
        )
    }

    /** Start (or stop) Kore from another button, e.g. Talk with an empty goal. */
    fun toggleFromOutside() = toggle()

    fun release() {
        KoreSession.get(app).removeListener(listener)
    }

    companion object {
        const val MIC_REQUEST = 0x4B0
    }
}
