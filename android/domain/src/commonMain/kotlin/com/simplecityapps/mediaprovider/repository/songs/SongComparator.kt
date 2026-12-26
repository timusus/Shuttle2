package com.simplecityapps.mediaprovider.repository.songs

import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.sorting.JapaneseNames
import com.simplecityapps.shuttle.sorting.NameOrder
import com.simplecityapps.shuttle.sorting.SongSortOrder
import kotlinx.datetime.LocalDate

/** Files every kanji name under "#", as the lists that don't know which artists are Japanese do. */
val SongSortOrder.comparator: Comparator<Song>
    get() = from(SongComparator)

/** Files [names] under their reading. It remembers readings as it compares, so take a new one for each sort. */
fun SongSortOrder.comparator(names: JapaneseNames): Comparator<Song> = from(if (names.isEmpty) SongComparator else SongComparators(NameOrder(names)))

internal fun SongSortOrder.from(comparators: SongComparators): Comparator<Song> = when (this) {
    SongSortOrder.Default -> comparators.defaultComparator
    SongSortOrder.SongName -> comparators.songNameComparator
    SongSortOrder.ArtistGroupKey -> comparators.artistGroupKeyComparator
    SongSortOrder.AlbumGroupKey -> comparators.albumGroupKeyComparator
    SongSortOrder.Year -> comparators.yearComparator
    SongSortOrder.Duration -> comparators.durationComparator
    SongSortOrder.Track -> comparators.trackComparator
    SongSortOrder.PlayCount -> comparators.playCountComparator
    SongSortOrder.LastModified -> comparators.lastModifiedComparator
    SongSortOrder.DateAdded -> comparators.dateAddedComparator
    SongSortOrder.LastCompleted -> comparators.lastCompletedComparator
    SongSortOrder.Favourited -> comparators.favouritedComparator
}

open class SongComparators internal constructor(order: NameOrder) {
    private val albumKey: Comparator<Song> = order.by(albumArtist = { it.albumArtistGroupKey }) { it.albumGroupKey.key ?: "zzz" }

    private val artistKey: Comparator<Song> = order.by(albumArtist = { it.albumArtistGroupKey }) { it.albumArtistGroupKey.key ?: "zzz" }

    val defaultComparator: Comparator<Song> by lazy {
        albumKey
            .then(artistKey)
            .then(compareBy { song -> song.disc })
            .then(compareBy { song -> song.track })
    }

    val songNameComparator: Comparator<Song> by lazy {
        order.by<Song>(nullsFirst = true, albumArtist = { it.albumArtistGroupKey }) { it.name }
            .then(defaultComparator)
    }

    val artistGroupKeyComparator: Comparator<Song> by lazy { artistKey.then(defaultComparator) }

    val albumGroupKeyComparator: Comparator<Song> by lazy { albumKey.then(defaultComparator) }

    val yearComparator: Comparator<Song> by lazy {
        compareByDescending<Song, LocalDate?>(nullsFirst()) { song -> song.date }
            .then(defaultComparator)
    }

    val durationComparator: Comparator<Song> by lazy {
        compareBy<Song> { song -> song.duration }
            .then(defaultComparator)
    }

    val trackComparator: Comparator<Song> by lazy {
        compareBy<Song>(
            { song -> song.disc },
            { song -> song.track }
        )
            .then(defaultComparator)
    }

    val playCountComparator: Comparator<Song> by lazy {
        compareByDescending<Song> { song -> song.playCount }
            .then(defaultComparator)
    }

    val lastModifiedComparator: Comparator<Song> by lazy {
        compareByDescending<Song> { song -> song.lastModified?.epochSeconds ?: 0 / 60 } // Round to the nearest minute
            .then(defaultComparator)
    }

    val dateAddedComparator: Comparator<Song> by lazy {
        compareByDescending<Song> { song -> song.dateAdded }
            .then(defaultComparator)
    }

    val lastCompletedComparator: Comparator<Song> by lazy {
        compareByDescending<Song> { song -> song.lastCompleted }
            .then(defaultComparator)
    }

    val favouritedComparator: Comparator<Song> by lazy {
        compareByDescending<Song> { song -> song.favouritedAt }
            .then(defaultComparator)
    }
}

object SongComparator : SongComparators(NameOrder(JapaneseNames.None))
