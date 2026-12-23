package com.simplecityapps.provider.emby

import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserServerProbe
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.server.ServerConnectionStore
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

/** runBlocking, not runTest: virtual time would run the probe's timeout out before the fake server answers. */
class EmbyServerProbeTest {
    private val server = FixtureServer("emby")

    private val probe = MediaBrowserServerProbe(createHttpClient(server.engine), ServerConnectionStore(SecurePreferenceManager(InMemoryKeyValueStore())))

    @AfterTest
    fun tearDown() {
        server.close()
    }

    private fun answer(fixture: String): ProbeVerdict = runBlocking {
        server.respond("/System/Info/Public", fixture)
        probe.probe(server.address)
    }

    @Test
    fun `an Emby server is found with its name and version`() {
        answer("system_info_public.json") shouldBe ProbeVerdict.Found(MediaProviderType.Emby, "cellar", "4.8.11.0")
    }

    @Test
    fun `a Jellyfin server is found as Jellyfin`() {
        answer("jellyfin_system_info_public.json") shouldBe ProbeVerdict.Found(MediaProviderType.Jellyfin, "attic", "10.10.7")
    }
}
