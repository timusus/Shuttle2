package com.simplecityapps.shuttle.ui.screens.library

import com.simplecityapps.createAlbum
import com.simplecityapps.createAlbumArtist
import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeAlbumArtistRepository
import com.simplecityapps.fakes.FakeAlbumRepository
import com.simplecityapps.fakes.FakeGenreRepository
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakePlaylistRepository
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongImportStateProvider
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.FakeSortPreferences
import com.simplecityapps.fakes.TestMediaActions
import com.simplecityapps.fakes.fakeLibraryViewPreferences
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.ObserveSetting
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.sorting.AlbumSortOrder
import com.simplecityapps.shuttle.sorting.LetterSection
import com.simplecityapps.shuttle.sorting.SongSortOrder
import com.simplecityapps.shuttle.ui.actions.ShuffleAlbums
import com.simplecityapps.shuttle.ui.screens.library.albumartists.AlbumArtistListViewModel
import com.simplecityapps.shuttle.ui.screens.library.albums.AlbumListViewModel
import com.simplecityapps.shuttle.ui.screens.library.songs.SongListViewModel
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** The library tabs file an artist's kanji names by reading once a kana title shows the artist is Japanese. On the JVM only: an iOS test bundle has no readings table. */
class LibraryKanjiIndexTest {
    private val songRepository = FakeSongRepository()
    private val albumRepository = FakeAlbumRepository()
    private val artistRepository = FakeAlbumArtistRepository()
    private val preferences = fakeLibraryViewPreferences(
        sort = FakeSortPreferences().apply {
            sortOrderSongList = SongSortOrder.SongName
            sortOrderAlbumList = AlbumSortOrder.AlbumName
        },
    )
    private val actions = TestMediaActions(
        songRepository,
        FakeGenreRepository(),
        FakePlaylistRepository(),
        FakeQueueOperations(),
        playbackOperations = FakePlaybackOperations(),
        albumRepository = albumRepository,
        albumArtistRepository = artistRepository,
    )

    private val kanji = createSong(id = 1, name = "東京", albumArtist = "桜", album = "東京")
    private val latin = createSong(id = 2, name = "beta", albumArtist = "Bob", album = "Bar")
    private val kana = createSong(id = 3, name = "たいよう", albumArtist = "桜", album = "東京")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a new kana title moves the artist's songs and their letter to the kana row`() = runTest {
        songRepository.setSongs(listOf(kanji, latin))
        val viewModel = SongListViewModel(
            observeSongs = actions.observeSongs,
            songRepository = songRepository,
            readSetting = ReadLibraryViewSetting(preferences),
            saveSetting = SaveLibraryViewSetting(preferences),
            ioDispatcher = UnconfinedTestDispatcher(),
            mediaImportObserver = FakeSongImportStateProvider(),
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.letterIndex shouldBe listOf(LetterSection("B", 0), LetterSection("#", 1))

        songRepository.setSongs(listOf(kanji, latin, kana))
        advanceUntilIdle()

        viewModel.uiState.value.songs.map { it.name } shouldBe listOf("beta", "たいよう", "東京")
        viewModel.uiState.value.letterIndex shouldBe listOf(LetterSection("B", 0), LetterSection("た", 1))
    }

    @Test
    fun `a new kana title moves the artist's albums to the kana row`() = runTest {
        songRepository.setSongs(listOf(kanji, latin))
        albumRepository.setAlbums(listOf(kanji, latin).map { createAlbum(name = it.album!!, albumArtist = it.albumArtist, groupKey = it.albumGroupKey) })
        val viewModel = AlbumListViewModel(
            observeAlbums = actions.observeAlbums,
            songRepository = songRepository,
            loadSongs = actions.loadSongs,
            shuffleAlbums = ShuffleAlbums(FakeQueueOperations(), FakePlaybackOperations(), Random(0)),
            readSetting = ReadLibraryViewSetting(preferences),
            saveSetting = SaveLibraryViewSetting(preferences),
            mediaImportObserver = FakeSongImportStateProvider(),
            random = Random(0),
            ioDispatcher = UnconfinedTestDispatcher(),
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.letterIndex shouldBe listOf(LetterSection("B", 0), LetterSection("#", 1))

        songRepository.setSongs(listOf(kanji, latin, kana))
        advanceUntilIdle()

        viewModel.uiState.value.letterIndex shouldBe listOf(LetterSection("B", 0), LetterSection("た", 1))
    }

    @Test
    fun `a new kana title moves the artist to the kana row`() = runTest {
        songRepository.setSongs(listOf(kanji, latin))
        artistRepository.setAlbumArtists(listOf(kanji, latin).map { createAlbumArtist(name = it.albumArtist!!, groupKey = it.albumArtistGroupKey) })
        val viewModel = AlbumArtistListViewModel(
            observeArtists = actions.observeArtists,
            songRepository = songRepository,
            observeSetting = ObserveSetting(SettingsStore(InMemoryKeyValueStore())),
            readSetting = ReadLibraryViewSetting(preferences),
            saveSetting = SaveLibraryViewSetting(preferences),
            mediaImportObserver = FakeSongImportStateProvider(),
            ioDispatcher = UnconfinedTestDispatcher(),
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.letterIndex shouldBe listOf(LetterSection("B", 0), LetterSection("#", 1))

        songRepository.setSongs(listOf(kanji, latin, kana))
        advanceUntilIdle()

        viewModel.uiState.value.letterIndex shouldBe listOf(LetterSection("B", 0), LetterSection("さ", 1))
    }
}
