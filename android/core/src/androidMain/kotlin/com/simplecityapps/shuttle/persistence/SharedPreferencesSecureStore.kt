package com.simplecityapps.shuttle.persistence

import android.content.SharedPreferences

/** A [SecureStore] over a SharedPreferences file opened on first read or write: the app's [EncryptedPreferences]. */
class SharedPreferencesSecureStore(
    private val preferences: Lazy<SharedPreferences>
) : SecureStore {
    private val sharedPreferences: SharedPreferences get() = preferences.value

    override fun getString(key: String): String? = sharedPreferences.getString(key, null)

    override fun putString(
        key: String,
        value: String?
    ) {
        sharedPreferences.edit().putString(key, value).apply()
    }

    override fun getBoolean(key: String): Boolean = sharedPreferences.getBoolean(key, false)

    override fun putBoolean(
        key: String,
        value: Boolean
    ) {
        sharedPreferences.edit().putBoolean(key, value).apply()
    }
}
