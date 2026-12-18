package com.simplecityapps.shuttle.query

import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.SongFolder
import com.simplecityapps.shuttle.model.isByArtist
import com.simplecityapps.shuttle.smartplaylist.SmartRules
import com.simplecityapps.shuttle.smartplaylist.SmartRulesContext
import com.simplecityapps.shuttle.smartplaylist.predicate
import com.simplecityapps.shuttle.sorting.SongSortOrder
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

sealed class SongQuery(
    open val predicate: (Song) -> Boolean,
    open val sortOrder: SongSortOrder = SongSortOrder.Default,
    open val includeExcluded: Boolean = false,
    open val providerType: MediaProviderType? = null
) {
    data class All(
        override val includeExcluded: Boolean = false,
        override val sortOrder: SongSortOrder = SongSortOrder.Default,
        override val providerType: MediaProviderType? = null
    ) : SongQuery(
        predicate = { true },
        sortOrder = sortOrder,
        includeExcluded = includeExcluded,
        providerType = providerType
    )

    /** The artist's songs: those of their own albums, and those crediting them. */
    data class ArtistGroupKey(
        val key: AlbumArtistGroupKey?
    ) : SongQuery(
        predicate = { song -> song.isByArtist(key) }
    )

    data class ArtistGroupKeys(
        val artistGroupKeys: List<ArtistGroupKey>
    ) : SongQuery(
        predicate = { song -> artistGroupKeys.any { albumArtist -> albumArtist.predicate(song) } },
        sortOrder = SongSortOrder.Track
    )

    data class AlbumGroupKey(
        val key: com.simplecityapps.shuttle.model.AlbumGroupKey?
    ) : SongQuery(
        predicate = { song -> song.albumGroupKey == key }
    )

    data class AlbumGroupKeys(
        val albumGroupKeys: List<AlbumGroupKey>
    ) : SongQuery(
        predicate = { song -> albumGroupKeys.any { it.predicate(song) } },
        sortOrder = SongSortOrder.Track
    )

    /**
     * The songs with these ids, in no particular order. Each is the exact copy asked for; [withCopies] also gives it the
     * other copies it can fall back to (a restored queue's), which waits for the library to load.
     */
    data class SongIds(
        val songIds: List<Long>,
        val withCopies: Boolean = false
    ) : SongQuery(
        predicate = songIds.toSet().let { ids -> { song -> song.id in ids } }
    )

    /** The songs whose [Song.externalId] (the media server's id) is among [externalIds], in no particular order. */
    data class ExternalIds(
        val externalIds: List<String>,
        override val providerType: MediaProviderType? = null
    ) : SongQuery(
        predicate = { song -> song.externalId in externalIds },
        providerType = providerType
    )

    /** Local songs in the folder at [path] (see [SongFolder]) or any of its subfolders. */
    data class Folder(
        val path: List<String>
    ) : SongQuery(
        predicate = { song -> !song.mediaProvider.remote && SongFolder.isUnder(song.path, path) }
    )

    data class LastPlayed(
        val after: Instant
    ) : SongQuery(
        predicate = { song -> song.lastPlayed?.let { it > after } ?: false },
        sortOrder = SongSortOrder.LastCompleted
    )

    data class LastCompleted(
        val after: Instant
    ) : SongQuery(
        predicate = { song -> song.lastCompleted?.let { it > after } ?: false },
        sortOrder = SongSortOrder.LastCompleted
    )

    data class Search(
        val query: String
    ) : SongQuery(
        predicate = { song -> song.name?.contains(query, true) ?: false || song.album?.contains(query, true) ?: false || song.albumArtist?.contains(query, true) ?: false }
    )

    data class PlayCount(
        val count: Int,
        override val sortOrder: SongSortOrder
    ) : SongQuery(
        predicate = { song -> song.playCount >= count },
        sortOrder = sortOrder
    )

    /** The favourite songs, most recently made one first. */
    data object Favourites : SongQuery(
        predicate = { song -> song.isFavourite },
        sortOrder = SongSortOrder.Favourited
    )

    /**
     * The songs matching a user smart playlist's [rules], in no particular order: `SongQuery` has neither a sort
     * direction nor a limit, so `EvaluateSmartPlaylist` sorts and limits them after.
     */
    data class Rules(
        val rules: SmartRules,
        val context: SmartRulesContext = SmartRulesContext()
    ) : SongQuery(
        predicate = rules.predicate(context)
    )

    /** The songs stored under [paths], the `Song.path`s of the completed downloads; the paths come from the download state, not the library. */
    data class Downloaded(val paths: Set<String> = emptySet()) :
        SongQuery(
            predicate = { song -> song.path in paths }
        )

    /** The songs added in the last [days] days, most recent first. A tag edit doesn't count: it moves lastModified, not dateAdded. */
    @OptIn(ExperimentalTime::class)
    data class RecentlyAdded(val days: Int = 14, val clock: Clock = Clock.System) :
        SongQuery(
            predicate = { song -> song.dateAdded?.let { it > clock.now().minus(days.days) } ?: false },
            sortOrder = SongSortOrder.DateAdded
        )

    /** The songs released this calendar year or last (Home's Recent releases), newest release first. */
    @OptIn(ExperimentalTime::class)
    data class ReleasedSince(val clock: Clock = Clock.System) :
        SongQuery(
            predicate = { song -> song.date?.let { it.year >= clock.now().toLocalDateTime(TimeZone.currentSystemDefault()).year - 1 } ?: false },
            sortOrder = SongSortOrder.Year
        )
}
