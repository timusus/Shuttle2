package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.PrivacySettings
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.telemetry.AnalyticsSdk
import com.simplecityapps.shuttle.telemetry.AnalyticsStartup
import com.simplecityapps.shuttle.telemetry.CrashReportingSdk
import com.simplecityapps.shuttle.telemetry.TelemetryConsentGate
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TelemetryInitializerTest {
    private val crashReporting = object : CrashReportingSdk {
        var enabled: Boolean? = null

        override fun setEnabled(enabled: Boolean) {
            this.enabled = enabled
        }
    }

    private val analytics = object : AnalyticsSdk {
        override fun setEnabled(enabled: Boolean) = Unit
    }

    private fun TestScope.initializer(): TelemetryInitializer {
        val io = StandardTestDispatcher(testScheduler)
        val gate = TelemetryConsentGate(PrivacySettings(SettingsStore(InMemoryKeyValueStore())), crashReporting, analytics, backgroundScope)
        return TelemetryInitializer(gate, AnalyticsStartup(gate, io), backgroundScope, io)
    }

    @Test
    fun `crash reporting starts on the io dispatcher, not during init`() = runTest {
        initializer().init(RuntimeEnvironment.getApplication() as Application)

        crashReporting.enabled shouldBe null

        runCurrent()

        crashReporting.enabled shouldBe true
    }
}
