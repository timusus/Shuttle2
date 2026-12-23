package com.simplecityapps.mediaprovider.server.mediabrowser

import com.simplecityapps.mediaprovider.RemoteArtworkProvider
import com.simplecityapps.mediaprovider.StreamRefusedException
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.mediaprovider.server.checkSession
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import com.simplecityapps.shuttle.model.Song
import io.ktor.http.parseUrl
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Artwork urls on the signed-in server; the album's image, else the song's own; null when the server doesn't know the song's album, or when signed out. */
open class MediaBrowserRemoteArtworkProvider(
    private val authenticationManager: MediaBrowserAuthenticationManager,
    private val itemsService: ItemsService,
    private val timeSource: TimeSource = TimeSource.Monotonic
) : RemoteArtworkProvider {
    private val scheme = authenticationManager.server.songPathPrefix.substringBefore("://")

    override fun handles(scheme: String?): Boolean = scheme == this.scheme

    override suspend fun getAlbumArtworkUrl(song: Song): String? {
        val address = authenticationManager.getAddress() ?: return null
        val credentials = authenticationManager.getAuthenticatedCredentials() ?: return null

        val sibling = song.artworkItemId
        if (sibling != null) {
            // Emby sends no album image tag, so a stored version can't say whether the album has an image
            val albumId = song.serverAlbumId
            return primaryImageUrl(address, if (albumId != null && albumHasImage(address, credentials, albumId) == true) albumId else sibling)
        }

        val itemId = parseUrl(song.path)?.segments?.lastOrNull() ?: return null
        val item = item(address, credentials, itemId) ?: return null
        val albumId = item.albumId
        val hasOwnImage = item.imageTags.containsKey("Primary")
        if (albumId == null) return if (hasOwnImage) primaryImageUrl(address, item.id) else null
        // An album with no image of its own 404s, while its songs may carry one each
        if (item.albumPrimaryImageTag != null || !hasOwnImage || albumHasImage(address, credentials, albumId) == true) return primaryImageUrl(address, albumId)
        return primaryImageUrl(address, item.id)
    }

    // The token is part of the key so that signing in again asks again about what was refused
    private data class ItemKey(val address: String, val credentials: AuthenticatedCredentials, val itemId: String)

    private val items = mutableMapOf<ItemKey, CompletableDeferred<Item?>>()

    // A refusal can be a server or proxy turning everything away for a while, so it's only remembered for a time
    private val refusals = mutableMapOf<ItemKey, TimeMark>()

    private val itemsLock = Mutex()

    /** Whether the album has an image: null when the lookup failed, so callers use an image known to exist. */
    private suspend fun albumHasImage(
        address: String,
        credentials: AuthenticatedCredentials,
        albumId: String
    ): Boolean? = item(address, credentials, albumId)?.let { it.albumPrimaryImageTag != null || it.imageTags.containsKey("Primary") }

    /** The server's item, asked for once however many callers want it: null when the lookup failed. */
    private suspend fun item(
        address: String,
        credentials: AuthenticatedCredentials,
        itemId: String
    ): Item? {
        val key = ItemKey(address, credentials, itemId)
        var owned = false
        val lookup =
            itemsLock.withLock {
                refusals[key]?.let { if (it.elapsedNow() < REFUSAL_MEMORY) return null }
                items[key] ?: CompletableDeferred<Item?>().also {
                    if (items.size >= MAX_CACHED_ITEMS) items.clear()
                    items[key] = it
                    owned = true
                }
            }
        if (!owned) return lookup.await()

        var item: Item? = null
        var refused = false
        try {
            val result = authenticationManager.checkSession(credentials, itemsService.item(address, credentials.accessToken, credentials.userId, itemId))
            if (result is NetworkResult.Success) item = result.body
            refused = result is NetworkResult.Failure && (result.error as? RemoteServiceHttpError)?.let { StreamRefusedException.isRefusal(it.httpStatusCode.value) } == true
        } finally {
            // Answers are remembered; a failure or a cancellation is retried by the next caller, a refusal after a while
            withContext(NonCancellable) {
                if (item == null) {
                    itemsLock.withLock {
                        if (items[key] === lookup) items.remove(key)
                        if (refused) {
                            if (refusals.size >= MAX_CACHED_ITEMS) refusals.clear()
                            refusals[key] = timeSource.markNow()
                        }
                    }
                }
                lookup.complete(item)
            }
        }
        return item
    }

    private companion object {
        const val MAX_CACHED_ITEMS = 2000
        val REFUSAL_MEMORY = 5.minutes
    }

    /** The artist item's own primary image: the song's item needn't be asked, the artist's id being known already. */
    override suspend fun getArtistArtworkUrl(
        song: Song,
        serverArtistId: String
    ): String? {
        val address = authenticationManager.getAddress() ?: return null
        if (authenticationManager.getAuthenticatedCredentials() == null) return null
        return primaryImageUrl(address, serverArtistId)
    }

    private fun primaryImageUrl(
        address: String,
        itemId: String
    ): String = "$address/Items/$itemId/Images/Primary?maxWidth=1000&maxHeight=1000"
}
