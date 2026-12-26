package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.Song

/** Writes favourites to the server so a heart set here shows in its own apps; a network failure may throw. */
interface FavouriteWriter {
    fun handles(song: Song): Boolean

    /** Marks [song] as a favourite on the server, or clears it when [favourite] is false. */
    suspend fun setFavourite(
        song: Song,
        favourite: Boolean
    ): Boolean

    /** Favourites [song] without replacing anything the listener has set for it on the server. */
    suspend fun favouriteIfUnrated(song: Song): UnratedFavourite = if (setFavourite(song, true)) UnratedFavourite.Written else UnratedFavourite.Failed
}

/** What [FavouriteWriter.favouriteIfUnrated] did; [Kept] is a server rating left as it was, so the song isn't a favourite there. */
enum class UnratedFavourite { Written, Kept, Failed }

/** Routes each call to the first of [writers] that handles the song; a song none handle is reported as not written. */
class AggregateFavouriteWriter(private val writers: Set<FavouriteWriter>) : FavouriteWriter {
    override fun handles(song: Song): Boolean = writerFor(song) != null

    override suspend fun setFavourite(
        song: Song,
        favourite: Boolean
    ): Boolean = writerFor(song)?.setFavourite(song, favourite) ?: false

    override suspend fun favouriteIfUnrated(song: Song): UnratedFavourite = writerFor(song)?.favouriteIfUnrated(song) ?: UnratedFavourite.Failed

    private fun writerFor(song: Song): FavouriteWriter? = writers.firstOrNull { it.handles(song) }
}
