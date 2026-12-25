package com.simplecityapps.playback.queue

import androidx.media3.common.MediaItem
import com.simplecityapps.shuttle.model.Song

/**
 * A queue built ready to set: the playlist items for [songs] and both the orders it could start in ([order]), so
 * setting it on the main thread only hands them to the player. The [entries] aren't recorded in [QueueEntries] until
 * [PlaylistEditor] sets the queue.
 *
 * [NewQueueOrder.position] is an index into [shuffleSongs] when they're given and shuffle is on when it's set, else
 * into [songs]. Without [shuffleSongs], a new shuffled order starts at the item at that position.
 *
 * [marks] are the items that stay added outside the play context once set, as a restored queue's do; any other item
 * of a set queue is the context.
 */
internal class PreparedQueue private constructor(
    val songs: List<Song>,
    val shuffleSongs: List<Song>?,
    val entries: List<QueueEntry>,
    val items: List<MediaItem>,
    val order: NewQueueOrder,
    val marks: List<Boolean>
) {
    companion object {
        /** Builds new entries for [songs]. It takes a while for a long queue, so it's best done off the main thread. */
        fun build(
            songs: List<Song>,
            shuffleSongs: List<Song>?,
            position: Int,
            marks: List<Boolean> = emptyList(),
            shuffleMarks: List<Boolean>? = null
        ): PreparedQueue = of(songs, NewItems.marked(songs, marks), shuffleSongs, position, marks, shuffleMarks)

        /** A queue of [new] items, built for [songs]. */
        fun of(
            songs: List<Song>,
            new: NewItems,
            shuffleSongs: List<Song>?,
            position: Int,
            marks: List<Boolean> = emptyList(),
            shuffleMarks: List<Boolean>? = null
        ): PreparedQueue {
            val order = NewQueueOrder.of(songs.matchKeys(marks), shuffleSongs?.matchKeys(shuffleMarks.orEmpty()), position)
            return PreparedQueue(songs, shuffleSongs, new.entries, new.items, order, List(songs.size) { marks.getOrNull(it) == true })
        }
    }
}
