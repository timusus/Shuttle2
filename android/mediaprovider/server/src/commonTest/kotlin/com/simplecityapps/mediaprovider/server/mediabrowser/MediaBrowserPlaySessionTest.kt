package com.simplecityapps.mediaprovider.server.mediabrowser

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.PlaybackSession
import com.simplecityapps.mediaprovider.StreamingPolicy
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.mediaprovider.server.StreamProfile
import com.simplecityapps.mediaprovider.server.bodyText
import com.simplecityapps.networking.S2Json
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.settings.StreamingSettings
import com.simplecityapps.shuttle.streaming.DeliveredFormats
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.http.Url
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

/** The `PlaySessionId` a play's streams are opened under, and the one its reports then name. */
class MediaBrowserPlaySessionTest {
    private class Rig(mediaBrowserServer: MediaBrowserServer) {
        val server = FixtureServer { "" }
        val clientIdentity = ClientIdentity(id = "device-1", clientName = "Shuttle2.0", version = "1.0", deviceName = "TestDevice")
        val authenticationManager = MediaBrowserAuthenticationManager(
            mediaBrowserServer,
            UserService(createHttpClient(server.engine), mediaBrowserServer, clientIdentity),
            ServerCredentialStore(SecurePreferenceManager(InMemoryKeyValueStore()), mediaBrowserServer.name.lowercase()).apply {
                address = server.address
                authenticatedCredentials = AuthenticatedCredentials(accessToken = "token123", userId = "user456", canDownload = false)
            },
            clientIdentity,
            StreamProfile.Ios
        )
        val provider = MediaBrowserStreamUrlProvider(
            authenticationManager,
            StreamingPolicy(StreamingSettings(SettingsStore(InMemoryKeyValueStore())), DeliveredFormats()) { false }
        )
        val reporter = MediaBrowserPlaybackReporter(authenticationManager, createHttpClient(server.engine), clientIdentity)
        val reportPaths = listOf("", "/Progress", "/Stopped").map { "${mediaBrowserServer.apiPrefix}/Sessions/Playing$it" }

        val song = Song(
            id = 1, name = "Song", albumArtist = null, artists = emptyList(), album = null, track = null, disc = null,
            duration = 180_000, date = null, genres = emptyList(), path = "${mediaBrowserServer.songPathPrefix}item789", size = 0, mimeType = "audio/flac",
            lastModified = null, lastPlayed = null, lastCompleted = null, playCount = 0, playbackPosition = 0, blacklisted = false,
            externalId = "item789", mediaProvider = mediaBrowserServer.type, lyrics = null, grouping = null, bitRate = 900,
            bitDepth = null, sampleRate = null, channelCount = null, audioCodec = "flac"
        )

        init {
            reportPaths.forEach { server.respond(it, code = 204, method = "POST") }
        }

        fun open(playId: String, startPositionMs: Long = 0): Url = Url(provider.streamUrl(song, startPositionMs, playId))

        /** Sends a start, progress and stop for [playId], and returns the session each named. */
        suspend fun reportedSessions(playId: String): List<String> {
            val session = PlaybackSession(song, playId)
            reporter.start(session, positionMs = 0)
            reporter.progress(session, positionMs = 10_000, paused = false)
            reporter.stop(session, positionMs = 20_000)
            return reportPaths.map { S2Json.decodeFromString<PlaybackReport>(server.requestsTo(it).last().bodyText).playSessionId }
        }
    }

    private val Url.playSessionId: String? get() = parameters["PlaySessionId"]

    @Test
    fun `an Emby stream re-opened part-way has a session of its own`() {
        with(Rig(MediaBrowserServer.Emby)) {
            open("play-1").playSessionId shouldBe "play-1"

            val seek = open("play-1", startPositionMs = 10_000)
            seek.parameters["StartTimeTicks"] shouldBe "100000000"
            seek.playSessionId shouldNotBe "play-1"

            open("play-1", startPositionMs = 10_000).playSessionId shouldNotBe seek.playSessionId
        }
    }

    @Test
    fun `reports name the session of the Emby stream opened last even once the play has ended`() = runTest {
        with(Rig(MediaBrowserServer.Emby)) {
            open("play-1")
            reportedSessions("play-1") shouldBe List(3) { "play-1" }

            val seek = open("play-1", startPositionMs = 10_000).playSessionId!!
            seek shouldNotBe "play-1"
            reportedSessions("play-1") shouldBe List(3) { seek }

            provider.endPlay("play-1")
            reportedSessions("play-1") shouldBe List(3) { seek }

            open("play-1")
            reportedSessions("play-1") shouldBe List(3) { "play-1" }
        }
    }

    @Test
    fun `two plays keep their own sessions`() = runTest {
        with(Rig(MediaBrowserServer.Emby)) {
            val first = open("play-1", startPositionMs = 10_000).playSessionId!!
            val second = open("play-2", startPositionMs = 10_000).playSessionId!!

            first shouldNotBe second
            first shouldNotBe "play-1"
            second shouldNotBe "play-2"
            reportedSessions("play-1") shouldBe List(3) { first }
            reportedSessions("play-2") shouldBe List(3) { second }
        }
    }

    @Test
    fun `Jellyfin keeps one session for a play`() = runTest {
        with(Rig(MediaBrowserServer.Jellyfin)) {
            open("play-1", startPositionMs = 10_000).playSessionId shouldBe "play-1"
            reportedSessions("play-1") shouldBe List(3) { "play-1" }
        }
    }
}
