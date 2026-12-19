package com.simplecityapps.playback.engine

import android.os.HandlerThread
import android.os.Looper
import androidx.media3.test.utils.StubPlayer
import com.simplecityapps.playback.fakes.FakeListenedPlayer
import com.simplecityapps.playback.fakes.RecordingFatalErrors
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerThreadTest {
    private val fatalErrors = RecordingFatalErrors()

    private val otherThread = HandlerThread("player-thread-test").apply { start() }

    @After
    fun tearDown() {
        otherThread.quit()
    }

    @Test
    fun `a throw from a block run inline is raised as fatal and rethrown`() {
        val thread = PlayerThread(FakeListenedPlayer(), fatalErrors)
        val boom = OutOfMemoryError()

        shouldThrow<OutOfMemoryError> { thread.run { throw boom } }

        fatalErrors.raised shouldBe listOf<Throwable>(boom)
    }

    @Test
    fun `an exception from a block run inline is raised as fatal too`() {
        val thread = PlayerThread(FakeListenedPlayer(), fatalErrors)
        val boom = IllegalStateException("boom")

        shouldThrow<IllegalStateException> { thread.run { throw boom } }

        fatalErrors.raised shouldBe listOf<Throwable>(boom)
    }

    @Test
    fun `guarded returns the block's value and raises nothing`() {
        val thread = PlayerThread(FakeListenedPlayer(), fatalErrors)

        thread.guarded { 42 } shouldBe 42

        fatalErrors.raised shouldBe emptyList()
    }

    @Test
    fun `a throw from a posted block is raised as fatal`() {
        val player =
            object : StubPlayer() {
                override fun getApplicationLooper(): Looper = otherThread.looper
            }
        val thread = PlayerThread(player, fatalErrors)
        val boom = Error("boom")

        thread.isCurrent shouldBe false
        thread.run { throw boom }

        fatalErrors.awaitRaised() shouldBe true
        fatalErrors.raised shouldBe listOf<Throwable>(boom)
    }
}
