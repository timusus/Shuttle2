package com.simplecityapps.playback.spec

import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import com.simplecityapps.shuttle.model.PlayContext
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A listener throwing while the player flushes a queue change is fatal, however the change is made (#1195). */
@RunWith(RobolectricTestRunner::class)
class ListenerThrowSpecTest {
    private val harness = PlaybackHarness()
    private val boom = IllegalStateException("listener boom")

    @After
    fun tearDown() {
        harness.release()
    }

    private fun throwOnTimelineChange() {
        harness.appPlayer.addListener(
            object : Player.Listener {
                override fun onTimelineChanged(
                    timeline: Timeline,
                    reason: Int
                ): Unit = throw boom
            }
        )
    }

    @Test
    fun `a listener throw while setQueue flushes is raised as fatal`() {
        throwOnTimelineChange()

        runCatching { harness.run { harness.queueOperations.setQueue((1L..3L).map { song(it) }, null, 0, PlayContext.None) } }

        harness.fatalErrors.raised shouldHaveSize 1
        harness.fatalErrors.raised.single() shouldBe boom
    }

    @Test
    fun `a listener throw while shuffle sets the queue is raised as fatal`() {
        throwOnTimelineChange()

        runCatching { harness.run { harness.playbackOperations.shuffle((1L..3L).map { song(it) }, PlayContext.None) {} } }

        harness.fatalErrors.raised.isNotEmpty() shouldBe true
        harness.fatalErrors.raised.first() shouldBe boom
    }
}
