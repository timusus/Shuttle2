package com.simplecityapps.fakes

import com.simplecityapps.playback.queue.QueueAddition
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import kotlinx.coroutines.flow.MutableStateFlow

class FakeQueueOperations : QueueOperations {
    override val queueStateFlow = MutableStateFlow(QueueState.Empty)
    override val shuffleModeFlow = MutableStateFlow(ShuffleMode.Off)
    override val repeatModeFlow = MutableStateFlow(RepeatMode.Off)

    override var hasRestoredQueue: Boolean = false

    override var playContext: PlayContext = PlayContext.None

    var setQueueResult: Boolean = true

    var lastSetQueue: List<Song>? = null
        private set
    var lastSetQueuePosition: Int? = null
        private set
    var lastSetShuffleQueue: List<Song>? = null
        private set

    var nextItem: QueueItem? = null

    override suspend fun setQueue(songs: List<Song>, shuffleSongs: List<Song>?, position: Int, context: PlayContext): Boolean {
        playContext = context
        lastSetQueue = songs
        lastSetShuffleQueue = shuffleSongs
        lastSetQueuePosition = position
        return setQueueResult
    }

    override fun getQueue(): List<QueueItem> = queueStateFlow.value.items
    override fun getQueue(shuffleMode: ShuffleMode): List<QueueItem> = queueStateFlow.value.items
    override fun getCurrentItem(): QueueItem? = queueStateFlow.value.currentItem
    override fun getCurrentPosition(): Int? = queueStateFlow.value.currentPosition
    override fun getSize(): Int = queueStateFlow.value.items.size
    override fun setCurrentItem(currentItem: QueueItem) {}
    override fun getNext(ignoreRepeat: Boolean): QueueItem? = nextItem
    override fun getPrevious(): QueueItem? = null
    override fun skipToNext(ignoreRepeat: Boolean): Boolean = false
    override fun skipToPrevious() {}
    override fun skipTo(position: Int) {
        val state = queueStateFlow.value
        if (position !in state.items.indices) return
        val items = state.items.mapIndexed { index, item -> QueueItem(item.uid, item.song, index == position, item.addedOutsideContext) }
        queueStateFlow.value = state.copy(items = items, currentItem = items[position], currentPosition = position)
    }
    override suspend fun addToQueue(songs: List<Song>, addedOutsideContext: Boolean) = QueueAddition(songs.size)
    override suspend fun addToNext(songs: List<Song>) = QueueAddition(songs.size)
    override fun updateSongs(songs: List<Song>) {}

    /** Each [move], in order, as from to to. */
    val moves = mutableListOf<Pair<Int, Int>>()

    /** Reorders [queueStateFlow] as the player does: the item at [from] ends up at [to]. */
    override fun move(from: Int, to: Int) {
        moves += from to to
        val state = queueStateFlow.value
        if (from !in state.items.indices || to !in state.items.indices) return
        val items = state.items.toMutableList()
        items.add(to, items.removeAt(from))
        queueStateFlow.value = state.copy(items = items, currentPosition = state.currentItem?.let { current -> items.indexOfFirst { it.uid == current.uid } })
    }

    /** Every item passed to [remove], in order. */
    val removedItems = mutableListOf<QueueItem>()

    override fun remove(items: List<QueueItem>) {
        removedItems += items
    }
    override fun remove(song: Song) {}
    override fun clear() {
        playContext = PlayContext.None
    }
    override fun getShuffleMode(): ShuffleMode = shuffleModeFlow.value
    override suspend fun setShuffleMode(shuffleMode: ShuffleMode, reshuffle: Boolean) {
        shuffleModeFlow.value = shuffleMode
    }
    override suspend fun toggleShuffleMode() {
        shuffleModeFlow.value = if (shuffleModeFlow.value == ShuffleMode.On) ShuffleMode.Off else ShuffleMode.On
    }
    override fun getRepeatMode(): RepeatMode = repeatModeFlow.value
    override fun setRepeatMode(repeatMode: RepeatMode) {}
    override fun toggleRepeatMode() {
        repeatModeFlow.value = when (repeatModeFlow.value) {
            RepeatMode.Off -> RepeatMode.All
            RepeatMode.All -> RepeatMode.One
            RepeatMode.One -> RepeatMode.Off
        }
    }
}
