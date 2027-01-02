package com.simplecityapps.playback.queue

import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import kotlinx.coroutines.flow.StateFlow

/** How many songs an add took, and whether the queue was empty, so they were set as a new queue. */
data class QueueAddition(val added: Int, val setAsNewQueue: Boolean = false)

/**
 * Callable from any thread. A call that changes the queue runs on the main thread, where the player lives: a suspend
 * call switches to it, and any other call made off it is posted to it, so its effect isn't visible until the main
 * thread gets to it. Reads return the last published state. [PlaybackOperations][com.simplecityapps.playback.PlaybackOperations]
 * follows the same rule.
 */
interface QueueOperations {
    /** The queue as the active shuffle mode presents it, with the current item and position. */
    val queueStateFlow: StateFlow<QueueState>
    val shuffleModeFlow: StateFlow<ShuffleMode>
    val repeatModeFlow: StateFlow<RepeatMode>

    /** Saved with the queue, so a restore brings back where it was started from. */
    val playContext: PlayContext

    suspend fun setQueue(
        songs: List<Song>,
        shuffleSongs: List<Song>? = null,
        position: Int = 0,
        context: PlayContext = PlayContext.None
    ): Boolean

    fun getQueue(): List<QueueItem>
    fun getQueue(shuffleMode: ShuffleMode): List<QueueItem>
    fun getCurrentItem(): QueueItem?
    fun getCurrentPosition(): Int?
    fun getSize(): Int
    fun setCurrentItem(currentItem: QueueItem)
    fun getNext(ignoreRepeat: Boolean = false): QueueItem?
    fun getPrevious(): QueueItem?
    fun skipToNext(ignoreRepeat: Boolean = false): Boolean
    fun skipToPrevious()
    fun skipTo(position: Int)

    /** Adds the first of [songs] that fit to the end of the queue, marked as outside its play context unless [addedOutsideContext] is false. */
    suspend fun addToQueue(songs: List<Song>, addedOutsideContext: Boolean = true): QueueAddition

    /**
     * Adds [songs] after the current item. A queue too full for them loses songs from its end, then its start, as the
     * shuffle mode presents it, never the current one; only more songs than it can hold beside that one are left out.
     */
    suspend fun addToNext(songs: List<Song>): QueueAddition

    /**
     * Replaces the song data of any queue item whose song id matches one of [songs], preserving the
     * item's uid, position and current status. Publishes [QueueState.songDataVersion] rather than
     * [QueueState.contentVersion], so this doesn't trigger a reload of the current item.
     */
    fun updateSongs(songs: List<Song>)
    fun move(from: Int, to: Int)
    fun remove(items: List<QueueItem>)
    fun remove(song: Song)
    fun clear()
    fun getShuffleMode(): ShuffleMode
    suspend fun setShuffleMode(shuffleMode: ShuffleMode, reshuffle: Boolean)
    suspend fun toggleShuffleMode()
    fun getRepeatMode(): RepeatMode
    fun setRepeatMode(repeatMode: RepeatMode)
    fun toggleRepeatMode()
    var hasRestoredQueue: Boolean
}
