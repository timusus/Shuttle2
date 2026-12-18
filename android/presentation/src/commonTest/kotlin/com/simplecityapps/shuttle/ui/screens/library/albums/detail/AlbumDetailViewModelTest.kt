package com.simplecityapps.shuttle.ui.screens.library.albums.detail

import com.simplecityapps.createAlbum
import com.simplecityapps.createAlbumArtist
import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeAlbumArtistRepository
import com.simplecityapps.fakes.FakeAlbumRepository
import com.simplecityapps.fakes.FakeCopyPreferencesStore
import com.simplecityapps.fakes.FakeGenreRepository
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakePlaylistRepository
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.TestMediaActions
import com.simplecityapps.fakes.fakeObserveCopyContext
import com.simplecityapps.mediaprovider.repository.albums.AlbumQuery
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.playback.queue.toQueueItem
import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.AlbumGroupKey
import com.simplecityapps.shuttle.model.AlbumIdentityRule
import com.simplecityapps.shuttle.model.ArtistHeroArtwork
import com.simplecityapps.shuttle.model.FindOtherRecordings
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Performer
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.AppearanceSettings
import com.simplecityapps.shuttle.settings.ObserveSetting
import com.simplecityapps.shuttle.settings.SaveSetting
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.ui.actions.MediaActionMessage
import com.simplecityapps.shuttle.ui.actions.ObserveCurrentSong
import com.simplecityapps.shuttle.ui.actions.SetAlbumPrimarySource
import com.simplecityapps.shuttle.ui.theme.ArtworkSeed
import com.simplecityapps.shuttle.ui.theme.ArtworkSeedSource
import com.simplecityapps.shuttle.ui.theme.ObserveArtworkSeed
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** The seed the fake artwork source extracts, as sRGB ARGB. */
private const val RED = 0xFFFF0000.toInt()

