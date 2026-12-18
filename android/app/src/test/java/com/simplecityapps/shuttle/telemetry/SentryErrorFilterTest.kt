package com.simplecityapps.shuttle.telemetry

import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Test

class SentryErrorFilterTest {
    @Test
    fun `connectivity and cancellation errors are dropped`() {
        val filter = SentryErrorFilter()

        listOf(
            CancellationException("job cancelled"),
            UnknownHostException("music.example.com"),
            SocketTimeoutException("timeout"),
            SocketException("Connection reset"),
            SSLHandshakeException("Trust anchor for certification path not found")
        ).map { filter.shouldReport(it) } shouldBe List(5) { false }
    }

    @Test
    fun `a noisy cause anywhere in the chain drops the error`() {
        SentryErrorFilter().shouldReport(IOException("sync failed", UnknownHostException("host"))) shouldBe false
    }

    @Test
    fun `an unauthorized or forbidden http error is dropped`() {
        val filter = SentryErrorFilter()

        filter.shouldReport(ClientRequestException("Client request(GET /Items) invalid: 401 Unauthorized")) shouldBe false
        filter.shouldReport(ClientRequestException("Client request(GET /Items) invalid: 403 Forbidden")) shouldBe false
        filter.shouldReport(ClientRequestException("Client request(GET /Items) invalid: 404 Not Found")) shouldBe true
    }

    @Test
    fun `a provider http error is dropped for 401 and 403 but reported for 500`() {
        val filter = SentryErrorFilter()

        filter.shouldReport(RemoteServiceHttpError(HttpStatusCode.Unauthorized)) shouldBe false
        filter.shouldReport(RemoteServiceHttpError(HttpStatusCode.Forbidden)) shouldBe false
        filter.shouldReport(RemoteServiceHttpError(HttpStatusCode.InternalServerError)) shouldBe true
    }

    @Test
    fun `a real failure is reported`() {
        SentryErrorFilter().shouldReport(IllegalStateException("bad queue")) shouldBe true
    }

    @Test
    fun `one fingerprint reports up to the cap then stops while others still report`() {
        val filter = SentryErrorFilter(perFingerprintCap = 2)

        val results = List(4) { filter.shouldReport(failAt1()) }
        val other = filter.shouldReport(failAt2())

        results shouldBe listOf(true, true, false, false)
        other shouldBe true
    }

    @Test
    fun `a fatal event always passes even for a noisy throwable`() {
        val event = SentryEvent(UnknownHostException("x")).apply { level = SentryLevel.FATAL }

        SentryErrorFilter().allows(event) shouldBe true
    }

    @Test
    fun `a handled event with a noisy throwable does not pass`() {
        SentryErrorFilter().allows(SentryEvent(UnknownHostException("x"))) shouldBe false
    }

    private fun failAt1() = IllegalStateException("same")

    private fun failAt2() = IllegalStateException("same")

    // Named like Ktor's, which the filter recognises by class name rather than a dependency
    private class ClientRequestException(message: String) : IOException(message)
}
