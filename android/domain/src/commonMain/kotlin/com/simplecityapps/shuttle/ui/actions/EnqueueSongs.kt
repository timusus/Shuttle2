package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.playback.PlaybackOperations
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.Inject

/** Adds a selection's songs to the queue, after the current song ([Position.Next]) or at the end ([Position.End]). */
@Inject
class EnqueueSongs(
    private val playbackOperations: PlaybackOperations,
    private val resolveSongs: ResolveSongs,
    private val filterPlayableSongs: FilterPlayableSongs,
) {
    enum class Position { Next, End }

    /** The [songs] added, out of the [selected] songs the selection had; a full queue takes fewer. */
    data class Enqueued(val songs: List<Song>, val selected: Int)

    suspend operator fun invoke(selection: MediaSelection, position: Position): Enqueued {
        val songs = filterPlayableSongs(resolveSongs(selection))
        if (songs.isEmpty()) return Enqueued(songs, 0)
        val added = when (position) {
            Position.Next -> playbackOperations.playNext(songs)
            Position.End -> playbackOperations.addToQueue(songs)
        }
        return Enqueued(songs.take(added), songs.size)
    }
}
