package com.simplecityapps.mediaprovider.repository.albums

import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.sorting.AlbumSortOrder
import com.simplecityapps.shuttle.sorting.JapaneseNames
import com.simplecityapps.shuttle.sorting.NameOrder
import com.simplecityapps.shuttle.sorting.splitMix64

// Takes a seed so Random can't be forgotten: every caller must supply one, even though only
// Random uses it. Callers that reshuffle on reselect (rather than every re-emission) generate
// the seed once at selection time and pass the same value back in on each call.
fun AlbumSortOrder.comparator(seed: Long): Comparator<Album> = from(AlbumComparator, seed)

/** For one sort: see [com.simplecityapps.mediaprovider.repository.songs.comparator]. */
fun AlbumSortOrder.comparator(
    seed: Long,
    names: JapaneseNames
): Comparator<Album> = from(if (names.isEmpty) AlbumComparator else AlbumComparators(NameOrder(names)), seed)

internal fun AlbumSortOrder.from(
    comparators: AlbumComparators,
    seed: Long
): Comparator<Album> = when (this) {
    AlbumSortOrder.Default -> comparators.defaultComparator
    AlbumSortOrder.AlbumName -> comparators.albumNameComparator
    AlbumSortOrder.ArtistGroupKey -> comparators.artistGroupKeyComparator
    AlbumSortOrder.PlayCount -> comparators.playCountComparator
    AlbumSortOrder.Year -> comparators.yearComparator
    AlbumSortOrder.RecentlyPlayed -> comparators.recentlyPlayedComparator
    AlbumSortOrder.DateAdded -> comparators.dateAddedComparator
    AlbumSortOrder.Random -> comparators.random(seed)
}

open class AlbumComparators internal constructor(order: NameOrder) {
    private val albumKey: Comparator<Album> = order.by(albumArtist = { it.groupKey?.albumArtistGroupKey }) { it.groupKey?.key ?: "zzz" }

    private val artistKey: Comparator<Album> = order.by(albumArtist = { it.groupKey?.albumArtistGroupKey }) { it.groupKey?.albumArtistGroupKey?.key ?: "zzz" }

    val defaultComparator: Comparator<Album> by lazy { albumKey.then(artistKey) }

    val albumNameComparator: Comparator<Album> by lazy { albumKey.then(defaultComparator) }

    val artistGroupKeyComparator: Comparator<Album> by lazy { artistKey.then(defaultComparator) }

    val yearComparator: Comparator<Album> by lazy {
        compareByDescending<Album, Int?>(nullsFirst(), { album -> album.year })
            .then(defaultComparator)
    }

    val playCountComparator: Comparator<Album> by lazy {
        compareByDescending<Album> { album -> album.playCount }
            .then(defaultComparator)
    }

    val recentlyPlayedComparator: Comparator<Album> by lazy {
        compareByDescending<Album> { album -> album.lastSongCompleted }
            .then(defaultComparator)
    }

    val dateAddedComparator: Comparator<Album> by lazy {
        compareByDescending<Album> { album -> album.dateAdded }
            .then(defaultComparator)
    }

    // Keyed off groupKey rather than list index, so re-emissions of the same albums
    // (in whatever order the upstream flow produces) sort identically for a given seed.
    // A stateless hash rather than a seeded Random per album: cheap per comparison, and safe to
    // share between concurrent flow collectors without a memo to synchronize.
    fun random(seed: Long): Comparator<Album> = compareBy { album -> splitMix64(album.groupKey.hashCode().toLong() xor seed) }
}

object AlbumComparator : AlbumComparators(NameOrder(JapaneseNames.None))
