package com.mobilerun.portal.nebula

import android.app.Activity
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.mobilerun.portal.R
import com.mobilerun.portal.customprovider.CustomProviderAgentService
import com.mobilerun.portal.customprovider.CustomProviderAgentState
import com.mobilerun.portal.ui.PressFeedback
import java.text.DateFormat
import java.util.Date

/**
 * 1.1.3: the "Nebula" card that replaces the ChatGPT Skydive card on Portal's main screen.
 * Sign in with Nebula (Custom Tab), "Nebula connected?" confirm when no token comes back,
 * Disconnect, and Talk, which runs the Glasswing (OpenClaw) brain, not ChatGPT.
 * Built in code so the existing layouts only provide a container.
 */
class NebulaCard(private val activity: Activity) {
    private val app = activity.applicationContext
    private val root: View
    private lateinit var status: TextView
    private lateinit var signIn: MaterialButton
    private lateinit var confirm: MaterialButton
    private lateinit var disconnect: MaterialButton
    private lateinit var talk: MaterialButton

    /** 1.1.3-fix: the goal field as it is right now (set by MainActivity). Never a saved old goal. */
    var goalProvider: (() -> String)? = null

    /** 1.1.3-fix: Talk with an empty goal starts Kore voice instead (set by MainActivity). */
    var onEmptyGoal: (() -> Unit)? = null

    /** Set by the Kore voice feature (1.1.3 item 5); null hides the voice button. */
    var extraRow: View? = null
        set(value) {
            field = value
            extraHolder.removeAllViews()
            if (value != null) {
                (value.parent as? ViewGroup)?.removeView(value)
                extraHolder.addView(value)
            }
        }
    private lateinit var extraHolder: LinearLayout

    private val stateListener = CustomProviderAgentState.Listener { _, _ -> render() }

    init {
        root = build()
        CustomProviderAgentState.addListener(stateListener)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    private fun color(id: Int) = ContextCompat.getColor(activity, id)

    private fun button(text: String, onClick: () -> Unit) = PressFeedback.apply(MaterialButton(activity).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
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
        col.addView(TextView(activity).apply {
            text = "Nebula"
            setTextColor(color(R.color.text_white))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
        })
        status = TextView(activity).apply {
            setTextColor(color(R.color.text_gray))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(8))
        }
        col.addView(status)

        val row1 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        signIn = button("Sign in with Nebula") { startSignIn() }
        confirm = button("Nebula connected?") {
            NebulaConnect.markConnected(app, "manual")
            Toast.makeText(app, "Nebula connected", Toast.LENGTH_SHORT).show()
            render()
        }
        disconnect = button("Disconnect") {
            NebulaConnect.disconnect(app)
            render()
        }
        row1.addView(signIn); row1.addView(confirm); row1.addView(disconnect)
        col.addView(row1)

        val row2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        talk = button("Talk (Glasswing brain)") { talk() }
        row2.addView(talk)
        col.addView(row2)

        extraHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(extraHolder)

        col.addView(TextView(activity).apply {
            text = "Login Chrome tab me khulta hai (Google sign-in WebView me block hai). Brain = Glasswing / OpenClaw gateway."
            setTextColor(color(R.color.text_gray))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(8), 0, 0)
        })
        return card
    }

    private fun startSignIn() {
        when (NebulaConnect.start(activity)) {
            "failed" -> Toast.makeText(app, "No browser found to open Nebula login", Toast.LENGTH_LONG).show()
            else -> Toast.makeText(app, "Login ke baad wapas aao, phir 'Nebula connected?' dabao (agar auto na ho)", Toast.LENGTH_LONG).show()
        }
        render()
    }

    private fun talk() {
        if (CustomProviderAgentState.running) {
            CustomProviderAgentService.stop(activity)
            return
        }
        // 1.1.3-fix: only the goal typed right now; nothing persisted from an older run is replayed.
        val goal = goalProvider?.invoke()?.trim().orEmpty()
        if (goal.isEmpty()) {
            val voice = onEmptyGoal
            if (voice != null) {
                Toast.makeText(app, "Goal khali hai, Kore voice shuru: goal bolo", Toast.LENGTH_SHORT).show()
                voice()
            } else {
                Toast.makeText(app, "Glasswing brain card me Goal likho (ya Kore se bolo)", Toast.LENGTH_LONG).show()
            }
            return
        }
        PressFeedback.setActive(talk, true, "Running… tap to stop")
        CustomProviderAgentService.start(activity, goal)
    }

    fun attachTo(container: ViewGroup) {
        if (root.parent === container) { render(); return }
        (root.parent as? ViewGroup)?.removeView(root)
        container.removeAllViews()
        container.addView(root)
        render()
    }

    fun render() {
        val connected = NebulaConnect.connected(app)
        val pending = NebulaConnect.pending(app)
        status.text = when {
            connected -> {
                val at = NebulaConnect.connectedAt(app)
                val via = if (NebulaConnect.hasToken(app)) "token saved" else NebulaConnect.how(app).ifBlank { "manual" }
                "Connected ($via)" + if (at > 0) " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at)) else ""
            }
            pending -> "Login chal raha hai… browser me sign in karke wapas aao."
            else -> "Sign in with Nebula. Uses your Nebula account (Chrome tab)."
        }
        signIn.visibility = if (connected) View.GONE else View.VISIBLE
        confirm.visibility = if (!connected && pending) View.VISIBLE else View.GONE
        disconnect.visibility = if (connected) View.VISIBLE else View.GONE
        val running = CustomProviderAgentState.running
        PressFeedback.setActive(talk, running, if (running) "Running… tap to stop" else "Talk (Glasswing brain)")
    }

    fun release() {
        CustomProviderAgentState.removeListener(stateListener)
    }
}
