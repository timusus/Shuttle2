package com.simplecityapps.playback

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RequestHoldTest {
    /** A service as the system keeps one: started until stopped with its latest start's id, or stopped outright. */
    private class FakeService {
        var started = false
        var latestStartId = 0
        var startable = true

        fun start() {
            if (!startable) return
            started = true
            latestStartId++
        }

        fun stop(startId: Int) {
            if (startId == latestStartId) started = false
        }
    }

    private fun TestScope.holdOn(service: FakeService) = RequestHold(backgroundScope, startSelf = service::start, stopSelf = service::stop)

    /** Starts [service] as Media3 does for playback, and reports it as the service does. */
    private fun startForPlayback(
        service: FakeService,
        hold: RequestHold
    ) {
        service.start()
        hold.onStart(service.latestStartId, byHold = false)
    }

    @Test
    fun `the service stays started until the last of overlapping requests has settled`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()

        launch { hold.during { first.await() } }
        launch { hold.during { second.await() } }
        runCurrent()
        hold.onStart(service.latestStartId, byHold = true)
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
    fun `a request arriving while another settles extends the same hold`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        val second = CompletableDeferred<Unit>()

        hold.during { }
        hold.onStart(service.latestStartId, byHold = true)
        advanceTimeBy(RequestHold.SETTLE_MS / 2)
        launch { hold.during { second.await() } }
        advanceTimeBy(RequestHold.SETTLE_MS)
        service.started shouldBe true
        service.latestStartId shouldBe 1

        second.complete(Unit)
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        service.started shouldBe false
    }

    @Test
    fun `a request after Media3 stops a paused foreground service on task removal is held`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        startForPlayback(service, hold)

        // Media3 stops the service when it is in the foreground but nothing is playing.
        hold.onTaskRemoved(inForeground = true, anySessionPlaying = false)
        service.started = false
        hold.during { }
        hold.onStart(service.latestStartId, byHold = true)

        service.started shouldBe true
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        service.started shouldBe false
    }

    @Test
    fun `task removal while playing in the foreground leaves requests unheld`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        startForPlayback(service, hold)

        hold.onTaskRemoved(inForeground = true, anySessionPlaying = true)
        hold.during { }

        service.latestStartId shouldBe 1
    }

    @Test
    fun `a request that throws lets the hold go once it settles`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        shouldThrow<UnsupportedOperationException> { hold.during { throw UnsupportedOperationException("Nothing to play") } }
        hold.onStart(service.latestStartId, byHold = true)
        service.started shouldBe true
        advanceTimeBy(RequestHold.SETTLE_MS + 1)

        service.started shouldBe false
    }

    @Test
    fun `a cancelled request lets the hold go once it settles`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        val request = launch { hold.during { CompletableDeferred<Unit>().await() } }
        runCurrent()
        hold.onStart(service.latestStartId, byHold = true)
        request.cancel()
        runCurrent()
        service.started shouldBe true
        advanceTimeBy(RequestHold.SETTLE_MS + 1)

        service.started shouldBe false
    }

    @Test
    fun `a request that never completes lets the hold go after the timeout`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        val stuck = CompletableDeferred<Unit>()

        launch { hold.during { stuck.await() } }
        runCurrent()
        hold.onStart(service.latestStartId, byHold = true)
        advanceTimeBy(RequestHold.TIMEOUT_MS - 1)
        service.started shouldBe true
        advanceTimeBy(2)
        service.started shouldBe false

        // Completing late doesn't let go of a later request's hold.
        val later = CompletableDeferred<Unit>()
        launch { hold.during { later.await() } }
        runCurrent()
        hold.onStart(service.latestStartId, byHold = true)
        stuck.complete(Unit)
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        service.started shouldBe true
        later.complete(Unit)
    }

    @Test
    fun `a hold that couldn't start the service still runs the request, and the next request holds`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        service.startable = false
        hold.during { "played" } shouldBe "played"
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        service.started shouldBe false

        service.startable = true
        hold.during { }
        hold.onStart(service.latestStartId, byHold = true)
        service.started shouldBe true
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        service.started shouldBe false
    }

    @Test
    fun `a start reported after the request has settled stops the service`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        hold.during { }
        advanceTimeBy(RequestHold.SETTLE_MS + 1)
        hold.onStart(service.latestStartId, byHold = true)

        service.started shouldBe false
    }

    @Test
    fun `a later start, as Media3 makes to play, keeps the service started past the hold`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        hold.during { }
        hold.onStart(service.latestStartId, byHold = true)
        startForPlayback(service, hold)
        advanceTimeBy(RequestHold.SETTLE_MS + 1)

        service.started shouldBe true
    }

    @Test
    fun `a service already started for playback is left started by a request that plays nothing`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        startForPlayback(service, hold)

        shouldThrow<UnsupportedOperationException> { hold.during { throw UnsupportedOperationException("Nothing to play") } }
        advanceTimeBy(RequestHold.SETTLE_MS + 1)

        service.started shouldBe true
    }

    @Test
    fun `a playback start reported before the hold's keeps the service started past the hold`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)

        launch { hold.during { } }
        service.start()
        val playbackStart = service.latestStartId
        runCurrent()
        hold.onStart(playbackStart, byHold = false)
        hold.onStart(service.latestStartId, byHold = true)
        advanceTimeBy(RequestHold.SETTLE_MS + 1)

        service.started shouldBe true
    }

    @Test
    fun `once Media3 has stopped the service, a request holds it again`() = runTest {
        val service = FakeService()
        val hold = holdOn(service)
        startForPlayback(service, hold)
        service.started = false
        hold.onStopped()

        hold.during { }
        hold.onStart(service.latestStartId, byHold = true)
        service.started shouldBe true
        advanceTimeBy(RequestHold.SETTLE_MS + 1)

        service.started shouldBe false
    }
}
