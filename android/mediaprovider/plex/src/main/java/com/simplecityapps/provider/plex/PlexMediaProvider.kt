package com.simplecityapps.provider.plex

import com.simplecityapps.mediaprovider.FlowEvent
import com.simplecityapps.mediaprovider.MediaImporter
import com.simplecityapps.mediaprovider.MediaProvider
import com.simplecityapps.mediaprovider.MessageProgress
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.networking.userDescription
import com.simplecityapps.provider.plex.http.ItemsService
import com.simplecityapps.provider.plex.http.QueryResult
import com.simplecityapps.provider.plex.http.items
import com.simplecityapps.provider.plex.http.sections
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.model.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import timber.log.Timber

class PlexMediaProvider(
    private val authenticationManager: PlexAuthenticationManager,
    private val itemsService: ItemsService
) : MediaProvider {
    override val type: MediaProviderType
        get() = MediaProviderType.Plex

    override fun findSongs(): Flow<FlowEvent<List<Song>, MessageProgress>> {
        val address =
            authenticationManager.getAddress() ?: run {
                return flowOf(FlowEvent.Failure("Plex address unknown"))
            }

        return flow {
            (
                authenticationManager.getAuthenticatedCredentials() ?: authenticationManager.getLoginCredentials()
                    ?.let { loginCredentials -> authenticationManager.authenticate(address, loginCredentials).getOrNull() }
                )
                ?.let { credentials ->
                    when (val result = itemsService.sections(url = address, token = credentials.accessToken)) {
                        is NetworkResult.Success<QueryResult> -> {
                            // Plex music libraries have type "artist", whatever the user named them.
                            val sections = result.body.mediaContainer.directories.orEmpty().filter { it.type == "artist" }
                            if (sections.isEmpty()) {
                                Timber.e("Failed to find music section")
                                emit(FlowEvent.Failure("Failed to find Plex music library"))
                                return@let
                            }
                            val songs = mutableListOf<Song>()
                            var lastFailure: String? = null
                            var anySucceeded = false
                            for (section in sections) {
                                when (val queryResult = itemsService.items(url = address, token = credentials.accessToken, section = section.key)) {
                                    is NetworkResult.Success<QueryResult> -> {
                                        anySucceeded = true
                                        songs += queryResult.body.mediaContainer.metadata.orEmpty().mapNotNull { it.toSong() }
                                    }

                                    // One unreadable library shouldn't discard the others.
                                    is NetworkResult.Failure -> {
                                        Timber.e(queryResult.error, queryResult.error.userDescription())
                                        lastFailure = queryResult.error.userDescription()
                                    }
                                }
                            }
                            if (anySucceeded) {
                                emit(FlowEvent.Success(songs))
                            } else {
                                emit(FlowEvent.Failure(lastFailure ?: "Failed to import Plex music library"))
                            }
                        }

                        is NetworkResult.Failure -> {
                            Timber.e(result.error, result.error.userDescription())
                            emit(FlowEvent.Failure(result.error.userDescription()))
                        }
                    }
                } ?: run {
                emit(FlowEvent.Failure("Failed to authenticate"))
            }
        }
    }

    override fun findPlaylists(
        existingPlaylists: List<Playlist>,
        existingSongs: List<Song>
    ): Flow<FlowEvent<List<MediaImporter.PlaylistUpdateData>, MessageProgress>> = flowOf(FlowEvent.Success(emptyList()))
}
