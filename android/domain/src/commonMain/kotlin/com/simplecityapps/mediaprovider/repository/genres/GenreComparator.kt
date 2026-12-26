package com.simplecityapps.mediaprovider.repository.genres

import com.simplecityapps.shuttle.model.Genre
import com.simplecityapps.shuttle.sorting.GenreSortOrder
import com.simplecityapps.shuttle.sorting.JapaneseNames
import com.simplecityapps.shuttle.sorting.NameOrder

val GenreSortOrder.comparator: Comparator<Genre>
    get() = from(GenreComparator)

/** For one sort: see [com.simplecityapps.mediaprovider.repository.songs.comparator]. */
fun GenreSortOrder.comparator(names: JapaneseNames): Comparator<Genre> = from(if (names.isEmpty) GenreComparator else GenreComparators(NameOrder(names)))

internal fun GenreSortOrder.from(comparators: GenreComparators): Comparator<Genre> = when (this) {
    GenreSortOrder.Default -> comparators.defaultComparator
    GenreSortOrder.SongCount -> comparators.songCountComparator
}

open class GenreComparators internal constructor(order: NameOrder) {
    // Collated like the other library lists, so "alpha" sorts before "Beta" and each letter's genres stay together.
    val defaultComparator: Comparator<Genre> by lazy { order.by(albumArtist = { null }) { genre -> genre.name } }

    val songCountComparator: Comparator<Genre> by lazy {
        compareByDescending<Genre> { genre -> genre.songCount }.then(defaultComparator)
    }
}

object GenreComparator : GenreComparators(NameOrder(JapaneseNames.None))
