package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType

/** Writes one queued S2 playlist edit to [type]'s server; playlists and songs are named as the import names them. */
interface ServerPlaylistWriter {
    val type: MediaProviderType

    /** The playlist's entries on the server as they are now, in order. */
    suspend fun entries(playlistId: String): PlaylistWriteResult<List<ServerPlaylistEntry>>

    /** Adds the songs at [songPaths] to the end of the playlist, in that order. */
    suspend fun add(
        playlistId: String,
        songPaths: List<String>
    ): PlaylistWriteResult<Unit>

    suspend fun remove(
        playlistId: String,
        entryIds: List<String>
    ): PlaylistWriteResult<Unit>

    /** Puts the playlist's entries, [current] as just read from [entries], into [target]'s order. */
    suspend fun reorder(
        playlistId: String,
        current: List<ServerPlaylistEntry>,
        target: List<ServerPlaylistEntry>
    ): PlaylistWriteResult<Unit>

    suspend fun rename(
        playlistId: String,
        name: String
    ): PlaylistWriteResult<Unit>

    suspend fun delete(playlistId: String): PlaylistWriteResult<Unit>
}

/**
 * [ServerPlaylistWriter.reorder] for a server that moves one entry per request: [move]s each entry that's out of place,
 * front to back, to its index, which puts it straight after the entry `after` (null: first). Stops at the first failure.
 */
suspend fun reorderByMoving(
    current: List<ServerPlaylistEntry>,
    target: List<ServerPlaylistEntry>,
    move: suspend (entryId: String, index: Int, after: String?) -> PlaylistWriteResult<Unit>
): PlaylistWriteResult<Unit> {
    val order = current.toMutableList()
    target.forEachIndexed { index, entry ->
        if (order[index] != entry) {
            val moved = move(entry.entryId, index, target.getOrNull(index - 1)?.entryId)
            if (moved !is PlaylistWriteResult.Success) {
                return moved
            }
            order.remove(entry)
            order.add(index, entry)
        }
    }
    return PlaylistWriteResult.Success(Unit)
}

/** One entry of a server's playlist: the server's own id for it, which a removal or a reorder names, and its song's path. */
data class ServerPlaylistEntry(
    val entryId: String,
    val songPath: String
)

/** How a request to a server's playlist went. */
sealed interface PlaylistWriteResult<out T> {
    data class Success<T>(val value: T) : PlaylistWriteResult<T>

    /** Not done now (no connection, a server error, signed out): the edit is sent again later. */
    data object Failed : PlaylistWriteResult<Nothing>

    /** The server has no such playlist any more: no edit to it can be sent. */
    data object PlaylistGone : PlaylistWriteResult<Nothing>

    /** The server refused the request (any other client error, such as a playlist the user can't edit): sending it again won't change that. */
    data object Refused : PlaylistWriteResult<Nothing>
}

/** [block] of this result's value, or how it failed. */
inline fun <T, R> PlaylistWriteResult<T>.then(block: (T) -> PlaylistWriteResult<R>): PlaylistWriteResult<R> = when (this) {
    is PlaylistWriteResult.Success -> block(value)
    PlaylistWriteResult.Failed -> PlaylistWriteResult.Failed
    PlaylistWriteResult.PlaylistGone -> PlaylistWriteResult.PlaylistGone
    PlaylistWriteResult.Refused -> PlaylistWriteResult.Refused
}
