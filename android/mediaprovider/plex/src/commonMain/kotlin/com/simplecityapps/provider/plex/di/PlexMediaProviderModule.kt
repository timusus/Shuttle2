package com.simplecityapps.provider.plex.di

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.FavouriteWriter
import com.simplecityapps.mediaprovider.MediaProviderTypeKey
import com.simplecityapps.mediaprovider.PlaybackReporter
import com.simplecityapps.mediaprovider.RemoteArtworkProvider
import com.simplecityapps.mediaprovider.ServerPlaylistWriter
import com.simplecityapps.mediaprovider.server.PinAuthentication
import com.simplecityapps.mediaprovider.server.ServerAuthentication
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.mediaprovider.server.ServerStrings
import com.simplecityapps.mediaprovider.server.SessionCheck
import com.simplecityapps.provider.plex.PlexAuthenticationManager
import com.simplecityapps.provider.plex.PlexFavouriteWriter
import com.simplecityapps.provider.plex.PlexMediaProvider
import com.simplecityapps.provider.plex.PlexPinAuthentication
import com.simplecityapps.provider.plex.PlexPlaybackReporter
import com.simplecityapps.provider.plex.PlexPlaylistWriter
import com.simplecityapps.provider.plex.PlexRemoteArtworkProvider
import com.simplecityapps.provider.plex.PlexServerAuthentication
import com.simplecityapps.provider.plex.PlexStrings
import com.simplecityapps.provider.plex.http.FavouriteService
import com.simplecityapps.provider.plex.http.ItemsService
import com.simplecityapps.provider.plex.http.PlaybackReportingService
import com.simplecityapps.provider.plex.http.PlaylistService
import com.simplecityapps.provider.plex.http.TranscodeService
import com.simplecityapps.provider.plex.http.UserService
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.persistence.SourceStateStore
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
 * The Plex services, sign-in, sync, playback reporting, transcode sessions and artwork. Each platform supplies the `PlexHttpClient`
 * (PlexAndroidModule on Android), a [ServerStrings] and a [PlexStrings].
 */
@ContributesTo(AppScope::class)
@BindingContainer
class PlexMediaProviderModule {
    @Provides
    @SingleIn(AppScope::class)
    fun provideUserService(@Named("PlexHttpClient") httpClient: HttpClient): UserService = UserService(httpClient)

    @Provides
    @SingleIn(AppScope::class)
    fun provideItemsService(@Named("PlexHttpClient") httpClient: HttpClient): ItemsService = ItemsService(httpClient)

    @Provides
    @SingleIn(AppScope::class)
    fun providePlaybackReportingService(@Named("PlexHttpClient") httpClient: HttpClient): PlaybackReportingService = PlaybackReportingService(httpClient)

    @Provides
    @SingleIn(AppScope::class)
    fun provideTranscodeService(@Named("PlexHttpClient") httpClient: HttpClient): TranscodeService = TranscodeService(httpClient)

    @Provides
    @SingleIn(AppScope::class)
    @Named("PlexCredentialStore")
    fun provideCredentialStore(securePreferenceManager: SecurePreferenceManager): ServerCredentialStore = ServerCredentialStore(securePreferenceManager, prefix = "plex", addressKey = "plex_host")

    @Provides
    @SingleIn(AppScope::class)
    fun providePlexAuthenticationManager(
        userService: UserService,
        @Named("PlexCredentialStore") credentialStore: ServerCredentialStore,
        clientIdentity: ClientIdentity
    ): PlexAuthenticationManager = PlexAuthenticationManager(userService, credentialStore, clientIdentity)

    @Provides
    @SingleIn(AppScope::class)
    fun providePlexMediaProvider(
        strings: ServerStrings,
        plexStrings: PlexStrings,
        authenticationManager: PlexAuthenticationManager,
        itemsService: ItemsService,
        clock: Clock,
        sourceState: SourceStateStore
    ): PlexMediaProvider = PlexMediaProvider(strings, plexStrings, authenticationManager, itemsService, clock, sourceState)

    @Provides
    @SingleIn(AppScope::class)
    fun provideFavouriteService(@Named("PlexHttpClient") httpClient: HttpClient): FavouriteService = FavouriteService(httpClient)

    @Provides
    @IntoSet
    fun provideFavouriteWriter(writer: PlexFavouriteWriter): FavouriteWriter = writer

    @Provides
    @SingleIn(AppScope::class)
    fun providePlaylistService(@Named("PlexHttpClient") httpClient: HttpClient): PlaylistService = PlaylistService(httpClient)

    @Provides
    @IntoSet
    fun providePlaylistWriter(writer: PlexPlaylistWriter): ServerPlaylistWriter = writer

    @Provides
    @IntoSet
    fun providePlaybackReporter(reporter: PlexPlaybackReporter): PlaybackReporter = reporter

    @Provides
    @IntoSet
    fun provideRemoteArtworkProvider(provider: PlexRemoteArtworkProvider): RemoteArtworkProvider = provider

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Plex)
    fun provideServerAuthentication(authentication: PlexServerAuthentication): ServerAuthentication = authentication

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Plex)
    fun providePinAuthentication(authentication: PlexPinAuthentication): PinAuthentication = authentication

    @Provides
    @IntoMap
    @MediaProviderTypeKey(MediaProviderType.Plex)
    fun provideSessionCheck(
        authenticationManager: PlexAuthenticationManager,
        itemsService: ItemsService
    ): SessionCheck = SessionCheck(authenticationManager.credentialStore) { address, credentials -> itemsService.sections(address, credentials.accessToken) }
}
