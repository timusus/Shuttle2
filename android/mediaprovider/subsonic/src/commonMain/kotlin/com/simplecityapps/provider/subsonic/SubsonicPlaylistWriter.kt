package com.simplecityapps.provider.subsonic

import com.simplecityapps.mediaprovider.PlaylistWriteResult
import com.simplecityapps.mediaprovider.ServerPlaylistEntry
import com.simplecityapps.mediaprovider.ServerPlaylistWriter
import com.simplecityapps.mediaprovider.server.toPlaylistWriteResult
import com.simplecityapps.mediaprovider.then
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.provider.subsonic.http.PlaylistDto
import com.simplecityapps.provider.subsonic.http.SubsonicError
import com.simplecityapps.provider.subsonic.http.SubsonicService
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject

/**
 * Writes S2's playlist edits back to a Subsonic server. Its entries have no ids, so an entry id is its index and song id,
 * checked against a fresh read before a removal or reorder. Each edit is read back, as some servers (gonic) answer "ok" to
 * an edit the user isn't allowed to make and do nothing.
 *
 * The playlist is never written back whole: a server can leave songs out of `getPlaylist`, which would delete them.
 */
@Inject
class SubsonicPlaylistWriter(
    private val authenticationManager: SubsonicAuthenticationManager,
    private val service: SubsonicService
) : ServerPlaylistWriter {
    override val type = MediaProviderType.Subsonic

    override suspend fun entries(playlistId: String): PlaylistWriteResult<List<ServerPlaylistEntry>> = read(playlistId).then { playlist -> PlaylistWriteResult.Success(playlist.serverEntries()) }

    override suspend fun add(
        playlistId: String,
        songPaths: List<String>
    ): PlaylistWriteResult<Unit> {
        val songIds = songPaths.map(::subsonicSongId)
        if (songIds.isEmpty()) {
            return PlaylistWriteResult.Success(Unit)
        }
        return read(playlistId).then { before -> update(playlistId, before, songIdsToAdd = songIds) }
    }

    override suspend fun remove(
        playlistId: String,
        entryIds: List<String>
    ): PlaylistWriteResult<Unit> = readIndexed(playlistId).then { before ->
        val indexes = entryIds.map { entryId -> entryId.substringBefore(':').toInt() }
        val current = before.serverEntries()
        if (indexes.zip(entryIds).any { (index, entryId) -> current.getOrNull(index)?.entryId != entryId }) {
            PlaylistWriteResult.Failed
        } else {
            update(playlistId, before, songIndexesToRemove = indexes)
        }
    }

    /** The server can only append, so every entry from the first one out of place is removed and added back. */
    override suspend fun reorder(
        playlistId: String,
        current: List<ServerPlaylistEntry>,
        target: List<ServerPlaylistEntry>
    ): PlaylistWriteResult<Unit> {
        val first = current.indices.firstOrNull { index -> current[index].songPath != target[index].songPath }
            ?: return PlaylistWriteResult.Success(Unit)
        return readIndexed(playlistId).then { before ->
            if (before.serverEntries() != current) {
                PlaylistWriteResult.Failed
            } else {
                update(
                    playlistId,
                    before,
                    songIdsToAdd = target.drop(first).map { entry -> subsonicSongId(entry.songPath) },
                    songIndexesToRemove = (first until current.size).toList()
                )
            }
        }
    }

    override suspend fun rename(
        playlistId: String,
        name: String
    ): PlaylistWriteResult<Unit> = read(playlistId).then { before ->
        update(playlistId, before, name = name) { after -> after.name == name || after.name != before.name }
    }

    override suspend fun delete(playlistId: String): PlaylistWriteResult<Unit> = authenticationManager.request { address, auth -> service.deletePlaylist(address, auth, playlistId) }
        .toWriteResult { }
        .then { if (read(playlistId) is PlaylistWriteResult.Success) PlaylistWriteResult.Refused else PlaylistWriteResult.Success(Unit) }

    /** Sends one `updatePlaylist`, then reads the playlist back: refused if it doesn't show the edit [applied] to [before]. */
    private suspend fun update(
        playlistId: String,
        before: PlaylistDto,
        name: String? = null,
        songIdsToAdd: List<String> = emptyList(),
        songIndexesToRemove: List<Int> = emptyList(),
        applied: (after: PlaylistDto) -> Boolean = { after -> after.songCount != before.songCount || after.entry.map { it.id } != before.entry.map { it.id } }
    ): PlaylistWriteResult<Unit> {
        val formPost = authenticationManager.serverInfo?.supports(FORM_POST_EXTENSION) == true
        val sent = authenticationManager.request { address, auth ->
            service.updatePlaylist(address, auth, playlistId, name, songIdsToAdd, songIndexesToRemove, formPost)
        }.toWriteResult { }
        // The playlist was just read, so what's gone is a song to add (gonic's code 70)
        if (sent == PlaylistWriteResult.PlaylistGone) {
            return PlaylistWriteResult.Refused
        }
        return sent.then {
            val after = read(playlistId)
            // The server took the edit, so a failed read mustn't send it again
            if (after is PlaylistWriteResult.Success && !applied(after.value)) PlaylistWriteResult.Refused else PlaylistWriteResult.Success(Unit)
        }
    }

    private suspend fun read(playlistId: String): PlaylistWriteResult<PlaylistDto> = authenticationManager.request { address, auth -> service.playlist(address, auth, playlistId) }
        .toWriteResult { playlist -> playlist }

    /**
     * [read], for an edit by index: refused unless every entry the server indexes was returned. gonic leaves those it can't
     * find out of `getPlaylist` and its `songCount`, so the count to compare is the one `getPlaylists` gives.
     */
    private suspend fun readIndexed(playlistId: String): PlaylistWriteResult<PlaylistDto> = read(playlistId).then { playlist ->
        authenticationManager.request { address, auth -> service.playlists(address, auth) }
            .toWriteResult { playlists -> playlists.firstOrNull { it.id == playlistId } }
            .then { listed ->
                val complete = when {
                    listed == null -> false
                    listed.songCount != null -> listed.songCount == playlist.entry.size
                    else -> (playlist.songCount ?: 0) <= playlist.entry.size
                }
                if (complete) PlaylistWriteResult.Success(playlist) else PlaylistWriteResult.Refused
            }
    }

    private fun <S : Any, T> NetworkResult<S>.toWriteResult(transform: (S) -> T): PlaylistWriteResult<T> {
        val error = (this as? NetworkResult.Failure)?.error
        return if (error is SubsonicError && error.code in RETRYABLE_CODES) PlaylistWriteResult.Failed else toPlaylistWriteResult(transform)
    }

    private fun PlaylistDto.serverEntries(): List<ServerPlaylistEntry> = entry.mapIndexed { index, song -> ServerPlaylistEntry("$index:${song.id}", songPath(song.id)) }

    private companion object {
        const val FORM_POST_EXTENSION = "formPost"

        /** The generic error (and ours for a missing payload), and those an upgrade or signing in again can put right. */
        val RETRYABLE_CODES = setOf(0, 20, 30, 41, 42, 43, 44)
    }
}
