package com.simplecityapps.localmediaprovider.local.favourites

import com.simplecityapps.localmediaprovider.local.data.room.dao.SongDataDao
import com.simplecityapps.localmediaprovider.local.data.room.entity.PendingFavouriteData
import com.simplecityapps.localmediaprovider.local.data.room.entity.PendingFavouriteState
import com.simplecityapps.mediaprovider.FavouriteWriter
import com.simplecityapps.mediaprovider.UnratedFavourite
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.Song
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val logger = Logger.tagged("FavouriteSender")

/** Sends favourites made on remote songs to their servers, one at a time with backoff, so a heart isn't local-only. */
class FavouriteSender(
    private val dao: SongDataDao,
    private val writer: FavouriteWriter,
    private val scope: CoroutineScope,
    private val timeoutMs: Long = TIMEOUT_MS
) {
    private var started = false

    private enum class Trigger { Outbox, Retry }

    /** Rows that failed to send and haven't been replaced since; skipped until the next retry. */
    private val failed = mutableSetOf<PendingFavouriteData>()
    private var backoffMs = INITIAL_BACKOFF_MS
    private var retryJob: Job? = null

    fun start() {
        if (started) return
        started = true
        scope.launch {
            val retries = Channel<Trigger>(Channel.CONFLATED)
            // The flow is only a trigger: a snapshot it queued while a drain was running is stale by the time it is
            // collected (the drain has acked those rows), so each drain reads the outbox afresh.
            merge(dao.observePendingFavourites().map { Trigger.Outbox }, retries.receiveAsFlow())
                .conflate()
                .collect { trigger ->
                    try {
                        drain(retrying = trigger == Trigger.Retry, retries = retries)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Whatever went wrong (a database error, say), a retry tries again, so the outbox isn't left
                        // waiting for the next toggle.
                        logger.warn(e) { "Draining the favourites outbox failed" }
                        if (retryJob?.isActive != true) scheduleRetry(retries)
                    }
                }
        }
    }

    private suspend fun drain(
        retrying: Boolean,
        retries: Channel<Trigger>
    ) {
        val pending = dao.getPendingFavourites()
        failed.retainAll(pending.toSet())
        if (pending.isEmpty()) {
            retryJob?.cancel()
            backoffMs = INITIAL_BACKOFF_MS
            return
        }
        val songs = dao.loadByIds(pending.map { it.songId }).associateBy { it.id }
        var attempted = false
        var succeeded = false
        var sentNew = false
        for (row in pending) {
            if (!retrying && row in failed) continue
            val song = songs[row.songId]
            if (song == null || !writer.handles(song)) {
                // Nothing to send it to; the row would otherwise sit in the outbox for ever.
                dao.deletePendingFavourite(row.songId, row.favourite, row.changedAt)
                continue
            }
            attempted = true
            val wasFailed = failed.remove(row)
            when (send(song, row)) {
                UnratedFavourite.Written -> {
                    dao.ackPendingFavourite(row)
                    succeeded = true
                }

                UnratedFavourite.Kept -> {
                    dao.holdPendingFavourite(row)
                    succeeded = true
                }

                UnratedFavourite.Failed -> {
                    failed += row
                    if (!wasFailed) sentNew = true
                }
            }
        }
        if (succeeded || sentNew) {
            backoffMs = INITIAL_BACKOFF_MS
        } else if (retrying) {
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
        if (failed.isNotEmpty() && (attempted || retryJob?.isActive != true)) {
            scheduleRetry(retries)
        } else if (failed.isEmpty()) {
            retryJob?.cancel()
        }
    }

    private fun scheduleRetry(retries: Channel<Trigger>) {
        retryJob?.cancel()
        val wait = backoffMs
        retryJob = scope.launch {
            delay(wait)
            retries.send(Trigger.Retry)
        }
    }

    private suspend fun send(
        song: Song,
        row: PendingFavouriteData
    ): UnratedFavourite = try {
        withTimeoutOrNull(timeoutMs) {
            when {
                row.state == PendingFavouriteState.Upgrade && row.favourite -> writer.favouriteIfUnrated(song)
                writer.setFavourite(song, row.favourite) -> UnratedFavourite.Written
                else -> UnratedFavourite.Failed
            }
        } ?: UnratedFavourite.Failed
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        UnratedFavourite.Failed
    }

    companion object {
        const val TIMEOUT_MS = 15_000L
        const val INITIAL_BACKOFF_MS = 60_000L
        const val MAX_BACKOFF_MS = 3_600_000L
    }
}
