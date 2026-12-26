package com.simplecityapps.shuttle.ui.shell.player

import com.simplecityapps.playback.queue.QueueItem

/**
 * The removed queue rows that can still be undone, in any order. Each one's [QueueEdit.Reinsert] allows for the others
 * still being out of the queue, so undoing all of them restores the original order.
 */
internal class RemovedQueueItems {
    // A slot is a row's index in the queue as it would be with every pending row still in it.
    private class Removed(
        val item: QueueItem,
        var slot: Int,
    )

    private val pending = mutableMapOf<Long, Removed>()
    private var lastId = 0L

    /** Records [item], removed from [index], and returns the id to undo or forget it by. */
    fun add(
        item: QueueItem,
        index: Int,
    ): Long {
        var slot = index
        pending.values.map { it.slot }.sorted().forEach { if (it <= slot) slot++ }
        pending[++lastId] = Removed(item, slot)
        return lastId
    }

    /** The edit that puts removal [id] back, or null if it has been undone or forgotten. */
    fun undo(id: Long): QueueEdit.Reinsert? {
        val removed = pending.remove(id) ?: return null
        val index = removed.slot - pending.values.count { it.slot < removed.slot }
        return QueueEdit.Reinsert(removed.item.song, index, removed.item.addedOutsideContext)
    }

    /** Gives up removal [id]: its row is gone for good. */
    fun forget(id: Long) {
        val removed = pending.remove(id) ?: return
        pending.values.forEach { if (it.slot > removed.slot) it.slot-- }
    }
}
