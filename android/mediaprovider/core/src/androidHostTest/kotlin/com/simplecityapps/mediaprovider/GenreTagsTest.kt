package com.simplecityapps.mediaprovider

import io.kotest.matchers.shouldBe
import org.junit.Test

class GenreTagsTest {
    @Test
    fun `a slash splits a genre`() {
        splitGenreTag("Rock/Pop") shouldBe listOf("Rock", "Pop")
        splitGenreTag("Rock / Pop") shouldBe listOf("Rock", "Pop")
    }

    @Test
    fun `a known slash genre stays whole in any case or spacing`() {
        splitGenreTag("R&B/Soul") shouldBe listOf("R&B/Soul")
        splitGenreTag("r&b/soul") shouldBe listOf("r&b/soul")
        splitGenreTag("R&B / Soul") shouldBe listOf("R&B / Soul")
        splitGenreTag("Hip-Hop/Rap") shouldBe listOf("Hip-Hop/Rap")
        splitGenreTag("Singer/Songwriter") shouldBe listOf("Singer/Songwriter")
    }

    @Test
    fun `semicolons and commas split around a known slash genre`() {
        splitGenreTag("R&B/Soul; Rock/Pop") shouldBe listOf("R&B/Soul", "Rock", "Pop")
        splitGenreTag("Rock, Pop;Jazz") shouldBe listOf("Rock", "Pop", "Jazz")
    }

    @Test
    fun `blank parts are dropped`() {
        splitGenreTag("Rock;; /, Pop ;") shouldBe listOf("Rock", "Pop")
        splitGenreTag("  ") shouldBe emptyList()
    }
}
