package com.mobilerun.portal.ui

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import com.google.android.material.button.MaterialButton

/**
 * 1.1.3-fix: visible press feedback for the Glasswing / Nebula / Kore buttons.
 * - pressed scale (0.94) on touch down, spring back on up/cancel
 * - a ripple that is actually visible on the blue button (the theme ripple is blue-on-blue)
 * - [setActive] paints a "running" state (orange/red + label) and back.
 */
object PressFeedback {
    private const val SCALE = 0.94f
    private val IDLE_BG = Color.parseColor("#4566D9")      // mobilerun_primary (light)
    private val ACTIVE_BG = Color.parseColor("#D9480F")    // running / listening
    private val BUSY_BG = Color.parseColor("#8A94B8")      // short busy (Testing…)
    private val RIPPLE = Color.argb(0x66, 0xFF, 0xFF, 0xFF)

    @SuppressLint("ClickableViewAccessibility")
    fun apply(b: MaterialButton): MaterialButton {
        b.rippleColor = ColorStateList.valueOf(RIPPLE)
        b.backgroundTintList = ColorStateList.valueOf(IDLE_BG)
        b.setTextColor(Color.WHITE)
        b.isAllCaps = false
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(SCALE).scaleY(SCALE).setDuration(70).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false // never consume: the click listener still runs
        }
        return b
    }

    /** Running/listening state: orange-red background + [label]; idle: blue + [label]. */
    fun setActive(b: MaterialButton, active: Boolean, label: String) {
        b.text = label
        b.backgroundTintList = ColorStateList.valueOf(if (active) ACTIVE_BG else IDLE_BG)
    }

    /** Short busy state (e.g. Testing…): grey + label, still tappable. */
    fun setBusy(b: MaterialButton, busy: Boolean, label: String) {
        b.text = label
        b.backgroundTintList = ColorStateList.valueOf(if (busy) BUSY_BG else IDLE_BG)
    }

    /** Brief flash of [label] (e.g. "Saved ✓") then back to [restore]. */
    fun flash(b: MaterialButton, label: String, restore: String, ms: Long = 1200) {
        b.text = label
        b.postDelayed({ if (b.text == label) b.text = restore }, ms)
    }

    fun touchAll(vararg views: View) = views.forEach { (it as? MaterialButton)?.let(::apply) }
}
