package com.mobilerun.portal.kore

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Gemini key for Kore, typed in the Nebula card (same approach as Nebula One's KeyVault):
 * AES-GCM key in the Android Keystore, only ciphertext in app prefs. Never log the key.
 */
class KoreVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kore_vault", Context.MODE_PRIVATE)

    fun geminiKey(): String? = read(GEMINI_KEY)?.takeIf { it.isNotBlank() }
    fun hasKey(): Boolean = geminiKey() != null

    fun saveKey(value: String) {
        val v = value.trim()
        if (v.isEmpty()) return
        prefs.edit().putString(GEMINI_KEY, encrypt(v)).apply()
    }

    fun clearKey() = prefs.edit().remove(GEMINI_KEY).apply()

    private fun read(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        return try { decrypt(stored) } catch (_: Exception) { null }
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(sealed)
    }

    private fun decrypt(stored: String): String {
        val sealed = Base64.getDecoder().decode(stored)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, sealed, 0, 12))
        return String(cipher.doFinal(sealed, 12, sealed.size - 12), Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val GEMINI_KEY = "gemini_api_key"
        private const val ALIAS = "portal_kore_vault"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
