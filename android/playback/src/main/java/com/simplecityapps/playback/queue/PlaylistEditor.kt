package com.simplecityapps.playback.queue

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.simplecityapps.mediaprovider.repository.songs.LoadedSongs
import com.simplecityapps.playback.chromecast.isRemote
import com.simplecityapps.playback.engine.S2ShuffleOrder
import com.simplecityapps.playback.engine.SongUriResolver
import com.simplecityapps.playback.settings.PlaybackSettings
import com.simplecityapps.shuttle.model.Song
import timber.log.Timber

/**
 * Makes each change to the queue on [player]: its playlist, the playlist's [S2ShuffleOrder], the shuffle and repeat
 * modes and the current item. A change made of several player calls runs in a [QueueStatePublisher.batch], so it
 * publishes once. Every new item is handed to [songUriResolver] before the player gets it. Main thread only.
 */
internal class PlaylistEditor(
    private val player: ExoPlayer,
    /** The player the app plays through: [player] itself, or a Cast player around it. */
    private val activePlayer: Player,
    private val playbackSettings: PlaybackSettings,
    private val songUriResolver: SongUriResolver,
    private val publisher: QueueStatePublisher
) {
    /**
     * Where a change to the queue goes. While playing locally, through [activePlayer], so what it reports is current as
     * soon as the change returns (a Cast player learns of changes made to [player] directly only later). While
     * casting, to [player], whose changes are sent on to the receiver. A shuffle order only [player] takes.
     */
    private val writer: Player
        get() = if (activePlayer.isRemote) player else activePlayer

    /**
     * Replaces the playlist with [queue]'s items, unless it already holds those songs, and moves to its position. When
     * it already holds them, it keeps its items and takes the queue's songs' data. Sets the shuffle mode to
     * [shuffleMode] if given, else keeps the player's, which says which order the position is in.
     */
    fun setQueue(
        queue: PreparedQueue,
        shuffleMode: ShuffleMode? = null
    ): Boolean {
        val songs = queue.songs
        val currentMode = player.shuffleModeEnabled.toShuffleMode()
        val index = queue.order.startIndex(shuffleEnabled = (shuffleMode ?: currentMode) == ShuffleMode.On)
        if (index == null) {
            Timber.e("Invalid queue position: ${queue.order.position} (songs.size: ${songs.size}, shuffleSongs.size: ${queue.shuffleSongs?.size})")
            return false
        }

        publisher.batch {
            val newMode = NewQueueOrder.shuffleModeAfter(
                requested = shuffleMode,
                current = currentMode,
                hasSavedShuffle = queue.shuffleSongs != null,
                retainShuffle = playbackSettings.retainShuffleOnNewQueue.value
            )
            if (newMode != currentMode) {
                writer.shuffleModeEnabled = newMode == ShuffleMode.On
            }

            val sameSongs = player.mediaItemCount == songs.size &&
                songs.indices.all { index -> songs[index].id == player.getMediaItemAt(index).queueEntry.song.id }

            if (sameSongs) {
                replaceChanged(songs, clearMarks = true)
                if (index != player.currentMediaItemIndex) {
                    writer.seekTo(index, 0)
                }
            } else {
                // Songs added to an empty queue arrive marked; a queue that is set is the context, but for a restored one's marks.
                val items = queue.items.mapIndexed { i, item -> if (queue.marks[i]) item else item.withoutMark() }
                record(queue.entries.mapIndexed { i, entry -> entry.copy(addedOutsideContext = queue.marks[i]) })
                writer.setMediaItems(items, index, 0)
            }
            player.setShuffleOrder(S2ShuffleOrder(queue.order.shuffleOrder))
        }

        return player.mediaItemCount != 0
    }

    /** Moves to the item with [uid], if the queue holds it. */
    fun setCurrent(uid: Long) {
        val index = player.queueEntries().indexOfFirst { it.uid == uid }
        if (index != -1 && index != player.currentMediaItemIndex) {
            writer.seekTo(index, 0)
        }
    }

    /** Moves to the start of the item at playlist [index]. */
    fun seekTo(index: Int) {
        writer.seekTo(index, 0)
    }

    /**
     * Adds [new] items, built for [songs], to the end of the queue: the end of the unshuffled order, and the end of the
     * shuffled order. Added to an empty queue, they're set as a new queue, as [setQueue] sets it, and this returns true.
     */
    fun add(
        songs: List<Song>,
        new: NewItems
    ): Boolean {
        if (player.mediaItemCount == 0) return setQueue(PreparedQueue.of(songs, new, null, 0))
        record(new.entries)
        writer.addMediaItems(new.items)
        return false
    }

    /**
     * Adds [new] items, built for [songs], after the current item, in both the unshuffled and the shuffled order. Added to
     * an empty queue, they're set as a new queue, as [setQueue] sets it, and this returns true. Drops what it takes
     * to keep the queue to [maxSize], which [new] must leave room in for the current item.
     */
    fun addNext(
        songs: List<Song>,
        new: NewItems,
        maxSize: Int
    ): Boolean {
        if (player.mediaItemCount == 0) return setQueue(PreparedQueue.of(songs, new, null, 0))
        publisher.batch {
            drop(player.mediaItemCount + new.items.size - maxSize)
            record(new.entries)
            val current = player.currentMediaItemIndex
            val shuffled = ShuffleOrder(player.shuffledIndices())
            writer.addMediaItems(current + 1, new.items)
            // The shuffled order places the new items right after the current one too.
            player.setShuffleOrder(S2ShuffleOrder(shuffled.insertedNext(current, new.items.size)))
        }
        return false
    }

    /**
     * Removes [count] items, never the current one: the last as the shuffle mode presents the queue, then, if too few
     * follow the current item, the first.
     */
    private fun drop(count: Int) {
        if (count <= 0) return
        val current = player.currentMediaItemIndex
        val size = player.mediaItemCount
        val shuffled = player.shuffledIndices()
        val presented = if (player.shuffleModeEnabled) shuffled else List(size) { it }
        val last = presented.drop(presented.indexOf(current) + 1).takeLast(count)
        val dropped = (last + presented.take(count - last.size)).toSet()
        val newIndexOf = (0 until size).filterNot { it in dropped }.withIndex().associate { (new, old) -> old to new }
        // Shuffled, the dropped items are scattered, and each player call rebuilds the whole timeline: so one call on
        // each side of the current item, putting back what stays. After first, so the indices before it still hold.
        listOf(current + 1 until size, 0 until current).forEach { side ->
            val gone = side.filter { it in dropped }
            if (gone.isNotEmpty()) {
                val span = gone.first()..gone.last()
                writer.replaceMediaItems(span.first, span.last + 1, span.filterNot { it in dropped }.map(player::getMediaItemAt))
            }
        }
        player.setShuffleOrder(S2ShuffleOrder(ShuffleOrder(shuffled.mapNotNull(newIndexOf::get))))
    }

    /** Makes [entries] resolvable and their streams fresh, before their items join the playlist. */
    private fun record(entries: List<QueueEntry>) {
        QueueEntries.put(entries)
        songUriResolver.queued(entries)
    }

    /** Gives each item whose song id matches one of [songsById] that song's data, keeping its uid and place. */
    fun updateSongs(songsById: Map<Long, Song>) {
        publisher.batch {
            replaceChanged(player.queueEntries().map { entry -> songsById[entry.song.id] ?: entry.song })
        }
    }

    /**
     * Swaps each entry's song for [library]'s instance with the same data, leaving the items alone: nothing plays or
     * publishes differently. The published queue lets go of the old instances at its next change.
     */
    fun shareSongs(library: LoadedSongs) {
        QueueEntries.put(
            player.queueEntries().mapNotNull { entry ->
                library.shared(entry.song).takeIf { shared -> shared !== entry.song }?.let { shared -> entry.copy(song = shared) }
            }
        )
    }

    /** Gives the item with [uid] [song]'s data, keeping its uid and place. */
    fun replaceSong(
        uid: Long,
        song: Song
    ) {
        publisher.batch {
            replaceChanged(player.queueEntries().map { entry -> if (entry.uid == uid) song else entry.song })
        }
    }

    /**
     * Gives each playlist item the song at its index in [songs], where that differs, keeping its uid and its place in
     * both orders. [clearMarks] also replaces the items marked as outside the play context, with unmarked ones.
     */
    private fun replaceChanged(
        songs: List<Song>,
        clearMarks: Boolean = false
    ) {
        val shuffled = player.shuffledIndices()
        val newEntries = player.queueEntries().zip(songs).withIndex().mapNotNull { (index, pair) ->
            val (entry, song) = pair
            val unmark = clearMarks && entry.addedOutsideContext
            if (song == entry.song && !unmark) null else index to QueueEntry(entry.uid, song, addedOutsideContext = entry.addedOutsideContext && !unmark)
        }
        // Recording a replacement overwrites its predecessor, so the old song is released with it.
        record(newEntries.map { it.second })
        // Replacing an item builds another timeline of the whole queue, so one that would be the same is left alone: the
        // caller's batch publishes its entry's new song.
        val changed = newEntries.mapNotNull { (index, entry) ->
            val old = player.getMediaItemAt(index)
            val new = entry.toUnregisteredMediaItem()
            if (new.isSameItemAs(old)) null else Triple(index, old, new)
        }
        // The player updates a range in place only if every source in it accepts its new item, so items whose stream
        // changed go in ranges of their own.
        val (inPlace, restreamed) = changed.partition { (_, old, new) -> new.sameStreamAs(old) }
        replaceSpan(inPlace.associate { (index, _, new) -> index to new })
        replaceRestreamed(restreamed.associate { (index, _, new) -> index to new })
        // An item whose file changed is replaced by removing and adding, which moves it in the shuffled order, so the
        // order is put back.
        if (player.shuffledIndices() != shuffled) {
            player.setShuffleOrder(S2ShuffleOrder(ShuffleOrder(shuffled)))
        }
    }

    /** Puts [replacements], by playlist index in ascending order, in one call that keeps the items between them. */
    private fun replaceSpan(replacements: Map<Int, MediaItem>) {
        if (replacements.isEmpty()) return
        val from = replacements.keys.first()
        val to = replacements.keys.last() + 1
        val items = (from until to).map { index -> replacements[index] ?: player.getMediaItemAt(index) }
        writer.replaceMediaItems(from, to, items)
    }

    /**
     * Puts [replacements], new streams by playlist index, in as few calls as possible: each call rebuilds the timeline
     * of the whole queue. No range holds the current item, or an unchanged next one, whose buffered audio would be lost.
     */
    private fun replaceRestreamed(replacements: Map<Int, MediaItem>) {
        val current = player.currentMediaItemIndex
        val next = player.nextMediaItemIndex
        replacements[current]?.let(::replaceCurrent)
        val cuts = setOfNotNull(current, next.takeIf { it !in replacements })
        replacements.filterKeys { it !in cuts }
            .entries
            .groupBy { (index, _) -> cuts.count { it < index } }
            .values
            .forEach { span -> replaceSpan(span.associate { it.key to it.value }) }
    }

    /**
     * Replaces the current item with [item], a new stream of the same entry, without the player ever leaving the entry:
     * removing the current item first would move on to another song, or end playback, which pauses. Both items are in
     * the playlist until this returns.
     */
    private fun replaceCurrent(item: MediaItem) {
        val index = player.currentMediaItemIndex
        val positionMs = player.currentPosition
        // A seek would start a played out player loading again, so there the removal moves it on to the new item.
        val ended = player.playbackState == Player.STATE_ENDED
        val order = ShuffleOrder(player.shuffledIndices())
        writer.addMediaItem(index + 1, item)
        if (ended) {
            player.setShuffleOrder(S2ShuffleOrder(order.insertedNext(index, 1)))
        } else {
            writer.seekTo(index + 1, positionMs)
        }
        writer.removeMediaItem(index)
    }

    /** Moves an item within the queue as the shuffle mode presents it, leaving the other order as it is. */
    fun move(
        from: Int,
        to: Int
    ) {
        if (player.shuffleModeEnabled) {
            val order = ShuffleOrder(player.shuffledIndices()).movedInOrder(from, to) ?: return
            player.setShuffleOrder(S2ShuffleOrder(order))
        } else {
            writer.moveMediaItem(from, to)
        }
    }

    /** Removes the items with [uids]. */
    fun remove(uids: Set<Long>) {
        publisher.batch {
            // Each player change rebuilds the timeline, so a run of items goes in one call, the last run first.
            val indices = player.queueEntries().withIndex().filter { it.value.uid in uids }.map { it.index }
            val runs = mutableListOf<IntRange>()
            indices.forEach { index ->
                val last = runs.lastOrNull()
                if (last != null && last.last + 1 == index) runs[runs.lastIndex] = last.first..index else runs += index..index
            }
            runs.asReversed().forEach { range -> writer.removeMediaItems(range.first, range.last + 1) }
        }
    }

    fun clear() {
        writer.clearMediaItems()
    }

    /**
     * Sets the shuffle mode. [reshuffle] generates a new shuffled order, starting at the current item, when turning
     * shuffle on.
     */
    fun setShuffleMode(
        shuffleMode: ShuffleMode,
        reshuffle: Boolean
    ) {
        if (player.shuffleModeEnabled.toShuffleMode() == shuffleMode) return
        publisher.batch {
            if (shuffleMode == ShuffleMode.On && reshuffle) {
                val current = player.currentMediaItemIndex.takeIf { player.mediaItemCount > 0 }
                player.setShuffleOrder(S2ShuffleOrder(ShuffleOrder.shuffled(player.mediaItemCount, firstIndex = current)))
            }
            writer.shuffleModeEnabled = shuffleMode == ShuffleMode.On
        }
    }

    fun setRepeatMode(repeatMode: RepeatMode) {
        writer.repeatMode = repeatMode.toPlayerRepeatMode()
    }
}
