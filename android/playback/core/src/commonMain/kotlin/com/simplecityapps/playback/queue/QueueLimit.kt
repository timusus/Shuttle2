package com.simplecityapps.playback.queue

// Media3 holds about 3 KB for each queued item, so a much longer queue runs a 256 MB heap out.
const val MAX_QUEUE_SIZE = 5_000

/** The run of at most [max] of [size] items that starts [before] items ahead of [position], moved to stay within them. */
fun queueRun(
    size: Int,
    position: Int,
    max: Int,
    before: Int = 0
): IntRange {
    val count = minOf(size, max)
    val start = (position - before).coerceIn(0, size - count)
    return start until start + count
}

/** The indices of [ids] that hold [kept]'s items, in the order of [ids]. An id held twice is matched occurrence by occurrence. */
fun <T> indicesHolding(
    ids: List<T>,
    kept: List<T>
): List<Int> = ShuffleOrder.matchedIndices(ids, kept).filterNotNull().sorted()
