package com.mobilerun.portal.customprovider

import android.app.Activity
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mobilerun.portal.R
import com.mobilerun.portal.ui.PressFeedback
import android.text.Editable
import android.text.TextWatcher
import java.util.concurrent.Executors

/**
 * "Custom Provider (own brain)" card on the Portal main screen. Built in code so it
 * does not touch the existing layouts beyond a single container.
 */
class CustomProviderCard(private val activity: Activity) {

    private val config = CustomProviderConfig(activity)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var baseUrlInput: EditText
    private lateinit var apiKeyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var goalInput: EditText
    private lateinit var screenshotCheck: CheckBox
    private lateinit var batchCheck: CheckBox
    private lateinit var maxTokensInput: EditText
    private lateinit var testStatus: TextView
    private lateinit var runButton: MaterialButton
    private lateinit var stopButton: MaterialButton
    private lateinit var testButton: MaterialButton
    private lateinit var logView: TextView

    private val listener = CustomProviderAgentState.Listener { running, log ->
        if (!::runButton.isInitialized) return@Listener
        // 1.1.3-fix: Run doubles as stop while a run is going; Stop is only live while running.
        PressFeedback.setActive(runButton, running, if (running) "Running… tap to stop" else "Run")
        stopButton.isEnabled = running
        stopButton.alpha = if (running) 1f else 0.5f
        logView.text = if (log.isEmpty()) "No runs yet." else log.takeLast(60).joinToString("\n")
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    private fun color(id: Int) = ContextCompat.getColor(activity, id)

    fun attach(container: ViewGroup) {
        container.removeAllViews()
        container.addView(build())
        container.visibility = View.VISIBLE
        CustomProviderAgentState.addListener(listener)
    }

    fun release() {
        CustomProviderAgentState.removeListener(listener)
        io.shutdownNow()
    }

    private fun label(text: String, sizeSp: Float = 13f, bold: Boolean = false) = TextView(activity).apply {
        this.text = text
        setTextColor(color(R.color.text_white))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        }
    }

    private fun input(hint: String, value: String, type: Int, multiLine: Boolean = false) = EditText(activity).apply {
        this.hint = hint
        setText(value)
        inputType = type
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(color(R.color.text_white))
        setHintTextColor(color(R.color.text_gray))
        if (multiLine) {
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
        } else {
            isSingleLine = true
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun button(text: String, onClick: () -> Unit) = PressFeedback.apply(MaterialButton(activity).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        }
    })

    private fun build(): View {
        val card = MaterialCardView(activity).apply {
            layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            radius = dp(12).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = color(R.color.stroke_gray)
            setCardBackgroundColor(color(R.color.task_prompt_card_surface))
        }
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(col)

        col.addView(label("Glasswing brain (OpenClaw)", 16f, bold = true).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = 0
        })
        col.addView(label("Run an on-device agent with your own OpenAI-compatible endpoint. Mobilerun cloud is not used.", 12f).apply {
            setTextColor(color(R.color.text_gray))
        })

