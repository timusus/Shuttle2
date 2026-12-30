package com.simplecityapps.shuttle.telemetry

import androidx.media3.common.PlaybackException
import com.simplecityapps.imageloading.coil.ArtworkNotFoundException
import com.simplecityapps.networking.retrofit.error.NetworkError
import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// PlaybackException reads the device clock when it's made
@RunWith(RobolectricTestRunner::class)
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

    @Test
    fun `an expected playback failure is dropped`() {
        val missing = PlaybackException("Source error", null, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)

        SentryErrorFilter().shouldReport(missing) shouldBe false
    }

    @Test
    fun `an unreachable server is dropped`() {
        SentryErrorFilter().shouldReport(NetworkError(hasInternetConnectivity = true, t = IOException("refused"))) shouldBe false
    }

    @Test
    fun `missing artwork is dropped`() {
        SentryErrorFilter().shouldReport(ArtworkNotFoundException()) shouldBe false
    }

    @Test
    fun `artwork Android can't decode is dropped`() {
        SentryErrorFilter().shouldReport(ImageDecoder.DecodeException()) shouldBe false
    }

    @Test
    fun `file and permission errors outside playback are reported`() {
        val filter = SentryErrorFilter()

        listOf(
            SecurityException("no grant"),
            FileNotFoundException("gone"),
            IllegalArgumentException("Failed to determine if a is child of b")
        ).map { filter.shouldReport(it) } shouldBe List(3) { true }
    }

    private fun failAt1() = IllegalStateException("same")

    private fun failAt2() = IllegalStateException("same")

    // Named like Ktor's, which the filter recognises by class name rather than a dependency
    private class ClientRequestException(message: String) : IOException(message)

    // Named like android.graphics.ImageDecoder's, which has no public constructor
    private class ImageDecoder {
        class DecodeException : IOException()
    }
}
