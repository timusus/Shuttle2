package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.SourceStateStore

/**
 * Which of an import's deletes [MediaImporter] applies. Deleting a song takes its play history and playlist places
 * with it, and a source that fails part way can look like one that holds fewer songs, so some deletes are held back:
 * - those under a root the provider couldn't read this time ([MediaProvider.unreadableRoots]), for as long as it can't;
 * - every legacy song ([MediaProvider.legacyPaths], which the provider decides), whatever the count and even in a
 *   [userRemoval], until a file matches it or the user removes or excludes its folder. They count toward no mass removal;
 * - a mass removal, of more than [MAX_DELETED_FRACTION] of the source's songs (and more than [MIN_GUARDED_DELETES]) or
 *   of every one when it found none. It's held for one pass: the next full pass that finds the same songs gone removes
 *   them, so a library the user really did shrink catches up an import later, while a source that failed once doesn't.
 *   A removal the user asked for (by changing which folders are read) isn't held;
 * - every one, when the listing came to less than the source said it holds ([FlowEvent.Success.missing]): what it left
 *   out can't be told from what's gone. The next full pass decides, and until then the mass removal held before stays
 *   as it was, neither confirmed nor replaced. A listing short by as many as the last full pass's isn't held, though:
 *   a server whose total counts items it never returns (Jellyfin's, rows it can't read) comes up short by the same
 *   number every time, and would otherwise never delete.
 * A pass that held a mass removal or listed incompletely [awaitsFullPass][Decision.awaitsFullPass]. The deletes are a full
 * pass's, or an incremental sync's: the songs its source's path listing no longer holds.
 */
class DeleteGuard(
    /** Where the songs each source's last complete listing held back as a mass removal are kept, across restarts. */
    private val sourceState: SourceStateStore
) {
    /**
     * [decide]s which of [type]'s [deletes] to apply, from a listing [missing] as many songs as it did. A complete listing
     * remembers the mass removal it held back, for the next full pass to confirm: a full pass's, or an incremental sync's
     * path listing, so songs that sync found gone go once the full pass it brings forward finds them gone too. Only a
     * [fullPass] remembers how many songs short it came: that's the baseline both kinds of listing are measured against,
     * and a path listing, which asks for nothing but ids, could come up short differently.
     */
    fun deletesToApply(
        type: MediaProviderType,
        existingCount: Int,
        foundCount: Int,
        deletes: List<Song>,
        unreadableRoots: Set<String>,
        userRemoval: Boolean = false,
        missing: Int = 0,
        fullPass: Boolean = true,
        partFailed: Boolean = false,
        legacyPaths: Set<String> = emptySet()
    ): Decision {
        // A part that failed leaves out songs of unknown number, so the shortfall is no baseline and is neither used nor kept
        val listingComplete = !partFailed && (missing == 0 || missing == sourceState.listingShortfall(type.name))
        val decision = decide(existingCount, foundCount, deletes, unreadableRoots, heldLastPass = sourceState.heldDeletes(type.name), userRemoval, listingComplete, legacyPaths)
        if (fullPass && !partFailed) sourceState.setListingShortfall(type.name, missing)
        if (listingComplete) sourceState.setHeldDeletes(type.name, decision.heldMassRemoval.map { song -> song.id }.toSet())
        return decision
    }

    /**
     * @property apply the deletes to apply
     * @property heldUnreadable how many deletes were held back for being under an unreadable root
     * @property heldMassRemoval the deletes held back as a mass removal, which the next pass applies if they're still gone
     * @property heldIncomplete how many deletes were held back for the listing being incomplete
     * @property heldLegacy how many deletes were held back for being a legacy document-path song no file matched
     * @property listingComplete whether the listing held everything the source said it holds, or came as short of it as the
     *   last full pass did
     */
    data class Decision(
        val apply: List<Song>,
        val heldUnreadable: Int,
        val heldMassRemoval: List<Song>,
        val heldIncomplete: Int = 0,
        val listingComplete: Boolean = true,
        val heldLegacy: Int = 0
    ) {
        /**
         * Whether the source's next sync should be a full pass: one is waiting to confirm a mass removal, or this listing
         * left songs out, which an incremental sync wouldn't fetch unless they changed.
         */
        val awaitsFullPass: Boolean get() = heldMassRemoval.isNotEmpty() || !listingComplete
    }

    companion object {
        /** A full pass that would delete more than this fraction of a source's songs is a mass removal. */
        const val MAX_DELETED_FRACTION = 0.5

        /** A pass deleting this many songs or fewer is never a mass removal, unless it found none at all. */
        const val MIN_GUARDED_DELETES = 20

        /**
         * Of [deletes], those a full pass that found [foundCount] songs, of a source holding [existingCount], applies:
         * none under [unreadableRoots] (path prefixes, each ending in a separator), and, of a mass removal, only those
         * [heldLastPass] held back too, unless it's a [userRemoval]: the user took those songs out of what's read, so they go
         * at once. A listing that isn't [listingComplete] applies none. None at [legacyPaths] is applied, and those are
         * left out of a mass removal's count and of the songs it's a fraction of.
         */
        fun decide(
            existingCount: Int,
            foundCount: Int,
            deletes: List<Song>,
            unreadableRoots: Set<String>,
            heldLastPass: Set<Long>,
            userRemoval: Boolean = false,
            listingComplete: Boolean = true,
            legacyPaths: Set<String> = emptySet()
        ): Decision {
            val (legacy, others) = deletes.partition { song -> song.path in legacyPaths }
            val (unreadable, readable) = others.partition { song -> unreadableRoots.any { root -> song.path.startsWith(root) } }
            if (!listingComplete) {
                return Decision(apply = emptyList(), heldUnreadable = unreadable.size, heldMassRemoval = emptyList(), heldIncomplete = readable.size, listingComplete = false, heldLegacy = legacy.size)
            }
            val massRemoval =
                !userRemoval &&
                    readable.isNotEmpty() &&
                    (foundCount == 0 || (readable.size > MIN_GUARDED_DELETES && readable.size > (existingCount - legacy.size) * MAX_DELETED_FRACTION))
            if (!massRemoval) return Decision(apply = readable, heldUnreadable = unreadable.size, heldMassRemoval = emptyList(), heldLegacy = legacy.size)
            val (confirmed, unconfirmed) = readable.partition { song -> song.id in heldLastPass }
            return Decision(apply = confirmed, heldUnreadable = unreadable.size, heldMassRemoval = unconfirmed, heldLegacy = legacy.size)
        }
    }
}
