package com.simplecityapps.playback.spec

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.LegacyController
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the media session shows a controller of a queue too large to hand over whole, and that what the controller picks
 * from it is what plays. Songs are numbered from 1, so the song at position `n` of an unshuffled queue is `n + 1`.
 */
@RunWith(RobolectricTestRunner::class)
// From 28 Media3 asks the framework who is calling, which [LegacyController] can't answer for it.
@Config(sdk = [27])
class LargeQueueSessionSpecTest {
    private val harness = SessionHarness()
    private val playback = harness.playback.playbackOperations
    private val queue = harness.playback.queueOperations

    /** The player the session publishes. */
    private val sessionPlayer get() = harness.session.player

    @After
    fun tearDown() = harness.release()

    @Test
    fun `RS-72 a controller is shown at most 250 songs either side of the current one`() {
        setQueue(size = 2_000, position = 1_000)
        val browser = harness.connect()

        val shown = browser.songIds()
        val current = browser.currentMediaItemIndex
        shown[current] shouldBe 1_001
        current shouldBeLessThanOrEqual 250
        current shouldBeGreaterThanOrEqual 100
        (shown.size - current - 1) shouldBeLessThanOrEqual 250
        (shown.size - current - 1) shouldBeGreaterThanOrEqual 100
        shown shouldBe (shown.first()..shown.last()).toList()
        browser.currentTimeline.windowCount shouldBe shown.size

        // The app's own player keeps the whole queue.
        harness.playback.appPlayer.mediaItemCount shouldBe 2_000
    }

    @Test
    fun `RS-72 picking a song from the part shown plays that song`() {
        setQueue(size = 2_000, position = 1_000)
        val browser = harness.connect()

        browser.seekToDefaultPosition(browser.songIds().indexOf(1_031))
        harness.playback.runUntil { currentSong() == 1_031 }
        browser.currentMediaItem?.mediaId shouldBe "1031"
    }

    @Test
    fun `RS-72 with shuffle on, a controller is shown the songs that play next, and picking one plays it`() {
        setQueue(size = 2_000, position = 1_000)
        harness.playback.run { queue.setShuffleMode(ShuffleMode.On, reshuffle = true) }
        playback.skipTo(700)
        harness.playback.idle()
        settle()
        val browser = harness.connect()

        val playOrder = queue.getQueue().map { it.song.id.toInt() }
        val shown = browser.songIds()
        val current = browser.currentMediaItemIndex
        shown[current] shouldBe playOrder[700]
        shown.subList(current, current + 100) shouldBe playOrder.subList(700, 800)
        shown.subList(current - 100, current) shouldBe playOrder.subList(600, 700)
        browser.nextMediaItemIndex shouldBe current + 1

        browser.seekToDefaultPosition(current + 40)
        harness.playback.runUntil { currentSong() == playOrder[740] }
    }

    @Test
    fun `RS-72 the part shown moves on as songs play, and listeners hear of it with indices that match`() {
        setQueue(size = 2_000, position = 1_099)
        val browser = harness.connect()
        val before = browser.songIds()
        val listener = IndexLog(sessionPlayer)
        sessionPlayer.addListener(listener)

        browser.play()
        harness.playback.runUntil { currentSong() == 1_101 }
        playback.pause()
        harness.playback.idle()

        val after = browser.songIds()
        after.last() shouldBeGreaterThanOrEqual before.last() + 1
        after shouldNotContain before.first()
        after[browser.currentMediaItemIndex] shouldBe 1_101
        listener.timelines.last() shouldBe after
        // The position left is counted in the part shown before, and the one arrived at in the part shown now.
        listener.transitions.first() shouldBe (before.indexOf(1_100) to after.indexOf(1_101))
        listener.eventsNamedTimeline shouldBe true
    }

    @Test
    fun `RS-72 a legacy pick from the part shown before it moved does nothing, and never plays another song`() {
        setQueue(size = 2_000, position = 1_000)
        val legacy = legacyController()
        val index = legacy.songIds().indexOf(1_051)

        // A legacy controller names only the index, and may be a moment late.
        playback.skipTo(1_100)
        harness.passMainTime(2_000)
        legacy.pick(index)
        currentSong() shouldBe 1_101

        settle()
        legacy.pick(legacy.songIds().indexOf(1_051))
        harness.playback.runUntil { currentSong() == 1_051 }
    }

    @Test
    fun `RS-72 with shuffle on, a legacy pick from the part shown before it moved does nothing`() {
        setQueue(size = 2_000, position = 1_000)
        harness.playback.run { queue.setShuffleMode(ShuffleMode.On, reshuffle = true) }
        playback.skipTo(700)
        harness.playback.idle()
        settle()
        val legacy = legacyController()

        playback.skipTo(800)
        harness.playback.idle()
        val playing = currentSong()
        legacy.pick(10)
        currentSong() shouldBe playing
    }

