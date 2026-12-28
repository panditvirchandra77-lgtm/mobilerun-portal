package com.mobilerun.portal.kore

import android.content.Context

/** Kore switches for Portal (phone only). */
object KoreSettings {
    private const val PREFS = "kore_settings"
    /**
     * 1.1.3-fix: Gemini Live 1 (`gemini-live-1`, Stable/GA, works on BidiGenerateContent WebSocket),
     * per https://ai.google.dev/gemini-api/docs/live (checked 2026-12-28). `gemini-4-live` is also
     * GA there and is used as the automatic fallback if the first one is refused.
     */
    const val DEFAULT_MODEL = "gemini-live-1"
    const val FALLBACK_MODEL = "gemini-4-live"
    private const val OLD_DEFAULT = "gemini-4-live"

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun model(c: Context): String {
        val prefs = p(c)
        // One-time move off the 1.1.3 prefilled default to the recommended model.
        if (!prefs.getBoolean("model_migrated_114", false)) {
            val cur = prefs.getString("model", null)
            prefs.edit().apply {
                if (cur == null || cur.isBlank() || cur == OLD_DEFAULT) putString("model", DEFAULT_MODEL)
                putBoolean("model_migrated_114", true)
            }.apply()
            if (cur == null || cur.isBlank() || cur == OLD_DEFAULT) return DEFAULT_MODEL
        }
        return prefs.getString("model", DEFAULT_MODEL)?.trim()?.removePrefix("models/")?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL
    }

    fun setModel(c: Context, m: String) = p(c).edit().putString("model", m.trim().removePrefix("models/")).apply()

    /** The other GA Live model, tried once when Gemini refuses [current]. */
    fun alternateModel(current: String): String? = when (current) {
        DEFAULT_MODEL -> FALLBACK_MODEL
        FALLBACK_MODEL -> DEFAULT_MODEL
        else -> DEFAULT_MODEL
    }

    /** Echo gate (half-duplex while Kore speaks). Default ON. */
    fun echoGate(c: Context): Boolean = p(c).getBoolean("echo_gate", true)

    /** Mic RMS needed to talk over Kore while it speaks (0 = never). */
    fun bargeInThreshold(c: Context): Int = p(c).getInt("barge_in_threshold", 6000)

    /** How long after Kore's last audio the gate stays closed. */
    fun echoTailMs(c: Context): Long = p(c).getLong("echo_tail_ms", 300L)

    /** Pause before Kore answers. */
    fun silenceMs(c: Context): Int = p(c).getInt("silence_ms", 1000)
}
