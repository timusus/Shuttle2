package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.tracing.trace
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.di.MainImmediateDispatcher
import com.simplecityapps.shuttle.persistence.EncryptedPreferences
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.MapKey
import dev.zacsweers.metro.Provider
import kotlin.reflect.KClass
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch

@MapKey
annotation class InitializerKey(val value: KClass<out AppInitializer>)

/**
 * When an initializer is built and run. Headless starts (Android Auto, media buttons, widgets, workers) have no UI, so
 * their main thread runs against the service ANR clock: only [ProcessStart] work runs there in Application.onCreate.
 */
enum class StartupPhase {
    /** Built and run on main in Application.onCreate: what every start needs before anything else runs. */
    ProcessStart,

    /**
     * Built off main once [ProcessStart] has run, as building it reads disk or the secure store, then run on main.
     * Every start, headless included. Its graph must reach no provider that waits on main and no main-thread-only
     * object (Media3, Cast, MediaSession, DownloadManager); no test can see the provider graph.
     */
    BuiltOffMain,

    /** Built and run on main at the process's first ON_START: work only the UI needs, which headless starts skip. */
    FirstForeground
}

fun startupPhase(type: KClass<out AppInitializer>): StartupPhase = when (type) {
    FavouriteSyncInitializer::class -> StartupPhase.BuiltOffMain

    SearchIndexInitializer::class,
    LibraryScanInitializer::class,
    PodcastsPromoInitializer::class -> StartupPhase.FirstForeground

    else -> StartupPhase.ProcessStart
}

class AppInitializers
@Inject
constructor(
    private val initializers: Map<KClass<out AppInitializer>, Provider<AppInitializer>>,
    private val encryptedPreferences: EncryptedPreferences,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @MainImmediateDispatcher private val mainDispatcher: CoroutineDispatcher
) {
    fun init(
        application: Application,
        processLifecycle: Lifecycle = ProcessLifecycleOwner.get().lifecycle
    ) {
        val processStartRun = CompletableDeferred<Unit>()
        // Launched first so the Keystore work overlaps the main thread's own startup.
        appCoroutineScope.launch(ioDispatcher) {
            encryptedPreferences.warmUp()
            // Every main-thread singleton is built by now, so building here never holds a lock main is waiting on.
            processStartRun.await()
            val built = runCatching { build(StartupPhase.BuiltOffMain) }
            // A plain post, not withContext: a failure crashes on main as at process start instead of reaching the
            // app scope's handler, which would swallow it.
            mainDispatcher.asExecutor().execute { run(built.getOrThrow(), application) }
        }

        run(build(StartupPhase.ProcessStart), application)
        processStartRun.complete(Unit)

        processLifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    owner.lifecycle.removeObserver(this)
                    run(build(StartupPhase.FirstForeground), application)
                }
            }
        )
    }

    private fun build(phase: StartupPhase): List<AppInitializer> = initializers
        .filterKeys { startupPhase(it) == phase }
        .values
        .map { it() }
        .sortedByDescending { it.priority() }

    private fun run(
        initializers: List<AppInitializer>,
        application: Application
    ) {
        initializers.forEach {
            val name = it::class.java.simpleName
            Log.i("AppInit", "Initialising $name")
            trace("S2 init $name") { it.init(application) }
        }
    }
}
