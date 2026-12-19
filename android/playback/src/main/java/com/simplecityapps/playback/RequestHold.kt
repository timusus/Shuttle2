package com.simplecityapps.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps a service started while a controller's request to play something is handled ([during]), so the controller
 * unbinding first can't destroy the service, which would pause playback and drop the request, leaving the saved queue
 * to be restored over it. An app on the old session API asks to play a search and disconnects a second later, while
 * the request may still wait seconds for the saved queue to be restored.
 *
 * [startSelf] starts the service, which reports the start's id to [onStarted]; [stopSelf] stops it only if that was its
 * latest start (Service.stopSelf(startId)), so a start Media3 made for playback meanwhile keeps it going.
 */
class RequestHold(
    private val scope: CoroutineScope,
    private val startSelf: () -> Unit,
    private val stopSelf: (startId: Int) -> Unit
) {
    private var pending = 0

    private var startId: Int? = null

    /**
     * Runs [request] with the service held started, and lets it go [SETTLE_MS] after: Media3 plays what a request set
     * only once it returns, and starts the service itself then.
     */
    suspend fun <T> during(request: suspend () -> T): T {
        if (pending++ == 0) startSelf()
        try {
            return request()
        } finally {
            scope.launch {
                delay(SETTLE_MS)
                release()
            }
        }
    }

    /** The service was started by [startSelf], with [startId]. */
    fun onStarted(startId: Int) {
        if (pending == 0) stopSelf(startId) else this.startId = startId
    }

    private fun release() {
        if (--pending > 0) return
        startId?.let(stopSelf)
        startId = null
    }

    companion object {
        /** Longer than Media3 takes to play a request's items once it has them. */
        const val SETTLE_MS = 1_000L
    }
}
