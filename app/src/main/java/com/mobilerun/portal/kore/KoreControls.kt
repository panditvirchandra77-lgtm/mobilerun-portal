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
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.mobilerun.portal.R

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
        keyRow.addView(MaterialButton(activity).apply {
            text = "Save"
            isAllCaps = false
            setOnClickListener { saveSettings() }
        })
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
        if (KoreService.running) {
            KoreService.stop(activity)
            return
        }
        if (keyInput.text.isNotBlank() || modelInput.text.toString().trim() != KoreSettings.model(app)) saveSettings()
        if (!vault.hasKey()) {
            Toast.makeText(app, "Pehle Gemini key daalo aur Save dabao", Toast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
            Toast.makeText(app, "Mic permission do, phir dobara dabao", Toast.LENGTH_LONG).show()
            return
        }
        try {
            KoreService.start(activity)
        } catch (e: Exception) {
            Toast.makeText(app, "Kore start nahi hua: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun render(s: KoreSession.UiState) {
        talk.text = if (s.phase == KoreSession.Phase.Off) "🎤 Kore se bolo" else "■ Kore band karo"
        val phase = when (s.phase) {
            KoreSession.Phase.Off -> "Kore off"
            KoreSession.Phase.Connecting -> "Connecting…"
            KoreSession.Phase.Listening -> "Sun rahi hoon… goal bolo"
            KoreSession.Phase.Speaking -> "Kore bol rahi hai"
            KoreSession.Phase.Working -> "Glasswing brain kaam kar raha hai…"
        }
        val lines = mutableListOf(phase)
        if (s.userText.isNotBlank()) lines.add("Aap: ${s.userText.take(120)}")
        if (s.assistantText.isNotBlank()) lines.add("Kore: ${s.assistantText.take(160)}")
        s.problem?.let { lines.add("⚠ ${it.take(200)}") }
        if (s.phase != KoreSession.Phase.Off && s.micSource != "-") lines.add("mic: ${s.micSource}")
        status.text = lines.joinToString("\n")
    }

    fun release() {
        KoreSession.get(app).removeListener(listener)
    }

    companion object {
        const val MIC_REQUEST = 0x4B0
    }
}
