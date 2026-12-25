package com.simplecityapps.provider.emby.di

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
import com.simplecityapps.provider.emby.EmbyAuthenticationManager
import com.simplecityapps.provider.emby.EmbyMediaProvider
import com.simplecityapps.provider.emby.EmbyRemoteArtworkProvider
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
 * The Emby services, sign-in, sync, playback reporting and artwork. Each platform supplies the
 * `EmbyHttpClient` and the `EmbyCredentialStore` (EmbyAndroidModule on Android), and a [ServerStrings].
 */
@ContributesTo(AppScope::class)
@BindingContainer
class EmbyMediaProviderModule {
    @Provides
    @SingleIn(AppScope::class)
    @Named("EmbyItemsService")
    fun provideItemsService(
        @Named("EmbyHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): ItemsService = ItemsService(httpClient, MediaBrowserServer.Emby, clientIdentity)

    @Provides
    @SingleIn(AppScope::class)
    @Named("EmbyTranscodeService")
    fun provideTranscodeService(@Named("EmbyHttpClient") httpClient: HttpClient): MediaBrowserTranscodeService = MediaBrowserTranscodeService(httpClient)

    @Provides
    @SingleIn(AppScope::class)
    fun provideEmbyAuthenticationManager(
        @Named("EmbyHttpClient") httpClient: HttpClient,
        @Named("EmbyCredentialStore") credentialStore: ServerCredentialStore,
        clientIdentity: ClientIdentity,
        streamProfile: StreamProfile
    ): EmbyAuthenticationManager = EmbyAuthenticationManager(httpClient, credentialStore, clientIdentity, streamProfile)

    @Provides
    @SingleIn(AppScope::class)
    fun provideEmbyMediaProvider(
        strings: ServerStrings,
        authenticationManager: EmbyAuthenticationManager,
        @Named("EmbyItemsService") itemsService: ItemsService,
        clock: Clock,
        sourceState: SourceStateStore
    ): EmbyMediaProvider = EmbyMediaProvider(strings, authenticationManager, itemsService, clock, sourceState)

    @Provides
    @IntoSet
    fun provideFavouriteWriter(
        authenticationManager: EmbyAuthenticationManager,
        @Named("EmbyHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): FavouriteWriter = MediaBrowserFavouriteWriter(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun provideSimilarSongsProvider(
        authenticationManager: EmbyAuthenticationManager,
        @Named("EmbyHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): SimilarSongsProvider = MediaBrowserSimilarSongsProvider(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun providePlaylistWriter(
        authenticationManager: EmbyAuthenticationManager,
        @Named("EmbyHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): ServerPlaylistWriter = MediaBrowserPlaylistWriter(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun providePlaybackReporter(
        authenticationManager: EmbyAuthenticationManager,
        @Named("EmbyHttpClient") httpClient: HttpClient,
        clientIdentity: ClientIdentity
    ): PlaybackReporter = MediaBrowserPlaybackReporter(authenticationManager, httpClient, clientIdentity)

    @Provides
    @IntoSet
    fun provideRemoteArtworkProvider(provider: EmbyRemoteArtworkProvider): RemoteArtworkProvider = provider

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Emby)
    fun provideServerAuthentication(authenticationManager: EmbyAuthenticationManager): ServerAuthentication = MediaBrowserServerAuthentication(authenticationManager)

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Emby)
    fun provideSessionCheck(authenticationManager: EmbyAuthenticationManager): SessionCheck = authenticationManager.sessionCheck

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Emby)
    fun provideServerProbe(
        @Named("EmbyHttpClient") httpClient: HttpClient,
        serverConnections: ServerConnectionStore
    ): ServerProbe = MediaBrowserServerProbe(httpClient, serverConnections)
}
