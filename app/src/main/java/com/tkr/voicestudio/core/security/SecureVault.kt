package com.tkr.voicestudio.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Zero-dependency Android Keystore AES-256-GCM vault.
 * Stores sensitive API keys & custom proxy URLs encrypted at rest.
 */
class SecureVault(context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "tkr_voice_studio_vault_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFS_NAME = "tkr_secure_vault_prefs"

        const val KEY_GEMINI_API = "gemini_api_key"
        const val KEY_GEMINI_PROXY_URL = "gemini_proxy_url"
        const val KEY_GOOGLE_CLOUD_STT_API = "google_cloud_stt_api_key"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun putSecret(key: String, value: String) = withContext(Dispatchers.IO) {
        val cleaned = value.trim()
        if (cleaned.isEmpty()) {
            prefs.edit().remove(key).apply()
            return@withContext
        }
        val encrypted = encrypt(cleaned)
        prefs.edit().putString(key, encrypted).apply()
    }

    suspend fun getSecret(key: String): String = withContext(Dispatchers.IO) {
        val encoded = prefs.getString(key, null) ?: return@withContext ""
        runCatching { decrypt(encoded) }.getOrElse {
            prefs.edit().remove(key).apply()
            ""
        }
    }

    suspend fun clearSecret(key: String) = withContext(Dispatchers.IO) {
        prefs.edit().remove(key).apply()
    }

    suspend fun getGeminiApiKey(): String = getSecret(KEY_GEMINI_API)
    suspend fun saveGeminiApiKey(value: String) = putSecret(KEY_GEMINI_API, value)

    suspend fun getGeminiProxyUrl(): String = getSecret(KEY_GEMINI_PROXY_URL)
    suspend fun saveGeminiProxyUrl(value: String) = putSecret(KEY_GEMINI_PROXY_URL, value)

    suspend fun getGoogleCloudSttKey(): String = getSecret(KEY_GOOGLE_CLOUD_STT_API)
    suspend fun saveGoogleCloudSttKey(value: String) = putSecret(KEY_GOOGLE_CLOUD_STT_API, value)

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

        val buffer = ByteBuffer.allocate(4 + iv.size + cipherBytes.size)
        buffer.putInt(iv.size)
        buffer.put(iv)
        buffer.put(cipherBytes)
        return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
    }

    private fun decrypt(base64Payload: String): String {
        val raw = Base64.decode(base64Payload, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(raw)
        val ivLength = buffer.int
        require(ivLength in 12..16) { "Invalid GCM IV length" }
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val cipherBytes = ByteArray(buffer.remaining())
        buffer.get(cipherBytes)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }
}
