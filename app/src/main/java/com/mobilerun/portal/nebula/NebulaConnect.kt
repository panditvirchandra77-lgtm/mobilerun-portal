package com.mobilerun.portal.nebula

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys

/**
 * 1.1.3 "Sign in with Nebula" (replaces the ChatGPT Skydive sign-in on the main screen).
 * Google blocks Sign in with Google inside a WebView, so https://www.nebula.gg/login opens in a
 * Chrome Custom Tab (real browser session), falling back to the external browser.
 * If the login redirects to nebulaportal://auth?token=... the token is captured by
 * [NebulaAuthCallbackActivity]; otherwise the user confirms "Nebula connected?".
 * Token lives only in EncryptedSharedPreferences. Never log it. Same approach as Nebula One 1.2.0.
 */
object NebulaConnect {
    private const val TAG = "NebulaConnect"
    const val LOGIN_URL = "https://www.nebula.gg/login"
    const val CALLBACK = "nebulaportal://auth"
    private const val PREFS = "nebula_connect"
    private const val SECURE_PREFS = "nebula_connect_secure"
    private const val K_CONNECTED = "connected"
    private const val K_PENDING = "pending"
    private const val K_AT = "connected_at"
    private const val K_HOW = "how"
    private const val S_TOKEN = "nebula_token"

    private fun p(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secure(c: Context): SharedPreferences? = try {
        EncryptedSharedPreferences.create(
            SECURE_PREFS,
            MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
            c.applicationContext,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        Log.e(TAG, "Encrypted prefs unavailable: ${e.javaClass.simpleName}")
        null
    }

    fun connected(c: Context) = p(c).getBoolean(K_CONNECTED, false)
    fun pending(c: Context) = p(c).getBoolean(K_PENDING, false)
    fun how(c: Context) = p(c).getString(K_HOW, "") ?: ""
    fun connectedAt(c: Context) = p(c).getLong(K_AT, 0L)
    fun hasToken(c: Context) = !secure(c)?.getString(S_TOKEN, null).isNullOrEmpty()

    /** The saved token, for code that talks to Nebula. Never log or show it. */
    fun token(c: Context): String? = secure(c)?.getString(S_TOKEN, null)?.takeIf { it.isNotEmpty() }

    /** Opens the Nebula login. Returns "custom_tab", "browser" or "failed". */
    fun start(c: Context): String {
        p(c).edit().putBoolean(K_PENDING, true).apply()
        val uri = Uri.parse(LOGIN_URL)
        if (CustomTabsClient.getPackageName(c, null) != null) {
            val ok = try {
                val tab = CustomTabsIntent.Builder().setShowTitle(true).build()
                tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                tab.launchUrl(c, uri)
                true
            } catch (e: Exception) {
                false
            }
            if (ok) return "custom_tab"
        }
        return try {
            c.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "browser"
        } catch (e: ActivityNotFoundException) {
            p(c).edit().putBoolean(K_PENDING, false).apply()
            "failed"
        }
    }

    fun markConnected(c: Context, how: String, token: String? = null) {
        if (!token.isNullOrEmpty()) secure(c)?.edit()?.putString(S_TOKEN, token)?.apply()
        p(c).edit().putBoolean(K_CONNECTED, true).putBoolean(K_PENDING, false)
            .putLong(K_AT, System.currentTimeMillis()).putString(K_HOW, how).apply()
    }

    fun cancelPending(c: Context) {
        p(c).edit().putBoolean(K_PENDING, false).apply()
    }

    fun disconnect(c: Context) {
        secure(c)?.edit()?.clear()?.apply()
        p(c).edit().clear().apply()
    }

    /** Pulls token/session/code out of a nebulaportal://auth callback (query or #fragment). */
    fun tokenFrom(uri: Uri): String? {
        val keys = listOf("token", "access_token", "session", "code", "id_token")
        for (k in keys) {
            val v = try { uri.getQueryParameter(k) } catch (_: Exception) { null }
            if (!v.isNullOrBlank()) return v
        }
        val frag = uri.fragment ?: return null
        val m = frag.split('&').mapNotNull { kv ->
            val parts = kv.split('=', limit = 2)
            if (parts.size == 2) parts[0] to Uri.decode(parts[1]) else null
        }.toMap()
        return keys.firstNotNullOfOrNull { m[it]?.takeIf { v -> v.isNotBlank() } }
    }
}
