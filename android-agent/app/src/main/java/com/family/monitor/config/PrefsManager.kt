package com.family.monitor.config

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class PrefsManager(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val preferences = EncryptedSharedPreferences.create(
        context,
        "family_safety_secure_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var baseUrl: String
        get() = preferences.getString(KEY_BASE_URL, "") ?: ""
        set(value) = preferences.edit().putString(KEY_BASE_URL, value.trimEnd('/')).apply()

    var deviceId: String
        get() = preferences.getString(KEY_DEVICE_ID, "") ?: ""
        set(value) = preferences.edit().putString(KEY_DEVICE_ID, value.trim()).apply()

    var deviceToken: String
        get() = preferences.getString(KEY_DEVICE_TOKEN, "") ?: ""
        set(value) = preferences.edit().putString(KEY_DEVICE_TOKEN, value.trim()).apply()

    var lastSuccessfulSync: Long
        get() = preferences.getLong(KEY_LAST_SYNC, 0L)
        set(value) = preferences.edit().putLong(KEY_LAST_SYNC, value).apply()

    fun isConfigured(): Boolean =
        baseUrl.isNotBlank() && deviceId.isNotBlank() && deviceToken.isNotBlank()

    private companion object {
        const val KEY_BASE_URL = "base_url"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_DEVICE_TOKEN = "device_token"
        const val KEY_LAST_SYNC = "last_successful_sync"
    }
}
