package com.simplecityapps.provider.plex

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.server.AccountServer
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.ServerAddressFailure
import com.simplecityapps.mediaprovider.server.ServerConnection
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.mediaprovider.server.ServerRejectedToken
import com.simplecityapps.mediaprovider.server.ServerUnreachable
import com.simplecityapps.mediaprovider.server.ServersNotShared
import com.simplecityapps.mediaprovider.server.SignInPin
import com.simplecityapps.mediaprovider.server.TranscodeCodec
import com.simplecityapps.mediaprovider.server.TriedConnection
import com.simplecityapps.mediaprovider.server.TriedKind
import com.simplecityapps.mediaprovider.server.checkSession
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.provider.plex.http.PLEX_PLATFORM
import com.simplecityapps.provider.plex.http.PLEX_TOKEN
import com.simplecityapps.provider.plex.http.UserService
import com.simplecityapps.provider.plex.http.formUrlEncode
import com.simplecityapps.provider.plex.http.plexClientHeaders
import com.simplecityapps.provider.plex.http.redactToken
import com.simplecityapps.shuttle.analytics.ConnectionKind
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.Song
import io.ktor.http.Url

class PlexAuthenticationManager(
    private val userService: UserService,
    val credentialStore: ServerCredentialStore,
    private val clientIdentity: ClientIdentity
) {
    private val logger = Logger.tagged("PlexAuthenticationManager")

    fun getAuthenticatedCredentials(): AuthenticatedCredentials? = credentialStore.authenticatedCredentials

    fun setAddress(address: String) {
        credentialStore.address = address
    }

    fun getAddress(): String? = credentialStore.address

    /** Forgets this server's address, saved login and session. */
    fun forgetServer() = credentialStore.clear()

    /** [result], after signing out when the server rejected [credentials] with a 401. */
    fun <T : Any> checkSession(
        credentials: AuthenticatedCredentials,
        result: NetworkResult<T>
    ): NetworkResult<T> = credentialStore.checkSession(credentials, result)

    /** A new plex.tv sign-in PIN, with the web sign-in that approves it on this device. */
    suspend fun createPin(): Result<SignInPin> = userService.createPin().toResult().map { pin ->
        logger.debug { "createPin: pin ${pin.id}, expires in ${pin.expiresIn}s" }
        SignInPin(
            id = pin.id,
            code = pin.code,
            authUrl = authUrl(pin.code),
            linkUrl = LINK_URL,
            expiresInSeconds = pin.expiresIn ?: DEFAULT_PIN_EXPIRY_SECONDS
        )
    }

    /** The account's token once the user has approved [pin]; null while it's still waiting. */
    suspend fun checkPin(pin: SignInPin): Result<String?> = userService.pin(pin.id, pin.code).toResult().map { it.authToken?.takeIf(String::isNotEmpty) }

    /**
     * The Plex Media Servers on the account signed in with [accountToken], owned or shared, that have a token and an
     * address. Fails with [ServersNotShared] when there are servers but none has a token.
     */
    suspend fun servers(accountToken: String): Result<List<AccountServer>> = userService.resources(accountToken).toResult().mapCatching { resources ->
        logger.debug { "servers: ${resources.size} resources" }
        val serverResources = resources.filter { it.isServer }
        if (serverResources.isNotEmpty() && serverResources.all { it.accessToken.isNullOrEmpty() }) throw ServersNotShared()
        serverResources.mapNotNull { resource ->
            resource.connections.forEach { logger.debug { "${resource.name}: ${redactToken(it.uri)} local=${it.local} relay=${it.relay}" } }
            val token = resource.accessToken?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            AccountServer(
                id = resource.clientIdentifier,
                name = resource.name,
                owned = resource.owned,
                accessToken = token,
                connections = resource.connections.map { ServerConnection(it.uri, it.local, it.relay, it.address, it.port) }
            ).takeIf { it.connections.isNotEmpty() }
        }
    }

    /** Whether [server] is the one signed in now: its id is the saved session's, or one of its connections is the saved address. */
    fun isSignedInTo(server: AccountServer): Boolean {
        if (credentialStore.authenticatedCredentials?.userId == server.id) return true
        val address = credentialStore.address ?: return false
        return server.connections.any { connection -> connection.matches(address) }
    }

    /**
     * Saves the first of [server]'s connections to answer, in [orderConnections]' order, as the address, and the server's
     * own token as the session; a shared server rejects the account's. The session's user id is the server's id, so a
     * later sign-in can tell it's the same server whichever of its connections answers. Any password saved by the old
     * plex.tv sign-in is forgotten. Succeeds with the kind of connection chosen. Fails, leaving the saved server alone,
     * when none of them answers or ([ServerRejectedToken]) the one that does rejects the token.
     */
    suspend fun connect(server: AccountServer): Result<ConnectionKind?> {
        // The user named the server, and these logs can reach crash reports
        logger.debug { "connect(server: ${server.id})" }
        val uri = firstReachable(server.connections) { uri -> userService.isReachable(uri) }
            ?: run {
                logger.debug { "connect: no connection to ${server.id} answered" }
                return Result.failure(ServerUnreachable(server.name, orderConnections(server.connections).map(::triedConnection).distinct()))
            }
        logger.debug { "connect: chose ${redactToken(uri)}" }
        // Only a refusal stops sign-in: a check that gets no usable answer says nothing about the token
        if (userService.acceptsToken(uri, server.accessToken) == PlexAddressError.NotAccepted) {
            return Result.failure(ServerRejectedToken(server.name))
        }
        save(server, uri)
        return Result.success(connectionKindOf(server.connections, uri))
    }

    /**
     * Saves [address], a full URL, as the address of whichever of [servers] answers there (found by its `/identity`,
     * so it needn't be the one that failed), with that server's own token. Fails with a [ServerAddressFailure]: nothing
     * answered, the server isn't on the account, or it rejected the account's token for it.
     */
    suspend fun connectAt(servers: List<AccountServer>, address: String): Result<AccountServer> {
        logger.debug { "connectAt(${redactToken(address)})" }
        val machineId = userService.identity(address) ?: return Result.failure(ServerAddressFailure(PlexAddressError.NoAnswer))
        val server = servers.firstOrNull { it.id == machineId } ?: return Result.failure(ServerAddressFailure(PlexAddressError.NotOnAccount))
        userService.acceptsToken(address, server.accessToken)?.let { return Result.failure(ServerAddressFailure(it)) }
        save(server, address)
        return Result.success(server)
    }

    private fun save(server: AccountServer, address: String) {
        credentialStore.address = address
        credentialStore.loginCredentials = null
        credentialStore.authenticatedCredentials = AuthenticatedCredentials(server.accessToken, server.id)
    }

    private fun triedConnection(connection: ServerConnection) = TriedConnection(
        kind = when {
            connection.relay -> TriedKind.Relay
            connection.local -> TriedKind.Local
            else -> TriedKind.Remote
        },
        host = if (connection.relay) null else connection.address ?: runCatching { Url(connection.uri).host }.getOrNull()
    )

    /** Plex's web sign-in, which approves [code] for this client once the user signs in. */
    private fun authUrl(code: String): String = "$AUTH_URL#?" +
        listOf(
            "clientID" to clientIdentity.id,
            "code" to code,
            "context[device][product]" to clientIdentity.clientName
        ).joinToString("&") { (name, value) -> "${formUrlEncode(name)}=${formUrlEncode(value)}" }

    fun buildPlexPath(
        song: Song,
        authenticatedCredentials: AuthenticatedCredentials
    ): String? {
        if (credentialStore.address == null) {
            logger.warn { "Invalid plex address (${credentialStore.address})" }
            return null
        }

        return "${credentialStore.address}${song.externalId}" +
            "?X-Plex-Token=${authenticatedCredentials.accessToken}" +
            "&X-Plex-Client-Identifier=${clientIdentity.id}" +
            "&X-Plex-Device=$PLEX_PLATFORM"
    }

    /**
     * An HLS stream of [song] transcoded to [codec] (AAC or MP3) at up to [maxBitrateKbps], from Plex's universal
     * transcoder. HLS keeps the transcode seekable. The client identity goes in the query, since the player's requests
     * don't carry the `X-Plex-*` headers; the profile extra asks for [codec] in MPEG-TS whatever profile the server picks
     * for the client.
     * [session] names the transcode on the server and is its `X-Plex-Session-Identifier`. Null when the address or the
     * song's ratingKey is missing.
     */
    fun buildPlexTranscodePath(
        song: Song,
        authenticatedCredentials: AuthenticatedCredentials,
        maxBitrateKbps: Int,
        session: String,
        codec: TranscodeCodec = TranscodeCodec.Aac
    ): String? {
        val address = credentialStore.address ?: run {
            logger.warn { "Invalid plex address (null)" }
            return null
        }
        val ratingKey = plexRatingKey(song.path) ?: run {
            logger.warn { "No plex ratingKey for song ${song.id}" }
            return null
        }
        val query = linkedMapOf(
            "path" to "$METADATA_PATH$ratingKey",
            "protocol" to "hls",
            "directPlay" to "0",
            "directStream" to "0",
            "musicBitrate" to maxBitrateKbps.toString(),
            "session" to session,
            "X-Plex-Session-Identifier" to session,
            "X-Plex-Client-Profile-Extra" to "add-transcode-target(type=musicProfile&context=streaming&protocol=hls&container=mpegts&audioCodec=${codec.codec})"
        ) + plexClientHeaders(clientIdentity) + (PLEX_TOKEN to authenticatedCredentials.accessToken)

        return "$address/music/:/transcode/universal/start.m3u8?" +
            query.entries.joinToString("&") { (name, value) -> "$name=${formUrlEncode(value)}" }
    }

    /** A single-file MP3 transcode for downloads: Media3's downloader saves one URL as one item, and Plex answers 400 to a session identifier other than the track's last one. */
    fun buildPlexProgressiveTranscodePath(
        song: Song,
        authenticatedCredentials: AuthenticatedCredentials,
        bitrateKbps: Int,
        sessionIdentifier: String
    ): String? = progressiveTranscodePath(
        song = song,
        authenticatedCredentials = authenticatedCredentials,
        bitrateKbps = bitrateKbps,
        context = "static",
        extra = mapOf("session" to "$sessionIdentifier-download", "X-Plex-Session-Identifier" to sessionIdentifier)
    )

    /**
     * A single-file MP3 stream of [song] transcoded at up to [maxBitrateKbps], starting [startPositionMs] into it, for a
     * player with no HLS (iOS's engine). A progressive transcode has no length to seek in, so a seek opens a new one at
     * the position (Plex's `offset`, in seconds). [session] names the transcode on the server, so a re-open at another
     * position replaces it, and [sessionIdentifier] is its `X-Plex-Session-Identifier`. Null when the address or the
     * song's ratingKey is missing.
     */
    fun buildPlexProgressiveStreamPath(
        song: Song,
        authenticatedCredentials: AuthenticatedCredentials,
        maxBitrateKbps: Int,
        startPositionMs: Long = 0,
        session: String,
        sessionIdentifier: String
    ): String? = progressiveTranscodePath(
        song = song,
        authenticatedCredentials = authenticatedCredentials,
        bitrateKbps = maxBitrateKbps,
        context = "streaming",
        extra = buildMap {
            if (startPositionMs > 0) put("offset", offsetSeconds(startPositionMs))
            put("session", session)
            put("X-Plex-Session-Identifier", sessionIdentifier)
        }
    )

    private fun progressiveTranscodePath(
        song: Song,
        authenticatedCredentials: AuthenticatedCredentials,
        bitrateKbps: Int,
        context: String,
        extra: Map<String, String> = emptyMap()
    ): String? {
        val address = credentialStore.address ?: run {
            logger.warn { "Invalid plex address (null)" }
            return null
        }
        val ratingKey = plexRatingKey(song.path) ?: run {
            logger.warn { "No plex ratingKey for song ${song.id}" }
            return null
        }
        val query = linkedMapOf(
            "path" to "$METADATA_PATH$ratingKey",
            "protocol" to "http",
            "directPlay" to "0",
            "directStream" to "0",
            "musicBitrate" to bitrateKbps.toString()
        ) + extra + mapOf(
            "X-Plex-Client-Profile-Extra" to "add-transcode-target(type=musicProfile&context=$context&protocol=http&container=mp3&audioCodec=mp3)"
        ) + plexClientHeaders(clientIdentity) + (PLEX_TOKEN to authenticatedCredentials.accessToken)

        return "$address/music/:/transcode/universal/start.mp3?" +
            query.entries.joinToString("&") { (name, value) -> "$name=${formUrlEncode(value)}" }
    }

    /** [positionMs] as the seconds Plex's `offset` takes, to the millisecond. */
    private fun offsetSeconds(positionMs: Long): String = "${positionMs / 1000}.${(positionMs % 1000).toString().padStart(3, '0')}"

    private fun <T : Any> NetworkResult<T>.toResult(): Result<T> = when (this) {
        is NetworkResult.Success -> Result.success(body)
        is NetworkResult.Failure -> Result.failure(error)
    }

    private companion object {
        const val AUTH_URL = "https://app.plex.tv/auth"
        const val LINK_URL = "https://plex.tv/link"
        const val DEFAULT_PIN_EXPIRY_SECONDS = 900
    }
}
