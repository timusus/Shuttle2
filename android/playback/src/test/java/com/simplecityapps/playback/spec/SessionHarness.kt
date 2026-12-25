package com.simplecityapps.playback.spec

import android.os.Looper
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.google.common.util.concurrent.ListenableFuture
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.RequestHold
import com.simplecityapps.playback.androidauto.MediaIdHelper
import com.simplecityapps.playback.chromecast.FakeSongRepository
import com.simplecityapps.playback.fakes.FakeAlbumArtistRepository
import com.simplecityapps.playback.fakes.FakeAlbumRepository
import com.simplecityapps.playback.fakes.FakePlaylistRepository
import com.simplecityapps.playback.mediasession.CarAccess
import com.simplecityapps.playback.mediasession.PlayRequests
import com.simplecityapps.playback.mediasession.SHUFFLE_ALL_LOAD_WAIT_MS
import com.simplecityapps.playback.mediasession.SessionCallback
import com.simplecityapps.playback.mediasession.SessionPlayer
import com.simplecityapps.playback.mediasession.UriSongResolver
import com.simplecityapps.playback.mediasession.VoiceSearchResolver
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.entitlement.ServerAccessGate
import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.AlbumIndex
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.ui.actions.ObserveFavouriteSongIds
import com.simplecityapps.shuttle.ui.actions.ToggleFavourite
import java.time.Duration
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.robolectric.Shadows.shadowOf

/**
 * The media session over the real playback stack of a [PlaybackHarness], as the playback service builds it, with a
 * library of [songs], [albums] and [playlists] to browse. Tests drive it as another app does, through a
 * [MediaBrowser] connected to the session ([connect]), and observe the playback stack as the spec tests do.
 *
 * The saved queue counts as restored unless [restored] is false, as it is while the app starts. Controllers are trusted
 * (as the system, Android Auto and S2 itself are) unless [trusted] is false, as another installed app isn't.
 *
 * The browsers [connect] builds are cars (Android Auto) if [car] is true, gated by the real [CarAccess] and Pro gate
 * on [entitlement], whose trial starts as the app's does ([trialStarts] counts the starts).
 */
