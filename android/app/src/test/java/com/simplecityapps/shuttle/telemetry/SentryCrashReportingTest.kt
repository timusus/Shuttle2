package com.simplecityapps.shuttle.telemetry

import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import io.sentry.Breadcrumb
import io.sentry.SentryEvent
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.SentryException
import org.junit.Test

class SentryCrashReportingTest {
    @Test
    fun `the message and each exception value are scrubbed`() {
        val event = SentryEvent().apply {
            message = Message().apply {
                formatted = "Failed https://music.example.com/Items?api_key=abc"
                message = "Failed %s"
                params = listOf("Tims-NAS.local")
            }
            exceptions = listOf(
                SentryException().apply { value = "Failed to connect to homeserver/192.168.1.5:8096" },
                SentryException().apply { value = null }
            )
        }

        val scrubbed = SentryCrashReporting.scrub(event)

        scrubbed.message?.formatted shouldBe "Failed <url>"
        scrubbed.message?.message shouldBe "Failed %s"
        scrubbed.message?.params shouldBe listOf("<host>")
        scrubbed.exceptions?.map { it.value } shouldBe listOf("Failed to connect to <host>/<ip>", null)
    }

    @Test
    fun `request tags extras contexts and breadcrumbs are scrubbed`() {
        val event = SentryEvent().apply {
            request = Request().apply {
                url = "https://music.example.com/library?X-Plex-Token=SECRET"
                queryString = "u=tim&t=abc&s=salt&p=enc:pw&api_key=KEY"
                headers = mutableMapOf("Referer" to "http://192.168.1.5:8096/web")
            }
            setTag("server", "Tims-NAS.local")
            setExtra("path", "/storage/emulated/0/Music/song.flac")
            contexts.put("custom", mapOf("endpoint" to "http://homeserver:8096/Items?api_key=KEY"))
            breadcrumbs = listOf(
                Breadcrumb("opened /storage/emulated/0/Music/song.flac").apply { setData("url", "https://x.example.com/a?token=T") }
            )
        }

        val scrubbed = SentryCrashReporting.scrub(event)

        scrubbed.request?.url shouldBe "<url>"
        scrubbed.request?.queryString shouldBe "u=<redacted>&t=<redacted>&s=<redacted>&p=<redacted>&api_key=<redacted>"
        scrubbed.request?.headers?.get("Referer") shouldBe "<url>"
        scrubbed.tags?.get("server") shouldBe "<host>"
        scrubbed.extras?.get("path") shouldBe "<path>"
        (scrubbed.contexts["custom"] as Map<*, *>)["endpoint"] shouldBe "<url>"
        scrubbed.breadcrumbs?.single()?.message shouldBe "opened <path>"
        scrubbed.breadcrumbs?.single()?.data?.get("url") shouldBe "<url>"
    }

    @Test
    fun `a breadcrumb is scrubbed on its own`() {
        val crumb = SentryCrashReporting.scrub(Breadcrumb("GET api_key=KEY from Tims-NAS.local"))

        crumb.message shouldBe "GET api_key=<redacted> from <host>"
    }

    @Test
    fun `a failed server request keeps its status and route through the scrubber`() {
        val error = RemoteServiceHttpError(HttpStatusCode.InternalServerError, path = "/tims-plex/playlists/*/items")
        val event = SentryEvent().apply { error.tags().forEach(::setTag) }

        SentryCrashReporting.scrub(event).tags shouldBe mapOf("http_status" to "500", "http_route" to "* playlists * items")
    }

    @Test
    fun `build channel comes from the installer`() {
        SentryCrashReporting.buildChannel("com.android.vending", debug = false) shouldBe "play"
        SentryCrashReporting.buildChannel(null, debug = false) shouldBe "sideload"
        SentryCrashReporting.buildChannel("com.android.vending", debug = true) shouldBe "debug"
    }

    @Test
    fun `an event without a message or exceptions passes through`() {
        val event = SentryEvent()

        SentryCrashReporting.scrub(event) shouldBe event
    }
}