        col.addView(label("Base URL"))
        baseUrlInput = input(CustomProviderConfig.DEFAULT_BASE_URL, config.baseUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        col.addView(baseUrlInput)

        col.addView(label("API key"))
        apiKeyInput = input(
            if (config.hasApiKey) "•••••••• (saved – leave empty to keep)" else "sk-…",
            "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        col.addView(apiKeyInput)

        col.addView(label("Model"))
        val modelRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        modelInput = input(CustomProviderConfig.DEFAULT_MODEL, config.model, InputType.TYPE_CLASS_TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f)
        }
        modelRow.addView(modelInput)
        modelRow.addView(button("⚡ Pick") { pickModel(autoApply = false) })
        col.addView(modelRow)

        col.addView(label("Max reply tokens per step (0 = no limit)"))
        maxTokensInput = input(CustomProviderConfig.DEFAULT_MAX_TOKENS.toString(), config.maxTokens.toString(), InputType.TYPE_CLASS_NUMBER)
        col.addView(maxTokensInput)

        batchCheck = CheckBox(activity).apply {
            text = "Allow several actions per step (faster)"
            isChecked = config.allowBatch
            setTextColor(color(R.color.text_white))
        }
        col.addView(batchCheck)

        screenshotCheck = CheckBox(activity).apply {
            text = "Send screenshot each step (vision models)"
            isChecked = config.sendScreenshot
            setTextColor(color(R.color.text_white))
        }
        col.addView(screenshotCheck)

        val row1 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(button("Save") {}.also { b ->
            b.setOnClickListener { save(); testStatus.text = "Saved"; PressFeedback.flash(b, "Saved ✓", "Save") }
        })
        testButton = button("Test") { test() }
        row1.addView(testButton)
        col.addView(row1)

        testStatus = label("", 12f).apply { setTextColor(color(R.color.text_gray)) }
        col.addView(testStatus)

        col.addView(label("Goal"))
        goalInput = input("e.g. Open Settings and turn on Wi-Fi", config.goal, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, multiLine = true)
        col.addView(goalInput)
        // 1.1.3-fix: the saved goal always mirrors the field, so a cleared field can never replay an old goal.
        goalInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { config.goal = s?.toString().orEmpty() }
        })

        val row2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        runButton = button("Run") {
            if (CustomProviderAgentState.running) CustomProviderAgentService.stop(activity) else run()
        }
        stopButton = button("Stop") { CustomProviderAgentService.stop(activity) }.apply { isEnabled = false; alpha = 0.5f }
        row2.addView(runButton)
        row2.addView(stopButton)
        // 1.1.3-fix: Clear = clear log + goal field + saved goal + last result.
        row2.addView(button("Clear") { clearAll() })
        col.addView(row2)

        logView = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            // 1.1.3-fix light theme: dark text on a light grey monospace box.
            setTextColor(android.graphics.Color.parseColor("#1F2328"))
            setBackgroundColor(android.graphics.Color.parseColor("#EEF0F3"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setTextIsSelectable(true)
            text = "No runs yet."
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        col.addView(logView)
        return card
    }

    private fun save(): Boolean {
        config.baseUrl = baseUrlInput.text.toString().ifBlank { CustomProviderConfig.DEFAULT_BASE_URL }
        val typed = modelInput.text.toString().trim()
        if (typed.isNotEmpty() && typed != config.model) config.modelUserSet = true
        config.model = typed
        config.maxTokens = maxTokensInput.text.toString().trim().toIntOrNull() ?: CustomProviderConfig.DEFAULT_MAX_TOKENS
        config.allowBatch = batchCheck.isChecked
        config.goal = goalInput.text.toString()
        config.sendScreenshot = screenshotCheck.isChecked
        val key = apiKeyInput.text.toString().trim()
        if (key.isNotEmpty()) {
            if (!config.secureStorageAvailable) {
                testStatus.text = "Secure storage unavailable on this device; key not saved"
                return false
            }
            config.apiKey = key
            apiKeyInput.setText("")
            apiKeyInput.hint = "•••••••• (saved – leave empty to keep)"
        }
        return true
    }

    private fun test() {
        save()
        val base = config.baseUrl
        val key = config.apiKey
        testStatus.text = "Testing $base/models …"
        PressFeedback.setBusy(testButton, true, "Testing…")
        io.execute {
            val msg = try {
                val (ok, text) = CustomProviderClient(base, key, 20).testModels()
                (if (ok) "✅ " else "❌ ") + text
            } catch (e: Exception) {
                "❌ ${e.javaClass.simpleName}: ${e.message}"
            }
            main.post {
                PressFeedback.setBusy(testButton, false, "Test")
                testStatus.text = msg
                // Until the user picks a model by hand, Test also selects the fastest one.
                if (msg.startsWith("✅") && !config.modelUserSet) pickModel(autoApply = true)
            }
        }
    }

    /**
     * Model picker: lists GET /models, times a 1-token reply from each (in parallel) and offers
     * them fastest first. [autoApply] just selects the fastest without a dialog.
     */
    private fun pickModel(autoApply: Boolean) {
        save()
        val base = config.baseUrl
        val key = config.apiKey
        testStatus.text = "Timing models…"
        io.execute {
            val client = CustomProviderClient(base, key, 20)
            val ids = client.listModels()
            if (ids.isEmpty()) {
                main.post { testStatus.text = "❌ No models from $base/models" }
                return@execute
            }
            val times = java.util.concurrent.ConcurrentHashMap<String, Long>()
            val threads = ids.take(12).map { id ->
                Thread { times[id] = client.ping(id) }.also { it.start() }
            }
            threads.forEach { runCatching { it.join(25_000) } }
            val ranked = ids.take(12).sortedBy { id -> times[id]?.takeIf { it >= 0 } ?: Long.MAX_VALUE }
            main.post {
                val fastest = ranked.firstOrNull { (times[it] ?: -1) >= 0 }
                if (fastest == null) {
                    testStatus.text = "❌ No model answered"
                    return@post
                }
                if (autoApply) {
                    config.model = fastest
                    modelInput.setText(fastest)
                    testStatus.text = "⚡ Fastest model selected: $fastest (${times[fastest]} ms)"
                    return@post
                }
                val labels = ranked.map { id ->
                    val t = times[id] ?: -1
                    if (t >= 0) "$id — $t ms" else "$id — no answer"
                }.toTypedArray()
                testStatus.text = "Fastest: $fastest (${times[fastest]} ms)"
                MaterialAlertDialogBuilder(activity)
                    .setTitle("Pick model (fastest first)")
                    .setSingleChoiceItems(labels, ranked.indexOf(config.model).takeIf { it >= 0 } ?: 0) { d, which ->
                        val id = ranked[which]
                        config.model = id
                        config.modelUserSet = true
                        modelInput.setText(id)
                        testStatus.text = "Model: $id"
                        d.dismiss()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
    }

    /** 1.1.3-fix: the goal exactly as typed right now (Talk on the Nebula card uses this). */
    fun currentGoal(): String = if (::goalInput.isInitialized) goalInput.text.toString().trim() else ""

    private fun clearAll() {
        if (CustomProviderAgentState.running) CustomProviderAgentService.stop(activity)
        goalInput.setText("")
        config.goal = ""
        CustomProviderAgentState.clear()
        testStatus.text = "Cleared (log + goal)"
    }

    private fun run() {
        save()
        val goal = goalInput.text.toString().trim()
        if (goal.isEmpty()) {
            testStatus.text = "Enter a goal first"
            return
        }
        CustomProviderAgentService.start(activity, goal)
    }
}
