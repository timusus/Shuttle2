package com.simplecityapps.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import com.simplecityapps.playback.chromecast.CastQueue
import com.simplecityapps.playback.engine.PlayerThread
import com.simplecityapps.playback.persistence.QueueStore
import com.simplecityapps.playback.queue.QueueAddition
import com.simplecityapps.playback.queue.QueueEntry
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.queue.queueEntryOrNull
import com.simplecityapps.shuttle.di.FatalErrors
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.SourceStateStore
import com.simplecityapps.shuttle.settings.Preference
import com.simplecityapps.shuttle.telemetry.Breadcrumbs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * [PlaybackOperations] over [player], whose playlist is the queue (see [QueueFacade][com.simplecityapps.playback.queue.QueueFacade]): calls forwarded to the player
 * and the queue, and flows derived from the player's events and state. Nothing here keeps its own copy of the
 * position, the current item or the queue. What the player doesn't do itself is done by the listeners this puts on it,
 * one concern each: [CastHandover] (playback moving to and from a Cast receiver), [ItemLoader] (load completion and
 * skipping songs that fail to load), [QueueStore] (the saved queue and position to resume from), [PlaybackSpeedStore],
 * [WakeModeUpdater] and [CallHold] (a play during a call waits for it to end), plus [ProgressTicker]. The player
 * handles audio focus and headphones being unplugged itself (see [com.simplecityapps.playback.exoplayer.ExoPlayerFactory]).
 *
 * [player] plays locally, or on a Cast receiver while a Cast session is up: a Cast player around [localPlayer] switches
 * between the two, handing the queue and position over (see [CastQueue]).
 *
 * Callable from any thread, on [PlayerThread]'s rule: a call that changes playback runs on the main thread, where the
 * player lives, straight away if made there, else posted to it; a read made off it returns the last published state.
 */
