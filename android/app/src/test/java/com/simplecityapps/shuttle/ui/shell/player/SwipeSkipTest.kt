package com.simplecityapps.shuttle.ui.shell.player

import io.kotest.matchers.shouldBe
import org.junit.Test

class SwipeSkipTest {

    private fun skip(travelled: Float, velocity: Float, ltr: Boolean = true) = swipeSkip(travelled, velocity, ltr, distanceThreshold = 72f, flickThreshold = 400f)

    @Test
    fun `a flick skips however short it is`() {
        skip(travelled = -10f, velocity = -400f) shouldBe SwipeSkip.Next
        skip(travelled = 10f, velocity = 900f) shouldBe SwipeSkip.Previous
    }

    @Test
    fun `a slow short drag doesn't skip`() {
        skip(travelled = -71f, velocity = -399f) shouldBe null
        skip(travelled = 40f, velocity = 0f) shouldBe null
    }

    @Test
    fun `a slow long drag skips`() {
        skip(travelled = -72f, velocity = 0f) shouldBe SwipeSkip.Next
        skip(travelled = 200f, velocity = 50f) shouldBe SwipeSkip.Previous
    }

    @Test
    fun `a fling back against the drag doesn't skip`() {
        skip(travelled = -200f, velocity = 400f) shouldBe null
        skip(travelled = 200f, velocity = -900f) shouldBe null
    }

    @Test
    fun `a slow drift back keeps a long drag's skip`() {
        skip(travelled = -200f, velocity = 100f) shouldBe SwipeSkip.Next
    }

    @Test
    fun `right to left mirrors the directions`() {
        skip(travelled = 10f, velocity = 900f, ltr = false) shouldBe SwipeSkip.Next
        skip(travelled = -100f, velocity = 0f, ltr = false) shouldBe SwipeSkip.Previous
        skip(travelled = 200f, velocity = -900f, ltr = false) shouldBe null
    }
}
