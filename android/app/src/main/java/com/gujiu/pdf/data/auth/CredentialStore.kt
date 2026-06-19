package com.gujiu.pdf.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.gujiu.pdf.BuildConfig
import com.gujiu.pdf.data.files.PathFileUtils
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CredentialStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        val storedUrl = preferences.getString(KEY_SERVER_URL, null)
        if (storedUrl in LEGACY_SERVER_URLS) {
            preferences.edit().putString(KEY_SERVER_URL, BuildConfig.DEFAULT_SERVER_URL).apply()
        }
    }

    var serverUrl: String
        get() = preferences.getString(KEY_SERVER_URL, null) ?: BuildConfig.DEFAULT_SERVER_URL
        set(value) {
            preferences.edit().putString(KEY_SERVER_URL, PathFileUtils.normalizeServerUrl(value)).apply()
        }

    var username: String?
        get() = preferences.getString(KEY_USERNAME, null)
        private set(value) {
            preferences.edit().putString(KEY_USERNAME, value).apply()
        }

    var token: String?
        get() = decryptToken()
        private set(value) {
            if (value.isNullOrBlank()) {
                preferences.edit().remove(KEY_TOKEN).remove(KEY_TOKEN_IV).apply()
            } else {
                encryptToken(value)
            }
        }

    val hasRemoteCredential: Boolean
        get() = BuildConfig.APP_CLIENT_TOKEN.isNotBlank() || !token.isNullOrBlank()

    fun saveLogin(token: String, username: String) {
        this.token = token
        this.username = username
    }

    fun clearLogin() {
        token = null
        username = null
    }

    private fun encryptToken(value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString(KEY_TOKEN, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_TOKEN_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun decryptToken(): String? {
        val encryptedText = preferences.getString(KEY_TOKEN, null) ?: return null
        val ivText = preferences.getString(KEY_TOKEN_IV, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(128, Base64.decode(ivText, Base64.NO_WRAP)),
            )
            String(cipher.doFinal(Base64.decode(encryptedText, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrElse {
            preferences.edit().remove(KEY_TOKEN).remove(KEY_TOKEN_IV).apply()
            null
        }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "secure_session"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_USERNAME = "username"
        const val KEY_TOKEN = "token"
        const val KEY_TOKEN_IV = "token_iv"
        const val KEY_ALIAS = "gujiu_pdf_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        val LEGACY_SERVER_URLS = setOf(
            "http://192.168.1.67/",
            "http://192.168.1.70/",
        )
    }
}