    @Test
    fun `RS-72 a pick from a Media3 controller right after the part shown moves plays that song`() {
        setQueue(size = 2_000, position = 1_000)
        val browser = harness.connect()

        playback.skipTo(1_100)
        harness.playback.idle()
        browser.seekToDefaultPosition(browser.songIds().indexOf(1_051))
        harness.playback.runUntil { currentSong() == 1_051 }
    }

    @Test
    fun `RS-72 a seek within the current song right after the part shown moves is made`() {
        setQueue(size = 2_000, position = 1_000)
        val legacy = legacyController()

        playback.skipTo(1_100)
        playback.pause()
        harness.playback.idle()
        legacy.seekTo(1_500)
        harness.playback.runUntil { harness.playback.appPlayer.currentPosition == 1_500L }

        playback.skipTo(1_200)
        playback.pause()
        harness.playback.idle()
        sessionPlayer.seekTo(sessionPlayer.currentMediaItemIndex, 1_000)
        harness.playback.runUntil { harness.playback.appPlayer.currentPosition == 1_000L }
    }

    @Test
    fun `RS-72 a legacy pick of the current song right after the part shown moves restarts it`() {
        setQueue(size = 2_000, position = 1_000)
        val legacy = legacyController()

        playback.skipTo(1_100)
        playback.pause()
        harness.playback.idle()
        legacy.seekTo(1_500)
        harness.playback.runUntil { harness.playback.appPlayer.currentPosition == 1_500L }

        legacy.pick(sessionPlayer.currentMediaItemIndex)
        harness.playback.runUntil { harness.playback.appPlayer.currentPosition == 0L }
        currentSong() shouldBe 1_101
    }

    @Test
    fun `RS-72 a legacy removal right after the part shown moves removes that song`() {
        setQueue(size = 2_000, position = 1_000)
        val legacy = legacyController()
        val removed = legacy.queue.first { it.description.mediaId == "1051" }.description

        playback.skipTo(1_100)
        harness.playback.idle()
        legacy.removeQueueItem(removed)
        harness.playback.idle()

        val left = queue.getQueue().map { it.song.id.toInt() }
        left.size shouldBe 1_999
        left shouldNotContain 1_051
    }

    @Test
    fun `RS-72 one removal straight after another removes both songs`() {
        setQueue(size = 2_000, position = 1_000)
        val browser = harness.connect()

        browser.removeMediaItem(browser.songIds().indexOf(1_011))
        harness.playback.idle()
        browser.removeMediaItem(browser.songIds().indexOf(1_021))
        harness.playback.idle()

        val left = queue.getQueue().map { it.song.id.toInt() }
        left.size shouldBe 1_998
        left shouldNotContain 1_021
    }

    @Test
    fun `RS-72 a legacy pick right after the queue is edited plays the song at that position`() {
        setQueue(size = 2_000, position = 1_000)
        val legacy = legacyController()

        sessionPlayer.removeMediaItem(sessionPlayer.songIds().indexOf(1_011))
        harness.playback.idle()
        legacy.pick(legacy.songIds().indexOf(1_031))
        harness.playback.runUntil { currentSong() == 1_031 }
    }

    @Test
    fun `RS-72 the queue published to a legacy controller stays within the cap`() {
        setQueue(size = 2_500, position = 1_200)
        val legacy = legacyController()

        legacy.songIds().size shouldBeLessThanOrEqual 400
        legacy.songIds() shouldContain 1_201
    }

    @Test
    fun `RS-72 a listener reads a matching index, item, count and timeline as the queue is shuffled and edited`() {
        setQueue(size = 2_000, position = 1_000)
        val browser = harness.connect()
        val listener = IndexLog(sessionPlayer)
        sessionPlayer.addListener(listener)

        harness.playback.run { queue.setShuffleMode(ShuffleMode.On, reshuffle = true) }
        harness.playback.run { queue.setShuffleMode(ShuffleMode.Off, reshuffle = true) }
        browser.removeMediaItem(browser.songIds().indexOf(1_011))
        harness.playback.idle()
        harness.playback.run { queue.addToNext(listOf(song(5_000))) }
        harness.playback.idle()

        listener.timelines.last() shouldBe sessionPlayer.songIds()
        listener.timelines.last() shouldContain 5_000
    }

    @Test
    fun `RS-72 a pick past the end of the part shown does nothing`() {
        setQueue(size = 2_000, position = 1_999)
        sessionPlayer.seekToDefaultPosition(sessionPlayer.mediaItemCount)
        harness.playback.idle()
        currentSong() shouldBe 2_000
    }

