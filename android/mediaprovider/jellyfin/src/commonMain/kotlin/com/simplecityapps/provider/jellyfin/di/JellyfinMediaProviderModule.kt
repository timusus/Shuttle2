package com.simplecityapps.provider.jellyfin.di

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.FavouriteWriter
import com.simplecityapps.mediaprovider.MediaProviderTypeKey
import com.simplecityapps.mediaprovider.PlaybackReporter
import com.simplecityapps.mediaprovider.RemoteArtworkProvider
import com.simplecityapps.mediaprovider.ServerPlaylistWriter
import com.simplecityapps.mediaprovider.SimilarSongsProvider
import com.simplecityapps.mediaprovider.server.ServerAuthentication
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.mediaprovider.server.ServerProbe
import com.simplecityapps.mediaprovider.server.ServerStrings
import com.simplecityapps.mediaprovider.server.SessionCheck
import com.simplecityapps.mediaprovider.server.StreamProfile
import com.simplecityapps.mediaprovider.server.mediabrowser.ItemsService
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserFavouriteWriter
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserPlaybackReporter
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserPlaylistWriter
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserServer
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserServerAuthentication
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserServerProbe
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserSimilarSongsProvider
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserTranscodeService
import com.simplecityapps.provider.jellyfin.JellyfinAuthenticationManager
import com.simplecityapps.provider.jellyfin.JellyfinMediaProvider
import com.simplecityapps.provider.jellyfin.JellyfinRemoteArtworkProvider
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.SourceStateStore
import com.simplecityapps.shuttle.server.ServerConnectionStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import kotlin.time.Clock

/**
 * The Jellyfin services, sign-in, sync, playback reporting and artwork. Each platform supplies the
 * `JellyfinHttpClient` and the `JellyfinCredentialStore` (JellyfinAndroidModule on Android), and a [ServerStrings].
 */
@ContributesTo(AppScope::class)
@BindingContainer
class JellyfinMediaProviderModule {
    @Provides
    @SingleIn(AppScope::class)
    @Named("JellyfinItemsService")
    fun provideItemsService(
        @Named("JellyfinHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): ItemsService = ItemsService(httpClient, MediaBrowserServer.Jellyfin, clientIdentity)

    @Provides
    @SingleIn(AppScope::class)
    @Named("JellyfinTranscodeService")
    fun provideTranscodeService(@Named("JellyfinHttpClient") httpClient: HttpClient): MediaBrowserTranscodeService = MediaBrowserTranscodeService(httpClient)

    @Provides
    @SingleIn(AppScope::class)
    fun provideJellyfinAuthenticationManager(
        @Named("JellyfinHttpClient") httpClient: HttpClient,
        @Named("JellyfinCredentialStore") credentialStore: ServerCredentialStore,
        clientIdentity: ClientIdentity,
        streamProfile: StreamProfile
    ): JellyfinAuthenticationManager = JellyfinAuthenticationManager(httpClient, credentialStore, clientIdentity, streamProfile)

    @Provides
    @SingleIn(AppScope::class)
    fun provideJellyfinMediaProvider(
        strings: ServerStrings,
        authenticationManager: JellyfinAuthenticationManager,
        @Named("JellyfinItemsService") itemsService: ItemsService,
        clock: Clock,
        sourceState: SourceStateStore
    ): JellyfinMediaProvider = JellyfinMediaProvider(strings, authenticationManager, itemsService, clock, sourceState)

    @Provides
    @IntoSet
    fun provideFavouriteWriter(
        authenticationManager: JellyfinAuthenticationManager,
        @Named("JellyfinHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): FavouriteWriter = MediaBrowserFavouriteWriter(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun provideSimilarSongsProvider(
        authenticationManager: JellyfinAuthenticationManager,
        @Named("JellyfinHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): SimilarSongsProvider = MediaBrowserSimilarSongsProvider(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun providePlaylistWriter(
        authenticationManager: JellyfinAuthenticationManager,
        @Named("JellyfinHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): ServerPlaylistWriter = MediaBrowserPlaylistWriter(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun providePlaybackReporter(
        authenticationManager: JellyfinAuthenticationManager,
        @Named("JellyfinHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): PlaybackReporter = MediaBrowserPlaybackReporter(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun provideRemoteArtworkProvider(provider: JellyfinRemoteArtworkProvider): RemoteArtworkProvider = provider

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Jellyfin)
    fun provideServerAuthentication(authenticationManager: JellyfinAuthenticationManager): ServerAuthentication = MediaBrowserServerAuthentication(authenticationManager)

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Jellyfin)
    fun provideSessionCheck(authenticationManager: JellyfinAuthenticationManager): SessionCheck = authenticationManager.sessionCheck

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Jellyfin)
    fun provideServerProbe(
        @Named("JellyfinHttpClient") httpClient: HttpClient,
        serverConnections: ServerConnectionStore
    ): ServerProbe = MediaBrowserServerProbe(httpClient, serverConnections)
}
