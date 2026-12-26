package com.simplecityapps.playback

import com.simplecityapps.playback.queue.song
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.time.Instant

class PlaybackPolicyTest {
    @Test
    fun `podcasts resume a little before where they were left - music from the start`() {
        PlaybackPolicy.startOf(song(1, path = "/podcast/1.mp3", playbackPosition = 60_000)) shouldBe 55_000
        PlaybackPolicy.startOf(song(1, path = "/podcast/1.mp3", playbackPosition = 3_000)) shouldBe 0
        PlaybackPolicy.startOf(song(1, playbackPosition = 60_000)) shouldBe 0
    }

    @Test
    fun `a place within 5 seconds of the end starts over`() {
        PlaybackPolicy.startOf(song(1, path = "/audiobook/1.mp3", playbackPosition = 200_000)) shouldBe 0
        PlaybackPolicy.startOf(song(1, path = "/audiobook/1.mp3", playbackPosition = 196_000)) shouldBe 0
        PlaybackPolicy.startOf(song(1, path = "/audiobook/1.mp3", playbackPosition = 194_000)) shouldBe 189_000
    }

    @Test
    fun `a file of unknown length keeps its place`() {
        PlaybackPolicy.startOf(song(1, path = "/audiobook/1.mp3", duration = 0, playbackPosition = 60_000)) shouldBe 55_000
    }

    @Test
    fun `a merged book represented by its server copy resumes`() {
        val server = song(1, path = "plex://item/1", playbackPosition = 60_000)
        val local = song(2, path = "/audiobook/2.mp3")

        PlaybackPolicy.startOf(server.copy(copies = listOf(server, local))) shouldBe 55_000
    }

    @Test
    fun `a copy chosen to play in place of another resumes the book's place`() {
        val played = song(1, path = "/audiobook/1.mp3", playbackPosition = 60_000).copy(lastPlayed = Instant.fromEpochSeconds(1_000))
        val chosen = song(2, path = "plex://item/2")

        PlaybackPolicy.startOf(chosen.copy(copies = listOf(chosen, played))) shouldBe 55_000
    }

    @Test
    fun `a book finished on its newest copy starts over`() {
        val older = song(1, path = "/audiobook/1.mp3", playbackPosition = 60_000).copy(lastPlayed = Instant.fromEpochSeconds(1_000))
        val finished = song(2, path = "plex://item/2", playbackPosition = 200_000).copy(lastPlayed = Instant.fromEpochSeconds(2_000))

        PlaybackPolicy.startOf(older.copy(copies = listOf(older, finished))) shouldBe 0
    }

    @Test
    fun `a book finished on a copy of unknown length starts over`() {
        val older = song(1, path = "/audiobook/1.mp3", playbackPosition = 60_000).copy(lastPlayed = Instant.fromEpochSeconds(1_000))
        val finishedAt = Instant.fromEpochSeconds(2_000)
        val finished = song(2, path = "plex://item/2", duration = 0).copy(lastPlayed = finishedAt, lastCompleted = finishedAt)

        PlaybackPolicy.startOf(older.copy(copies = listOf(older, finished))) shouldBe 0
    }

    @Test
    fun `music with several copies and a stored place starts from the beginning`() {
        val played = song(1, playbackPosition = 60_000).copy(lastPlayed = Instant.fromEpochSeconds(1_000))
        val other = song(2, path = "plex://item/2")

        PlaybackPolicy.startOf(other.copy(copies = listOf(other, played))) shouldBe 0
    }

    @Test
    fun `the last moments of a song count as its end`() {
        PlaybackPolicy.isNearEnd(positionMs = 199_900, durationMs = 200_000) shouldBe true
        PlaybackPolicy.isNearEnd(positionMs = 199_800, durationMs = 200_000) shouldBe false
    }
}
