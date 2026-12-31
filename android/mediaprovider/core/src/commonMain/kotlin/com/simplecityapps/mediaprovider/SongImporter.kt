package com.simplecityapps.mediaprovider

import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.shuttle.analytics.ActivationAnalytics
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.SourceStateStore
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull

/** Carries only the number of legacy songs a full import held back. */
internal class HeldLegacySongsException(count: Int) : Exception("$count legacy songs held")

/** Per-phase timings of one provider's import; a phase that never ran stays at zero. */
internal class ImportTimings {
    var findSongs: Duration = Duration.ZERO
    var dbWrite: Duration = Duration.ZERO
    var findPlaylists: Duration = Duration.ZERO
}

/** The song half of one provider's import: fetches its songs, works out what to add, change and remove, and stores that. */
internal class SongImporter(
    private val strings: MediaImportStrings,
    private val songRepository: SongRepository,
    private val sourceState: SourceStateStore,
    private val clock: Clock,
    /** Holds back the deletes of a full import that look like a source failing rather than shrinking. */
    private val deleteGuard: DeleteGuard,
    /** Reports how the upgrade from 1.0.10 left its legacy songs; null where nothing reports (tests, iOS). */
    private val activation: ActivationAnalytics? = null
) {
    private val logger = Logger.tagged("MediaImporter")

    /**
     * Fetches [mediaProvider]'s songs as [requested] says and stores them: a full listing replaces what's stored, removing
     * what it no longer holds but for what [deleteGuard] holds back (a mass removal only if it isn't a [userRemoval], or all
     * of it for a listing that came up short); an incremental one is stored over it, or is made full when nothing is stored.
     * Once stored, the sync's start is noted for the next incremental sync to ask from, and a full sync's for the next full
     * one, unless the guard is waiting on another full pass after it: then that's the next sync. A [thorough] full listing of an
     * [IndexedMediaProvider] looks past its index.
     */
    fun import(
        mediaProvider: MediaProvider,
        requested: SyncPlan,
        timings: ImportTimings,
        userRemoval: Boolean,
        thorough: Boolean
    ): Flow<FlowEvent<SongImportResult, MessageProgress>> = flow {
        // Before the request, so whatever changes on the source while it runs is fetched again next time
        val start = clock.now()
        val storedSongs = songRepository.loadProviderSongs(mediaProvider.type)
        // Nothing stored (a source signed into again, or a sync that never stored), so nothing for a delta to apply to
        val plan = if (storedSongs.isEmpty()) SyncPlan.Full else requested
        val listThoroughly = thorough && plan == SyncPlan.Full && mediaProvider is IndexedMediaProvider

        val existingSongs =
            try {
                remapLegacySongs(mediaProvider, storedSongs, listThoroughly)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Diffing without the remap would delete the songs it failed to move, and their history with them
                logger.error(e) { "Failed to remap legacy songs" }
                emit(FlowEvent.Failure(strings.importError))
                return@flow
            }

        val songs = listSongs(mediaProvider, plan, existingSongs, listThoroughly)
        val findSongsMark = TimeSource.Monotonic.markNow()
        songs.collect { event ->
            when (event) {
                is FlowEvent.Progress -> {
                    emit(FlowEvent.Progress<SongImportResult, MessageProgress>(event.data))
                }

                is FlowEvent.Success -> {
                    timings.findSongs = findSongsMark.elapsedNow()
                    storeSongs(mediaProvider, plan, existingSongs, event, start, timings, userRemoval)
                }

                is FlowEvent.Failure -> {
                    timings.findSongs = findSongsMark.elapsedNow()
                    emit(event)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun listSongs(
        mediaProvider: MediaProvider,
        plan: SyncPlan,
        existingSongs: List<Song>,
        listThoroughly: Boolean
    ): Flow<FlowEvent<List<Song>, MessageProgress>> = when (plan) {
        SyncPlan.Full -> if (listThoroughly) (mediaProvider as IndexedMediaProvider).findSongsThoroughly(existingSongs) else mediaProvider.findSongs(existingSongs)
        is SyncPlan.Incremental -> (mediaProvider as IncrementalMediaProvider).findSongsChangedSince(existingSongs, plan.since)
    }

    /** Diffs the [listing] against [existingSongs], writes the difference, notes the sync's state and emits what changed. */
    private suspend fun FlowCollector<FlowEvent<SongImportResult, MessageProgress>>.storeSongs(
        mediaProvider: MediaProvider,
        plan: SyncPlan,
        existingSongs: List<Song>,
        listing: FlowEvent.Success<List<Song>>,
        start: Instant,
        timings: ImportTimings,
        userRemoval: Boolean
    ) {
        val dbWriteMark = TimeSource.Monotonic.markNow()
        try {
            emit(FlowEvent.Progress<SongImportResult, MessageProgress>(MessageProgress(ImportPhase.Saving(listing.result.size), null)))
            val songDiff = SongDiff(existingSongs, listing.result, deleteMissing = plan == SyncPlan.Full, rewriteLyrics = sourceState.songTagsOutdated(mediaProvider.type)).apply()
            // Remote listings page by offset and can skip songs still there, so full-sync deletes are confirmed.
            // A listing with a failed part applies no deletes, so there's nothing to confirm.
            val partFailed = listing.failure != null
            val fullDeletes = if (plan == SyncPlan.Full && !partFailed) confirmedRemovals(mediaProvider, songDiff.deletes) else emptyList()
            // An incremental sync's removals, read from the source's path listing when its count says it needs one
            val removed = (plan as? SyncPlan.Incremental)?.takeUnless { partFailed }?.let { songsRemovedOnSource(mediaProvider as IncrementalMediaProvider, existingSongs, songDiff.inserts) }
            val guarded =
                when {
                    plan == SyncPlan.Full -> guardDeletes(mediaProvider, existingSongs.size, listing.result.size, fullDeletes, userRemoval, listing.missing, fullPass = true, partFailed = partFailed)

                    // Songs of the part that failed can't be told from removed ones, and its changes wait for a full sync
                    partFailed -> DeleteGuard.Decision(apply = emptyList(), heldUnreadable = 0, heldMassRemoval = emptyList(), listingComplete = false)

                    removed != null -> guardDeletes(mediaProvider, existingSongs.size, existingSongs.size - removed.songs.size + songDiff.inserts.size, removed.songs, userRemoval, removed.missing, fullPass = false)

                    // Nothing listed, so nothing to remove, and what the last listing held back stays as it was
                    else -> DeleteGuard.Decision(apply = emptyList(), heldUnreadable = 0, heldMassRemoval = emptyList())
                }
            val result =
                songRepository.insertUpdateAndDelete(
                    inserts = songDiff.inserts,
                    updates = songDiff.updates,
                    deletes = guarded.apply,
                    mediaProviderType = mediaProvider.type,
                    importStartedAt = start
                )
            timings.dbWrite = dbWriteMark.elapsedNow()
            mediaProvider.songsStored()
            recordSyncState(mediaProvider, plan, start, guarded, removed)
            emit(
                FlowEvent.Success(
                    SongImportResult(
                        inserts = result.first,
                        updates = result.second,
                        deletes = result.third,
                        mediaProviderType = mediaProvider.type
                    )
                )
            )
            // After the songs it did read are stored, so the sync reads as failed with them in the library
            val unavailable = mediaProvider.unavailableLibraries.values
            when {
                listing.failure != null -> emit(FlowEvent.Failure(listing.failure))
                unavailable.isNotEmpty() -> emit(FlowEvent.Failure(strings.libraryUnavailable(unavailable.joinToString(", "))))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Failed to update song repository" }
            emit(FlowEvent.Failure(strings.importError))
        }
    }

    /** Notes the stored sync's start, and whether the next full sync is due now, for the next sync to plan from. */
    private suspend fun recordSyncState(
        mediaProvider: MediaProvider,
        plan: SyncPlan,
        start: Instant,
        guarded: DeleteGuard.Decision,
        removed: RemovedOnSource?
    ) {
        sourceState.setLastSyncStart(mediaProvider.type.name, start)
        if (plan == SyncPlan.Full) {
            // A full pass tries every unstored file, so its skipped count is the whole of it.
            sourceState.setSkippedFiles(mediaProvider.type.name, mediaProvider.skippedFiles.size)
            if (guarded.awaitsFullPass) {
                // A held mass removal, or a listing that left songs out, waits on the next full sync, so that's
                // the next sync rather than a week on. The songs it held weren't read, so the tags version stays
                // as it was.
                sourceState.setLastFullSyncStart(mediaProvider.type.name, fullSyncDue(mediaProvider, guarded))
            } else {
                sourceState.setLastFullSyncStart(mediaProvider.type.name, start)
                // Every song read again, so this source's songs hold every tag this build reads
                sourceState.setSongTagsVersion(mediaProvider.type.name, requiredSongTagsVersion(mediaProvider.type))
            }
        } else if (guarded.awaitsFullPass || (removed?.unfetched ?: 0) > 0) {
            // Likewise after an incremental sync, which also brings it forward for songs the source holds that
            // it never fetched (unchanged since before they were in reach): until a full sync stores them, the
            // count disagrees and every incremental sync would list the paths again. The tags version stays.
            sourceState.setLastFullSyncStart(mediaProvider.type.name, fullSyncDue(mediaProvider, guarded))
        }
    }

    /**
     * The last-full-sync time that makes the next full sync due now (null), or, for a held mass removal, when it could first
     * be confirmed: a full pass earlier than that would only hold it again, paging every song for nothing.
     */
    private fun fullSyncDue(
        mediaProvider: MediaProvider,
        guarded: DeleteGuard.Decision
    ): Instant? {
        val heldSince = sourceState.heldDeletesSince(mediaProvider.type.name)
        if (guarded.heldMassRemoval.isEmpty() || heldSince == null) return null
        return heldSince + DeleteGuard.MIN_CONFIRMATION_DELAY - SyncPolicy.FULL_SYNC_INTERVAL
    }

    /**
     * What a source's path listing says of an incremental sync: the [songs] it no longer holds, how many songs short of what
     * it says it holds the listing came to ([missing]), and how many it holds that are neither stored nor were just fetched
     * ([unfetched]).
     */
    private class RemovedOnSource(val songs: List<Song>, val missing: Int, val unfetched: Int)

    /** Stored songs an incremental sync no longer finds: the source's count settles it in one request, else a path listing. */
    private suspend fun songsRemovedOnSource(
        mediaProvider: IncrementalMediaProvider,
        existingSongs: List<Song>,
        inserted: List<Song>
    ): RemovedOnSource? {
        val expected = existingSongs.size + inserted.size + sourceState.listingShortfall(mediaProvider.type.name)
        if (mediaProvider.countSongs() == expected) return null
        val listing = mediaProvider.findSongPaths().lastOrNull()
        if (listing !is FlowEvent.Success || listing.failure != null) {
            logger.warn { "Couldn't list the songs ${mediaProvider.type} holds; keeping the ones it may have removed until it can be" }
            return null
        }
        val held = listing.result.toHashSet()
        // Offset pages shift when a song goes mid-listing, skipping another that's still there and totalling as if nothing
        // were skipped. So a song absent from one listing is removed only if a second one lacks it too.
        if (existingSongs.any { song -> song.path !in held }) {
            val confirmation = mediaProvider.findSongPaths().lastOrNull()
            if (confirmation !is FlowEvent.Success || confirmation.failure != null) {
                logger.warn { "Couldn't confirm the songs ${mediaProvider.type} no longer holds; keeping them until it can be" }
                return null
            }
            held += confirmation.result
        }
        val known = (existingSongs.asSequence() + inserted.asSequence()).map { song -> song.path }.toHashSet()
        val unfetched = held.count { path -> path !in known }
        if (unfetched > 0) {
            logger.warn { "${mediaProvider.type} holds $unfetched songs an incremental sync didn't fetch; the next sync is a full one" }
        }
        return RemovedOnSource(existingSongs.filter { song -> song.path !in held }, listing.missing, unfetched)
    }

    /** Path-listing pages shift mid-listing and can skip songs, so a delete stands only if a second listing also lacks the song. */
    private suspend fun confirmedRemovals(
        mediaProvider: MediaProvider,
        deletes: List<Song>
    ): List<Song> {
        if (deletes.isEmpty() || mediaProvider !is PathListingMediaProvider) return deletes
        val confirmation = mediaProvider.findSongPaths().lastOrNull()
        if (confirmation !is FlowEvent.Success || confirmation.failure != null) {
            logger.warn { "Couldn't confirm the songs ${mediaProvider.type} no longer holds; keeping them until it can be" }
            return emptyList()
        }
        val held = confirmation.result.toHashSet()
        return deletes.filter { song -> song.path !in held }
    }

    /** Which of [deletes] [deleteGuard] lets [mediaProvider]'s import apply, logging what it held back. */
    private fun guardDeletes(
        mediaProvider: MediaProvider,
        existingCount: Int,
        foundCount: Int,
        deletes: List<Song>,
        userRemoval: Boolean,
        missing: Int,
        fullPass: Boolean,
        partFailed: Boolean = false
    ): DeleteGuard.Decision {
        val decision = deleteGuard.deletesToApply(mediaProvider.type, existingCount, foundCount, deletes, mediaProvider.unreadableRoots, userRemoval, missing, fullPass, partFailed, mediaProvider.legacyPaths, mediaProvider.unavailableLibraries.keys)
        if (decision.heldUnavailable > 0) {
            logger.warn { "Keeping ${decision.heldUnavailable} ${mediaProvider.type} songs of libraries it no longer lists: ${mediaProvider.unavailableLibraries}" }
        }
        if (missing > 0 && decision.listingComplete) {
            logger.info { "${mediaProvider.type} listed $missing fewer songs than it holds, as its last full import did; taking the listing as complete" }
        }
        if (!decision.listingComplete) {
            logger.warn { "${mediaProvider.type} listed fewer songs than it holds; keeping ${decision.heldIncomplete} it didn't list until a full import lists them all" }
        }
        if (decision.heldUnreadable > 0) {
            logger.info { "Keeping ${decision.heldUnreadable} ${mediaProvider.type} songs under roots it couldn't read: ${mediaProvider.unreadableRoots}" }
        }
        if (decision.heldLegacy > 0) {
            logger.info { "Keeping ${decision.heldLegacy} ${mediaProvider.type} legacy document songs no file matched" }
        }
        val firstOutcome = mediaProvider.legacyPaths.isNotEmpty() && activation?.upgradeOutcome(mediaProvider.type, decision.heldLegacy) == true
        if (firstOutcome && decision.heldLegacy > 0) {
            // A handled error, once per install like the event, so Sentry counts upgrades that strand songs, not syncs; no titles or paths
            logger.error(HeldLegacySongsException(decision.heldLegacy)) { "Legacy document songs held after the upgrade" }
        }
        if (decision.heldMassRemoval.isNotEmpty()) {
            logger.warn {
                "${mediaProvider.type} found $foundCount songs, which would remove ${decision.heldMassRemoval.size + decision.apply.size} of " +
                    "its $existingCount; keeping ${decision.heldMassRemoval.size} until the next full import finds them gone too"
            }
        }
        return decision
    }

    /**
     * Moves songs the provider stored under an old identity to their current path before the diff, so the diff updates
     * those rows rather than deleting them and inserting new ones without their history.
     */
    private suspend fun remapLegacySongs(
        mediaProvider: MediaProvider,
        songs: List<Song>,
        thorough: Boolean
    ): List<Song> {
        val remaps = mediaProvider.remapLegacySongs(songs, thorough)
        if (remaps.isEmpty()) return songs
        val paths = songRepository.remapPaths(remaps, mediaProvider.type).associate { remap -> remap.songId to remap.path }
        logger.info { "Moved ${paths.size} of ${remaps.size} matched ${mediaProvider.type} songs to their new paths" }
        return songs.map { song -> paths[song.id]?.let { path -> song.copy(path = path) } ?: song }
    }
}
