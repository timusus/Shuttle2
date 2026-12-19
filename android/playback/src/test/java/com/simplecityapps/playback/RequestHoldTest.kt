package com.simplecityapps.playback

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RequestHoldTest {
    /** A service as the system keeps one: started until stopped with its latest start's id. */
    private class FakeService {
        var started = false
        var latestStartId = 0

        fun start() {
            started = true
            latestStartId++
        }

        fun stop(startId: Int) {
            if (startId == latestStartId) started = false
        }
    }

    private fun TestScope.holdOn(service: FakeService) = RequestHold(backgroundScope, startSelf = service::start, stopSelf = service::stop)

    @Test
    fun `the service stays started until the last of overlapping requests has settled`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()

        launch { hold.during { first.await() } }
        launch { hold.during { second.await() } }
        runCurrent()
        hold.onStarted(service.latestStartId)
        service.started shouldBe true

        first.complete(Unit)
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        service.started shouldBe true

        second.complete(Unit)
        runCurrent()
        advanceTimeBy(RequestHold.SETTLE_MS - 1)
        service.started shouldBe true
        advanceTimeBy(2)
        service.started shouldBe false
    }

    @Test
    fun `a start reported after the request has settled stops the service`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        hold.during { }
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        hold.onStarted(service.latestStartId)

        service.started shouldBe false
    }

    @Test
    fun `a later start, as Media3 makes to play, keeps the service started past the hold`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        hold.during { }
        hold.onStarted(service.latestStartId)
        service.start()
        advanceTimeBy(RequestHold.SETTLE_MS + 1)

        service.started shouldBe true
    }
}
