package com.simplecityapps.playback

import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song

/**
 * Callable from any thread. A call that changes playback runs on the main thread, where the player lives: straight away
 * if made there, else posted to it, so its effect isn't visible until the main thread gets to it. A read made off the
 * main thread returns the last published state. [QueueOperations][com.simplecityapps.playback.queue.QueueOperations]
 * follows the same rule.
 */
interface PlaybackOperations {
    /** Plays in one go when [playWhenReady], so the output is ready while the item opens. */
    fun load(
        seekPosition: Int? = null,
        skipUnloadable: Boolean = true,
        playWhenReady: Boolean = false,
        completion: (Result<Boolean>) -> Unit
    )
    fun play()
    fun pause()

    /**
     * Lets the current item play to its end and pauses there, rather than moving on to the next one, then returns: the
     * pause comes before the next item starts, which [trackEndedFlow] (emitted as the queue moves on, after a gapless
     * start) can't give. An item skipped to before then plays to its end instead. Cancelling it lets playback move on
     * as before.
     */
    suspend fun pauseAtEndOfItem()
    fun togglePlayback()
    fun skipToNext(ignoreRepeat: Boolean = false, completion: ((Result<Any?>) -> Unit)? = null)
    fun skipToPrev(force: Boolean = false, completion: ((Result<Any?>) -> Unit)? = null)
    fun skipTo(position: Int)

    /**
     * Adds [songs] to the end of the queue; [addedOutsideContext] false puts them back as part of its play context.
     * Returns how many were added: the first of them that fit.
     */
    suspend fun addToQueue(songs: List<Song>, addedOutsideContext: Boolean = true): Int

    /** As [addToQueue], after the current song, dropping other songs where needed to make room. */
    suspend fun playNext(songs: List<Song>): Int
    suspend fun shuffle(
        songs: List<Song>,
        context: PlayContext = PlayContext.None,
        completion: (Result<Any?>) -> Unit
    )
    fun seekTo(position: Int)
    fun setPlaybackSpeed(multiplier: Float)
    fun moveQueueItem(from: Int, to: Int)
    fun removeQueueItem(queueItem: QueueItem)
    fun clearQueue()
}
