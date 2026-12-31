package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.isLosslessCodec
import kotlin.time.Instant

class SongDiff(
    existingData: List<Song>,
    newData: List<Song>,
    deleteMissing: Boolean = true,
    /** Set when the songs were read again for a newer tags version, so lyrics are written though the file is unchanged. */
    private val rewriteLyrics: Boolean = false
) : Diff<Song>(existingData, newData, deleteMissing) {
    override fun key(item: Song): Any = item.path

    /**
     * Whether [updated] differs from [oldData] in a field the update writes. What it doesn't write (exclusion, stream
     * properties, the album identity, a local song's play stats) is taken from [oldData] before comparing; a remote song's
     * favourite and play stats are merged in from its server (see [mergedPlayStats]), so they count there.
     */
    override fun isChanged(
        oldData: Song,
        updated: Song
    ): Boolean {
        // Each provider maps its times at the stored precision, whole milliseconds, so the stored and the read compare exactly
        val old = oldData

        return updated.keepingStoredBitDepth(old).keepingStoredStreamProperties(old).copy(
            lastPlayed = if (old.mediaProvider.remote) mergedPlayStats(old, updated).lastPlayed else old.lastPlayed,
            lastCompleted = old.lastCompleted,
            playCount = if (old.mediaProvider.remote) mergedPlayStats(old, updated).playCount else old.playCount,
            playbackPosition = old.playbackPosition,
            blacklisted = old.blacklisted,
            mediaProvider = old.mediaProvider,
            albumIdentity = old.albumIdentity,
            // Stored songs load without lyrics, so a changed file's new mtime is what rewrites them.
            lyrics = if (rewriteLyrics) updated.lyrics else old.lyrics,
            // Stored as a year only
            date = if (updated.date?.year == old.date?.year) old.date else updated.date,
            // A server stamps all of its favourites with the sync time, and the merge keeps the stored time anyway,
            // so only a flip in favourited-ness counts as a change
            favouritedAt = if (old.mediaProvider.remote && (updated.favouritedAt != null) != (old.favouritedAt != null)) {
                updated.favouritedAt
            } else {
                old.favouritedAt
            },
            lastModified = updated.lastModified,
            dateAdded = updated.dateAdded
        ) != old
    }

    override fun update(
        oldData: Song,
        newData: Song
    ): Song = newData.keepingStoredBitDepth(oldData).keepingStoredStreamProperties(oldData).copy(
        id = oldData.id,
        playCount = mergedPlayStats(oldData, newData).playCount,
        lastPlayed = mergedPlayStats(oldData, newData).lastPlayed,
        // A provider with no date for the song keeps the one from its first import, rather than looking newly added
        lastModified = newData.lastModified ?: oldData.lastModified,
        // The server's date for a remote song, which replaces an older import stamp; otherwise (local songs) the one
        // stamped when the song first reached the library, which a tag edit or rescan doesn't move
        dateAdded = newData.dateAdded ?: oldData.dateAdded,
        // Songs fetched outside a library listing (recent plays) don't know their library
        serverLibraryId = newData.serverLibraryId ?: oldData.serverLibraryId
    )

    /** Keeps stored stream properties unless the file was re-encoded, since a server may omit a field the old encode had. */
    private fun Song.keepingStoredStreamProperties(old: Song): Song = if (isReencodeOf(old)) {
        this
    } else {
        copy(
            bitRate = bitRate ?: old.bitRate,
            sampleRate = sampleRate ?: old.sampleRate,
            channelCount = channelCount ?: old.channelCount,
            audioCodec = audioCodec ?: old.audioCodec
        )
    }

    /**
     * A remote lossless song that arrives without a bit depth keeps the stored one: its server only reports the depth
     * through a request that can fail (Plex), and a song whose codec turned lossy still clears it.
     */
    private fun Song.keepingStoredBitDepth(old: Song): Song = if (bitDepth == null && old.mediaProvider.remote && !isReencodeOf(old) && isLosslessCodec(audioCodec)) {
        copy(bitDepth = old.bitDepth)
    } else {
        this
    }

    /**
     * Whether this song's file is no longer [old]'s: a different codec when both are known, or, for a remote song, a
     * different size, container or modified time. A local scan's size and time move with a tag edit, which leaves the
     * stream properties as they were, so only its codec counts.
     *
     * Only evidence both sides actually hold counts, as a provider that doesn't know a value reports a placeholder or
     * nothing, and that must not look like a new file: Jellyfin and Emby always report size 0 and the mime type
     * "Audio/\*" (so they signal only through the codec and the modified time), a Plex listing without Media reports
     * size 0, and Jellyfin/Emby `createdAt` and Plex `addedAt`/`updatedAt` can be null (the stored date is kept then).
     */
    private fun Song.isReencodeOf(old: Song): Boolean {
        val codecChanged = audioCodec != null && old.audioCodec != null && !audioCodec.equals(old.audioCodec, ignoreCase = true)
        if (codecChanged) return true
        if (!old.mediaProvider.remote) return false
        val sizeChanged = size > 0 && old.size > 0 && size != old.size
        val mimeTypeChanged = !mimeType.isPlaceholderMimeType() && !old.mimeType.isPlaceholderMimeType() && !mimeType.equals(old.mimeType, ignoreCase = true)
        val modifiedChanged = lastModified != null && old.lastModified != null && lastModified != old.lastModified
        return sizeChanged || mimeTypeChanged || modifiedChanged
    }

    private fun String.isPlaceholderMimeType(): Boolean = isBlank() || endsWith("/*")

    private class PlayStats(
        val playCount: Int,
        val lastPlayed: Instant?
    )

    /**
     * A remote song's play stats once its server's are merged with the stored (local) ones: the larger play count and the
     * later last-played time. The app reports its own plays to the server, so the server's count already includes them
     * and adding the two would count every play twice; taking the maximum never loses a play made on either side. A
     * local song's stats come from this device only, so [oldData]'s are kept. The database applies the same rule in SQL
     * (`SongDataDao.applyServerPlayStats`), so a play finishing during the sync isn't overwritten.
     */
    private fun mergedPlayStats(
        oldData: Song,
        newData: Song
    ): PlayStats = if (oldData.mediaProvider.remote) {
        PlayStats(
            playCount = maxOf(oldData.playCount, newData.playCount),
            lastPlayed = listOfNotNull(oldData.lastPlayed, newData.lastPlayed).maxOrNull()
        )
    } else {
        PlayStats(oldData.playCount, oldData.lastPlayed)
    }
}
