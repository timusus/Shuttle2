package com.simplecityapps.playback.exoplayer

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.source.TrackGroupArray
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric: Media3 tells local files from streams by their android.net.Uri.
@RunWith(RobolectricTestRunner::class)
class SteadyLoadControlTest {
    private val loadControl = steadyLoadControl().apply { onPrepared(PlayerId.UNSET) }

    @Test
    fun `a local file's full buffer is topped up as it plays`() {
        listOf("/storage/1234-5678/song.flac", "file:///storage/1234-5678/song.flac", "content://media/external/audio/media/1").forEach { uri ->
            loadControl.shouldContinueLoading(playing(uri, buffered = 50.seconds)) shouldBe false
            loadControl.shouldContinueLoading(playing(uri, buffered = 45.seconds)) shouldBe true
        }
    }

    @Test
    fun `a local file whose buffer has reached its size limit waits for room`() {
        val song = playing("/storage/1234-5678/hi-res.flac", buffered = 10.seconds)
        // No tracks selected, so the limit is Media3's minimum.
        loadControl.onTracksSelected(song, TrackGroupArray.EMPTY, emptyArray())
        val allocator = loadControl.getAllocator(PlayerId.UNSET)
        loadControl.shouldContinueLoading(song) shouldBe true

        val allocations = List(DefaultLoadControl.DEFAULT_MIN_BUFFER_SIZE / allocator.individualAllocationLength) { allocator.allocate() }
        loadControl.shouldContinueLoading(song) shouldBe false

        allocator.release(allocations.first())
        loadControl.shouldContinueLoading(song) shouldBe true
    }

    private fun playing(uri: String, buffered: Duration): LoadControl.Parameters {
        val timeline = SinglePeriodTimeline(5.minutes.inWholeMicroseconds, true, false, false, null, MediaItem.fromUri(uri))
        return LoadControl.Parameters(
            PlayerId.UNSET,
            timeline,
            MediaPeriodId(timeline.getUidOfPeriod(0)),
            0,
            buffered.inWholeMicroseconds,
            1f,
            true,
            false,
            C.TIME_UNSET,
            C.TIME_UNSET
        )
    }
}
