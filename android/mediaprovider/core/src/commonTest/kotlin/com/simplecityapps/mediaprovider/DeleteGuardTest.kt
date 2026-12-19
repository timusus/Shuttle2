package com.simplecityapps.mediaprovider

import com.simplecityapps.mediaprovider.DeleteGuard.Companion.decide
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SourceStateStore
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class DeleteGuardTest {
    private val store = InMemoryKeyValueStore()
    private val preferences = SourceStateStore(store)
    private val clock = FakeClock(Instant.parse("2026-12-19T15:00:00Z"))

    @Test
    fun `a few songs gone are deleted`() {
        val deletes = songs(1L..3L)

        val decision = decide(existingCount = 4, foundCount = 1, deletes = deletes, unreadableRoots = emptySet(), heldLastPass = emptySet())

        decision.apply shouldBe deletes
        decision.heldMassRemoval.shouldBeEmpty()
    }

    @Test
    fun `more than the threshold but only half the library is deleted`() {
        val deletes = songs(1L..25L)

        decide(existingCount = 50, foundCount = 25, deletes = deletes, unreadableRoots = emptySet(), heldLastPass = emptySet()).apply shouldBe deletes
    }

    @Test
    fun `most of a library gone is held back`() {
        val deletes = songs(1L..26L)

        val decision = decide(existingCount = 50, foundCount = 24, deletes = deletes, unreadableRoots = emptySet(), heldLastPass = emptySet())

        decision.apply.shouldBeEmpty()
        decision.heldMassRemoval shouldBe deletes
    }

    @Test
    fun `most of a small library gone is deleted - being no more than the threshold`() {
        val deletes = songs(1L..DeleteGuard.MIN_GUARDED_DELETES.toLong())

        decide(existingCount = 25, foundCount = 5, deletes = deletes, unreadableRoots = emptySet(), heldLastPass = emptySet()).apply shouldBe deletes
    }

    @Test
    fun `a source that found nothing keeps even a small library`() {
        val deletes = songs(1L..2L)

        val decision = decide(existingCount = 2, foundCount = 0, deletes = deletes, unreadableRoots = emptySet(), heldLastPass = emptySet())

        decision.apply.shouldBeEmpty()
        decision.heldMassRemoval shouldBe deletes
    }

    @Test
    fun `a mass removal applies only what the last pass held back too`() {
        val deletes = songs(1L..30L)

        val decision = decide(existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), heldLastPass = (1L..20L).toSet())

        decision.apply shouldBe songs(1L..20L)
        decision.heldMassRemoval shouldBe songs(21L..30L)
    }

    @Test
    fun `songs under an unreadable root are kept - and don't count towards a mass removal`() {
        val unreadable = songs(1L..30L, root = "/storage/0000-0000/")
        val readable = songs(31L..32L)

        val decision =
            decide(existingCount = 40, foundCount = 8, deletes = unreadable + readable, unreadableRoots = setOf("/storage/0000-0000/"), heldLastPass = emptySet())

        decision.apply shouldBe readable
        decision.heldUnreadable shouldBe 30
        decision.heldMassRemoval.shouldBeEmpty()
    }

    @Test
    fun `one unmatched legacy song is held`() {
        val legacy = songs(1L..1L, root = LEGACY_ROOT)

        val decision = decide(existingCount = 40, foundCount = 39, deletes = legacy, unreadableRoots = emptySet(), heldLastPass = emptySet(), legacyPaths = paths(legacy))

        decision.apply.shouldBeEmpty()
        decision.heldLegacy shouldBe 1
    }

    @Test
    fun `an unmatched document song the provider doesn't call legacy is deleted`() {
        val current = songs(1L..2L, root = LEGACY_ROOT)

        val decision = decide(existingCount = 40, foundCount = 38, deletes = current, unreadableRoots = emptySet(), heldLastPass = emptySet(), legacyPaths = emptySet())

        decision.apply shouldBe current
        decision.heldLegacy shouldBe 0
    }

    @Test
    fun `many unmatched legacy songs are all held - and never count towards a mass removal`() {
        val legacy = songs(1L..30L, root = LEGACY_ROOT)
        val gone = songs(31L..32L)

        val decision = decide(existingCount = 40, foundCount = 8, deletes = legacy + gone, unreadableRoots = emptySet(), heldLastPass = emptySet(), legacyPaths = paths(legacy))

        decision.apply shouldBe gone
        decision.heldLegacy shouldBe 30
        decision.heldMassRemoval.shouldBeEmpty()
    }

    @Test
    fun `a legacy song a file now matches isn't a delete - so nothing is held`() {
        val decision = decide(existingCount = 40, foundCount = 40, deletes = emptyList(), unreadableRoots = emptySet(), heldLastPass = emptySet())

        decision.heldLegacy shouldBe 0
    }

    @Test
    fun `a legacy song is held on every pass`() {
        val guard = DeleteGuard(preferences, clock)
        val legacy = songs(1L..2L, root = LEGACY_ROOT)

        repeat(3) {
            val decision = guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 38, deletes = legacy, unreadableRoots = emptySet(), legacyPaths = paths(legacy))
            decision.apply.shouldBeEmpty()
            decision.heldLegacy shouldBe 2
        }
    }

    @Test
    fun `a removal the user asked for still holds legacy songs`() {
        val legacy = songs(1L..2L, root = LEGACY_ROOT)
        val gone = songs(3L..4L)

        val decision = decide(existingCount = 40, foundCount = 36, deletes = legacy + gone, unreadableRoots = emptySet(), heldLastPass = emptySet(), userRemoval = true, legacyPaths = paths(legacy))

        decision.apply shouldBe gone
        decision.heldLegacy shouldBe 2
    }

    @Test
    fun `legacy songs are left out of the library a mass removal is measured against`() {
        val legacy = songs(1L..20L, root = LEGACY_ROOT)
        // More than MIN_GUARDED_DELETES and more than half of the 40 songs that aren't legacy
        val gone = songs(21L..41L)

        val decision = decide(existingCount = 60, foundCount = 19, deletes = legacy + gone, unreadableRoots = emptySet(), heldLastPass = emptySet(), legacyPaths = paths(legacy))

        decision.apply.shouldBeEmpty()
        decision.heldMassRemoval shouldBe gone
        decision.heldLegacy shouldBe 20
    }

    @Test
    fun `an incomplete listing counts legacy songs as held legacy`() {
        val legacy = songs(1L..2L, root = LEGACY_ROOT)
        val gone = songs(3L..5L)

        val decision = decide(existingCount = 40, foundCount = 35, deletes = legacy + gone, unreadableRoots = emptySet(), heldLastPass = emptySet(), listingComplete = false, legacyPaths = paths(legacy))

        decision.apply.shouldBeEmpty()
        decision.heldLegacy shouldBe 2
        decision.heldIncomplete shouldBe 3
    }

    @Test
    fun `an incremental sync holds the legacy songs among its removals and applies the rest`() {
        val guard = DeleteGuard(preferences, clock)
        val legacy = songs(1L..2L, root = LEGACY_ROOT)
        val gone = songs(3L..4L)

        val decision =
            guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 36, deletes = legacy + gone, unreadableRoots = emptySet(), fullPass = false, legacyPaths = paths(legacy))

        decision.apply shouldBe gone
        decision.heldLegacy shouldBe 2
    }

    @Test
    fun `the guard holds a mass removal for one pass per source`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)

        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()
        // Another source's pass doesn't confirm it
        guard.deletesToApply(MediaProviderType.MediaStore, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()
        clock.time += 1.days

        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply shouldBe deletes
    }

    @Test
    fun `a pass that removes nothing much forgets what the last one held back`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)

        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())
        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 40, deletes = emptyList(), unreadableRoots = emptySet())

        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()
    }

    @Test
    fun `a pass with a failed part applies nothing - and keeps the stored shortfall and what was held`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)
        // The first pass stores the shortfall of 3; the second, matching it, holds the mass removal
        repeat(2) { guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), missing = 3) }

        val partial = guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), missing = 5, partFailed = true)

        partial.apply.shouldBeEmpty()
        partial.listingComplete shouldBe false
        preferences.listingShortfall(MediaProviderType.Shuttle.name) shouldBe 3
        // Still held from the pass before, so the next whole pass a day on applies it
        clock.time += 1.days
        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), missing = 3).apply shouldBe deletes
    }

    @Test
    fun `a held mass removal outlives the guard - and the next guard's pass applies it`() {
        val deletes = songs(1L..30L)
        DeleteGuard(preferences, clock).deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()

        // A new process a day on: only the preferences are left
        clock.time += 1.days
        DeleteGuard(SourceStateStore(store), clock).deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply shouldBe deletes
    }

    @Test
    fun `an incomplete listing applies no deletes and awaits a full pass`() {
        val deletes = songs(1L..3L) + songs(4L..5L, root = "/storage/1234-ABCD/")

        val decision = DeleteGuard.decide(existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = setOf("/storage/1234-ABCD/"), heldLastPass = emptySet(), listingComplete = false)

        decision.apply.shouldBeEmpty()
        decision.heldUnreadable shouldBe 2
        decision.heldIncomplete shouldBe 3
        decision.awaitsFullPass shouldBe true
    }

    @Test
    fun `an incomplete listing neither confirms nor forgets the mass removal held before it`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), missing = 3).apply.shouldBeEmpty()
        clock.time += 1.days

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply shouldBe deletes
    }

    @Test
    fun `a full pass short by as many as the last one deletes as usual`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..3L)

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet(), missing = 2).apply.shouldBeEmpty()
        val decision = guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet(), missing = 2)

        decision.apply shouldBe deletes
        decision.listingComplete shouldBe true
        decision.awaitsFullPass shouldBe false
    }

    @Test
    fun `a full pass short by a different number than the last one holds its deletes`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..3L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet(), missing = 2)

        val decision = guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet(), missing = 3)

        decision.apply.shouldBeEmpty()
        decision.awaitsFullPass shouldBe true
        // A complete pass in between: the next short one is held again
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet())
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet(), missing = 3).apply.shouldBeEmpty()
    }

    @Test
    fun `each source's shortfall is its own`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..3L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet(), missing = 2)

        guard.deletesToApply(MediaProviderType.Emby, existingCount = 40, foundCount = 35, deletes = deletes, unreadableRoots = emptySet(), missing = 2).apply.shouldBeEmpty()
    }

    @Test
    fun `an incremental pass doesn't record its shortfall - or forget the mass removal held before it when its listing is short`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 3, deletes = emptyList(), unreadableRoots = emptySet(), missing = 2, fullPass = false).listingComplete shouldBe false
        clock.time += 1.days

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply shouldBe deletes
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 35, deletes = songs(1L..3L), unreadableRoots = emptySet(), missing = 2).apply.shouldBeEmpty()
    }

    @Test
    fun `a mass removal an incremental pass held back is applied by the full pass that finds it gone too`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), fullPass = false).heldMassRemoval shouldBe deletes
        clock.time += 1.days

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply shouldBe deletes
    }

    @Test
    fun `a mass removal found again within a day of its first hold stays held`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())
        clock.time += 1.hours

        val decision = guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())

        decision.apply.shouldBeEmpty()
        decision.heldMassRemoval shouldBe deletes
    }

    @Test
    fun `a mass removal held again within the day is applied a day after its first hold - not a day after the last`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)
        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())
        clock.time += 23.hours
        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()
        clock.time += 1.hours

        guard.deletesToApply(MediaProviderType.Shuttle, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply shouldBe deletes
    }

    @Test
    fun `an incremental pass a day after the first hold doesn't confirm it`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())
        clock.time += 2.days

        val decision = guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), fullPass = false)

        decision.apply.shouldBeEmpty()
        decision.heldMassRemoval shouldBe deletes
    }

    @Test
    fun `a different mass removal replacing the held one waits its own day`() {
        val guard = DeleteGuard(preferences, clock)
        val first = songs(1L..30L)
        val second = songs(31L..60L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 50, foundCount = 20, deletes = first, unreadableRoots = emptySet())
        clock.time += 23.hours
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 50, foundCount = 20, deletes = second, unreadableRoots = emptySet()).apply.shouldBeEmpty()
        clock.time += 1.hours

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 50, foundCount = 20, deletes = second, unreadableRoots = emptySet()).apply.shouldBeEmpty()
    }

    @Test
    fun `a held mass removal that shrinks keeps its first hold's time`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())
        clock.time += 23.hours
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes.take(25), unreadableRoots = emptySet()).apply.shouldBeEmpty()
        clock.time += 1.hours

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes.take(25), unreadableRoots = emptySet()).apply shouldBe deletes.take(25)
    }

    @Test
    fun `a pass that holds nothing restarts the day a later mass removal waits`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())
        clock.time += 23.hours
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 40, deletes = emptyList(), unreadableRoots = emptySet())
        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet())
        clock.time += 1.hours

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet()).apply.shouldBeEmpty()
    }

    @Test
    fun `a removal the user asked for goes at once`() {
        val guard = DeleteGuard(preferences, clock)
        val deletes = songs(1L..30L)

        guard.deletesToApply(MediaProviderType.Jellyfin, existingCount = 40, foundCount = 10, deletes = deletes, unreadableRoots = emptySet(), userRemoval = true).apply shouldBe deletes
    }

    private fun paths(songs: List<Song>) = songs.mapTo(HashSet()) { song -> song.path }

    private fun songs(
        ids: LongRange,
        root: String = "/storage/emulated/0/"
    ) = ids.map { id ->
        Song(
            id = id,
            name = "Song $id",
            albumArtist = null,
            artists = emptyList(),
            album = null,
            track = null,
            disc = null,
            duration = 0,
            date = null,
            genres = emptyList(),
            path = "${root}Music/$id.mp3",
            size = 0,
            mimeType = "audio/mpeg",
            lastModified = null,
            lastPlayed = null,
            lastCompleted = null,
            playCount = 0,
            playbackPosition = 0,
            blacklisted = false,
            mediaProvider = MediaProviderType.Shuttle,
            lyrics = null,
            grouping = null,
            bitRate = null,
            bitDepth = null,
            sampleRate = null,
            channelCount = null,
            artworkVersion = null
        )
    }

    private companion object {
        const val LEGACY_ROOT = "content://com.android.externalstorage.documents/tree/primary%3A/document/primary%3A"
    }
}