/** Direct ViewModel state tests, replacing the deleted AlbumDetail integration tests (#478). */
@ExperimentalCoroutinesApi
class AlbumDetailViewModelTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val seededAlbums = mutableListOf<String?>()
    private val seedSource = object : ArtworkSeedSource {
        override suspend fun seedFor(song: Song): ArtworkSeed {
            seededAlbums += song.album
            return ArtworkSeed.Available(RED)
        }

        override suspend fun seedFor(hero: ArtistHeroArtwork): ArtworkSeed = error("An album page seeds from its songs")
    }
    private val settingsStore = SettingsStore(InMemoryKeyValueStore())

    private val fakeSongRepository = FakeSongRepository()
    private val fakeAlbumRepository = FakeAlbumRepository()
    private val fakeAlbumArtistRepository = FakeAlbumArtistRepository()
    private val fakePlaylistRepository = FakePlaylistRepository()
    private val fakeQueueOperations = FakeQueueOperations()

    private val testAlbum = createAlbum(
        name = "Cassette Summer",
        albumArtist = "The Tin Orchards",
        year = 1969,
        songCount = 17,
        duration = 2820000,
    )

    @Test
    fun `shows loading when repository has not emitted`() = runTest {
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.loadingState shouldBe AlbumDetailUiState.LoadingState.Loading
    }

    @Test
    fun `shows empty when no songs`() = runTest {
        fakeSongRepository.setSongs(emptyList())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.loadingState shouldBe AlbumDetailUiState.LoadingState.Empty
    }

    @Test
    fun `lists songs from the repository in order`() = runTest {
        val songs = listOf(
            createSong(id = 1, name = "Rewind Button"),
            createSong(id = 2, name = "Something"),
        )
        fakeSongRepository.setSongs(songs)
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.songs shouldBe songs
    }

    @Test
    fun `current song follows the queue's current item`() = runTest {
        val song = createSong(id = 1, name = "Rewind Button")
        fakeSongRepository.setSongs(listOf(song, createSong(id = 2, name = "Something")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.currentSong shouldBe null

        val queueItem = song.toQueueItem(isCurrent = true)
        fakeQueueOperations.queueStateFlow.value = QueueState(items = listOf(queueItem), currentItem = queueItem, currentPosition = 0)
        advanceUntilIdle()

        viewModel.uiState.value.currentSong shouldBe song
    }

    @Test
    fun `the album artwork tints the screen while Colour from artwork is on`() = runTest {
        fakeSongRepository.setSongs(listOf(createSong(id = 1, album = "Cassette Summer", albumArtist = "The Tin Orchards")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.seed shouldBe ArtworkSeed.Available(RED)
        seededAlbums shouldBe listOf("Cassette Summer")
    }

    @Test
    fun `no tint while Colour from artwork is off`() = runTest {
        SaveSetting(settingsStore)(AppearanceSettings.ColourFromArtwork, false)
        fakeSongRepository.setSongs(listOf(createSong(id = 1, album = "Cassette Summer", albumArtist = "The Tin Orchards")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.seed shouldBe ArtworkSeed.None
        seededAlbums shouldBe emptyList()
    }

    @Test
    fun `a classical album names its conductor as performers while Classical display is on`() = runTest {
        fakeSongRepository.setSongs(
            listOf(
                createSong(id = 1, name = "Allegro", track = 1).copy(work = "Sonata No. 3", conductor = "Ines Varga"),
                createSong(id = 2, name = "Andante", track = 2).copy(work = "Sonata No. 3", conductor = "Ines Varga")
            )
        )
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.classical shouldBe true
        viewModel.uiState.value.performers shouldBe "Ines Varga"
    }

    @Test
    fun `a classical album without work tags still names its conductor`() = runTest {
        fakeSongRepository.setSongs(
            listOf(
                createSong(id = 1, name = "Allegro", track = 1).copy(conductor = "Ines Varga"),
                createSong(id = 2, name = "Andante", track = 2).copy(conductor = "Ines Varga")
            )
        )
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.rows shouldBe null
        viewModel.uiState.value.performers shouldBe "Ines Varga"
    }

    @Test
    fun `a rock album with grouping tags and performer credits renders as with Classical display off`() = runTest {
        val songs = (1..12).map { n ->
            createSong(id = n.toLong(), name = "Track $n", track = n)
                .copy(work = "Favourites", genres = listOf("Rock"), performers = listOf(Performer(name = "Jane Doe", role = "guitar")))
        }
        fakeSongRepository.setSongs(songs)
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.classical shouldBe true
        viewModel.uiState.value.rows shouldBe null
        viewModel.uiState.value.performers shouldBe null
    }

    @Test
    fun `a classical album gets work rows and toggling a work flips its collapse`() = runTest {
        val songs = (1..2).flatMap { work -> (1..21).map { n -> createSong(id = work * 100L + n, name = "Part $n").copy(work = "Suite No. $work", conductor = "Ines Varga", track = n) } }
        fakeSongRepository.setSongs(songs)
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val before = viewModel.uiState.value.rows!!.rows.first() as AlbumRow.WorkHeader
        before.collapsed shouldBe true

        viewModel.onToggleWork(before.songs.first().id)
        advanceUntilIdle()

        (viewModel.uiState.value.rows!!.rows.first() as AlbumRow.WorkHeader).collapsed shouldBe false
    }

    @Test
    fun `row play indices always point at their song in the state's songs`() = runTest {
        val songs = (1..3).map { n -> createSong(id = n.toLong(), name = "Part $n").copy(work = "Suite No. 1", track = n) }
        fakeSongRepository.setSongs(songs)
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        val states = mutableListOf<AlbumDetailUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect { states += it } }
        advanceUntilIdle()

        fakeSongRepository.setSongs(songs.drop(1))
        advanceUntilIdle()

        states.last().songs shouldBe songs.drop(1)
        states.filter { it.rows != null }.forEach { state ->
            state.rows!!.rows.filterIsInstance<AlbumRow.Movement>().forEach { state.songs[it.playIndex] shouldBe it.song }
        }
    }

    @Test
    fun `a work header counts the other albums that hold the same work`() = runTest {
        fun movement(id: Long, album: String) = createSong(id = id, name = "Allegro", album = album, albumArtist = "The Tin Orchards").copy(composer = "Ludwig Harrow", composerSort = "Harrow, Ludwig", work = "Sonata No. 3, Op. 10", genres = listOf("Classical"))
        fakeSongRepository.setSongs(listOf(movement(1, "Cassette Summer"), movement(2, "Porch Light"), movement(3, "Tape Hiss")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        (viewModel.uiState.value.rows!!.rows.first() as AlbumRow.WorkHeader).otherRecordings shouldBe 2
    }

    private fun sonata(id: Long, album: String) = createSong(id = id, name = "Allegro", album = album, albumArtist = "The Tin Orchards").copy(composer = "Ludwig Harrow", composerSort = "Harrow, Ludwig", work = "Sonata No. 3, Op. 10", genres = listOf("Classical"))

    @Test
    fun `other recordings are found again when the library changes`() = runTest {
        fakeSongRepository.setSongs(listOf(sonata(1, "Cassette Summer"), sonata(2, "Porch Light")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        (viewModel.uiState.value.rows!!.rows.first() as AlbumRow.WorkHeader).otherRecordings shouldBe 1

        fakeSongRepository.setSongs(listOf(sonata(1, "Cassette Summer"), sonata(2, "Porch Light"), sonata(3, "Tape Hiss")))
        advanceUntilIdle()

        (viewModel.uiState.value.rows!!.rows.first() as AlbumRow.WorkHeader).otherRecordings shouldBe 2
    }

    @Test
    fun `the library is not read while Classical display is off`() = runTest {
        SaveSetting(settingsStore)(AppearanceSettings.ClassicalDisplay, false)
        fakeSongRepository.setSongs(listOf(sonata(1, "Cassette Summer"), sonata(2, "Porch Light")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.otherRecordings shouldBe emptyMap()
        fakeSongRepository.observeSongsCalls shouldBe 1
    }

    @Test
    fun `the library is not read for an album without works`() = runTest {
        fakeSongRepository.setSongs(listOf(createSong(id = 1, name = "Rewind Button"), createSong(id = 2, name = "Something")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.otherRecordings shouldBe emptyMap()
        fakeSongRepository.observeSongsCalls shouldBe 1
    }

    @Test
    fun `a pop album with a work tag neither reads the library nor lists other recordings`() = runTest {
        fun bohemian(id: Long, album: String) = createSong(id = id, name = "Bohemian Rhapsody", album = album, albumArtist = "Queen").copy(composer = "Freddie Mercury", work = "Bohemian Rhapsody", genres = listOf("Rock"))
        fakeSongRepository.setSongs(listOf(bohemian(1, "Cassette Summer"), bohemian(2, "Greatest Hits")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.otherRecordings shouldBe emptyMap()
        fakeSongRepository.observeSongsCalls shouldBe 1
    }

    @Test
    fun `no rows once Classical display is switched off or when the album has no works`() = runTest {
        fakeSongRepository.setSongs(listOf(createSong(id = 1, name = "Song")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.rows shouldBe null

        SaveSetting(settingsStore)(AppearanceSettings.ClassicalDisplay, false)
        fakeSongRepository.setSongs(listOf(createSong(id = 1, name = "Allegro").copy(work = "Sonata No. 3")))
        advanceUntilIdle()
        viewModel.uiState.value.rows shouldBe null
    }

    @Test
    fun `a rock album keeps its subtitle despite a conductor tag`() = runTest {
        fakeSongRepository.setSongs(listOf(createSong(id = 1, name = "Song").copy(conductor = "Ines Varga", genres = listOf("Rock"))))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.classical shouldBe true
        viewModel.uiState.value.performers shouldBe null
    }

    @Test
    fun `no performers once Classical display is switched off`() = runTest {
        SaveSetting(settingsStore)(AppearanceSettings.ClassicalDisplay, false)
        fakeSongRepository.setSongs(listOf(createSong(id = 1, name = "Allegro").copy(work = "Sonata No. 3", conductor = "Ines Varga")))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.classical shouldBe false
        viewModel.uiState.value.performers shouldBe null
    }

    @Test
    fun `more by the artist excludes this album and lists the rest newest first`() = runTest {
        val older = createAlbum(name = "Tape Hiss", albumArtist = "The Tin Orchards", year = 1965)
        val newer = createAlbum(name = "Porch Light", albumArtist = "The Tin Orchards", year = 1975)
        val someoneElses = createAlbum(name = "Other", albumArtist = "Someone Else", year = 1980)
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.applyQueryPredicates = true
        fakeAlbumRepository.setAlbums(listOf(older, testAlbum, newer, someoneElses))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.moreByArtist shouldBe listOf(newer, older)
    }

    @Test
    fun `more by lists each album artist's albums and the featuring artist's own`() = runTest {
        // Keyed as createAlbum keys its album artist
        val orchards = AlbumArtistGroupKey("The Tin Orchards")
        val pines = AlbumArtistGroupKey("Pines")
        // "The Tin Orchards feat. Pines" is the Orchards' album, keyed by its album artist as tagged
        val featuring = createAlbum(name = "Duets", albumArtist = "The Tin Orchards feat. Pines", year = 1970).copy(albumArtistKeys = listOf(orchards))
        val several = createAlbum(name = "Split", albumArtist = "The Tin Orchards, Pines", year = 1971).copy(albumArtistKeys = listOf(orchards, pines))
        val orchardsOwn = createAlbum(name = "Porch Light", albumArtist = "The Tin Orchards", year = 1975)
        val pinesOwn = createAlbum(name = "Needles", albumArtist = "Pines", year = 1980)
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.applyQueryPredicates = true
        fakeAlbumRepository.setAlbums(listOf(featuring, several, orchardsOwn, pinesOwn))
        fakeAlbumArtistRepository.setAlbumArtists(listOf(createAlbumArtist(name = "The Tin Orchards", groupKey = orchards), createAlbumArtist(name = "Pines", groupKey = pines)))

        val featuringPage = createViewModel(featuring.groupKey)
        backgroundScope.launch { featuringPage.uiState.collect {} }
        advanceUntilIdle()
        featuringPage.uiState.value.moreByArtist shouldBe listOf(orchardsOwn, several)

        val severalPage = createViewModel(several.groupKey)
        backgroundScope.launch { severalPage.uiState.collect {} }
        advanceUntilIdle()
        severalPage.uiState.value.moreByArtist shouldBe listOf(pinesOwn, orchardsOwn, featuring)
        severalPage.uiState.value.moreByArtistNames shouldBe listOf("The Tin Orchards", "Pines")
        featuringPage.uiState.value.moreByArtistNames shouldBe listOf("The Tin Orchards")
    }

    @Test
    fun `more by names fall back to the album's artist tag when no artist row resolves`() = runTest {
        val orchards = AlbumArtistGroupKey("The Tin Orchards")
        val album = createAlbum(name = "Duets", albumArtist = "The Tin Orchards", year = 1970).copy(albumArtistKeys = listOf(orchards))
        val other = createAlbum(name = "Porch Light", albumArtist = "The Tin Orchards", year = 1975)
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.applyQueryPredicates = true
        fakeAlbumRepository.setAlbums(listOf(album, other))
        fakeAlbumArtistRepository.setAlbumArtists(emptyList())

        val page = createViewModel(album.groupKey)
        backgroundScope.launch { page.uiState.collect {} }
        advanceUntilIdle()
        page.uiState.value.moreByArtist shouldBe listOf(other)
        page.uiState.value.moreByArtistNames shouldBe listOf("The Tin Orchards")
    }

    @Test
    fun `more by the artist is empty when the album is their only one`() = runTest {
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.applyQueryPredicates = true
        fakeAlbumRepository.setAlbums(listOf(testAlbum, createAlbum(name = "Other", albumArtist = "Someone Else")))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.moreByArtist shouldBe emptyList()
    }

    @Test
    fun `more by the artist is empty when the album has no album artist`() = runTest {
        val unknownArtist = createAlbum(name = "Orphan", albumArtist = null, groupKey = AlbumGroupKey("Orphan", null))
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.applyQueryPredicates = true
        fakeAlbumRepository.setAlbums(listOf(unknownArtist, createAlbum(name = "Another Orphan", albumArtist = null, groupKey = AlbumGroupKey("Another Orphan", null))))
        val viewModel = createViewModel(unknownArtist.groupKey)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.moreByArtist shouldBe emptyList()
    }

    @Test
    fun `the album is ready before more by has emitted`() = runTest {
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        fakeAlbumRepository.neverEmits = { it is AlbumQuery.ArtistGroupKeys }
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.loadingState shouldBe AlbumDetailUiState.LoadingState.Ready
        viewModel.uiState.value.moreByArtist shouldBe emptyList()
    }

    @Test
    fun `more by is empty for a compilation`() = runTest {
        val variousArtists = AlbumIdentityRule.VARIOUS_ARTISTS
        val compilation = createAlbum(name = "Now 1", albumArtist = variousArtists, groupKey = AlbumGroupKey("Now 1", AlbumArtistGroupKey(AlbumIdentityRule.artistKey(variousArtists))))
        val another = createAlbum(name = "Now 2", albumArtist = variousArtists, groupKey = AlbumGroupKey("Now 2", AlbumArtistGroupKey(AlbumIdentityRule.artistKey(variousArtists))))
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.applyQueryPredicates = true
        fakeAlbumRepository.setAlbums(listOf(compilation, another))
        val viewModel = createViewModel(compilation.groupKey)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.moreByArtist shouldBe emptyList()
    }

    private val copyStore = FakeCopyPreferencesStore()

    private fun mergedSongs(): List<Song> {
        val local = createSong(id = 1, path = "/music/1.flac")
        val emby = createSong(id = 2, path = "emby://2", mediaProvider = MediaProviderType.Emby).copy(externalId = "e2")
        val plex = createSong(id = 3, path = "plex://3", mediaProvider = MediaProviderType.Plex).copy(externalId = "p3")
        return listOf(local.copy(copies = listOf(local, emby)), plex.copy(copies = listOf(plex, emby)))
    }

    @Test
    fun `an album held by several sources reports how many`() = runTest {
        fakeSongRepository.setSongs(mergedSongs())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.sources!!.sourceCount shouldBe 3
    }

    @Test
    fun `an album from one source reports no sources`() = runTest {
        fakeSongRepository.setSongs(listOf(createSong(id = 1)))
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.sources shouldBe null
    }

    @Test
    fun `an album reports no sources while merging is off`() = runTest {
        copyStore.mergeCopies.value = false
        fakeSongRepository.setSongs(mergedSongs())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.sources shouldBe null
    }

    @Test
    fun `choosing a primary source marks it and Automatic clears it`() = runTest {
        fakeSongRepository.setSongs(mergedSongs())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.sources!!.automatic shouldBe true

        viewModel.onSetPrimarySource(MediaProviderType.Emby)
        advanceUntilIdle()
        val chosen = viewModel.uiState.value.sources!!
        chosen.automatic shouldBe false
        chosen.sources.filter { it.primary }.map { it.provider } shouldBe listOf(MediaProviderType.Emby)

        viewModel.onSetPrimarySource(null)
        advanceUntilIdle()
        viewModel.uiState.value.sources!!.automatic shouldBe true
    }

    @Test
    fun `a source count shows only for an album with a choice of sources`() = runTest {
        fakeSongRepository.setSongs(mergedSongs())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.sourceCount shouldBe 3

        copyStore.mergeCopies.value = false
        advanceUntilIdle()
        viewModel.uiState.value.sourceCount shouldBe null
    }

    @Test
    fun `a failing primary source change posts a message instead of throwing`() = runTest {
        fakeSongRepository.setSongs(mergedSongs())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        copyStore.updateFailure = IllegalStateException("disk full")

        viewModel.onSetPrimarySource(MediaProviderType.Emby)
        advanceUntilIdle()

        viewModel.uiState.value.events.map { it.value } shouldBe listOf(MediaActionMessage.SourceChoiceFailed)
    }

    @Test
    fun `the source picker opens and closes`() = runTest {
        fakeSongRepository.setSongs(mergedSongs())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onChooseSource()
        advanceUntilIdle()
        viewModel.uiState.value.choosingSource shouldBe true

        viewModel.onDismissSourcePicker()
        advanceUntilIdle()
        viewModel.uiState.value.choosingSource shouldBe false
    }

    @Test
    fun `picking a source closes the picker`() = runTest {
        fakeSongRepository.setSongs(mergedSongs())
        fakeAlbumRepository.setAlbums(listOf(testAlbum))
        val viewModel = createViewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.onChooseSource()

        viewModel.onSetPrimarySource(MediaProviderType.Plex)
        advanceUntilIdle()

        viewModel.uiState.value.choosingSource shouldBe false
    }

    private fun createViewModel(groupKey: AlbumGroupKey? = testAlbum.groupKey): AlbumDetailViewModel {
        val testMediaActions = TestMediaActions(
            fakeSongRepository,
            FakeGenreRepository(),
            fakePlaylistRepository,
            FakeQueueOperations(),
            playbackOperations = FakePlaybackOperations(),
            albumRepository = fakeAlbumRepository,
            albumArtistRepository = fakeAlbumArtistRepository,
        )
        return AlbumDetailViewModel(
            groupKey = groupKey,
            observeSongs = testMediaActions.observeSongs,
            observeAlbums = testMediaActions.observeAlbums,
            observeArtists = testMediaActions.observeArtists,
            observeCurrentSong = ObserveCurrentSong(fakeQueueOperations),
            observeArtworkSeed = ObserveArtworkSeed(seedSource, ObserveSetting(settingsStore)),
            observeSetting = ObserveSetting(settingsStore),
            findOtherRecordings = FindOtherRecordings(),
            observeCopyContext = fakeObserveCopyContext(copyStore),
            setAlbumPrimarySource = SetAlbumPrimarySource(copyStore),
            ioDispatcher = UnconfinedTestDispatcher(),
        )
    }
}