    @Test
    fun `RS-72 next and previous reach the neighbouring songs where the part shown moves, and stop only at the queue's ends`() {
        setQueue(size = 2_000, position = 1_099)
        val browser = harness.connect()
        browser.seekToNextMediaItem()
        harness.playback.runUntil { currentSong() == 1_101 }
        browser.seekToPreviousMediaItem()
        harness.playback.runUntil { currentSong() == 1_100 }

        playback.skipTo(0)
        harness.playback.idle()
        browser.songIds().first() shouldBe 1
        browser.hasPreviousMediaItem() shouldBe false
        browser.hasNextMediaItem() shouldBe true

        playback.skipTo(1_999)
        harness.playback.idle()
        browser.songIds().last() shouldBe 2_000
        browser.hasNextMediaItem() shouldBe false
        browser.hasPreviousMediaItem() shouldBe true

        // Under repeat-all the song after the last is the queue's first, which isn't shown.
        queue.setRepeatMode(RepeatMode.All)
        harness.playback.idle()
        sessionPlayer.nextMediaItemIndex shouldBe C.INDEX_UNSET
        browser.seekToNextMediaItem()
        harness.playback.runUntil { currentSong() == 1 }
    }

    @Test
    fun `RS-72 removing and moving songs in the part shown changes those songs`() {
        setQueue(size = 2_000, position = 1_000)
        val browser = harness.connect()

        browser.removeMediaItem(browser.songIds().indexOf(1_011))
        harness.playback.idle()
        val left = queue.getQueue().map { it.song.id.toInt() }
        left.size shouldBe 1_999
        left shouldNotContain 1_011

        settle()
        val shown = browser.songIds()
        browser.moveMediaItem(shown.indexOf(1_021), shown.indexOf(1_005))
        harness.playback.idle()
        val moved = queue.getQueue().map { it.song.id.toInt() }
        moved.subList(1_003, 1_006) shouldBe listOf(1_004, 1_021, 1_005)
    }

    @Test
    fun `RS-72 a queue small enough is shown whole, in playlist order even with shuffle on`() {
        setQueue(size = 400, position = 300)
        harness.playback.run { queue.setShuffleMode(ShuffleMode.On, reshuffle = true) }
        val browser = harness.connect()

        browser.songIds() shouldBe (1..400).toList()
        sessionPlayer.currentTimeline shouldBe harness.playback.appPlayer.currentTimeline

        browser.seekToDefaultPosition(20)
        harness.playback.runUntil { currentSong() == 21 }
        browser.seekToDefaultPosition(30)
        harness.playback.runUntil { currentSong() == 31 }
    }

    private fun setQueue(
        size: Int,
        position: Int
    ) {
        harness.playback.run { queue.setQueue((1L..size).map { id -> song(id) }, position = position) }
        var loaded: Result<Boolean>? = null
        playback.load(0) { loaded = it }
        harness.playback.runUntil { loaded != null && playback.playbackStateFlow.value == PlaybackState.Paused }
        settle()
    }

    /** Long enough after a change to the part shown that every controller shows the new one. */
    private fun settle() = harness.passMainTime(10_000)

    private fun currentSong(): Int? = queue.getCurrentItem()?.song?.id?.toInt()

    /** A controller of the platform's session, as a Bluetooth stack is: it sees the queue as a list and picks by position in it. */
    private fun legacyController(): LegacyController {
        harness.playback.idle()
        return LegacyController(harness.playback.context, harness.session)
    }

    private fun LegacyController.songIds(): List<Int> = queue.map { it.description.mediaId!!.toInt() }

    private fun LegacyController.pick(index: Int) {
        skipToQueueItem(queue[index].queueId)
        harness.playback.idle()
    }

    /** Collects what the session player tells a listener, checking the state it can read then agrees with it. */
    private class IndexLog(private val player: Player) : Player.Listener {
        val timelines = mutableListOf<List<Int>>()
        val transitions = mutableListOf<Pair<Int, Int>>()
        var eventsNamedTimeline = false

        override fun onTimelineChanged(
            timeline: Timeline,
            reason: Int
        ) {
            timelines += List(timeline.windowCount) { timeline.getWindow(it, Timeline.Window()).mediaItem.mediaId.toInt() }
            player.songIds() shouldBe timelines.last()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (oldPosition.mediaItem == newPosition.mediaItem) return
            transitions += oldPosition.mediaItemIndex to newPosition.mediaItemIndex
            newPosition.mediaItemIndex shouldBe player.currentMediaItemIndex
            newPosition.periodIndex shouldBe player.currentPeriodIndex
        }

        override fun onEvents(
            player: Player,
            events: Player.Events
        ) {
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) && events.contains(Player.EVENT_TIMELINE_CHANGED)) eventsNamedTimeline = true
            val timeline = player.currentTimeline
            val index = player.currentMediaItemIndex
            player.mediaItemCount shouldBe timeline.windowCount
            timeline.getWindow(index, Timeline.Window()).mediaItem shouldBe player.currentMediaItem
            player.getMediaItemAt(index) shouldBe player.currentMediaItem
        }
    }

    private companion object {
        fun Player.songIds(): List<Int> = List(mediaItemCount) { index -> getMediaItemAt(index).mediaId.toInt() }
    }
}
