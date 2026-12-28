package com.mobilerun.portal.kore

import android.content.Context

/** Kore switches for Portal (phone only). */
object KoreSettings {
    private const val PREFS = "kore_settings"
    /** Same Live model id Nebula One uses; editable in case Gemini renames it. */
    const val DEFAULT_MODEL = "gemini-4-live"

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun model(c: Context): String = p(c).getString("model", DEFAULT_MODEL)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL
    fun setModel(c: Context, m: String) = p(c).edit().putString("model", m.trim()).apply()

    /** Echo gate (half-duplex while Kore speaks). Default ON. */
    fun echoGate(c: Context): Boolean = p(c).getBoolean("echo_gate", true)

    /** Mic RMS needed to talk over Kore while it speaks (0 = never). */
    fun bargeInThreshold(c: Context): Int = p(c).getInt("barge_in_threshold", 6000)

    /** How long after Kore's last audio the gate stays closed. */
    fun echoTailMs(c: Context): Long = p(c).getLong("echo_tail_ms", 300L)

    /** Pause before Kore answers. */
    fun silenceMs(c: Context): Int = p(c).getInt("silence_ms", 1000)
}
