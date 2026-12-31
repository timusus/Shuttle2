package com.simplecityapps.playback.queue

import com.simplecityapps.shuttle.model.PlayContext

/** The queue in both orders. */
class QueueLists(
    val base: List<QueueItem>,
    val shuffled: List<QueueItem>
) {
    fun get(shuffleMode: ShuffleMode): List<QueueItem> = when (shuffleMode) {
        ShuffleMode.Off -> base
        ShuffleMode.On -> shuffled
    }

    companion object {
        val Empty = QueueLists(emptyList(), emptyList())
    }
}

/** A queue to publish: its [state], and [lists] in both orders. */
class PublishedQueue(
    val state: QueueState,
    val lists: QueueLists
)

/**
 * The queue to publish after this one: [size] items in queue order, built by [item] from their index and whether it's
 * the current one, shuffled as [shuffledIndices] lists them, [currentIndex] current and presented in [shuffleMode]'s
 * order, started from [playContext]. Null when it doesn't differ from this one.
 *
 * The versions record what changed since this one: the order or membership of the presented items
 * ([QueueState.contentVersion]), anything but a reordering with the same items and shuffle mode
 * ([QueueState.nonMoveContentVersion]), or only their song data ([QueueState.songDataVersion]).
 */
fun QueueState.republished(
    size: Int,
    shuffledIndices: List<Int>,
    currentIndex: Int?,
    shuffleMode: ShuffleMode,
    isRestored: Boolean,
    playContext: PlayContext = PlayContext.None,
    item: (index: Int, isCurrent: Boolean) -> QueueItem
): PublishedQueue? {
    val current = currentIndex?.takeIf { size > 0 }
    val base = List(size) { index -> item(index, index == current) }
    val shuffled = shuffledIndices.map { base[it] }
    val items = if (shuffleMode == ShuffleMode.On) shuffled else base
    val currentItem = current?.let { base[it] }

    val previous = this
    val contentChanged = !items.matches(previous.items) { a, b -> a.uid == b.uid }
    val songsChanged = !items.matches(previous.items) { a, b -> a.song == b.song }
    // A mark alone doesn't make items unequal, yet a queue that was set must publish its cleared marks.
    val marksChanged = !items.matches(previous.items) { a, b -> a.addedOutsideContext == b.addedOutsideContext }
    val currentPosition = currentItem?.let { items.indexOf(it) }?.takeIf { it != -1 }
    val unchanged = !contentChanged && !songsChanged && !marksChanged && currentItem?.uid == previous.currentItem?.uid &&
        currentPosition == previous.currentPosition && shuffleMode == previous.shuffleMode && isRestored == previous.isRestored &&
        playContext == previous.playContext
    if (unchanged) return null

    val moveOnly = contentChanged && shuffleMode == previous.shuffleMode && items.size == previous.items.size &&
        items.sortedUids().contentEquals(previous.items.sortedUids())
    val state = QueueState(
        items = items,
        currentItem = currentItem,
        currentPosition = currentPosition,
        version = previous.version + 1,
        contentVersion = previous.contentVersion + if (contentChanged) 1 else 0,
        nonMoveContentVersion = previous.nonMoveContentVersion + if (contentChanged && !moveOnly) 1 else 0,
        songDataVersion = previous.songDataVersion + if (!contentChanged && (songsChanged || marksChanged)) 1 else 0,
        isRestored = isRestored,
        shuffleMode = shuffleMode,
        playContext = playContext
    )
    return PublishedQueue(state, QueueLists(base, shuffled))
}

/** Compares in place: a large queue is published when the heap may have no room for copies of it. */
private inline fun List<QueueItem>.matches(
    other: List<QueueItem>,
    same: (QueueItem, QueueItem) -> Boolean
): Boolean = size == other.size && indices.all { same(this[it], other[it]) }

private fun List<QueueItem>.sortedUids(): LongArray = LongArray(size) { this[it].uid }.apply { sort() }

/**
 * The position in [QueueState.items] of the item after the current one under [repeatMode], as the queue plays: the
 * next one, wrapping to the first under [RepeatMode.All], or the current one again under [RepeatMode.One]. Null with
 * no current item, or at the end without repeat.
 */
fun QueueState.nextPosition(repeatMode: RepeatMode): Int? {
    val position = currentPosition ?: return null
    return when (repeatMode) {
        RepeatMode.Off -> (position + 1).takeIf { it < items.size }
        RepeatMode.All -> if (position + 1 < items.size) position + 1 else 0
        RepeatMode.One -> position
    }
}

/** The item after the current one under [repeatMode], as the queue plays (see [nextPosition]). */
fun QueueState.next(repeatMode: RepeatMode): QueueItem? = nextPosition(repeatMode)?.let(items::getOrNull)

/** The item before the current one in the presented order; none before the first. */
fun QueueState.previous(): QueueItem? {
    val position = currentPosition ?: return null
    return items.getOrNull(position - 1)
}
