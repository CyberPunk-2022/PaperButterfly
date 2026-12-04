package com.xhyyxl.paperbutterfly.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * API Key 安全存储
 * 对应 iOS 端的 Keychain，基于 Keystore + EncryptedSharedPreferences
 */
open class ApiKeyStore(private val context: Context?) {

    private val prefs: SharedPreferences? by lazy {
        context?.let {
            val masterKey = MasterKey.Builder(it)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            @Suppress("DEPRECATION")
            EncryptedSharedPreferences.create(
                it,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
    }

    open fun getApiKey(providerId: String): String? =
        prefs?.getString(providerId, null)

    open fun setApiKey(providerId: String, apiKey: String) {
        prefs?.edit()?.putString(providerId, apiKey)?.apply()
    }

    open fun removeApiKey(providerId: String) {
        prefs?.edit()?.remove(providerId)?.apply()
    }

    private companion object {
        const val PREFS_NAME = "paperbutterfly_api_keys"
    }
}
