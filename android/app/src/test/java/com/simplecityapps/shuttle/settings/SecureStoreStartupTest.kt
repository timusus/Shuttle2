package com.simplecityapps.shuttle.settings

import android.app.Application
import com.simplecityapps.shuttle.di.PersistenceModule
import com.simplecityapps.shuttle.persistence.EncryptedPreferences
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SecureStoreStartupTest {
    private val application: Application = RuntimeEnvironment.getApplication()

    @Test
    fun `providing the secure store leaves the encrypted file unopened`() {
        val encryptedPreferences = EncryptedPreferences(application)

        PersistenceModule().provideSecureStore(encryptedPreferences)

        encryptedPreferences.preferences.isInitialized() shouldBe false
    }
}
