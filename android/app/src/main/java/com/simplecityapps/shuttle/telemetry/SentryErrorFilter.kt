package com.simplecityapps.shuttle.telemetry

import com.simplecityapps.imageloading.coil.ArtworkNotFoundException
import com.simplecityapps.networking.retrofit.error.NetworkError
import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import com.simplecityapps.playback.isExpectedPlaybackFailure
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLHandshakeException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Decides which logged (handled) errors reach Sentry. Cancellation and conditions of the user's network, server, files
 * or permissions aren't bugs, and would swamp the error quota. Modelled on Shuttle Podcasts' `SentryNoiseFilter` and
 * `SentryFingerprintCap`.
 */
class SentryErrorFilter(
    private val perFingerprintCap: Int = PER_FINGERPRINT_CAP
) {
    private val counts = ConcurrentHashMap<String, AtomicInteger>()

    /** True when [throwable] should be sent: not noise, and its fingerprint has not hit the per-session cap. */
    fun shouldReport(throwable: Throwable): Boolean {
        if (isNoise(throwable)) return false
        return counts.getOrPut(fingerprint(throwable)) { AtomicInteger() }.incrementAndGet() <= perFingerprintCap
    }

    /** Crashes and ANRs (fatal) always pass; a handled error passes per [shouldReport]. */
    fun allows(event: SentryEvent): Boolean {
        val throwable = event.throwable
        return event.level == SentryLevel.FATAL || throwable == null || shouldReport(throwable)
    }

    companion object {
        const val PER_FINGERPRINT_CAP = 3

        private val HTTP_AUTH_FAILURE = Regex("""\b(401|403)\b|Unauthorized|Forbidden""")

        fun isNoise(throwable: Throwable): Boolean = throwable.isExpectedPlaybackFailure() ||
            generateSequence(throwable) { it.cause?.takeIf { cause -> cause !== it } }.take(10).any { it.isNoiseLink() }

        // Exception type plus its top frame: the same bug is one fingerprint whatever its message says
        fun fingerprint(throwable: Throwable): String {
            val frame = throwable.stackTrace.firstOrNull()
            return "${throwable.javaClass.name}@${frame?.className}.${frame?.methodName}:${frame?.lineNumber}"
        }

        private fun Throwable.isNoiseLink(): Boolean = this is CancellationException ||
            this is UnknownHostException ||
            this is SocketTimeoutException ||
            this is SocketException ||
            this is SSLHandshakeException ||
            this is NetworkError ||
            this is ArtworkNotFoundException ||
            // By name: ImageDecoder is newer than minSdk
            javaClass.name.endsWith("ImageDecoder\$DecodeException") ||
            isHttpAuthFailure() ||
            javaClass.simpleName == "TimeoutCancellationException" ||
            javaClass.simpleName.endsWith("TimeoutException")

        // The providers throw RemoteServiceHttpError (usually no message); Ktor's ClientRequestException and
        // OkHttp/Retrofit-style exceptions carry the status in the message
        private fun Throwable.isHttpAuthFailure(): Boolean {
            if (this is RemoteServiceHttpError) return httpStatusCode.value == 401 || httpStatusCode.value == 403
            val name = javaClass.simpleName
            val http = name == "ClientRequestException" || name == "HttpException" || name.endsWith("ResponseException")
            return http && message?.let(HTTP_AUTH_FAILURE::containsMatchIn) == true
        }
    }
}
