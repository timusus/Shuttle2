package com.simplecityapps.localmediaprovider.local.di

import com.simplecityapps.localmediaprovider.local.data.room.database.MediaDatabase
import com.simplecityapps.localmediaprovider.local.favourites.FavouriteSender
import com.simplecityapps.localmediaprovider.local.repository.AlbumKeyMigration
import com.simplecityapps.localmediaprovider.local.repository.LibraryAlbumIndex
import com.simplecityapps.localmediaprovider.local.repository.LibraryCopies
import com.simplecityapps.localmediaprovider.local.repository.LocalAlbumArtistRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalAlbumRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalGenreRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalPlayHistoryRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalPlaylistRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalSmartPlaylistRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalSongRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalSuggestionsRepository
import com.simplecityapps.localmediaprovider.local.repository.PlaylistFileSync
import com.simplecityapps.localmediaprovider.local.repository.copyAvailability
import com.simplecityapps.localmediaprovider.local.repository.libraryAlbumIndex
import com.simplecityapps.mediaprovider.AggregateFavouriteWriter
import com.simplecityapps.mediaprovider.AggregateSimilarSongsProvider
import com.simplecityapps.mediaprovider.FavouriteWriter
import com.simplecityapps.mediaprovider.ImportedPlaylistStore
import com.simplecityapps.mediaprovider.MediaImportStrings
import com.simplecityapps.mediaprovider.MediaImporter
import com.simplecityapps.mediaprovider.MeteredNetwork
import com.simplecityapps.mediaprovider.ServerPlaylistSync
import com.simplecityapps.mediaprovider.ServerPlaylistWriter
import com.simplecityapps.mediaprovider.SimilarSongsProvider
import com.simplecityapps.mediaprovider.SongImportStateProvider
import com.simplecityapps.mediaprovider.repository.albums.AlbumRepository
import com.simplecityapps.mediaprovider.repository.artists.AlbumArtistRepository
import com.simplecityapps.mediaprovider.repository.genres.GenreRepository
import com.simplecityapps.mediaprovider.repository.playhistory.PlayHistoryRepository
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistRepository
import com.simplecityapps.mediaprovider.repository.smartplaylists.SmartPlaylistRepository
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.mediaprovider.repository.suggestions.SuggestionsRepository
import com.simplecityapps.mediaprovider.settings.LibrarySettings
import com.simplecityapps.shuttle.analytics.ActivationAnalytics
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.model.AlbumIndexProvider
import com.simplecityapps.shuttle.model.SongCopyGrouping
import com.simplecityapps.shuttle.model.SongCopyPreferences
import com.simplecityapps.shuttle.persistence.SourceStateStore
import com.simplecityapps.shuttle.settings.DebugSettings
import com.simplecityapps.shuttle.settings.StreamingSettings
import com.simplecityapps.shuttle.ui.actions.DownloadStatusSource
import com.simplecityapps.shuttle.ui.actions.OfflineModeSource
import com.simplecityapps.shuttle.ui.shell.PlaylistEditRefusals
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * The library both platforms share: the repositories over the [MediaDatabase] and the [MediaImporter] that fills it.
 * Each platform provides the database and its [PlaylistFileSync] (SAF on Android, none on iOS).
 */
@ContributesTo(AppScope::class)
@BindingContainer
abstract class LibraryModule {
    @Binds
    abstract fun bindSongImportStateProvider(impl: MediaImporter): SongImportStateProvider

    @Binds
    abstract fun bindAlbumIndexProvider(impl: LibraryAlbumIndex): AlbumIndexProvider