class SessionHarness(
    val playback: PlaybackHarness = PlaybackHarness(),
    songs: List<Song> = emptyList(),
    albums: List<Album> = emptyList(),
    playlists: Map<Playlist, List<Song>> = emptyMap(),
    restored: Boolean = true,
    trusted: Boolean = true,
    car: Boolean = false,
    /** How long a shuffle-all waits for the first song to load; tests that run the player's clock far ahead raise it. */
    shuffleAllLoadWaitMs: Long = SHUFFLE_ALL_LOAD_WAIT_MS,
    /** What the store says the user has: Pro by default. */
    val entitlement: MutableStateFlow<Entitlement> = MutableStateFlow(Entitlement.Pro(ProSource.Lifetime)),
    /** The Classical display setting, off by default as in a fresh [SessionPlayer]. */
    val classicalDisplay: MutableStateFlow<Boolean> = MutableStateFlow(false)
) {
    var trialStarts = 0
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** On the main looper, as the player's simulated clock doesn't wait for work on real IO threads. */
    private val ioDispatcher = Dispatchers.Main

    /** The playback service's own scope, which the session's callback and player run in; it ends as the service does. */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Whether the playback service is started: by a request's hold, or by Media3 as playback starts (it starts the
     * service in the foreground then, and leaves it started when playback pauses). Started, controllers unbinding
     * ([disconnect]) don't destroy it.
     */
    var serviceStarted = false
        private set

    /** Whether the service was destroyed, as PlaybackService.onDestroy goes: playback paused and the session's work ended. */
    var serviceDestroyed = false
        private set

    private var latestStartId = 0

    private val requestHold: RequestHold =
        RequestHold(
            serviceScope,
            startSelf = { start(hold = true) },
            stopSelf = { startId ->
                if (startId == latestStartId) {
                    serviceStarted = false
                    destroyIfUnused()
                }
            }
        )

    private fun start(hold: Boolean) {
        serviceStarted = true
        val startId = ++latestStartId
        // As the system calls onStartCommand: on the main thread, after the start returns.
        serviceScope.launch(Dispatchers.Main) { requestHold.onStart(startId, byHold = hold) }
    }

    private fun destroyIfUnused() {
        if (serviceDestroyed || browsers.isNotEmpty() || serviceStarted) return
        serviceDestroyed = true
        playback.playbackOperations.pause()
        serviceScope.cancel()
    }

    private val browsers = mutableListOf<MediaBrowser>()

    val session: MediaLibrarySession

    /** The requests the session and the app's own entry points (a file opened with the app, a voice search) share. */
    val playRequests: PlayRequests

    /** The session's callback, for what only the system asks it directly (the resumption controls). */
    val callback: SessionCallback

    val songRepository = FakeSongRepository(songs)

    init {
        playback.queueOperations.hasRestoredQueue = restored
        val context = playback.context
        val albumRepository = FakeAlbumRepository(albums)
        val artistRepository = FakeAlbumArtistRepository()
        val playlistRepository = FakePlaylistRepository(playlists)
        val mediaIdHelper = MediaIdHelper(context, playlistRepository, artistRepository, albumRepository, songRepository, { AlbumIndex(emptyList()) }, ioDispatcher)
        playRequests =
            PlayRequests(
                context = context,
                appCoroutineScope = scope,
                playbackOperations = playback.playbackOperations,
                playbackStateSource = playback.playbackOperations,
                queueOperations = playback.queueOperations,
                mediaIdHelper = mediaIdHelper,
                uriSongResolver = UriSongResolver(context, songRepository, ioDispatcher),
                voiceSearchResolver = VoiceSearchResolver(songRepository, playlistRepository, ioDispatcher),
                songRepository = songRepository,
                ioDispatcher = ioDispatcher,
                mainImmediateDispatcher = Dispatchers.Main.immediate,
                shuffleAllLoadWaitMs = shuffleAllLoadWaitMs
            )
        val gate = ServerAccessGate(entitlement, startTrial = {
            val eligible = entitlement.value == Entitlement.Free(trialUsed = false)
            if (eligible) {
                trialStarts++
                entitlement.value = Entitlement.Trial(Clock.System.now() + 14.days)
            }
            eligible
        })
        val carAccess = if (car) CarAccess(gate, carPackages = setOf(context.packageName)) else CarAccess(gate)
        callback = SessionCallback(context, playRequests, mediaIdHelper, playback.queueOperations, playback.playbackPreferenceManager::nowPlaying, serviceScope, Dispatchers.Main.immediate, carAccess, ToggleFavourite(songRepository), ObserveFavouriteSongIds(songRepository)(), requestHold, { trusted })
        val player = SessionPlayer(playback.appPlayer, playback.playbackOperations, playback.queueOperations, serviceScope, classicalDisplay, playback.playbackOperations::isRestoring) { session.controllerForCurrentRequest }
        session = MediaLibrarySession.Builder(context, player, callback).setId("session-${sessions++}").build()
        callback.launchMediaButtonUpdates(session)
        callback.launchRootRefreshes(session)
        serviceScope.launch {
            playback.playbackOperations.playbackStateFlow.collect { state -> if (state == PlaybackState.Playing) start(hold = false) }
        }
    }

    /** A browser connected to the session, as Android Auto's or a Bluetooth head unit's is, telling [listener] what the session sends it. */
    fun connect(listener: MediaBrowser.Listener = object : MediaBrowser.Listener {}): MediaBrowser = await(MediaBrowser.Builder(playback.context, session.token).setListener(listener).buildAsync()).also { browsers += it }

    /**
     * Disconnects [browser], as an app does once it has asked for something. Bound by no one then, the service is
     * destroyed ([serviceDestroyed]) unless it's started.
     */
    fun disconnect(browser: MediaBrowser) {
        browser.release()
        browsers -= browser
        playback.idle()
        destroyIfUnused()
        playback.idle()
    }

    /** Turns the main looper, where the session and the playback stack live, until [future] is done. */
    fun <T> await(future: ListenableFuture<T>): T {
        playback.runUntil { future.isDone }
        return future.get()
    }

    /**
     * Lets [ms] of the main thread's time pass, running the session's and service's delayed work (a hold's settle or
     * timeout) as it falls due. The player's clock doesn't move.
     */
    fun passMainTime(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        playback.idle()
    }

    fun release() {
        browsers.forEach(MediaBrowser::release)
        session.release()
        serviceScope.cancel()
        scope.cancel()
        playback.release()
    }

    private companion object {
        // A session id is unique within the process.
        var sessions = 0
    }
}
