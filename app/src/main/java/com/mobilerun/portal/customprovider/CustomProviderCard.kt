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
import com.mobilerun.portal.R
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
    private lateinit var testStatus: TextView
    private lateinit var runButton: Button
    private lateinit var stopButton: Button
    private lateinit var logView: TextView

    private val listener = CustomProviderAgentState.Listener { running, log ->
        if (!::runButton.isInitialized) return@Listener
        runButton.isEnabled = !running
        stopButton.isEnabled = running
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

    private fun button(text: String, onClick: () -> Unit) = MaterialButton(activity).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        }
    }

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

        col.addView(label("Custom Provider (own brain)", 16f, bold = true).apply {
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
        modelInput = input(CustomProviderConfig.DEFAULT_MODEL, config.model, InputType.TYPE_CLASS_TEXT)
        col.addView(modelInput)

        screenshotCheck = CheckBox(activity).apply {
            text = "Send screenshot each step (vision models)"
            isChecked = config.sendScreenshot
            setTextColor(color(R.color.text_white))
        }
        col.addView(screenshotCheck)

        val row1 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(button("Save") { save(); testStatus.text = "Saved" })
        row1.addView(button("Test") { test() })
        col.addView(row1)

        testStatus = label("", 12f).apply { setTextColor(color(R.color.text_gray)) }
        col.addView(testStatus)

        col.addView(label("Goal"))
        goalInput = input("e.g. Open Settings and turn on Wi-Fi", config.goal, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, multiLine = true)
        col.addView(goalInput)

        val row2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        runButton = button("Run") { run() }
        stopButton = button("Stop") { CustomProviderAgentService.stop(activity) }.apply { isEnabled = false }
        row2.addView(runButton)
        row2.addView(stopButton)
        row2.addView(button("Clear log") { CustomProviderAgentState.clear() })
        col.addView(row2)

        logView = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(color(R.color.text_white))
            setBackgroundColor(color(R.color.task_prompt_input_surface))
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
        config.model = modelInput.text.toString()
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
        io.execute {
            val msg = try {
                val (ok, text) = CustomProviderClient(base, key, 20).testModels()
                (if (ok) "✅ " else "❌ ") + text
            } catch (e: Exception) {
                "❌ ${e.javaClass.simpleName}: ${e.message}"
            }
            main.post { testStatus.text = msg }
        }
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
