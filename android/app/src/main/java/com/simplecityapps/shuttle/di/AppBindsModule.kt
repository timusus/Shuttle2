package com.simplecityapps.shuttle.di

import com.simplecityapps.mediaprovider.ServerStreamPolicy
import com.simplecityapps.shuttle.appinitializers.ActivationInitializer
import com.simplecityapps.shuttle.appinitializers.AppInitializer
import com.simplecityapps.shuttle.appinitializers.AppearanceInitializer
import com.simplecityapps.shuttle.appinitializers.DownloadsInitializer
import com.simplecityapps.shuttle.appinitializers.EntitlementInitializer
import com.simplecityapps.shuttle.appinitializers.FavouriteSyncInitializer
import com.simplecityapps.shuttle.appinitializers.InitializerKey
import com.simplecityapps.shuttle.appinitializers.InstallDefaultsInitializer
import com.simplecityapps.shuttle.appinitializers.LibraryScanInitializer
import com.simplecityapps.shuttle.appinitializers.MediaProviderInitializer
import com.simplecityapps.shuttle.appinitializers.PlaybackInitializer
import com.simplecityapps.shuttle.appinitializers.PlaybackReportingInitializer
import com.simplecityapps.shuttle.appinitializers.PodcastsPromoInitializer
import com.simplecityapps.shuttle.appinitializers.QueueSizeTagInitializer
import com.simplecityapps.shuttle.appinitializers.ScrobblingInitializer
import com.simplecityapps.shuttle.appinitializers.SearchIndexInitializer
import com.simplecityapps.shuttle.appinitializers.ShortcutInitializer
import com.simplecityapps.shuttle.appinitializers.TelemetryInitializer
import com.simplecityapps.shuttle.appinitializers.TimberInitializer
import com.simplecityapps.shuttle.appinitializers.WidgetInitializer
import com.simplecityapps.shuttle.backup.LibraryBackupManager
import com.simplecityapps.shuttle.entitlement.EntitledServerStreamPolicy
import com.simplecityapps.shuttle.sources.DefaultMediaSources
import com.simplecityapps.shuttle.sources.SafScannerFolderStore
import com.simplecityapps.shuttle.ui.screens.settings.backup.LibraryBackupFlow
import com.simplecityapps.shuttle.ui.screens.sources.MediaSources
import com.simplecityapps.shuttle.ui.screens.sources.ScannerFolderStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap

@ContributesTo(AppScope::class)
@BindingContainer
abstract class AppBindsModule {
    @Binds
    abstract fun bindLibraryBackupFlow(impl: LibraryBackupManager): LibraryBackupFlow

    @Binds
    abstract fun bindServerStreamPolicy(impl: EntitledServerStreamPolicy): ServerStreamPolicy

    @Binds
    abstract fun bindMediaSources(impl: DefaultMediaSources): MediaSources

    @Binds
    abstract fun bindScannerFolderStore(impl: SafScannerFolderStore): ScannerFolderStore

    // Keyed by class, so AppInitializers builds each in its startup phase (see startupPhase) rather than at inject.

    @Binds
    @IntoMap
    @InitializerKey(TelemetryInitializer::class)
    abstract fun provideTelemetryInitializer(bind: TelemetryInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(TimberInitializer::class)
    abstract fun provideTimberInitializer(bind: TimberInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(PlaybackInitializer::class)
    abstract fun providePlaybackInitializer(bind: PlaybackInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(PlaybackReportingInitializer::class)
    abstract fun providePlaybackReportingInitializer(bind: PlaybackReportingInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(ScrobblingInitializer::class)
    abstract fun provideScrobblingInitializer(bind: ScrobblingInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(WidgetInitializer::class)
    abstract fun provideWidgetInitializer(bind: WidgetInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(ActivationInitializer::class)
    abstract fun provideActivationInitializer(bind: ActivationInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(QueueSizeTagInitializer::class)
    abstract fun provideQueueSizeTagInitializer(bind: QueueSizeTagInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(MediaProviderInitializer::class)
    abstract fun provideMediaProviderInitializer(bind: MediaProviderInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(LibraryScanInitializer::class)
    abstract fun provideLibraryScanInitializer(bind: LibraryScanInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(InstallDefaultsInitializer::class)
    abstract fun provideInstallDefaultsInitializer(bind: InstallDefaultsInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(EntitlementInitializer::class)
    abstract fun provideEntitlementInitializer(bind: EntitlementInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(PodcastsPromoInitializer::class)
    abstract fun providePodcastsPromoInitializer(bind: PodcastsPromoInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(ShortcutInitializer::class)
    abstract fun provideShortcutInitializer(bind: ShortcutInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(DownloadsInitializer::class)
    abstract fun provideDownloadsInitializer(bind: DownloadsInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(AppearanceInitializer::class)
    abstract fun provideAppearanceInitializer(bind: AppearanceInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(SearchIndexInitializer::class)
    abstract fun provideSearchIndexInitializer(bind: SearchIndexInitializer): AppInitializer

    @Binds
    @IntoMap
    @InitializerKey(FavouriteSyncInitializer::class)
    abstract fun provideFavouriteSyncInitializer(bind: FavouriteSyncInitializer): AppInitializer
}
