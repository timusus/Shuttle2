package com.simplecityapps.fakes

import com.simplecityapps.playback.CastDevice
import com.simplecityapps.playback.Play
import com.simplecityapps.playback.PlaybackOperations
import com.simplecityapps.playback.PlaybackProgress
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.PlaybackStateSource
import com.simplecityapps.playback.SongLoadFailure
import com.simplecityapps.playback.SongPosition
import com.simplecityapps.playback.TrackEnd
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

class FakePlaybackOperations :
    PlaybackOperations,
    PlaybackStateSource {
    override val playbackStateFlow = MutableStateFlow<PlaybackState>(PlaybackState.Paused)
    override val progressFlow = MutableStateFlow<PlaybackProgress?>(null)
    override val playbackSpeedFlow = MutableStateFlow(1f)
    override val castDeviceFlow = MutableStateFlow<CastDevice?>(null)
    override val playFlow = MutableStateFlow<Play?>(null)
    override val trackEndedFlow = MutableSharedFlow<TrackEnd>(extraBufferCapacity = 64)
    override val pausePositionFlow = MutableSharedFlow<SongPosition>(extraBufferCapacity = 64)
    override val playbackFailureFlow = MutableSharedFlow<Song>(extraBufferCapacity = 64)
    override val loadFailure = MutableStateFlow<SongLoadFailure?>(null)

    var addedToQueue = mutableListOf<Song>()
    var playedNext = mutableListOf<Song>()
    var shuffled = mutableListOf<Song>()

    var loadResult: Result<Boolean> = Result.success(true)
    var shuffleResult: Result<Any?> = Result.success(null)

    /** Each transport and queue call, in order, as "name(args)". */
    val calls = mutableListOf<String>()

    var savedProgress: Int? = null

    /** The seek position of each [load] call, in order. */
    val loadedPositions = mutableListOf<Int?>()

    /** The [skipUnloadable] argument of each [load] call, in order. */
    val loadedSkipUnloadable = mutableListOf<Boolean>()

    /** The [playWhenReady] argument of each [load] call, in order. */
    val loadedPlayWhenReady = mutableListOf<Boolean>()

    /** A load that plays and loads is recorded in [calls] as a play, as it plays then. */
    override fun load(seekPosition: Int?, skipUnloadable: Boolean, playWhenReady: Boolean, completion: (Result<Boolean>) -> Unit) {
        loadedPositions += seekPosition
        loadedSkipUnloadable += skipUnloadable
        loadedPlayWhenReady += playWhenReady
        if (playWhenReady && loadResult.isSuccess) calls += "play()"
        completion(loadResult)
    }

    override fun pause() {}
    override suspend fun pauseAtEndOfItem() {}
    override fun play() {
        calls += "play()"
    }
    override fun togglePlayback() {
        calls += "togglePlayback()"
    }
    override fun skipToNext(ignoreRepeat: Boolean, completion: ((Result<Any?>) -> Unit)?) {
        calls += "skipToNext($ignoreRepeat)"
    }
    override fun skipToPrev(force: Boolean, completion: ((Result<Any?>) -> Unit)?) {
        calls += "skipToPrev()"
    }
    override fun skipTo(position: Int) {
        calls += "skipTo($position)"
    }

    /** Runs after each [addToQueue], for a test that keeps a fake queue in step. */
    var onAddToQueue: (List<Song>) -> Unit = {}

    /** The [addedOutsideContext] each [addToQueue] was called with. */
    val addedToQueueOutsideContext = mutableListOf<Boolean>()

    /** How many more songs [addToQueue] takes; a removed item frees one. */
    var room = Int.MAX_VALUE

    /** The most songs one [playNext] takes, however full the queue is. */
    var nextLimit = Int.MAX_VALUE

    override suspend fun addToQueue(songs: List<Song>, addedOutsideContext: Boolean): Int {
        val added = take(songs)
        addedToQueue.addAll(added)
        addedToQueueOutsideContext += addedOutsideContext
        if (added.isNotEmpty()) onAddToQueue(added)
        return added.size
    }

    /** Runs after each [playNext], for a test that keeps a fake queue in step. */
    var onPlayNext: (List<Song>) -> Unit = {}

    override suspend fun playNext(songs: List<Song>): Int {
        val added = songs.take(nextLimit)
        playedNext.addAll(added)
        if (added.isNotEmpty()) onPlayNext(added)
        return added.size
    }

    private fun take(songs: List<Song>): List<Song> = songs.take(room).also { room -= it.size }

    var lastShuffleContext: PlayContext? = null
        private set

    override suspend fun shuffle(songs: List<Song>, context: PlayContext, completion: (Result<Any?>) -> Unit) {
        lastShuffleContext = context
        shuffled.addAll(songs)
        completion(shuffleResult)
    }

    override fun seekTo(position: Int) {
        calls += "seekTo($position)"
    }
    override fun playbackState(): PlaybackState = playbackStateFlow.value
    override fun getProgress(): Int? = savedProgress
    override fun getDuration(): Int? = null
    override fun getPlaybackSpeed(): Float = playbackSpeedFlow.value
    override fun setPlaybackSpeed(multiplier: Float) {
        playbackSpeedFlow.value = multiplier
    }

    /** Runs after each [moveQueueItem], for a test that keeps a fake queue in step. */
    var onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> }

    /** Runs after each [removeQueueItem], for a test that keeps a fake queue in step. */
    var onRemoveQueueItem: (QueueItem) -> Unit = {}

    override fun moveQueueItem(from: Int, to: Int) {
        calls += "moveQueueItem($from, $to)"
        onMoveQueueItem(from, to)
    }
    override fun removeQueueItem(queueItem: QueueItem) {
        calls += "removeQueueItem(${queueItem.uid})"
        if (room < Int.MAX_VALUE) room++
        onRemoveQueueItem(queueItem)
    }
    override fun clearQueue() {
        calls += "clearQueue()"
    }
}
