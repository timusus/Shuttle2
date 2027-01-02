package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.playback.PlaybackOperations
import com.simplecityapps.playback.PlaybackStateSource
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.Inject

/**
 * Plays one copy of a merged song now, keeping the rest of the queue. The queued item is the chosen copy carrying the
 * song's copies with it first, so a later fallback still sees the others. When the song is already the current item,
 * the chosen copy takes its place rather than queueing a duplicate.
 */
@Inject
class PlayFromCopy(
    private val queueOperations: QueueOperations,
    private val playbackOperations: PlaybackOperations,
    private val playbackStateSource: PlaybackStateSource,
    private val playSongs: PlaySongs,
) {
    suspend operator fun invoke(song: Song, copy: Song): PlaySongs.Result {
        val chosen = copy.copy(copies = listOf(copy) + song.allCopies.filter { it.id != copy.id })
        val before = queueOperations.queueStateFlow.value
        if (before.items.isEmpty()) return playSongs(listOf(chosen))

        // A queue with no current item is kept: the copy goes on its end.
        val current = before.currentItem
        val replaced = current?.takeIf { it.song.id in song.allCopies.map { it.id } }
        // Read before the queue changes. The queued song's place is the one it was queued with, so a book carries on from the player's.
        // The player is at 0 in a copy that was refused or is still loading, which says nothing about the book's place.
        val carried = replaced?.takeIf { song.keepsPlace }?.let { item ->
            playbackStateSource.getProgress()?.takeIf { it > 0 }?.let { if (item.song.isFinishedAt(it)) 0 else it }
        }
        suspend fun queueChosen() = if (current == null) playbackOperations.addToQueue(listOf(chosen)) else playbackOperations.playNext(listOf(chosen))
        if (queueChosen() == 0) {
            // A full queue makes room by losing its last item, never the current one.
            queueOperations.queueStateFlow.value.items.lastOrNull { it.uid != current?.uid }?.let(playbackOperations::removeQueueItem)
            queueChosen()
        }

        // Found by identity: "next" is not the inserted item's slot while shuffled.
        val known = before.items.map { it.uid }.toSet()
        val position = queueOperations.queueStateFlow.value.items.indexOfFirst { it.uid !in known }
        if (position < 0) return PlaySongs.Result.Failure(null)

        // Moved and then loaded, as a skip starts at 0 and would lose a book's place.
        queueOperations.skipTo(position)
        replaced?.let(playbackOperations::removeQueueItem)
        return playbackOperations.loadAndPlay(seekPosition = carried)
    }
}
