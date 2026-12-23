package com.simplecityapps.provider.subsonic

import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.ServerProbe
import com.simplecityapps.mediaprovider.server.probeServer
import com.simplecityapps.provider.subsonic.http.SubsonicService
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.server.ServerConnectionStore
import dev.zacsweers.metro.Inject

/** Subsonic's probe: any `subsonic-response`, and OpenSubsonic's names the server software. */
class SubsonicServerProbe @Inject constructor(
    private val service: SubsonicService,
    private val serverConnections: ServerConnectionStore
) : ServerProbe {
    override suspend fun probe(address: String): ProbeVerdict = probeServer(
        address = address,
        serverConnections = serverConnections,
        request = { service.identify(address) },
        verdict = { ProbeVerdict.Found(MediaProviderType.Subsonic, name = it.type, version = it.serverVersion) }
    )
}
