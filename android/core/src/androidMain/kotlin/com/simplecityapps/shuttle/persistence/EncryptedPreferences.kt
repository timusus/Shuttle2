package com.simplecityapps.shuttle.persistence

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.settings.defaultSharedPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * The encrypted preferences file behind [SecureStore], opened on first use. Opening it reaches the Keystore and Tink,
 * which can take hundreds of milliseconds, so startup opens it on IO ([warmUp]) rather than during graph inject.
 */
@SingleIn(AppScope::class)
class EncryptedPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val preferences: Lazy<SharedPreferences> = lazy { open() }

    /** Opens the file now; call off the main thread so later main-thread reads find it open. */
    fun warmUp() {
        preferences.value
    }

    @SuppressLint("ApplySharedPref")
    private fun open(): SharedPreferences {
        // A file the current key can't decrypt (a restore onto a new device) is cleared and created again.
        return create() ?: run {
            context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE).edit().clear().commit()
            create()
        } ?: context.defaultSharedPreferences()
    }

    private fun create(): SharedPreferences? {
        val masterKey = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return try {
            EncryptedSharedPreferences.create(
                context,
                FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            logger.error { "Failed to create encrypted preferences" }
            null
        }
    }

    private companion object {
        const val FILE_NAME = "encrypted_preferences"
        val logger = Logger.tagged("EncryptedPreferences")
    }
}
