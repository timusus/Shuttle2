package com.simplecityapps.mediaprovider.server.mediabrowser

import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.ServerProbe
import com.simplecityapps.mediaprovider.server.probeServer
import com.simplecityapps.networking.networkResult
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.server.ServerConnectionStore
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Jellyfin's and Emby's probe, over the identity either serves without a session. */
class MediaBrowserServerProbe(
    private val client: HttpClient,
    private val serverConnections: ServerConnectionStore
) : ServerProbe {
    override suspend fun probe(address: String): ProbeVerdict = probeServer(
        address = address,
        serverConnections = serverConnections,
        request = { client.networkResult<PublicSystemInfo> { get("${address.trimEnd('/')}/System/Info/Public") } },
        verdict = ::verdict
    )

    private fun verdict(info: PublicSystemInfo): ProbeVerdict {
        if (info.id == null || info.version == null) return ProbeVerdict.NotAMediaServer
        // Jellyfin names its product; Emby is seen to send none, but may name itself
        val type = when {
            info.productName == "Jellyfin Server" -> MediaProviderType.Jellyfin
            info.productName == null || info.productName.contains("Emby", ignoreCase = true) -> MediaProviderType.Emby
            else -> return ProbeVerdict.NotAMediaServer
        }
        return ProbeVerdict.Found(type, info.serverName, info.version)
    }
}

@Serializable
private data class PublicSystemInfo(
    @SerialName("Id") val id: String? = null,
    @SerialName("ServerName") val serverName: String? = null,
    @SerialName("Version") val version: String? = null,
    @SerialName("ProductName") val productName: String? = null
)
