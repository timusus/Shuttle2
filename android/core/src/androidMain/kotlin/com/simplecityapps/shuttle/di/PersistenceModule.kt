package com.simplecityapps.shuttle.di

import android.content.Context
import com.simplecityapps.shuttle.persistence.DeviceLocalStore
import com.simplecityapps.shuttle.persistence.EncryptedPreferences
import com.simplecityapps.shuttle.persistence.KeyValueStore
import com.simplecityapps.shuttle.persistence.SecureStore
import com.simplecityapps.shuttle.persistence.SharedPreferencesKeyValueStore
import com.simplecityapps.shuttle.persistence.SharedPreferencesSecureStore
import com.simplecityapps.shuttle.settings.defaultSharedPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(AppScope::class)
@BindingContainer
class PersistenceModule {
    @SingleIn(AppScope::class)
    @Provides
    fun provideKeyValueStore(
        @ApplicationContext context: Context
    ): KeyValueStore = SharedPreferencesKeyValueStore(context.defaultSharedPreferences())

    // The file is excluded from backup and device transfer in backup_descriptor.xml and data_extraction_rules.xml
    @SingleIn(AppScope::class)
    @Provides
    fun provideDeviceLocalStore(
        @ApplicationContext context: Context
    ): DeviceLocalStore = DeviceLocalStore(SharedPreferencesKeyValueStore(context.getSharedPreferences("device_local_preferences", Context.MODE_PRIVATE)))

    @SingleIn(AppScope::class)
    @Provides
    fun provideSecureStore(encryptedPreferences: EncryptedPreferences): SecureStore = SharedPreferencesSecureStore(encryptedPreferences.preferences)
}