class PlaybackFacade(
    private val queueOperations: QueueOperations,
    private val player: Player,
    /** The local player: [player] itself, or the one a Cast player plays through when not casting. */
    private val localPlayer: ExoPlayer,
    /** Saves the queue and the position to resume from; registered here with the other listeners. */
    private val queueStore: QueueStore,
    /** Where the player's speed is kept across restarts. */
    playbackSpeed: Preference<Float>,
    /** Says when a call is on, and when it ends, so a play during one waits for it. */
    callMonitor: CallMonitor,
    appCoroutineScope: CoroutineScope,
    private val mainImmediateDispatcher: CoroutineDispatcher,
    fatalErrors: FatalErrors,
    /** Keeps a Cast receiver's queue in line, and says when it has played the queue out; null when there's no Cast. */
    castQueue: CastQueue?,
    /** The name of the device the current Cast session plays on (see [CastHandover]). */
    castDeviceName: () -> String? = { null },
    /** Whether an item's URI streams a transcode the server drops when another starts (see [ItemLoader]). */
    isReplaceableTranscode: (Uri) -> Boolean = { false },
    /** Keeps the playback service in the foreground while a play is held for a call (see [CallHold]). */
    foregroundHold: ForegroundHold = ForegroundHold {},
    /** Where songs that fail to play are marked missing, so another copy ranks first (see [ItemLoader]). */
    sourceState: SourceStateStore? = null,
    /** Plays another copy of an entry's song in its place (see [ItemLoader]). */
    replaceSong: (uid: Long, song: Song) -> Unit = { _, _ -> },
    /** Told of a song whose server answered 401 (see [ItemLoader]). */
    onStreamUnauthorized: (Song) -> Unit = {}
) : PlaybackOperations,
    PlaybackStateSource {
    private val playerThread = PlayerThread(player, fatalErrors)

    private val handover: CastHandover = CastHandover(player, castDeviceName) { remote -> if (!remote) queueStore.saveHandedBack() }

    private val loader =
        ItemLoader(player, localPlayer, giveUp = ::pause, isReplaceableTranscode = isReplaceableTranscode, sourceState = sourceState, replaceSong = replaceSong, onStreamUnauthorized = onStreamUnauthorized)

    private val speedStore = PlaybackSpeedStore(player, playbackSpeed)

    private val callHold = CallHold(player, callMonitor, isRemote = { handover.isRemote }, foregroundHold, fatalErrors)

    private val progressTicker = ProgressTicker(player, appCoroutineScope)

    /**
     * Whether the playlist changed in the player events being delivered. The player ends when the current last
     * item is removed as well as when it plays out, and only a play-out is a track end.
     */
    private var playlistChanged = false

    private val _playbackStateFlow = MutableStateFlow(derivedState())

    /** The player's state: loading until the current item is first ready, then playing or paused. */
    override val playbackStateFlow: StateFlow<PlaybackState> = _playbackStateFlow.asStateFlow()

    /** Ticks while playing or loading, and is republished on every jump. */
    override val progressFlow: StateFlow<PlaybackProgress?> = progressTicker.progressFlow

    private val _playbackSpeedFlow = MutableStateFlow(player.playbackParameters.speed)

    override val playbackSpeedFlow: StateFlow<Float> = _playbackSpeedFlow.asStateFlow()

    override val castDeviceFlow: StateFlow<CastDevice?> = handover.castDevice

    private val _playFlow = MutableStateFlow(currentPlay())

    /** One play per queue entry: a repeat of the current item loops the stream the player opened for it, under its id. */
    override val playFlow: StateFlow<Play?> = _playFlow.asStateFlow()

    /**
     * Buffered, so a collector on the main thread misses no track end even when two arrive before it resumes
     * (e.g. a short track ending right after another).
     */
    private val _trackEndedFlow = MutableSharedFlow<TrackEnd>(extraBufferCapacity = EVENT_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override val trackEndedFlow: SharedFlow<TrackEnd> = _trackEndedFlow.asSharedFlow()

    /** Buffered like [_trackEndedFlow]. */
    private val _pausePositionFlow = MutableSharedFlow<SongPosition>(extraBufferCapacity = EVENT_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override val pausePositionFlow: SharedFlow<SongPosition> = _pausePositionFlow.asSharedFlow()

    override val playbackFailureFlow: SharedFlow<Song> = loader.failureFlow
    override val loadFailure: StateFlow<SongLoadFailure?> = loader.loadFailure

    /** Whether a saved queue is being restored (see [ItemLoader.isRestoring]). */
    val isRestoring: Boolean
        get() = loader.isRestoring

    /** Each pause at the end of an item: the local player's (see [pauseAtEndOfItem]), a Cast receiver's, or the queue's last. */
    private val _endOfItemPauses = MutableSharedFlow<Unit>(extraBufferCapacity = EVENT_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The [pauseAtEndOfItem] calls waiting for their pause. The local player pauses at the end of each item while any are. */
    private var pauseAtEndRequests = 0

    /** The local player's own pause-at-end setting before the first waiting [pauseAtEndOfItem] call, put back after the last. */
    private var pauseAtEndBefore = false

    init {
        // A Cast receiver never reports an end of its own, so the Cast queue says when it played the queue out.
        castQueue?.onPlayedOut = { entry -> onPlayedOut(entry) }

        // Individual callbacks, not onEvents: they arrive within the player call that caused them, so state published
        // here is current by the time that call returns. The player calls its listeners in the order they're added, so
        // the handover sees a move first, and this layer, which publishes what the others changed, last.
        queueStore.isSwitching = { handover.isSwitching }
        listOf(handover, loader, queueStore, speedStore, WakeModeUpdater(localPlayer), callHold, stateListener()).forEach(player::addListener)

        playerThread.run(speedStore::restore)
    }

    private fun stateListener() = object : Player.Listener {
        override fun onTimelineChanged(
            timeline: Timeline,
            reason: Int
        ) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                playlistChanged = true
                if (timeline.isEmpty) onQueueEmptied()
            }
        }

        override fun onEvents(
            player: Player,
            events: Player.Events
        ) {
            // Delivered after every callback for the same change, before the next change's.
            playlistChanged = false
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                // The item's real duration is known once it's ready; until then progress carries its tagged one.
                Player.STATE_READY -> progressTicker.publish()

                // The last item played to its end, with nothing to repeat, or the current last item was removed.
                Player.STATE_ENDED -> onPlayedOut(currentEntry?.takeIf { !playlistChanged })
            }
            publishState()
        }

        override fun onPlayWhenReadyChanged(
            playWhenReady: Boolean,
            reason: Int
        ) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                // Before the queue moves, which would cancel a sleep timer waiting on the current song
                _endOfItemPauses.tryEmit(Unit)
                moveOnFromPauseAtEnd()
            }
            Breadcrumbs.record(if (playWhenReady) "play" else "pause", "reason $reason")
            publishState()
        }

        override fun onPlayerError(error: PlaybackException) {
            Breadcrumbs.record("error", "player error ${error.errorCodeName}")
        }

        // A transient audio focus loss holds playback off without changing whether it's set to play.
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = publishState()

        override fun onMediaItemTransition(
            mediaItem: MediaItem?,
            reason: Int
        ) {
            // Auto transitions are a track ending; the rest (seek, skip, playlist change) are the user's or the queue's doing
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) Breadcrumbs.record("skip", "transition reason $reason")
            _playFlow.value = currentPlay()
            publishState()
            progressTicker.publish()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                // An item played to its end and the player moved on (to the next item, or back to its start on repeat).
                oldPosition.mediaItem?.queueEntryOrNull?.let { entry ->
                    Timber.v("onTrackEnded(${entry.song.id})")
                    _trackEndedFlow.tryEmit(TrackEnd(entry.uid, entry.song))
                }
                // A Cast receiver can't pause at the end of an item, so playback pauses as soon as it moves on.
                if (pauseAtEndRequests > 0 && handover.isRemote) {
                    pause()
                    _endOfItemPauses.tryEmit(Unit)
                }
            }
            progressTicker.publish()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _playbackSpeedFlow.value = playbackParameters.speed
        }
    }

    private val currentEntry: QueueEntry?
        get() = player.currentMediaItem?.queueEntryOrNull

    /**
     * The player pauses on the finished item: its end is reported and the item that follows becomes current, paused.
     * With none following the player ends, and [onPlayedOut] reports it.
     */
    private fun moveOnFromPauseAtEnd() {
        val entry = currentEntry ?: return
        // The pause is delivered after the player made it, so a seek or skip can have come in between
        if (!isAtEndOfCurrentItem()) return
        // Media3's next index skips past a repeating item, as a user's skip does
        val repeats = player.repeatMode == Player.REPEAT_MODE_ONE
        val next = if (repeats) player.currentMediaItemIndex else player.nextMediaItemIndex
        if (next == C.INDEX_UNSET) return
        _trackEndedFlow.tryEmit(TrackEnd(entry.uid, entry.song))
        val song = player.getMediaItemAt(next).queueEntryOrNull?.song
        val start = if (song == null || next == player.currentMediaItemIndex) 0 else PlaybackPolicy.startOf(song)
        player.seekTo(next, start.toLong())
    }

    /** A crossfade clips an item short of its song's end, and the player can stop at either. */
    private fun isAtEndOfCurrentItem(): Boolean {
        val positionMs = player.currentPosition.toInt()
        val clipEndMs = player.currentMediaItem?.clippingConfiguration?.endPositionMs ?: C.TIME_END_OF_SOURCE
        if (clipEndMs == C.TIME_END_OF_SOURCE) return isNearEndOfCurrentSong(positionMs)
        return PlaybackPolicy.isNearEnd(positionMs, clipEndMs.toInt())
    }

    private fun currentPlay(): Play? = currentEntry?.let { entry -> Play(entry.playId, entry.uid) }

    /**
     * Nothing is left to play: [entry], the last item, played to its end (null when the current last item was
     * removed instead). Pauses there, unless playback is moving between devices.
     */
    private fun onPlayedOut(entry: QueueEntry?) {
        loader.abandon()
        if (!handover.isSwitching) {
            entry?.let { _trackEndedFlow.tryEmit(TrackEnd(it.uid, it.song)) }
            if (player.playWhenReady) {
                pause()
            }
            if (entry != null) _endOfItemPauses.tryEmit(Unit)
        }
    }

    /**
     * The queue was emptied, so there's nothing left to play: the local player stops, giving up audio focus, which it
     * otherwise keeps while paused. A Cast receiver is left to its Cast session.
     */
    private fun onQueueEmptied() {
        if (!handover.isRemote && !handover.isSwitching && player.playbackState != Player.STATE_IDLE) {
            player.stop()
        }
    }

    // Derived state

    /**
     * Playing only while the player is set to play and nothing holds it off: while another app has audio focus for a
     * while (a phone call, a navigation prompt), playback is paused until it gives focus back.
     */
    private fun derivedState(): PlaybackState = when {
        loader.isLoading -> PlaybackState.Loading
        player.playbackState == Player.STATE_BUFFERING && !loader.isCurrentReady -> PlaybackState.Loading
        player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> PlaybackState.Paused
        player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) -> PlaybackState.Playing
        else -> PlaybackState.Paused
    }

    private fun publishState() {
        val state = derivedState()
        val previous = _playbackStateFlow.value
        _playbackStateFlow.value = state
        if (state != previous && state is PlaybackState.Paused && !handover.isSwitching) {
            reportPausePosition()
        }
        progressTicker.setTicking(state is PlaybackState.Playing || state is PlaybackState.Loading)
    }

    /**
     * Reports where playback paused, for the song's own position ([QueueStore] saves it as the position to resume
     * from). Nothing is reported while playback is on something not in the queue, as a Cast receiver can be.
     */
    private fun reportPausePosition() {
        val song = currentEntry?.song ?: return
        _pausePositionFlow.tryEmit(SongPosition(song, getProgress() ?: 0))
    }

    // PlaybackOperations

    /**
     * Loads the current item, paused, at [seekPosition] (or the song's own start position), and plays it once it's
     * ready if [playWhenReady]. [completion] gets whether it loaded at the first attempt once it's ready to play, or the
     * failure if nothing could load (see [ItemLoader.load]).
     */
    override fun load(
        seekPosition: Int?,
        skipUnloadable: Boolean,
        playWhenReady: Boolean,
        completion: (Result<Boolean>) -> Unit
    ) = playerThread.run {
        val entry = currentEntry
        if (entry == null) {
            Timber.w("load() failed: queue empty")
            completion(Result.failure(IllegalStateException("Queue empty")))
        } else {
            Timber.v("load(seekPosition: $seekPosition) song ${entry.song.id}")
            callHold.cancel()
            player.playWhenReady = false
            loadCurrent(seekPosition ?: PlaybackPolicy.startOf(entry.song), skipUnloadable) { result ->
                if (playWhenReady) result.onSuccess { play() }
                completion(result)
            }
        }
    }

    private fun loadCurrent(
        positionMs: Int,
        skipUnloadable: Boolean = true,
        completion: (Result<Boolean>) -> Unit
    ) {
        loader.load(positionMs, skipUnloadable, completion)
        publishState()
    }

    /**
     * Plays the current item. An unprepared player (nothing loaded yet) prepares it at the saved position; a
     * position within the song's last moments restarts it (RS-11). A play during a call waits for it to end.
     */
    override fun play() = playerThread.run { playNow() }

    private fun playNow() {
        Timber.v("play()")
        if (player.mediaItemCount == 0) {
            Timber.w("Failed to play: Queue empty.")
            return
        }
        if (callHold.holds(::playNow)) return
        when {
            player.playbackState == Player.STATE_IDLE -> {
                var startPosition = queueStore.resumePosition(currentEntry?.song)
                if (isNearEndOfCurrentSong(startPosition)) {
                    startPosition = 0
                }
                player.seekTo(player.currentMediaItemIndex, startPosition.toLong())
                player.prepare()
            }

            player.playbackState == Player.STATE_ENDED || isNearEndOfCurrentSong(player.currentPosition.toInt()) -> player.seekTo(player.currentMediaItemIndex, 0)
        }
        player.playWhenReady = true
    }

    private fun isNearEndOfCurrentSong(positionMs: Int): Boolean {
        val duration = getDuration() ?: currentEntry?.song?.duration ?: return false
        return PlaybackPolicy.isNearEnd(positionMs, duration)
    }

    /** A user- or system-driven pause. The player keeps audio focus while paused (see [com.simplecityapps.playback.exoplayer.ExoPlayerFactory]). */
    override fun pause() = playerThread.run {
        Timber.v("pause()")
        callHold.cancel()
        player.playWhenReady = false
    }

    /**
     * Sets the local player to pause at the end of each item until the next pause there, then puts its setting back.
     * The item that follows the finished one is left current, paused.
     * Waiting calls share the setting, so one cancelled while another waits leaves it set. A Cast receiver can't pause
     * at the end of an item, so while casting playback pauses as the receiver moves on instead.
     */
    override suspend fun pauseAtEndOfItem() = withContext(mainImmediateDispatcher) {
        if (pauseAtEndRequests++ == 0) {
            pauseAtEndBefore = localPlayer.pauseAtEndOfMediaItems
            playerThread.guarded { localPlayer.pauseAtEndOfMediaItems = true }
        }
        try {
            _endOfItemPauses.first()
        } finally {
            if (--pauseAtEndRequests == 0) playerThread.guarded { localPlayer.pauseAtEndOfMediaItems = pauseAtEndBefore }
        }
    }

    /** Pauses if playing or loading to play; otherwise plays, including a song still loading paused (a restore's). */
    override fun togglePlayback() = playerThread.run {
        when (playbackState()) {
            is PlaybackState.Playing -> pause()
            is PlaybackState.Loading -> if (player.playWhenReady) pause() else play()
            else -> play()
        }
    }

    override fun skipToNext(
        ignoreRepeat: Boolean,
        completion: ((Result<Any?>) -> Unit)?
    ) = playerThread.run {
        Timber.v("skipToNext()")
        if (queueOperations.skipToNext(ignoreRepeat)) {
            playFromStart(completion)
        } else {
            completion?.invoke(Result.failure(IllegalStateException("No next item")))
        }
    }

    /** Goes back to the previous item within the current one's first moments (or when [force]d), else restarts it (RS-33). */
    override fun skipToPrev(
        force: Boolean,
        completion: ((Result<Any?>) -> Unit)?
    ) = playerThread.run {
        Timber.v("skipToPrev()")
        if (force || (getProgress() ?: 0) < PlaybackPolicy.RESTART_THRESHOLD_MS) {
            queueOperations.skipToPrevious()
            playFromStart(completion)
        } else {
            seekTo(0)
            completion?.invoke(Result.success(null))
        }
    }

    override fun skipTo(position: Int) = playerThread.run {
        if (position != queueOperations.getCurrentPosition()) {
            queueOperations.skipTo(position)
            playFromStart(null)
        }
    }

    /** Plays the current item (just moved to) from its start. */
    private fun playFromStart(completion: ((Result<Any?>) -> Unit)?) {
        loadCurrent(0) { result -> completion?.invoke(result) }
        play()
    }

    override suspend fun addToQueue(songs: List<Song>, addedOutsideContext: Boolean): Int = played(queueOperations.addToQueue(songs, addedOutsideContext))

    override suspend fun playNext(songs: List<Song>): Int = played(queueOperations.addToNext(songs))

    private fun played(addition: QueueAddition): Int {
        if (addition.setAsNewQueue) playNewQueue()
        return addition.added
    }

    /** Plays a queue just set by adding songs to an empty one. */
    private fun playNewQueue() {
        load { result -> result.onSuccess { play() } }
    }

    override suspend fun shuffle(
        songs: List<Song>,
        context: PlayContext,
        completion: (Result<Any?>) -> Unit
    ) = withContext(mainImmediateDispatcher) {
        queueOperations.setShuffleMode(ShuffleMode.On, reshuffle = false)
        queueOperations.setQueue(songs, songs.shuffled(), 0, context)
        load(0, completion = completion)
    }

    override fun seekTo(position: Int) = playerThread.run {
        Timber.v("seekTo(position: $position)")
        // An item that never loaded isn't seekable, so AppPlayer drops a seek within it; a seek to it by index is kept.
        if (player.playbackState == Player.STATE_IDLE) {
            player.seekTo(player.currentMediaItemIndex, position.toLong())
        } else {
            player.seekTo(position.toLong())
        }
    }

    override fun playbackState(): PlaybackState = _playbackStateFlow.value

    override fun getProgress(): Int? = if (playerThread.isCurrent) {
        player.currentPosition.toInt().takeIf { player.mediaItemCount > 0 }
    } else {
        progressFlow.value?.position
    }

    override fun getDuration(): Int? = if (playerThread.isCurrent) {
        player.duration.takeIf { it != C.TIME_UNSET && player.mediaItemCount > 0 }?.toInt()
    } else {
        progressFlow.value?.duration
    }

    override fun getPlaybackSpeed(): Float = if (playerThread.isCurrent) player.playbackParameters.speed else playbackSpeedFlow.value

    // Pitch stays put: a faster song should sound like the same voice, just quicker.
    override fun setPlaybackSpeed(multiplier: Float) = playerThread.run {
        player.playbackParameters = PlaybackParameters(multiplier)
    }

    override fun moveQueueItem(
        from: Int,
        to: Int
    ) = playerThread.run {
        queueOperations.move(from, to)
    }

    /**
     * Removes [queueItem]. Removing the current item moves to the next one (wrapping to the start), which plays on
     * if playback was playing; removing the last item left stops playback.
     */
    override fun removeQueueItem(queueItem: QueueItem) = playerThread.run {
        val queue = queueOperations.getQueue()
        if (queue.none { it.uid == queueItem.uid }) return@run
        if (queueItem.uid == queueOperations.getCurrentItem()?.uid) {
            if (queue.size == 1) {
                pause()
            } else {
                queueOperations.getNext(ignoreRepeat = true)?.let(queueOperations::setCurrentItem)
            }
        }
        queueOperations.remove(listOf(queueItem))
    }

    /** Clears the queue; while playing, the current item stays and plays on. */
    override fun clearQueue() = playerThread.run {
        if (playbackState() == PlaybackState.Playing) {
            queueOperations.remove(queueOperations.getQueue().filterNot { it.isCurrent })
        } else {
            queueOperations.clear()
        }
    }
}
