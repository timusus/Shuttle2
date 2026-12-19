package com.simplecityapps.playback.engine

import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import com.simplecityapps.shuttle.di.FatalErrors

/**
 * The thread [player] must be called on: its application looper, the main thread. [PlaybackFacade][com.simplecityapps.playback.PlaybackFacade]
 * and [QueueFacade][com.simplecityapps.playback.queue.QueueFacade] follow the same rule: a call that changes playback
 * or the queue runs on it, straight away if made there, else posted to it; a read made off it returns the last
 * published state instead of asking the player.
 */
class PlayerThread(
    player: Player,
    private val fatalErrors: FatalErrors
) {
    private val looper: Looper = player.applicationLooper

    private val handler = Handler(looper)

    /** Whether the caller is on the player's thread. */
    val isCurrent: Boolean
        get() = Looper.myLooper() == looper

    /** Runs [block] on the player's thread: now if already on it, else posted to it. */
    fun run(block: () -> Unit) {
        if (isCurrent) guarded(block) else handler.post { guarded(block) }
    }

    /** Runs [block], a synchronous player call made already on the player's thread, raising any throw as fatal. Never wrap a suspending block. */
    fun <T> guarded(block: () -> T): T {
        // A throw out of a player call can leave Media3's listener queue jammed for the life of the process, so it's fatal.
        try {
            return block()
        } catch (t: Throwable) {
            fatalErrors.raise(t)
            throw t
        }
    }
}
