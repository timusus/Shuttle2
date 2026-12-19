package com.simplecityapps.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps a service that is only bound started while a controller's request to play something is handled ([during]), so
 * the controller unbinding first can't destroy the service, which would pause playback and drop the request, leaving
 * the saved queue to be restored over it. An app on the old session API asks to play a search and disconnects a second
 * later, while the request may still wait seconds for the saved queue to be restored.
 *
 * The service reports every start to [onStart] and Media3's stopping it to [onStopped]. A service started otherwise
 * (by Media3 as playback starts, or by an intent) needs no hold, and a hold never stops it: [stopSelf] (the platform's
 * `stopSelf(startId)`) is called only for the hold's own start, while nothing else has started the service. Media3
 * also stops the service, unreported, on a media button intent for which `onGetSession` returns null (ours never
 * does) and on a stale start intent; until the next start, requests then go unheld.
 */
class RequestHold(
    private val scope: CoroutineScope,
    private val startSelf: () -> Unit,
    private val stopSelf: (startId: Int) -> Unit
) {
    private var pending = 0

    private var holdStartId: Int? = null

    private var startedOtherwise = false

    /**
     * Runs [request], holding the service started unless something else has started it, and lets the hold go
     * [SETTLE_MS] after (Media3 plays what a request set only once it returns, and starts the service itself then), or
     * [TIMEOUT_MS] after the request began, whichever is first.
     */
    suspend fun <T> during(request: suspend () -> T): T {
        if (pending == 0 && startedOtherwise) return request()
        if (pending++ == 0) startSelf()
        var released = false
        val releaseOnce = {
            if (!released) {
                released = true
                release()
            }
        }
        val timeout = scope.launch {
            delay(TIMEOUT_MS)
            releaseOnce()
        }
        try {
            return request()
        } finally {
            scope.launch {
                delay(SETTLE_MS)
                timeout.cancel()
                releaseOnce()
            }
        }
    }

    /** The service was started with [startId], by [startSelf] if [byHold]. */
    fun onStart(
        startId: Int,
        byHold: Boolean
    ) {
        when {
            !byHold -> startedOtherwise = true
            pending > 0 -> holdStartId = startId
            !startedOtherwise -> stopSelf(startId)
        }
    }

    /** Media3 stopped the service (`stopSelf()`), ending every start. */
    fun onStopped() {
        startedOtherwise = false
        holdStartId = null
    }

    /** The task was removed; Media3 stops the service unless it is in the foreground with a session playing. */
    fun onTaskRemoved(
        inForeground: Boolean,
        anySessionPlaying: Boolean
    ) {
        if (!inForeground || !anySessionPlaying) onStopped()
    }

    private fun release() {
        if (--pending > 0) return
        holdStartId?.takeUnless { startedOtherwise }?.let(stopSelf)
        holdStartId = null
    }

    companion object {
        /** Longer than Media3 takes to play a request's items once it has them. */
        const val SETTLE_MS = 1_000L

        /** Long past any restore a request waits on: a request that never completes doesn't keep the service forever. */
        const val TIMEOUT_MS = 30_000L
    }
}
