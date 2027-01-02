package com.simplecityapps.playback.queue

import com.simplecityapps.shuttle.model.Song
import kotlin.random.Random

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

/** A new queue cut to the most it holds, [position] moved to name the same song. */
class TrimmedQueue(
    val songs: List<Song>,
    val shuffleSongs: List<Song>?,
    val position: Int
)

/**
 * Cuts a new queue to [max] songs, keeping the one at [position]. [shuffled] is whether shuffle is on once it's set:
 * with [shuffleSongs], [position] and the run from it are then in that order; without them it's a random pick, kept in
 * the order of [songs]. Otherwise it's the run from [position] in [songs].
 */
fun trimQueue(
    songs: List<Song>,
    shuffleSongs: List<Song>?,
    position: Int,
    shuffled: Boolean,
    max: Int,
    random: Random = Random.Default
): TrimmedQueue {
    if (maxOf(songs.size, shuffleSongs?.size ?: 0) <= max) return TrimmedQueue(songs, shuffleSongs, position)

    if (shuffled && shuffleSongs == null && position in songs.indices) {
        val others = songs.indices.filter { it != position }.shuffled(random).take(max - 1)
        val kept = (others + position).sorted()
        return TrimmedQueue(songs.slice(kept), null, kept.indexOf(position))
    }

    val inShuffledOrder = shuffled && shuffleSongs != null
    val presented = if (inShuffledOrder) checkNotNull(shuffleSongs) else songs
    // A position outside the queue stays outside the run, so the queue still isn't set.
    val run = queueRun(presented.size, position, max)
    val kept = presented.slice(run)
    val keptIds = kept.map { it.id }
    fun List<Song>.holdingKept() = slice(indicesHolding(map { it.id }, keptIds))
    return TrimmedQueue(
        songs = if (inShuffledOrder) songs.holdingKept() else kept,
        shuffleSongs = if (inShuffledOrder) kept else shuffleSongs?.holdingKept(),
        position = position - run.first
    )
}
