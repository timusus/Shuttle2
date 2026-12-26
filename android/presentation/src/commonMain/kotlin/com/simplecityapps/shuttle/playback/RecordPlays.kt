package com.simplecityapps.shuttle.playback

import com.simplecityapps.mediaprovider.repository.playhistory.PlayHistoryRepository
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.PlaybackStateSource
import com.simplecityapps.playback.TrackEnd
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.Inject
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Writes a listen once it reaches the threshold, so it survives the app being killed mid-song, and each song's place:
 * on a pause once it has played, and for podcasts and audiobooks also on leaving it and as it plays on.
 */
class RecordPlays(
    private val playbackStateSource: PlaybackStateSource,
    private val queueOperations: QueueOperations,
    private val songRepository: SongRepository,
    private val playHistoryRepository: PlayHistoryRepository,
    private val appCoroutineScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val now: () -> Instant
) {
    @Inject
    constructor(
        playbackStateSource: PlaybackStateSource,
        queueOperations: QueueOperations,
        songRepository: SongRepository,
        playHistoryRepository: PlayHistoryRepository,
        @AppCoroutineScope appCoroutineScope: CoroutineScope,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ) : this(playbackStateSource, queueOperations, songRepository, playHistoryRepository, appCoroutineScope, ioDispatcher, { Clock.System.now() })

    private class Listen(
        val uid: Long,
        var song: Song,
        val startedAt: Instant,
        val context: PlayContext
    ) {
        var listenedMs: Long = 0
        var lastPositionMs: Int? = null

        /** The place last heard or paused at, unlike [lastPositionMs], which can be the next song's before the queue moves on. */
        var heardMs: Int? = null

        /** Whether any copy is a podcast or audiobook: a server's copy has no path that says so. */
        val keepsPlace: Boolean
            get() = song.keepsPlace || song.copies.any { it.keepsPlace }

        /** [listenedMs] as the place was last saved for playing on. */
        var placeSavedAtMs: Long = 0

        /** [listenedMs] at the last backward jump. */
        var jumpedBackAtMs: Long = 0

        /** Whether a progress tick was before the threshold: only then does reaching it count. */
        var wasBeforeThreshold = false

        /** The play's event id as it's written, once the listen reached the threshold. */
        var recorded: Deferred<Long?>? = null
    }

    /** The current item's listen; main thread only, as is everything below. */
    private var listen: Listen? = null

    /** The last listen, ended as the queue moved on, waiting [TRACK_END_GRACE_MS] for a track end. */
    private var ended: Pair<Listen, Job>? = null

    /** Each song's place as written here, by song id, the last written last: the queue's songs keep the one they were loaded with. */
    private val places = mutableMapOf<Long, Int>()

    /** Writes of places and play-throughs, in order, so an older place can't land last. */
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    /** The flows are collected on main straight away, missing none of the events sent after. */
    fun start() {
        appCoroutineScope.launch(ioDispatcher) {
            for (write in writes) {
                try {
                    write()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.error(e) { "Failed to save a song's place" }
                }
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            queueOperations.queueStateFlow.collect { state ->
                val item = state.currentItem
                if (item?.uid != listen?.uid) {
                    endListen()
                    listen = item?.let { Listen(it.uid, it.song, now(), queueOperations.playContext) }
                } else if (item != null) {
                    // Playback can fall back to another copy under the same entry, and a restored song gets its copies late.
                    listen?.song = item.song
                }
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            playbackStateSource.progressFlow.collect { progress ->
                val current = listen ?: return@collect
                val position = progress?.position ?: return@collect
                val playing = playbackStateSource.playbackStateFlow.value == PlaybackState.Playing
                val step = current.lastPositionMs?.let { position - it }
                if (step != null && step in 1..MAX_TICK_MS && playing) {
                    current.listenedMs += step
                    current.heardMs = position
                    if (current.keepsPlace && current.listenedMs - current.placeSavedAtMs >= PLACE_INTERVAL_MS) {
                        current.placeSavedAtMs = current.listenedMs
                        savePlace(current, position)
                    }
                } else if (step != null && step < 0) {
                    // Saved before the count restarts: this may be the next file's 0, ahead of the queue moving on.
                    if (current.keepsPlace) current.heardMs?.let { savePlace(current, it) }
                    current.jumpedBackAtMs = current.listenedMs
                    current.placeSavedAtMs = current.listenedMs
                }
                current.lastPositionMs = position
                val durationMs = progress.duration.takeIf { it > 0 } ?: current.song.duration
                val threshold = PlayHistoryRepository.listenThresholdMs(durationMs.toLong()) ?: return@collect
                when {
                    position < threshold -> current.wasBeforeThreshold = true
                    playing && current.wasBeforeThreshold && current.recorded == null -> record(current)
                }
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            playbackStateSource.trackEndedFlow.collect { end ->
                keepPlace(end.song, end.song.duration)
                writes.trySend { songRepository.recordPlayedThrough(end.song) }
                onTrackEnded(end)
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            playbackStateSource.pausePositionFlow.collect { songPosition ->
                // A song that hasn't played reports where it was loaded, or 0, not a place the listener reached.
                val current = listen?.takeIf { it.song.id == songPosition.song.id } ?: return@collect
                val heardMs = current.heardMs ?: return@collect
                if (current.keepsPlace) {
                    // Later than heard is a seek not yet played from; earlier waits to be heard.
                    val placeMs = maxOf(heardMs, songPosition.positionMs)
                    current.heardMs = placeMs
                    savePlace(current, placeMs)
                } else {
                    write(songPosition.song, songPosition.positionMs)
                }
            }
        }
    }

    /** Saves a podcast or audiobook's place, going back from the stored one only once enough has been heard since any jump back. */
    private fun savePlace(
        listen: Listen,
        positionMs: Int
    ) {
        if (positionMs < placeOf(listen.song) && listen.listenedMs - listen.jumpedBackAtMs < PLACE_INTERVAL_MS) return
        write(listen.song, positionMs)
    }

    /**
     * [song]'s place, shared by its copies as the library shows it: the last one written here, else the later of its own
     * and its last played copy's.
     */
    private fun placeOf(song: Song): Int {
        val ids = song.copies.map { it.id } + song.id
        return places.entries.lastOrNull { it.key in ids }?.value
            ?: maxOf(song.playbackPosition, song.copies.filter { it.lastPlayed != null }.maxByOrNull { it.lastPlayed!! }?.playbackPosition ?: 0)
    }

    private fun keepPlace(
        song: Song,
        positionMs: Int
    ) {
        // Putting an existing key back would leave it in its old order.
        places.remove(song.id)
        places[song.id] = positionMs
    }

    private fun write(
        song: Song,
        positionMs: Int
    ) {
        keepPlace(song, positionMs)
        writes.trySend { songRepository.setPlaybackPosition(song, positionMs) }
    }

    private fun onTrackEnded(end: TrackEnd) {
        val pending = ended
        val current = listen
        when {
            pending != null && pending.first.uid == end.uid -> {
                pending.second.cancel()
                ended = null
                complete(pending.first)
            }

            current != null && current.uid == end.uid -> {
                complete(current)
                // It starts over on repeat, or the queue moves on and the fresh listen never reaches the threshold.
                listen = Listen(current.uid, current.song, now(), current.context)
            }
        }
    }

    /** Ends the current listen as the queue moves on: a track end for it may still follow, for a short while. */
    private fun endListen() {
        val current = listen ?: return
        if (current.keepsPlace) current.heardMs?.let { savePlace(current, it) }
        ended?.second?.cancel()
        val job = appCoroutineScope.launch(Dispatchers.Main.immediate) {
            delay(TRACK_END_GRACE_MS)
            ended = null
        }
        ended = current to job
    }

    private fun record(listen: Listen) {
        val listenedMs = listen.listenedMs
        listen.recorded = appCoroutineScope.async(ioDispatcher) {
            playHistoryRepository.recordPlay(listen.song, listen.startedAt, listenedMs, completed = false, listen.context)
        }
    }

    /** Marks [listen]'s play completed, if it reached the threshold and was written. */
    private fun complete(listen: Listen) {
        val recorded = listen.recorded ?: return
        val listenedMs = listen.listenedMs
        appCoroutineScope.launch(ioDispatcher) {
            recorded.await()?.let { id -> playHistoryRepository.completePlay(id, listenedMs) }
        }
    }

    companion object {
        /** How long a listen waits for its track end after the queue moves on. */
        const val TRACK_END_GRACE_MS = 2_000L

        /** The largest step between progress ticks counted as listening (a tick at up to 2x speed, or a late one). */
        const val MAX_TICK_MS = 10_000

        /** How much play between saves of a place, and how much is heard before it may move back. */
        const val PLACE_INTERVAL_MS = 30_000L

        private val logger = Logger.tagged("RecordPlays")
    }
}
