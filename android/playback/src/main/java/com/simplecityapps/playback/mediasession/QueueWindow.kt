package com.simplecityapps.playback.mediasession

import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.google.common.collect.ImmutableList
import com.simplecityapps.playback.queue.queueUid

/**
 * The part of the player's queue controllers are shown: all of a queue of up to [MAX_SONGS], otherwise the songs around
 * the current one. The session copies everything it's shown several times over on each change, which a queue of many
 * thousands of songs runs out of memory on.
 *
 * Part of a queue is in the order it plays, so with shuffle on it's the songs that really come before and after the
 * current one; a whole queue is in playlist order. [timeline] is a copy that keeps nothing of the rest of the queue.
 */
internal class QueueWindow private constructor(
    val timeline: Timeline,
    /** The queue's index for each song shown, or null if the queue is shown whole. */
    private val queueIndices: IntArray?,
    /** The queue's first period for each song shown, or null if the queue is shown whole. */
    private val queueFirstPeriods: IntArray?
) {
    val isPart: Boolean get() = queueIndices != null

    /** What each song shown is known by in the queue. */
    val uids: List<Long?> by lazy(LazyThreadSafetyMode.NONE) {
        val window = Timeline.Window()
        List(timeline.windowCount) { index -> timeline.getWindow(index, window).mediaItem.queueUid }
    }

    /** Whether [queue] still has these songs where this part was taken from, in the same order. */
    fun isUneditedIn(
        queue: Timeline,
        shuffled: Boolean
    ): Boolean {
        val indices = queueIndices ?: return false
        val window = Timeline.Window()
        return indices.indices.all { index ->
            val queueIndex = indices[index]
            queueIndex < queue.windowCount &&
                queue.getWindow(queueIndex, window).mediaItem.queueUid == uids[index] &&
                (!shuffled || index == indices.lastIndex || queue.getNextWindowIndex(queueIndex, Player.REPEAT_MODE_OFF, true) == indices[index + 1])
        }
    }

    /** Where the song at [queueIndex] is shown, or [androidx.media3.common.C.INDEX_UNSET] if it isn't. */
    fun indexOf(queueIndex: Int): Int = queueIndices?.indexOf(queueIndex) ?: queueIndex

    fun queueIndexOf(index: Int): Int = queueIndices?.get(index) ?: index

    /** Where the queue's [queuePeriodIndex], a period of the song shown at [index], is shown. */
    fun periodIndexOf(
        index: Int,
        queuePeriodIndex: Int
    ): Int {
        val queueFirstPeriod = queueFirstPeriods?.getOrNull(index) ?: return queuePeriodIndex
        return timeline.getWindow(index, Timeline.Window()).firstPeriodIndex + queuePeriodIndex - queueFirstPeriod
    }

    companion object {
        /** How many songs play before the part shown moves on. Moving in steps keeps a controller's list still between them. */
        private const val STEP = 100

        /** How many songs are shown either side of a step, so at most 250 either side of any song within it. */
        private const val MARGIN = 150

        const val MAX_SONGS = MARGIN + STEP + MARGIN

        fun of(
            queue: Timeline,
            currentIndex: Int,
            shuffled: Boolean
        ): QueueWindow {
            if (queue.windowCount <= MAX_SONGS) return QueueWindow(queue, null, null)
            val playOrder = if (shuffled) playOrder(queue) else null
            val position = playOrder?.indexOf(currentIndex) ?: currentIndex
            val step = position / STEP * STEP
            val start = (step - MARGIN).coerceAtLeast(0)
            val end = (step + STEP + MARGIN).coerceAtMost(queue.windowCount)
            return part(queue, IntArray(end - start) { offset -> playOrder?.get(start + offset) ?: (start + offset) })
        }

        private fun playOrder(queue: Timeline): IntArray {
            var next = queue.getFirstWindowIndex(true)
            return IntArray(queue.windowCount) {
                next.also { next = queue.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, true) }
            }
        }

        private fun part(
            queue: Timeline,
            queueIndices: IntArray
        ): QueueWindow {
            val periods = ImmutableList.builder<Timeline.Period>()
            var periodCount = 0
            val queueFirstPeriods = IntArray(queueIndices.size)
            val windows = queueIndices.mapIndexed { index, queueIndex ->
                queue.getWindow(queueIndex, Timeline.Window()).apply {
                    val queuePeriods = firstPeriodIndex..lastPeriodIndex
                    queueFirstPeriods[index] = firstPeriodIndex
                    firstPeriodIndex = periodCount
                    queuePeriods.forEach { periods.add(queue.getPeriod(it, Timeline.Period(), true).apply { windowIndex = index }) }
                    periodCount += queuePeriods.count()
                    lastPeriodIndex = periodCount - 1
                }
            }
            val timeline = Timeline.RemotableTimeline(ImmutableList.copyOf(windows), periods.build(), IntArray(windows.size) { it })
            return QueueWindow(timeline, queueIndices, queueFirstPeriods)
        }
    }
}

/**
 * The [QueueWindow] of [player]'s queue as it is now, worked out from the player whenever its queue, current song or
 * shuffle mode has changed. Main thread only.
 */
internal class QueueWindows(private val player: Player) {
    private class Replaced(
        val uids: List<Long?>,
        val atMs: Long
    )

    private var queue: Timeline = player.currentTimeline
    private var currentIndex = player.currentMediaItemIndex
    private var shuffled = player.shuffleModeEnabled
    private var window = QueueWindow.of(queue, currentIndex, shuffled)

    /** What was shown before the part moved moments ago, which some controllers may still be showing. */
    private val replaced = ArrayDeque<Replaced>()

    val current: QueueWindow
        get() {
            if (player.currentTimeline !== queue || player.currentMediaItemIndex != currentIndex || player.shuffleModeEnabled != shuffled) {
                queue = player.currentTimeline
                currentIndex = player.currentMediaItemIndex
                val wasShuffled = shuffled
                shuffled = player.shuffleModeEnabled
                val old = window
                window = QueueWindow.of(queue, currentIndex, shuffled)
                forgetSettled()
                if ((old.isPart || window.isPart) && old.uids != window.uids) {
                    // Only a move is guarded: after an edit a pick is taken at its word, as with a queue shown whole.
                    if (window.isPart && shuffled == wasShuffled && old.isUneditedIn(queue, shuffled)) {
                        replaced += Replaced(old.uids, SystemClock.elapsedRealtime())
                    } else {
                        replaced.clear()
                    }
                }
            }
            return window
        }

    /**
     * Whether every controller means the same song by [index]. A legacy controller names a song by nothing but its
     * index in the list it shows, and doesn't say which list that was, so just after the part shown moves an index that
     * named another song in the old one can't be trusted.
     */
    fun isSettled(index: Int): Boolean {
        val uids = current.uids
        forgetSettled()
        return index in uids.indices && replaced.all { old -> index >= old.uids.size || old.uids[index] == uids[index] }
    }

    private fun forgetSettled() {
        val now = SystemClock.elapsedRealtime()
        while (replaced.isNotEmpty() && now - replaced.first().atMs >= SETTLE_MS) replaced.removeFirst()
    }

    private companion object {
        /** Long enough for a car or a Bluetooth head unit to fetch and show a changed list. */
        const val SETTLE_MS = 5_000L
    }
}