    companion object {
        /**
         * The library's one album index, rebuilt only when the library's album identities change. Built in the
         * background as soon as it's made, at app start, so Home's first load doesn't wait for it.
         */
        @Provides
        @SingleIn(AppScope::class)
        fun provideLibraryAlbumIndex(
            database: MediaDatabase,
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher
        ): LibraryAlbumIndex = database.libraryAlbumIndex().also { index -> appCoroutineScope.launch(ioDispatcher) { index.albumIndex() } }

        /** The library merged once for every repository that lists songs. */
        @Provides
        @SingleIn(AppScope::class)
        fun provideLibraryCopies(
            database: MediaDatabase,
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher,
            librarySettings: LibrarySettings,
            offlineMode: OfflineModeSource,
            downloads: DownloadStatusSource,
            sourceState: SourceStateStore,
            streamingSettings: StreamingSettings,
            meteredNetwork: MeteredNetwork,
            debugSettings: DebugSettings
        ): LibraryCopies {
            val streamingCap = combine(
                streamingSettings.meteredQuality.flow,
                streamingSettings.unmeteredQuality.flow,
                meteredNetwork.meteredFlow
            ) { metered, unmetered, onMetered ->
                (if (onMetered) metered else unmetered).maxBitrateKbps
            }
            // Shared so each merge() and withCopies() reads the latest availability instead of registering a network callback.
            val availability = copyAvailability(offlineMode, downloads, sourceState, streamingCap)
                .shareIn(appCoroutineScope, SharingStarted.WhileSubscribed(), replay = 1)
            val preferences = combine(librarySettings.primaryCopies.flow, librarySettings.primaryAlbums.flow, librarySettings.preferredCopy.flow, ::SongCopyPreferences)
            return LibraryCopies(
                appCoroutineScope,
                ioDispatcher,
                database.songDataDao().getAll(),
                librarySettings.mergeCopies.flow,
                availability,
                preferences,
                debugSettings.copyRecordingIds.flow.map { useRecordingIds -> SongCopyGrouping(useRecordingIds = useRecordingIds) }
            )
        }

        @Provides
        @SingleIn(AppScope::class)
        fun provideSongRepository(
            database: MediaDatabase,
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher,
            albumIndex: LibraryAlbumIndex,
            librarySettings: LibrarySettings,
            copies: LibraryCopies
        ): SongRepository = LocalSongRepository(appCoroutineScope, ioDispatcher, database.songDataDao(), albumIndex, librarySettings.minTrackLength.flow, copies)

        @Provides
        @SingleIn(AppScope::class)
        fun provideMediaImporter(
            strings: MediaImportStrings,
            songRepository: SongRepository,
            playlistStore: ImportedPlaylistStore,
            sourceState: SourceStateStore,
            database: MediaDatabase,
            playlistSync: ServerPlaylistSync,
            activation: ActivationAnalytics
        ): MediaImporter {
            val albumKeyMigration = AlbumKeyMigration(database.songDataDao(), database.playEventDao(), database.resumePointDao(), database.pinnedCollectionDao(), sourceState)
            return MediaImporter(strings, songRepository, playlistStore, sourceState, albumKeyMigration::migrateIfDue, playlistSync, activation = activation)
        }

        /** Sends playlist edits back to media servers; each provider module contributes its writer to the set. */
        @Provides
        @SingleIn(AppScope::class)
        fun provideServerPlaylistSync(
            writers: Set<ServerPlaylistWriter>,
            sourceState: SourceStateStore,
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher
        ): ServerPlaylistSync = ServerPlaylistSync(writers, sourceState, appCoroutineScope + ioDispatcher)

        @Provides
        fun providePlaylistEditRefusals(sync: ServerPlaylistSync): PlaylistEditRefusals = sync

        /** Each provider module contributes its writer to the set. */
        @Provides
        @SingleIn(AppScope::class)
        fun provideAggregateFavouriteWriter(writers: Set<FavouriteWriter>): AggregateFavouriteWriter = AggregateFavouriteWriter(writers)

        /** Each provider module contributes its source of similar songs to the set. */
        @Provides
        @SingleIn(AppScope::class)
        fun provideAggregateSimilarSongsProvider(providers: Set<SimilarSongsProvider>): AggregateSimilarSongsProvider = AggregateSimilarSongsProvider(providers)

        /** Sends favourites made on remote songs to their servers; each platform starts it once, at launch. */
        @Provides
        @SingleIn(AppScope::class)
        fun provideFavouriteSender(
            database: MediaDatabase,
            writer: AggregateFavouriteWriter,
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher
        ): FavouriteSender = FavouriteSender(
            dao = database.songDataDao(),
            writer = writer,
            scope = appCoroutineScope + ioDispatcher
        )

        @Provides
        @SingleIn(AppScope::class)
        fun provideAlbumRepository(
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher,
            librarySettings: LibrarySettings,
            copies: LibraryCopies
        ): AlbumRepository = LocalAlbumRepository(appCoroutineScope, ioDispatcher, copies.listedSongs, librarySettings.minTrackLength.flow)

        @Provides
        @SingleIn(AppScope::class)
        fun provideAlbumArtistRepository(
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher,
            librarySettings: LibrarySettings,
            copies: LibraryCopies
        ): AlbumArtistRepository = LocalAlbumArtistRepository(appCoroutineScope, ioDispatcher, copies.listedSongs, librarySettings.minTrackLength.flow)

        @Provides
        @SingleIn(AppScope::class)
        fun provideLocalPlaylistRepository(
            database: MediaDatabase,
            fileSync: PlaylistFileSync,
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher,
            albumIndex: LibraryAlbumIndex,
            playlistSync: ServerPlaylistSync
        ): LocalPlaylistRepository = LocalPlaylistRepository(appCoroutineScope, ioDispatcher, database.playlistDataDao(), database.playlistSongJoinDataDao(), fileSync, albumIndex, playlistSync)

        @Provides
        fun providePlaylistRepository(playlistRepository: LocalPlaylistRepository): PlaylistRepository = playlistRepository

        @Provides
        fun provideImportedPlaylistStore(playlistRepository: LocalPlaylistRepository): ImportedPlaylistStore = playlistRepository

        @Provides
        @SingleIn(AppScope::class)
        fun provideSmartPlaylistRepository(database: MediaDatabase): SmartPlaylistRepository = LocalSmartPlaylistRepository(database.smartPlaylistDao())

        @Provides
        @SingleIn(AppScope::class)
        fun providePlayHistoryRepository(
            database: MediaDatabase,
            albumIndex: LibraryAlbumIndex
        ): PlayHistoryRepository = LocalPlayHistoryRepository(database.playEventDao(), database.resumePointDao(), albumIndex)

        @Provides
        @SingleIn(AppScope::class)
        fun provideSuggestionsRepository(
            database: MediaDatabase,
            albumIndex: LibraryAlbumIndex,
            songRepository: SongRepository,
            genreRepository: GenreRepository
        ): SuggestionsRepository = LocalSuggestionsRepository(database.suggestionsDao(), albumIndex, songRepository, genreRepository)

        @Provides
        @SingleIn(AppScope::class)
        fun provideGenreRepository(
            @AppCoroutineScope appCoroutineScope: CoroutineScope,
            @IoDispatcher ioDispatcher: CoroutineDispatcher,
            database: MediaDatabase,
            songRepository: SongRepository,
            albumIndex: LibraryAlbumIndex,
            librarySettings: LibrarySettings,
            copies: LibraryCopies
        ): GenreRepository = LocalGenreRepository(appCoroutineScope, ioDispatcher, database.songDataDao(), songRepository, albumIndex, librarySettings.minTrackLength.flow, copies)
    }
}
