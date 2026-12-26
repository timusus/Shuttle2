package com.simplecityapps.provider.plex

import com.simplecityapps.mediaprovider.FavouriteWriter
import com.simplecityapps.mediaprovider.UnratedFavourite
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.provider.plex.http.FavouriteService
import com.simplecityapps.provider.plex.http.UserRatingResult
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.Inject

/**
 * Plex has no favourite flag on a track, only a 0 to 10 rating, so a favourite is a rating of 10 (a full five stars in
 * Plex's own apps) through `/:/rate`.
 *
 * Hearting a track replaces any other rating the user gave it (a 6, say) with 10: that is the price of mapping a
 * favourite onto a rating, and the owner's decision. [favouriteIfUnrated] is for hearts the listener didn't just tap.
 *
 * Unfavouriting clears the rating only if it is still 10: a track the user has since rated 6 elsewhere isn't a favourite
 * any more in the sense we wrote, and wiping their rating would destroy something we didn't put there. A track that
 * isn't rated at all needs nothing sent.
 */
class PlexFavouriteWriter
@Inject
constructor(
    private val authenticationManager: PlexAuthenticationManager,
    private val favouriteService: FavouriteService
) : FavouriteWriter {
    override fun handles(song: Song): Boolean = song.mediaProvider == MediaProviderType.Plex

    override suspend fun setFavourite(
        song: Song,
        favourite: Boolean
    ): Boolean {
        val track = track(song) ?: return false

        if (!favourite) {
            val current = read(track) ?: return false
            if (current.userRating != FAVOURITE_RATING.toDouble()) return true
        }

        return rate(track, if (favourite) FAVOURITE_RATING else CLEAR_RATING)
    }

    override suspend fun favouriteIfUnrated(song: Song): UnratedFavourite {
        val track = track(song) ?: return UnratedFavourite.Failed
        // A reply without the track says nothing about its rating, so it can't be written over
        val current = read(track)?.takeIf { it.mediaContainer.metadata.isNotEmpty() } ?: return UnratedFavourite.Failed
        return when (current.userRating) {
            null -> if (rate(track, FAVOURITE_RATING)) UnratedFavourite.Written else UnratedFavourite.Failed
            FAVOURITE_RATING.toDouble() -> UnratedFavourite.Written
            else -> UnratedFavourite.Kept
        }
    }

    private class Track(
        val address: String,
        val credentials: AuthenticatedCredentials,
        val ratingKey: String
    )

    private fun track(song: Song): Track? {
        val address = authenticationManager.getAddress() ?: return null
        val credentials = authenticationManager.getAuthenticatedCredentials() ?: return null
        val ratingKey = plexRatingKey(song.path) ?: return null
        return Track(address, credentials, ratingKey)
    }

    private suspend fun read(track: Track): UserRatingResult? {
        val current = favouriteService.userRating("${track.address}$METADATA_PATH${track.ratingKey}", track.credentials.accessToken)
        return (authenticationManager.checkSession(track.credentials, current) as? NetworkResult.Success)?.body
    }

    private suspend fun rate(
        track: Track,
        rating: Int
    ): Boolean {
        val result = favouriteService.rate(
            url = "${track.address}/:/rate",
            token = track.credentials.accessToken,
            ratingKey = track.ratingKey,
            identifier = LIBRARY_IDENTIFIER,
            rating = rating
        )
        return authenticationManager.checkSession(track.credentials, result) is NetworkResult.Success
    }

    private companion object {
        const val FAVOURITE_RATING = 10

        // What python-plexapi sends to remove a rating; not documented by Plex.
        const val CLEAR_RATING = -1
    }
}
