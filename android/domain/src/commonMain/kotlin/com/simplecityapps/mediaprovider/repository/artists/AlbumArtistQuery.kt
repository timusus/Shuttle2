package com.simplecityapps.mediaprovider.repository.artists

import com.simplecityapps.shuttle.model.AlbumArtist
import com.simplecityapps.shuttle.model.AlbumIdentityRule
import com.simplecityapps.shuttle.sorting.AlbumArtistSortOrder

sealed class AlbumArtistQuery(
    val predicate: ((AlbumArtist) -> Boolean),
    val sortOrder: AlbumArtistSortOrder = AlbumArtistSortOrder.Default
) {
    /** Every album artist except compilations' "Various Artists", which isn't an artist to browse. */
    class All(sortOrder: AlbumArtistSortOrder = AlbumArtistSortOrder.Default) :
        AlbumArtistQuery(
            predicate = { artist -> artist.isAlbumArtist && artist.groupKey != AlbumIdentityRule.VARIOUS_ARTISTS_GROUP_KEY },
            sortOrder = sortOrder
        )

    /** Every artist, album artists and those only credited on songs (featured, on compilations) alike: what search finds. */
    class Credited(sortOrder: AlbumArtistSortOrder = AlbumArtistSortOrder.Default) :
        AlbumArtistQuery(
            predicate = { true },
            sortOrder = sortOrder
        )

    class AlbumArtistGroupKey(val key: com.simplecityapps.shuttle.model.AlbumArtistGroupKey?) :
        AlbumArtistQuery(
            predicate = { albumArtist -> albumArtist.groupKey == key }
        )

    /** Every artist whose name holds [query], credited-only artists too. */
    class Search(private val query: String) :
        AlbumArtistQuery(
            predicate = { albumArtist -> albumArtist.name?.contains(query, ignoreCase = true) ?: false }
        )

    class PlayCount(private val count: Int) :
        AlbumArtistQuery(
            predicate = { albumArtist -> albumArtist.playCount >= count },
            sortOrder = AlbumArtistSortOrder.PlayCount
        )
}
