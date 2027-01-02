package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.createAlbum
import com.simplecityapps.createPlaylist
import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeAlbumRepository
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakePlaylistRepository
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.TestMediaActions
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.ProFeature
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.PlaylistSong
import com.simplecityapps.shuttle.model.SmartPlaylistId
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.ui.actions.MediaActionResult.Message
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class MediaActionHandlerTest {

    private val songRepository = FakeSongRepository()
    private val playlistRepository = FakePlaylistRepository()
    private val queueOperations = FakeQueueOperations()
    private val playbackOperations = FakePlaybackOperations()
    private val albumRepository = FakeAlbumRepository()
    private val actions = TestMediaActions(
        songRepository = songRepository,
        playlistRepository = playlistRepository,
        queueOperations = queueOperations,
        playbackOperations = playbackOperations,
        albumRepository = albumRepository,
    )
    private val handler = actions.handler

    private val song = createSong(id = 1, name = "Chlorophyll Loop")
    private val other = createSong(id = 2, name = "Soft Machines at Dawn")
    private val songs = MediaSelection.Songs(listOf(song, other))

    // Only document URIs are deleted through the file deleter
    private val documentSongs = MediaSelection.Songs(listOf(song.copy(path = "content://a"), other.copy(path = "content://b")))

    @Test
    fun `play queues the songs from the position and plays`() = runTest {
        handler.handle(MediaAction.Play(songs, position = 1)) shouldBe MediaActionResult.None

        queueOperations.lastSetQueue shouldBe listOf(song, other)
        queueOperations.lastSetQueuePosition shouldBe 1
    }

    private val saved = createSong(id = 3, name = "Saved", path = "remote://3", mediaProvider = MediaProviderType.Jellyfin)
    private val streamed = createSong(id = 4, name = "Streamed", path = "remote://4", mediaProvider = MediaProviderType.Jellyfin)
    private val mixed = MediaSelection.Songs(listOf(song, saved, streamed))

    private fun goOffline() {
        actions.offline.offlineMode.value = true
        actions.offline.statuses.value = DownloadStatuses(mapOf("remote://3" to SongDownloadStatus.Downloaded))
    }

    @Test
    fun `offline play queues only the songs that can play`() = runTest {
        goOffline()

        handler.handle(MediaAction.Play(mixed)) shouldBe MediaActionResult.None

        queueOperations.lastSetQueue shouldBe listOf(song, saved)
    }

    @Test
    fun `play queues every song when Offline mode is off`() = runTest {
        actions.offline.statuses.value = DownloadStatuses(mapOf("remote://3" to SongDownloadStatus.Downloaded))

        handler.handle(MediaAction.Play(mixed))

        queueOperations.lastSetQueue shouldBe listOf(song, saved, streamed)
    }

    @Test
    fun `offline shuffle and add to queue skip songs that cannot play`() = runTest {
        goOffline()

        handler.handle(MediaAction.AddToQueue(mixed)) shouldBe Message(MediaActionMessage.AddedToQueue(2))
        playbackOperations.addedToQueue shouldBe listOf(song, saved)

        handler.handle(MediaAction.Shuffle(MediaSelection.Songs(streamed))) shouldBe Message(MediaActionMessage.NoSongs)
    }

    @Test
    fun `playing the Downloaded smart playlist queues the completed downloads`() = runTest {
        songRepository.applyQueryPredicates = true
        songRepository.setSongs(listOf(song, saved, streamed))
        actions.offline.statuses.value = DownloadStatuses(mapOf("remote://3" to SongDownloadStatus.Downloaded, "remote://4" to SongDownloadStatus.Downloading))

        handler.handle(MediaAction.Play(MediaSelection.SmartPlaylistSongs(SmartPlaylistId.Downloaded))) shouldBe MediaActionResult.None

        queueOperations.lastSetQueue shouldBe listOf(saved)
    }

    @Test
    fun `offline mode leaves other actions the whole selection`() = runTest {
        goOffline()

        handler.handle(MediaAction.Favourite(mixed)) shouldBe Message(MediaActionMessage.AddedToFavourites(3))
    }

    @Test
    fun `play and shuffle start the queue from the action's context`() = runTest {
        val genre = PlayContext.Genre("Ambient")

        handler.handle(MediaAction.Play(songs, 0, genre))
        queueOperations.playContext shouldBe genre

        handler.handle(MediaAction.Shuffle(songs, genre))
        playbackOperations.lastShuffleContext shouldBe genre
    }

    @Test
    fun `an action's context is its selection's when that's a single album artist genre or playlist`() {
        val album = createAlbum(name = "Blue", albumArtist = "Joni Mitchell")

        MediaAction.Play(MediaSelection.Albums(album)).context shouldBe PlayContext.Album(album.groupKey!!)
        MediaAction.Shuffle(MediaSelection.Playlists(createPlaylist(id = 3))).context shouldBe PlayContext.Playlist(3)
        MediaAction.Play(MediaSelection.Albums(listOf(album, createAlbum(name = "Hejira")))).context shouldBe PlayContext.None
        MediaAction.Play(songs, 1).context shouldBe PlayContext.None
    }

    @Test
    fun `play reports a load failure`() = runTest {
        playbackOperations.loadResult = Result.failure(Exception("codec error"))

        handler.handle(MediaAction.Play(songs)) shouldBe Message(MediaActionMessage.PlaybackFailed("codec error"))
    }

    private fun movements() = (1L..3L).map { createSong(id = 10 + it, name = "Movement $it").copy(work = "Sonata No. 3", composer = "Ludwig Harrow", movementNumber = it.toInt()) }

    @Test
    fun `shuffle works queues the songs in album order with an explicit order and plays`() = runTest {
        val sonata = movements()

        handler.handle(MediaAction.ShuffleWorks(MediaSelection.Songs(sonata))) shouldBe MediaActionResult.None

        queueOperations.lastSetQueue shouldBe sonata
        queueOperations.lastSetShuffleQueue shouldBe sonata
        queueOperations.shuffleModeFlow.value shouldBe ShuffleMode.On
        playbackOperations.loadedPlayWhenReady shouldBe listOf(true)
    }

    @Test
    fun `a resume with nothing to carry on from shuffles works with the songs it read`() = runTest {
        val sonata = movements()
        val resume = MediaAction.Resume(MediaAction.ShuffleWorks(MediaSelection.Songs(sonata)), PlayContext.None)

        handler.handle(resume) shouldBe MediaActionResult.None

        queueOperations.lastSetShuffleQueue shouldBe sonata
        queueOperations.shuffleModeFlow.value shouldBe ShuffleMode.On
    }

    @Test
    fun `shuffle works with an empty selection says there are no songs`() = runTest {
        handler.handle(MediaAction.ShuffleWorks(MediaSelection.Songs(emptyList()))) shouldBe Message(MediaActionMessage.NoSongs)
    }

    @Test
    fun `shuffle works reports a load failure and a queue that could not be set`() = runTest {
        playbackOperations.loadResult = Result.failure(Exception("codec error"))
        handler.handle(MediaAction.ShuffleWorks(MediaSelection.Songs(movements()))) shouldBe Message(MediaActionMessage.PlaybackFailed("codec error"))

        queueOperations.setQueueResult = false
        handler.handle(MediaAction.ShuffleWorks(MediaSelection.Songs(movements()))) shouldBe Message(MediaActionMessage.PlaybackFailed(null))
    }

    @Test
    fun `an empty selection says there are no songs`() = runTest {
        val empty = MediaSelection.Songs(emptyList())

        handler.handle(MediaAction.Play(empty)) shouldBe Message(MediaActionMessage.NoSongs)
        handler.handle(MediaAction.Shuffle(empty)) shouldBe Message(MediaActionMessage.NoSongs)
        handler.handle(MediaAction.AddToQueue(empty)) shouldBe Message(MediaActionMessage.NoSongs)
    }

    @Test
    fun `start radio queues the seed first then similar songs and a lone song says there are no songs`() = runTest {
        val sameArtist = createSong(id = 3, albumArtist = "album-artist")
        songRepository.setSongs(listOf(song, sameArtist))

        handler.handle(MediaAction.StartRadio(MediaSelection.Songs(song))) shouldBe MediaActionResult.None
        queueOperations.lastSetQueue shouldBe listOf(song, sameArtist)

        songRepository.setSongs(listOf(song))
        handler.handle(MediaAction.StartRadio(MediaSelection.Songs(song))) shouldBe Message(MediaActionMessage.NoSongs)
    }

    @Test
    fun `play next and add to queue report the count`() = runTest {
        handler.handle(MediaAction.PlayNext(songs)) shouldBe Message(MediaActionMessage.AddedToQueue(2))
        handler.handle(MediaAction.AddToQueue(MediaSelection.Songs(song))) shouldBe Message(MediaActionMessage.AddedToQueue(1))

        playbackOperations.playedNext shouldBe listOf(song, other)
        playbackOperations.addedToQueue shouldBe listOf(song)
    }

    @Test
    fun `adding more songs than the queue takes says how many were added`() = runTest {
        playbackOperations.room = 1

        handler.handle(MediaAction.AddToQueue(songs)) shouldBe Message(MediaActionMessage.AddedToFullQueue(1))
        playbackOperations.addedToQueue shouldBe listOf(song)
    }

    @Test
    fun `adding to a full queue says it is full while playing next succeeds`() = runTest {
        playbackOperations.room = 0

        handler.handle(MediaAction.PlayNext(songs)) shouldBe Message(MediaActionMessage.AddedToQueue(2))
        handler.handle(MediaAction.AddToQueue(songs)) shouldBe Message(MediaActionMessage.QueueFull)
    }

    @Test
    fun `playing more songs next than the queue holds says how many were added`() = runTest {
        playbackOperations.nextLimit = 1

        handler.handle(MediaAction.PlayNext(songs)) shouldBe Message(MediaActionMessage.AddedToFullQueue(1))
    }

    private fun playing(position: Int, vararg queued: Song) {
        val items = queued.mapIndexed { index, queuedSong -> QueueItem(uid = index.toLong(), song = queuedSong, isCurrent = index == position) }
        queueOperations.queueStateFlow.value = QueueState(items = items, currentItem = items[position], currentPosition = position)
    }

    private fun movement(id: Long) = createSong(id = id, name = "Movement $id", track = id.toInt()).copy(work = "Symphony No. 5", composer = "Beethoven", movementNumber = id.toInt())

    /** Makes [PlaybackOperations.playNext] insert after the current song like the player does, optionally advancing first. */
    private fun insertsPlayNextAfterCurrent(advanceFirst: Boolean = false) {
        var nextUid = 100L
        playbackOperations.onPlayNext = { added ->
            var state = queueOperations.queueStateFlow.value
            if (advanceFirst) {
                val next = state.currentPosition!! + 1
                state = state.copy(currentItem = state.items[next], currentPosition = next)
            }
            val at = state.currentPosition!! + 1
            val items = state.items.toMutableList()
            items.addAll(at, added.map { QueueItem(uid = nextUid++, song = it, isCurrent = false) })
            queueOperations.queueStateFlow.value = state.copy(items = items)
        }
    }

    private fun queuedSongs() = queueOperations.queueStateFlow.value.items.map { it.song }

    @Test
    fun `play after this work queues the songs next then carries them past the work`() = runTest {
        val tail = createSong(id = 20)
        playing(0, movement(10), movement(11), movement(12), tail)
        insertsPlayNextAfterCurrent()

        handler.handle(MediaAction.PlayAfterWork(songs)) shouldBe Message(MediaActionMessage.AddedToQueue(2))

        playbackOperations.playedNext shouldBe listOf(song, other)
        queuedSongs() shouldBe listOf(movement(10), movement(11), movement(12), song, other, tail)
    }

    @Test
    fun `play after this work from the middle of the work lands after its last movement`() = runTest {
        val tail = createSong(id = 20)
        playing(1, movement(10), movement(11), movement(12), tail)
        insertsPlayNextAfterCurrent()

        handler.handle(MediaAction.PlayAfterWork(songs))

        queuedSongs() shouldBe listOf(movement(10), movement(11), movement(12), song, other, tail)
        queueOperations.queueStateFlow.value.currentPosition shouldBe 1
    }

    /** As [insertsPlayNextAfterCurrent] on a full queue, which drops as many songs from its end. */
    private fun insertsPlayNextOnFullQueue() {
        insertsPlayNextAfterCurrent()
        val insert = playbackOperations.onPlayNext
        playbackOperations.onPlayNext = { added ->
            val state = queueOperations.queueStateFlow.value
            queueOperations.queueStateFlow.value = state.copy(items = state.items.dropLast(added.size))
            insert(added)
        }
    }

    @Test
    fun `play after this work on a full queue lands after the work`() = runTest {
        playing(1, createSong(id = 20), movement(10), movement(11), createSong(id = 21), createSong(id = 22))
        insertsPlayNextOnFullQueue()

        handler.handle(MediaAction.PlayAfterWork(songs))

        queuedSongs() shouldBe listOf(createSong(id = 20), movement(10), movement(11), song, other)
    }

    @Test
    fun `play after this work lands after the last movement left when a full queue drops the end of the work`() = runTest {
        playing(0, movement(10), movement(11), movement(12))
        insertsPlayNextOnFullQueue()

        handler.handle(MediaAction.PlayAfterWork(MediaSelection.Songs(song)))

        queuedSongs() shouldBe listOf(movement(10), movement(11), song)
    }

    @Test
    fun `play after this work still lands after the work when the song advances while queuing`() = runTest {
        val tail = createSong(id = 20)
        playing(0, movement(10), movement(11), movement(12), tail)
        insertsPlayNextAfterCurrent(advanceFirst = true)

        handler.handle(MediaAction.PlayAfterWork(songs))

        queuedSongs() shouldBe listOf(movement(10), movement(11), movement(12), song, other, tail)
    }

    @Test
    fun `play after this work leaves the songs in place when playback has already left the work`() = runTest {
        val tail = createSong(id = 20)
        playing(2, movement(10), movement(11), movement(12), tail)
        insertsPlayNextAfterCurrent(advanceFirst = true)

        handler.handle(MediaAction.PlayAfterWork(songs))

        queuedSongs() shouldBe listOf(movement(10), movement(11), movement(12), tail, song, other)
        queueOperations.moves shouldBe emptyList()
    }

    @Test
    fun `play after this work outside a work adds nothing`() = runTest {
        playing(0, createSong(id = 10), createSong(id = 20))

        handler.handle(MediaAction.PlayAfterWork(songs)) shouldBe Message(MediaActionMessage.NoSongs)

        playbackOperations.playedNext shouldBe emptyList()
        queueOperations.moves shouldBe emptyList()
    }

    @Test
    fun `duplicates offer add anyway which adds them`() = runTest {
        val playlist = createPlaylist(id = 1, name = "Favourites")
        playlistRepository.setSongsForPlaylist(playlist, listOf(song))

        val result = handler.handle(MediaAction.AddToPlaylist(songs, playlist))

        result shouldBe Message(
            MediaActionMessage.AlreadyInPlaylist("Favourites", 1),
            SnackbarAction(SnackbarAction.Label.AddAnyway, MediaAction.AddToPlaylist(songs, playlist, ignoreDuplicates = true)),
        )
        handler.handle((result as Message).action!!.action) shouldBe Message(MediaActionMessage.AddedToPlaylist("Favourites", 2))
        playlistRepository.addedToPlaylist shouldBe listOf(playlist to listOf(song, other))
    }

    @Test
    fun `create playlist names the new playlist`() = runTest {
        handler.handle(MediaAction.CreatePlaylist(songs, "Road trip")) shouldBe Message(MediaActionMessage.PlaylistCreated("Road trip"))
    }

    @Test
    fun `favourite reports the count and an empty selection says there are no songs`() = runTest {
        handler.handle(MediaAction.Favourite(songs)) shouldBe Message(MediaActionMessage.AddedToFavourites(2))
        handler.handle(MediaAction.Favourite(MediaSelection.Songs(emptyList()))) shouldBe Message(MediaActionMessage.NoSongs)

        songRepository.favouriteChanges shouldBe listOf(listOf(song.id, other.id) to true)
    }

    @Test
    fun `removing favourites offers an undo that favourites the same songs again`() = runTest {
        val result = handler.handle(MediaAction.Favourite(songs, favourite = false))

        result shouldBe Message(
            MediaActionMessage.RemovedFromFavourites(2),
            SnackbarAction(SnackbarAction.Label.Undo, MediaAction.Favourite(MediaSelection.Songs(listOf(song, other)))),
        )
        handler.handle((result as Message).action!!.action) shouldBe Message(MediaActionMessage.AddedToFavourites(2))
        songRepository.favouriteChanges shouldBe listOf(listOf(song.id, other.id) to false, listOf(song.id, other.id) to true)
    }

    @Test
    fun `exclude runs straight away and its undo includes the same songs`() = runTest {
        val result = handler.handle(MediaAction.Exclude(songs))

        result shouldBe Message(
            MediaActionMessage.Excluded(2),
            SnackbarAction(SnackbarAction.Label.Undo, MediaAction.Include(MediaSelection.Songs(listOf(song, other)))),
        )
        handler.handle((result as Message).action!!.action) shouldBe MediaActionResult.None
        songRepository.excludedCalls shouldBe listOf(listOf(song, other) to true, listOf(song, other) to false)
    }

    @Test
    fun `remove from playlist runs straight away and its undo restores the old order`() = runTest {
        val playlist = createPlaylist(id = 7, name = "Road trip")
        val third = createSong(id = 3, name = "Lucky")
        val before = listOf(song, other, third).mapIndexed { index, it -> PlaylistSong(id = index.toLong(), sortOrder = index.toLong(), song = it) }
        val removed = listOf(before[1])

        val result = handler.handle(MediaAction.RemoveFromPlaylist(playlist, removed, before))

        result shouldBe Message(
            MediaActionMessage.RemovedFromPlaylist("Road trip", 1),
            SnackbarAction(SnackbarAction.Label.Undo, MediaAction.RestoreToPlaylist(playlist, removed, before)),
        )
        playlistRepository.removedFromPlaylist shouldBe listOf(playlist to removed)

        // The repository appends the re-added song, so the playlist reads back as song, third, other.
        playlistRepository.setSongsForPlaylist(playlist, listOf(song, third))
        handler.handle((result as Message).action!!.action) shouldBe MediaActionResult.None

        playlistRepository.addedToPlaylist shouldBe listOf(playlist to listOf(other))
        playlistRepository.reorderedSongs!!.map { it.song to it.sortOrder } shouldBe listOf(song to 0L, other to 1L, third to 2L)
    }

    @Test
    fun `delete asks first then deletes what was confirmed`() = runTest {
        val result = handler.handle(MediaAction.Delete(MediaSelection.Songs(song)))

        result shouldBe MediaActionResult.ConfirmationRequired(
            MediaActionMessage.ConfirmDelete("Chlorophyll Loop", 1),
            MediaAction.Delete(MediaSelection.Songs(song), confirmed = true),
        )
        songRepository.removed shouldBe emptyList()

        handler.handle((result as MediaActionResult.ConfirmationRequired).confirmAction) shouldBe Message(MediaActionMessage.Deleted(1))
        songRepository.removed shouldBe listOf(song)
    }

    @Test
    fun `deleting an album confirms its song count then deletes exactly those songs`() = runTest {
        songRepository.applyQueryPredicates = true
        val first = createSong(id = 5, track = 1, path = "content://5")
        val second = createSong(id = 6, track = 2, path = "content://6")
        val elsewhere = createSong(id = 7, album = "Hejira")
        songRepository.setSongs(listOf(first, second, elsewhere))
        val sentToDeleter = mutableListOf<Song>()
        actions.fileDeleter = SongFileDeleter { sentToDeleter.add(it) }
        val album = createAlbum()

        val result = handler.handle(MediaAction.Delete(MediaSelection.Albums(album))) as MediaActionResult.ConfirmationRequired

        result.message shouldBe MediaActionMessage.ConfirmDeleteAlbums(album.name, albumCount = 1, songCount = 2)

        // The album has grown since the confirmation was shown
        songRepository.setSongs(listOf(first, second, elsewhere, createSong(id = 8, track = 3, path = "content://8")))

        handler.handle(result.confirmAction) shouldBe Message(MediaActionMessage.Deleted(2))
        sentToDeleter shouldBe listOf(first, second)
        songRepository.removed shouldBe listOf(first, second)
    }

    @Test
    fun `a failed delete says how many failed`() = runTest {
        actions.fileDeleter = SongFileDeleter { false }

        handler.handle(MediaAction.Delete(documentSongs, confirmed = true)) shouldBe Message(MediaActionMessage.DeleteFailed(2))
    }

    @Test
    fun `a partly failed delete gives both counts`() = runTest {
        actions.fileDeleter = SongFileDeleter { it.id == song.id }

        handler.handle(MediaAction.Delete(documentSongs, confirmed = true)) shouldBe Message(MediaActionMessage.DeletedSome(deletedCount = 1, failedCount = 1))
    }

    @Test
    fun `a declined delete says nothing`() = runTest {
        actions.mediaStoreDeleter = MediaStoreSongDeleter { songs, _ -> MediaStoreDeletion(emptySet(), declined = songs.toSet()) }
        val scanned = createSong(id = 9, path = "/storage/emulated/0/Music/a.mp3")

        handler.handle(MediaAction.Delete(MediaSelection.Songs(scanned), confirmed = true)) shouldBe MediaActionResult.None
    }

    @Test
    fun `deleting a one-song album names the album in the confirmation`() = runTest {
        songRepository.applyQueryPredicates = true
        songRepository.setSongs(listOf(createSong(id = 5)))
        val album = createAlbum()

        val result = handler.handle(MediaAction.Delete(MediaSelection.Albums(album))) as MediaActionResult.ConfirmationRequired

        result.message shouldBe MediaActionMessage.ConfirmDeleteAlbums(album.name, albumCount = 1, songCount = 1)
    }

    @Test
    fun `go to album navigates or says it isn't there`() = runTest {
        handler.handle(MediaAction.GoToAlbum(MediaSelection.Songs(song))) shouldBe Message(MediaActionMessage.NotFound)

        val album = createAlbum()
        albumRepository.setAlbums(listOf(album))
        handler.handle(MediaAction.GoToAlbum(MediaSelection.Songs(song))) shouldBe MediaActionResult.Navigate(NavigationTarget.Album(album))
    }

    @Test
    fun `edit tags opens the editor for the songs that support it`() = runTest {
        val remote = createSong(id = 3, mediaProvider = MediaProviderType.Jellyfin)

        handler.handle(MediaAction.EditTags(MediaSelection.Songs(listOf(song, remote)))) shouldBe
            MediaActionResult.Navigate(NavigationTarget.TagEditor(listOf(song)))
        actions.proFeaturesAsked shouldBe emptyList()
    }

    @Test
    fun `editing several songs' tags at once asks the Pro gate`() = runTest {
        handler.handle(MediaAction.EditTags(songs)) shouldBe MediaActionResult.Navigate(NavigationTarget.TagEditor(listOf(song, other)))

        actions.proFeaturesAsked shouldBe listOf(ProFeature.BatchTagEdit)
    }

    @Test
    fun `a refused batch tag edit opens nothing since the gate has asked for the upgrade`() = runTest {
        actions.entitlement.value = Entitlement.Free(trialUsed = true)

        handler.handle(MediaAction.EditTags(songs)) shouldBe MediaActionResult.None
    }

    @Test
    fun `a batch tag edit goes ahead while the store hasn't answered - so a purchaser is never blocked`() = runTest {
        actions.entitlement.value = Entitlement.Unknown

        handler.handle(MediaAction.EditTags(songs)) shouldBe MediaActionResult.Navigate(NavigationTarget.TagEditor(listOf(song, other)))
    }

    @Test
    fun `editing one song's tags stays free after the trial`() = runTest {
        actions.entitlement.value = Entitlement.Free(trialUsed = true)

        handler.handle(MediaAction.EditTags(MediaSelection.Songs(song))) shouldBe
            MediaActionResult.Navigate(NavigationTarget.TagEditor(listOf(song)))
        actions.proFeaturesAsked shouldBe emptyList()
    }

    @Test
    fun `song info opens the song`() = runTest {
        handler.handle(MediaAction.SongInfo(MediaSelection.Songs(song))) shouldBe MediaActionResult.Navigate(NavigationTarget.SongInfo(song))
    }

    @Test
    fun `share hands back the share request`() = runTest {
        handler.handle(MediaAction.Share(songs)).shouldBeInstanceOf<MediaActionResult.Share>()
    }

    @Test
    fun `download and remove download report the count`() = runTest {
        val remote = MediaSelection.Songs(createSong(id = 3, mediaProvider = MediaProviderType.Jellyfin, path = "jellyfin://3"))

        handler.handle(MediaAction.Download(remote)) shouldBe Message(MediaActionMessage.DownloadQueued(1))
        handler.handle(MediaAction.RemoveDownload(remote)) shouldBe Message(MediaActionMessage.DownloadRemoved(1))
        handler.handle(MediaAction.Download(MediaSelection.Songs(song))) shouldBe Message(MediaActionMessage.NoSongs)
    }

    @Test
    fun `a download the entitlement refuses downloads nothing and shows no message`() = runTest {
        actions.downloadAllowed = false
        val remote = MediaSelection.Songs(createSong(id = 3, mediaProvider = MediaProviderType.Jellyfin, path = "jellyfin://3"))

        handler.handle(MediaAction.Download(remote)) shouldBe MediaActionResult.None
        actions.songDownloader.downloaded shouldBe emptyList()
        handler.handle(MediaAction.RemoveDownload(remote)) shouldBe Message(MediaActionMessage.DownloadRemoved(1))
    }

    @Test
    fun `a download without a URL fails`() = runTest {
        actions.songDownloader.unavailable += "jellyfin://3"
        val remote = MediaSelection.Songs(createSong(id = 3, mediaProvider = MediaProviderType.Jellyfin, path = "jellyfin://3"))

        handler.handle(MediaAction.Download(remote)) shouldBe Message(MediaActionMessage.DownloadFailed(1))
    }
}
