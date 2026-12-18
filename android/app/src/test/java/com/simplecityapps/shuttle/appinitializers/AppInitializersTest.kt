package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.simplecityapps.shuttle.persistence.EncryptedPreferences
import com.simplecityapps.testing.MainDispatcherRule
import dev.zacsweers.metro.Provider
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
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
    private val ioDispatcher = StandardTestDispatcher(mainDispatcherRule.testDispatcher.scheduler)
    private val built = mutableListOf<String>()
    private val started = mutableListOf<String>()

    private val processOwner = object : LifecycleOwner {
        val registry: LifecycleRegistry by lazy { LifecycleRegistry.createUnsafe(this) }
        override val lifecycle: Lifecycle get() = registry
    }

    private val initializers = AppInitializers(
        initializers = listOf(
            TelemetryInitializer::class,
            PlaybackInitializer::class,
            ScrobblingInitializer::class,
            SearchIndexInitializer::class,
            EntitlementInitializer::class
        ).associateWith(::recording),
        // The Keystore edge: opening the real file needs an AndroidKeyStore Robolectric doesn't have
        encryptedPreferences = mockk(relaxed = true),
        appCoroutineScope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher),
        ioDispatcher = ioDispatcher,
        mainDispatcher = mainDispatcherRule.testDispatcher
    )

    @Test
    fun `a headless start runs the process-start and off-main initializers but not the foreground ones`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED

        initializers.init(application, processOwner.lifecycle)
        mainDispatcherRule.testDispatcher.scheduler.advanceUntilIdle()

        started shouldContainExactly listOf("TelemetryInitializer", "PlaybackInitializer", "ScrobblingInitializer")
        built shouldNotContain "SearchIndexInitializer"
        built shouldNotContain "EntitlementInitializer"
    }

    @Test
    fun `off-main initializers are built on the IO dispatcher after the process-start ones`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED

        initializers.init(application, processOwner.lifecycle)

        started shouldContainExactly listOf("TelemetryInitializer", "PlaybackInitializer")
        built shouldNotContain "ScrobblingInitializer"

        ioDispatcher.scheduler.advanceUntilIdle()

        started shouldContainExactly listOf("TelemetryInitializer", "PlaybackInitializer", "ScrobblingInitializer")
    }

    @Test
    fun `the first foreground runs the foreground initializers once`() {
        processOwner.registry.currentState = Lifecycle.State.CREATED
        initializers.init(application, processOwner.lifecycle)
        mainDispatcherRule.testDispatcher.scheduler.advanceUntilIdle()

        processOwner.registry.currentState = Lifecycle.State.STARTED
        processOwner.registry.currentState = Lifecycle.State.CREATED
        processOwner.registry.currentState = Lifecycle.State.STARTED

        started.filter { it == "SearchIndexInitializer" || it == "EntitlementInitializer" }.size shouldBe 2
        started.takeLast(2).toSet() shouldBe setOf("SearchIndexInitializer", "EntitlementInitializer")
    }

    @Test
    fun `only UI work waits for the first foreground`() {
        val foreground = listOf(
            SearchIndexInitializer::class,
            EntitlementInitializer::class,
            InstallDefaultsInitializer::class,
            LibraryScanInitializer::class,
            PodcastsPromoInitializer::class
        )
        val offMain = listOf(
            ScrobblingInitializer::class,
            PlaybackReportingInitializer::class,
            FavouriteSyncInitializer::class,
            DownloadsInitializer::class
        )
        val processStart = listOf(
            TelemetryInitializer::class,
            TimberInitializer::class,
            PlaybackInitializer::class,
            MediaProviderInitializer::class,
            WidgetInitializer::class,
            ShortcutInitializer::class,
            AppearanceInitializer::class
        )

        foreground.map(::startupPhase).toSet() shouldBe setOf(StartupPhase.FirstForeground)
        offMain.map(::startupPhase).toSet() shouldBe setOf(StartupPhase.BuiltOffMain)
        processStart.map(::startupPhase).toSet() shouldBe setOf(StartupPhase.ProcessStart)
    }

    private fun recording(type: KClass<out AppInitializer>): Provider<AppInitializer> {
        val name = type.simpleName!!
        return Provider {
            built += name
            object : AppInitializer {
                override fun init(application: Application) {
                    started += name
                }
            }
        }
    }
}
