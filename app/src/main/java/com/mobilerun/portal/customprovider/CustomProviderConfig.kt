package com.mobilerun.portal.customprovider

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys

/**
 * Settings for the "Custom Provider (own brain)" agent.
 * Base URL / model / flags live in normal prefs; the API key lives only in
 * EncryptedSharedPreferences (AES256, master key in Android Keystore).
 */
class CustomProviderConfig(context: Context) {
    companion object {
        private const val TAG = "CustomProviderConfig"
        private const val PREFS = "custom_provider"
        private const val SECURE_PREFS = "custom_provider_secure"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_GOAL = "goal"
        private const val KEY_SCREENSHOT = "send_screenshot"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL_USER_SET = "model_user_set"
        private const val KEY_MAX_TOKENS = "max_tokens"
        private const val KEY_BATCH = "allow_batch"
        /** 1.1.3-fix: 300 cut replies off ("reached the length limit"); 800 fits a 5-action batch. */
        const val DEFAULT_MAX_TOKENS = 800
        private const val OLD_DEFAULT_MAX_TOKENS = 300
        private const val KEY_MAX_TOKENS_MIGRATED = "max_tokens_migrated_114"
        const val DEFAULT_BASE_URL = "https://nebula-claw.tailed4b62.ts.net/v1"
        const val DEFAULT_MODEL = "openclaw/main"
    }

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val securePrefs: SharedPreferences? by lazy {
        try {
            val alias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
            EncryptedSharedPreferences.create(
                SECURE_PREFS,
                alias,
                appContext,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Encrypted prefs unavailable", e)
            null
        }
    }

    val secureStorageAvailable: Boolean get() = securePrefs != null

    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        set(value) = prefs.edit().putString(KEY_BASE_URL, value.trim().trimEnd('/')).apply()

    var model: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim()).apply()

    /** True once the user picked a model by hand; until then the picker may set the fastest one. */
    var modelUserSet: Boolean
        get() = prefs.getBoolean(KEY_MODEL_USER_SET, false)
        set(value) = prefs.edit().putBoolean(KEY_MODEL_USER_SET, value).apply()

    /** Reply cap per step (short JSON). 0 = do not send max_tokens. */
    var maxTokens: Int
        get() {
            if (!prefs.getBoolean(KEY_MAX_TOKENS_MIGRATED, false)) {
                // The 1.1.3 default (300) was saved by every Save tap; move it to the new default once.
                val cur = prefs.getInt(KEY_MAX_TOKENS, DEFAULT_MAX_TOKENS)
                prefs.edit().apply {
                    if (cur == OLD_DEFAULT_MAX_TOKENS) putInt(KEY_MAX_TOKENS, DEFAULT_MAX_TOKENS)
                    putBoolean(KEY_MAX_TOKENS_MIGRATED, true)
                }.apply()
                if (cur == OLD_DEFAULT_MAX_TOKENS) return DEFAULT_MAX_TOKENS
            }
            return prefs.getInt(KEY_MAX_TOKENS, DEFAULT_MAX_TOKENS)
        }
        set(value) = prefs.edit().putInt(KEY_MAX_TOKENS, value.coerceIn(0, 4000)).apply()

    /** Let the model return several actions in one step. */
    var allowBatch: Boolean
        get() = prefs.getBoolean(KEY_BATCH, true)
        set(value) = prefs.edit().putBoolean(KEY_BATCH, value).apply()

    var goal: String
        get() = prefs.getString(KEY_GOAL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GOAL, value).apply()

    var sendScreenshot: Boolean
        get() = prefs.getBoolean(KEY_SCREENSHOT, false)
        set(value) = prefs.edit().putBoolean(KEY_SCREENSHOT, value).apply()

    /** Never logged. Empty when not set or when secure storage is unavailable. */
    var apiKey: String
        get() = securePrefs?.getString(KEY_API_KEY, "") ?: ""
        set(value) {
            securePrefs?.edit()?.putString(KEY_API_KEY, value.trim())?.apply()
        }

    val hasApiKey: Boolean get() = apiKey.isNotEmpty()
}
