package com.simplecityapps.shuttle.telemetry

import io.kotest.matchers.shouldBe
import org.junit.Test

class BuildChannelTest {
    @Test
    fun `a debug build is debug whoever installed it`() {
        BuildChannel.of(debug = true, installer = "com.android.vending") shouldBe BuildChannel.Debug
    }

    @Test
    fun `a release build installed by Play is play`() {
        BuildChannel.of(debug = false, installer = "com.android.vending") shouldBe BuildChannel.Play
    }

    @Test
    fun `a release build with another or no installer is sideload`() {
        BuildChannel.of(debug = false, installer = null) shouldBe BuildChannel.Sideload
        BuildChannel.of(debug = false, installer = "com.google.android.packageinstaller") shouldBe BuildChannel.Sideload
    }
}
