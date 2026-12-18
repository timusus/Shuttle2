package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.simplecityapps.shuttle.InstallDefaults
import com.simplecityapps.shuttle.persistence.GeneralPreferenceManager
import com.simplecityapps.shuttle.persistence.SharedPreferencesKeyValueStore
import com.simplecityapps.shuttle.settings.AnalyticsConsentSettings
import com.simplecityapps.shuttle.settings.PrivacySettings
import com.simplecityapps.shuttle.settings.RedesignNoticeSettings
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.settings.defaultSharedPreferences
import com.simplecityapps.shuttle.telemetry.AnalyticsStartup
import com.simplecityapps.shuttle.ui.screens.welcome.WelcomeSettings
import com.simplecityapps.testing.MainDispatcherRule
import dev.zacsweers.metro.Provider
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AppInitializersTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val application: Application = RuntimeEnvironment.getApplication()
    private val scheduler get() = mainDispatcherRule.testDispatcher.scheduler
    private val ioDispatcher = StandardTestDispatcher(mainDispatcherRule.testDispatcher.scheduler)

    // Queued like the real main looper, so work posted to main runs outside the posting coroutine.
    private val mainDispatcher = StandardTestDispatcher(mainDispatcherRule.testDispatcher.scheduler)
    private val built = mutableListOf<String>()
    private val started = mutableListOf<String>()
    private val events = mutableListOf<String>()

    private val processOwner = object : LifecycleOwner {
        val registry: LifecycleRegistry by lazy { LifecycleRegistry.createUnsafe(this) }
        override val lifecycle: Lifecycle get() = registry
    }

    private val initializerTypes = listOf(
        TelemetryInitializer::class,
        PlaybackInitializer::class,
        FavouriteSyncInitializer::class,
        SearchIndexInitializer::class,
        LibraryScanInitializer::class
    )

    private val initializers = appInitializers(initializerTypes.associateWith(::recording))

    @Test
    fun `a headless start runs the process-start and off-main initializers but not the foreground ones`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED

        initializers.init(application, processOwner.lifecycle)
        scheduler.advanceUntilIdle()

        started shouldContainExactly listOf("TelemetryInitializer", "PlaybackInitializer", "FavouriteSyncInitializer")
        built shouldNotContain "SearchIndexInitializer"
        built shouldNotContain "LibraryScanInitializer"
    }

    @Test
    fun `off-main initializers run on main only after the process-start ones`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED

        initializers.init(application, processOwner.lifecycle)

        started shouldContainExactly listOf("TelemetryInitializer", "PlaybackInitializer")

        scheduler.advanceUntilIdle()

        started shouldContainExactly listOf("TelemetryInitializer", "PlaybackInitializer", "FavouriteSyncInitializer")
    }

    @Test
    fun `off-main initializers are not built until the process-start ones have run`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED
        // IO free at once, so it would race main to the shared singletons if nothing held it back.
        val eagerIo = UnconfinedTestDispatcher(scheduler)

        appInitializers(initializerTypes.associateWith(::recording), io = eagerIo).init(application, processOwner.lifecycle)
        scheduler.advanceUntilIdle()

        events shouldContainExactly listOf(
            "build TelemetryInitializer",
            "build PlaybackInitializer",
            "init TelemetryInitializer",
            "init PlaybackInitializer",
            "build FavouriteSyncInitializer",
            "init FavouriteSyncInitializer"
        )
    }

    @Test
    fun `an off-main initializer that fails to build crashes on main`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED
        val failing = mapOf(
            PlaybackInitializer::class to recording(PlaybackInitializer::class),
            FavouriteSyncInitializer::class to Provider<AppInitializer> { error("build failed") }
        )

        appInitializers(failing).init(application, processOwner.lifecycle)

        shouldThrow<IllegalStateException> { scheduler.advanceUntilIdle() }.message shouldBe "build failed"
    }

    @Test
    fun `an off-main initializer that fails to run crashes on main`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED
        val failing = mapOf<KClass<out AppInitializer>, Provider<AppInitializer>>(
            FavouriteSyncInitializer::class to Provider {
                object : AppInitializer {
                    override fun init(application: Application): Unit = error("init failed")
                }
            }
        )

        appInitializers(failing).init(application, processOwner.lifecycle)

        shouldThrow<IllegalStateException> { scheduler.advanceUntilIdle() }.message shouldBe "init failed"
    }

    @Test
    fun `a headless upgrader who dismissed the consent card has analytics off before analytics starts`() {
        val store = SharedPreferencesKeyValueStore(application.defaultSharedPreferences().apply { edit().clear().commit() })
        val preferenceManager = GeneralPreferenceManager(store)
        val privacySettings = PrivacySettings(SettingsStore(store))
        val consentSettings = AnalyticsConsentSettings(SettingsStore(store))
        preferenceManager.previousVersionCode = 26010101
        consentSettings.asked.value = true

        var analyticsAtStart: Boolean? = null
        val analyticsStartup = mockk<AnalyticsStartup>(relaxed = true)
        every { analyticsStartup.schedule(any()) } answers { analyticsAtStart = privacySettings.analytics.value }
        val telemetry = TelemetryInitializer(
            consentGate = mockk(relaxed = true),
            analyticsStartup = analyticsStartup,
            scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher),
            ioDispatcher = ioDispatcher
        )
        val installDefaults = InstallDefaultsInitializer(
            InstallDefaults(preferenceManager, privacySettings, consentSettings, WelcomeSettings(SettingsStore(store)), RedesignNoticeSettings(SettingsStore(store)))
        )

        appInitializers(
            mapOf(
                TelemetryInitializer::class to Provider<AppInitializer> { telemetry },
                InstallDefaultsInitializer::class to Provider<AppInitializer> { installDefaults }
            )
        ).init(application, processOwner.lifecycle.also { processOwner.registry.currentState = Lifecycle.State.CREATED })

        analyticsAtStart shouldBe false
    }

    @Test
    fun `the first foreground runs the foreground initializers once`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED
        initializers.init(application, processOwner.lifecycle)
        scheduler.advanceUntilIdle()

        processOwner.registry.currentState = Lifecycle.State.STARTED
        processOwner.registry.currentState = Lifecycle.State.CREATED
        processOwner.registry.currentState = Lifecycle.State.STARTED

        started.filter { it == "SearchIndexInitializer" || it == "LibraryScanInitializer" }.size shouldBe 2
        started.takeLast(2).toSet() shouldBe setOf("SearchIndexInitializer", "LibraryScanInitializer")
    }

    @Test
    fun `only UI work waits for the first foreground`() {
        val foreground = listOf(
            SearchIndexInitializer::class,
            LibraryScanInitializer::class,
            PodcastsPromoInitializer::class
        )
        val offMain = listOf(
            FavouriteSyncInitializer::class
        )
        // Scrobbling and PlaybackReporting reach the player, which must be built on main; Entitlement connects billing,
        // which a headless start needs to decide server access.
        val processStart = listOf(
            TelemetryInitializer::class,
            InstallDefaultsInitializer::class,
            TimberInitializer::class,
            PlaybackInitializer::class,
            ScrobblingInitializer::class,
            PlaybackReportingInitializer::class,
            EntitlementInitializer::class,
            MediaProviderInitializer::class,
            DownloadsInitializer::class,
            WidgetInitializer::class,
            ShortcutInitializer::class,
            AppearanceInitializer::class
        )

        foreground.map(::startupPhase).toSet() shouldBe setOf(StartupPhase.FirstForeground)
        offMain.map(::startupPhase).toSet() shouldBe setOf(StartupPhase.BuiltOffMain)
        processStart.map(::startupPhase).toSet() shouldBe setOf(StartupPhase.ProcessStart)
    }

    private fun appInitializers(
        providers: Map<KClass<out AppInitializer>, Provider<AppInitializer>>,
        io: CoroutineDispatcher = ioDispatcher
    ) = AppInitializers(
        initializers = providers,
        // The Keystore edge: opening the real file needs an AndroidKeyStore Robolectric doesn't have
        encryptedPreferences = mockk(relaxed = true),
        // Swallows like the app scope's handler, so a failure only surfaces if it is rethrown on main.
        appCoroutineScope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher + CoroutineExceptionHandler { _, _ -> }),
        ioDispatcher = io,
        mainDispatcher = mainDispatcher
    )

    private fun recording(type: KClass<out AppInitializer>): Provider<AppInitializer> {
        val name = type.simpleName!!
        return Provider {
            built += name
            events += "build $name"
            object : AppInitializer {
                override fun init(application: Application) {
                    started += name
                    events += "init $name"
                }
            }
        }
    }
}
