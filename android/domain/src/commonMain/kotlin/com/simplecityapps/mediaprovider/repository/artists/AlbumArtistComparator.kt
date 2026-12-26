package com.simplecityapps.mediaprovider.repository.artists

import com.simplecityapps.shuttle.model.AlbumArtist
import com.simplecityapps.shuttle.sorting.AlbumArtistSortOrder
import com.simplecityapps.shuttle.sorting.JapaneseNames
import com.simplecityapps.shuttle.sorting.NameOrder

val AlbumArtistSortOrder.comparator: Comparator<AlbumArtist>
    get() = from(AlbumArtistComparator)

/** For one sort: see [com.simplecityapps.mediaprovider.repository.songs.comparator]. */
fun AlbumArtistSortOrder.comparator(names: JapaneseNames): Comparator<AlbumArtist> = from(if (names.isEmpty) AlbumArtistComparator else AlbumArtistComparators(NameOrder(names)))

internal fun AlbumArtistSortOrder.from(comparators: AlbumArtistComparators): Comparator<AlbumArtist> = when (this) {
    AlbumArtistSortOrder.Default -> comparators.defaultComparator
    AlbumArtistSortOrder.PlayCount -> comparators.playCountComparator
    AlbumArtistSortOrder.AlbumCount -> comparators.albumCountComparator
}

open class AlbumArtistComparators internal constructor(order: NameOrder) {
    val defaultComparator: Comparator<AlbumArtist> by lazy {
        order.by(albumArtist = { it.groupKey }) { it.groupKey.key ?: "zzz" }
    }

    val playCountComparator: Comparator<AlbumArtist> by lazy {
        defaultComparator.then(compareByDescending { albumArtist -> albumArtist.playCount })
    }

    val albumCountComparator: Comparator<AlbumArtist> by lazy {
        compareByDescending<AlbumArtist> { albumArtist -> albumArtist.albumCount }.then(defaultComparator)
    }
}

object AlbumArtistComparator : AlbumArtistComparators(NameOrder(JapaneseNames.None))
