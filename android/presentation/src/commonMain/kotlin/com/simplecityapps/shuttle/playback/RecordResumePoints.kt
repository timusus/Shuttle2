package com.simplecityapps.shuttle.playback

import com.simplecityapps.mediaprovider.repository.playhistory.PlayHistoryRepository
import com.simplecityapps.mediaprovider.repository.playhistory.ResumePoint
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.PlaybackStateSource
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.Inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Saves a context's resume point only once its song plays, so a restored queue doesn't overwrite it. */
class RecordResumePoints(
    private val playbackStateSource: PlaybackStateSource,
    private val queueOperations: QueueOperations,
    private val playHistoryRepository: PlayHistoryRepository,
    private val appCoroutineScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val now: () -> Instant
) {
    @Inject
    constructor(
        playbackStateSource: PlaybackStateSource,
        queueOperations: QueueOperations,
        playHistoryRepository: PlayHistoryRepository,
        @AppCoroutineScope appCoroutineScope: CoroutineScope,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ) : this(playbackStateSource, queueOperations, playHistoryRepository, appCoroutineScope, ioDispatcher, { Clock.System.now() })

    private class Current(
        val uid: Long,
        val song: Song,
        /** A song queued outside the context never names the context's point. */
        var addedOutsideContext: Boolean
    ) {
        var positionMs: Int? = null

        /** Where the song was when it finished the context; null while the context isn't finished. */
        var finishedAtMs: Int? = null
        var playedThrough = false

        /** The queue's context as the song last played; null until it plays, and nothing is saved before then. */
        var context: PlayContext? = null

        var track: Int? = null
        var trackCount = 0
        var shuffled = false
    }

    /** The current queue item; main thread only, as is everything below. */
    private var current: Current? = null

    private var lastSavedAt: Instant? = null

    /** The latest point held back by [WRITE_INTERVAL], and the job that writes it once that's up. */
    private var heldBack: ResumePoint? = null
    private var heldBackWrite: Job? = null

    private val writes = Channel<ResumePoint>(Channel.UNLIMITED)

    fun start() {
        appCoroutineScope.launch(ioDispatcher) {
            for (point in writes) {
                try {
                    playHistoryRepository.saveResumePoint(point)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.error(e) { "Failed to save the resume point of a context of type ${point.context.type}" }
                }
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            queueOperations.queueStateFlow.collect { state ->
                val item = state.currentItem
                if (item?.uid != current?.uid) {
                    val outgoing = current
                    outgoing?.let { save(it) }
                    current = item?.let { Current(it.uid, it.song, it.addedOutsideContext) }
                    handOff(outgoing, state)
                }
                current?.apply {
                    // A same-songs setQueue clears the mark without changing the uid.
                    addedOutsideContext = item?.addedOutsideContext ?: addedOutsideContext
                    track = state.contextPosition()
                    trackCount = state.items.count { item -> !item.addedOutsideContext }
                    shuffled = state.shuffleMode == ShuffleMode.On
                }
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            playbackStateSource.progressFlow.collect { progress ->
                val point = current ?: return@collect
                val position = progress?.position ?: return@collect
                val previous = point.positionMs
                point.positionMs = position
                val playing = playbackStateSource.playbackStateFlow.value == PlaybackState.Playing
                if (playing && previous != null && position < previous) point.finishedAtMs = null
                val tick = playing && previous != null && position - previous in 1..RecordPlays.MAX_TICK_MS && !point.addedOutsideContext
                // A replay goes back to the start before it reports playing, so no drop is seen: playing on from before the end is one.
                val replays = tick && point.finishedAtMs?.let { position < it } == true
                if (replays) point.finishedAtMs = null
                // A restored queue gets its context back after its current item, and a song only settles by playing on.
                val settles = tick && point.context == null
                if (tick) point.context = queueOperations.playContext
                // Playing on after its end means it repeated. Not cleared on the wrap itself: Android publishes the next item's 0 before its queue moves on.
                if (tick) point.playedThrough = false
                val due = lastSavedAt?.let { now() - it >= SAVE_INTERVAL } ?: true
                if (!tick || settles || replays || due) save(point)
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            playbackStateSource.pausePositionFlow.collect { songPosition ->
                val point = current?.takeIf { it.song.id == songPosition.song.id } ?: return@collect
                point.positionMs = songPosition.positionMs
                save(point, promptly = true)
            }
        }
        appCoroutineScope.launch(Dispatchers.Main.immediate) {
            playbackStateSource.trackEndedFlow.collect { end ->
                val point = current?.takeIf { it.uid == end.uid } ?: return@collect
                val state = queueOperations.queueStateFlow.value
                val lastContextSong = state.currentPosition?.let { position -> state.items.drop(position + 1).all { it.addedOutsideContext } } == true
                if (point.addedOutsideContext) return@collect
                if (lastContextSong && queueOperations.getRepeatMode() == RepeatMode.Off) {
                    point.finishedAtMs = point.positionMs ?: point.song.duration
                    save(point, promptly = true)
                } else {
                    point.playedThrough = true
                }
            }
        }
    }

    /** The current item's index among the context's songs, skipping added ones. */
    private fun QueueState.contextPosition(): Int? = currentPosition?.let { contextPositionAt(it) }

    private fun QueueState.contextPositionAt(position: Int): Int = items.take(position).count { !it.addedOutsideContext }

    /**
     * After [outgoing] played through, the next context song takes the point at once: a pause before its first tick would
     * leave the point at the outgoing song's end. An added song in between carries the hand-off on, and the point goes
     * to the context song after it right away, as it's the one a pause there should resume.
     */
    private fun handOff(
        outgoing: Current?,
        state: QueueState
    ) {
        if (outgoing?.playedThrough != true || queueOperations.playContext != outgoing.context) return
        val now = current ?: return
        val position = state.currentPosition ?: return
        val target = if (now.addedOutsideContext) {
            now.context = outgoing.context
            now.playedThrough = true
            // On repeat all the queue wraps past the added songs to the context's first song.
            val next = (position + 1 until state.items.size).firstOrNull { !state.items[it].addedOutsideContext }
                ?: state.items.indices.firstOrNull { !state.items[it].addedOutsideContext }?.takeIf { queueOperations.getRepeatMode() == RepeatMode.All }
                ?: return
            Current(state.items[next].uid, state.items[next].song, addedOutsideContext = false).also { it.track = state.contextPositionAt(next) }
        } else {
            now.also { it.track = state.contextPositionAt(position) }
        }
        target.context = outgoing.context
        target.positionMs = 0
        target.trackCount = state.items.count { item -> !item.addedOutsideContext }
        target.shuffled = state.shuffleMode == ShuffleMode.On
        save(target, promptly = true)
    }

    private fun save(
        point: Current,
        promptly: Boolean = false
    ) {
        if (point.addedOutsideContext) return
        val context = point.context?.takeIf { it != PlayContext.None } ?: return
        val track = point.track ?: return
        val resumePoint = ResumePoint(
            context = context,
            mediaProvider = point.song.mediaProvider,
            songPath = point.song.path,
            positionMs = (point.positionMs ?: 0).toLong(),
            track = track,
            trackCount = point.trackCount,
            shuffled = point.shuffled,
            finished = point.finishedAtMs != null,
            updatedAt = now()
        )
        // Another context's point held back goes first, so each context keeps its own.
        heldBack?.takeIf { it.context != context }?.let(::write)
        val due = lastSavedAt?.let { resumePoint.updatedAt - it >= WRITE_INTERVAL } ?: true
        if (promptly || due) {
            write(resumePoint)
        } else {
            heldBack = resumePoint
            if (heldBackWrite == null) {
                heldBackWrite = appCoroutineScope.launch(Dispatchers.Main.immediate) {
                    delay(WRITE_INTERVAL)
                    heldBackWrite = null
                    heldBack?.let(::write)
                }
            }
        }
    }

    private fun write(point: ResumePoint) {
        if (heldBack?.context == point.context) {
            heldBack = null
            heldBackWrite?.cancel()
            heldBackWrite = null
        }
        lastSavedAt = point.updatedAt
        writes.trySend(point)
    }

    companion object {
        /** How often a point is saved while its song plays on. */
        val SAVE_INTERVAL = 10.seconds

        /** The least time between two writes, bar the ones that go straight away. */
        val WRITE_INTERVAL = 2.seconds

        private val logger = Logger.tagged("RecordResumePoints")
    }
}
