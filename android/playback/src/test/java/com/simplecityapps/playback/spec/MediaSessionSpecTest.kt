package com.simplecityapps.playback.spec

import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.RequestHold
import com.simplecityapps.playback.androidauto.MediaIdHelper
import com.simplecityapps.playback.mediasession.CarAccess
import com.simplecityapps.playback.mediasession.SessionCallback
import com.simplecityapps.playback.mediasession.SessionPlayer
import com.simplecityapps.playback.mediasession.TrustedCallers
import com.simplecityapps.playback.persistence.NowPlayingSnapshot
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.entitlement.ServerAccessGate
import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.AlbumGroupKey
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.sorting.PlaylistSongSortOrder
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The media session rules in docs/testing/playback-behaviour-spec.md: what another app (Android Auto, a Bluetooth
 * headset, the notification, Assistant) sees and can do through the session, driven through a [MediaBrowser]
 * connected to it, over the real playback stack.
 */
@RunWith(RobolectricTestRunner::class)
class MediaSessionSpecTest {
    private val album = listOf(albumSong(1, track = 1), albumSong(2, track = 2), albumSong(3, track = 3))

    private val harnesses = mutableListOf<SessionHarness>()

    private val UPGRADE_MESSAGE = "Android Auto is part of Shuttle Music Pro. Open Shuttle Music on your phone to upgrade."

    @After
    fun tearDown() {
        harnesses.forEach(SessionHarness::release)
    }

    @Test
    fun `RS-41 a controller's play, pause, seek and skip act as the app's own buttons do`() {
        val harness = sessionHarness()
        val playback = harness.playback.playbackOperations
        val queue = harness.playback.queueOperations
        loadPaused(harness, listOf(song(1), song(2), song(3)))
        val browser = harness.connect()

        browser.play()
        harness.playback.runUntil { playback.playbackStateFlow.value == PlaybackState.Playing }
        // Playing through the app's playback takes audio focus.
        harness.playback.audioFocus.requests shouldBeGreaterThan 0

        browser.pause()
        harness.playback.runUntil { playback.playbackStateFlow.value == PlaybackState.Paused }

        browser.seekTo(1_000)
        harness.playback.runUntil { playback.progressFlow.value?.position == 1_000 }

        // Next skips even with repeat-one on, as the app's own next button does.
        queue.setRepeatMode(RepeatMode.One)
        browser.seekToNext()
        harness.playback.runUntil { queue.queueStateFlow.value.currentPosition == 1 }

        browser.seekToPreviousMediaItem()
        harness.playback.runUntil { queue.queueStateFlow.value.currentPosition == 0 }

        // Choosing an item in the controller's queue (Android Auto's queue list) skips to it.
        browser.seekTo(2, 0)
        harness.playback.runUntil { queue.queueStateFlow.value.currentPosition == 2 }
    }

    @Test
    fun `RS-42 the browse tree lists the library's folders, an album's songs and search results`() {
        val harness = sessionHarness(songs = album + song(4), albums = listOf(albumOf(album)))
        val browser = harness.connect()

        val root = harness.await(browser.getLibraryRoot(null)).value!!
        root.mediaId shouldBe MediaIdHelper.ROOT_ID
        children(harness, browser, root.mediaId).map { it.mediaMetadata.title.toString() } shouldBe listOf("Artists", "Albums", "Playlists", "Shuffle all")

        val albums = children(harness, browser, "media:/album_root/")
        albums.map { it.mediaMetadata.title.toString() } shouldBe listOf("Blue")
        val songs = children(harness, browser, albums.single().mediaId)
        songs.map { it.mediaMetadata.title.toString() } shouldBe album.map { it.name }
        songs.forEach { it.mediaMetadata.isPlayable shouldBe true }

        harness.await(browser.search("Song2", null))
        val results = harness.await(browser.getSearchResult("Song2", 0, 100, null)).value!!
        // Ranked with typo tolerance, so the exact match leads the near ones.
        results.first().mediaMetadata.title.toString() shouldBe "Song2"

        // An id that names nothing has no children.
        children(harness, browser, "media:/nothing/").shouldBeEmpty()
    }

    @Test
    fun `RS-66 the browse tree lists Favorites first among the playlists, and plays them from the song picked`() {
        val now = Clock.System.now()
        val favourites = listOf(song(4).copy(favouritedAt = now), song(5).copy(favouritedAt = now))
        val harness = sessionHarness(songs = album + favourites)
        val queue = harness.playback.queueOperations
        val browser = harness.connect()

        val playlists = children(harness, browser, "media:/playlist_root/")
        playlists.first().mediaMetadata.title.toString() shouldBe "Favourites"
        val songs = children(harness, browser, playlists.first().mediaId)
        songs.map { it.mediaMetadata.title.toString() } shouldBe favourites.map { it.name }
        songs.forEach { it.mediaMetadata.isPlayable shouldBe true }

        browser.setMediaItem(MediaItem.Builder().setMediaId(songs[1].mediaId).build())
        browser.prepare()
        browser.play()

        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }
        queue.getQueue().map { it.song } shouldBe favourites
        queue.queueStateFlow.value.currentItem?.song shouldBe favourites[1]
    }

    @Test
    fun `RS-43 playing a browsed song queues its album from that song and plays`() {
        val harness = sessionHarness(songs = album, albums = listOf(albumOf(album)))
        val queue = harness.playback.queueOperations
        val browser = harness.connect()
        val albumId = children(harness, browser, "media:/album_root/").single().mediaId
        val second = children(harness, browser, albumId)[1]

        browser.setMediaItem(MediaItem.Builder().setMediaId(second.mediaId).build())
        browser.prepare()
        browser.play()

        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }
        queue.getQueue().map { it.song } shouldBe album
        queue.queueStateFlow.value.currentItem?.song shouldBe album[1]
        // The controller sees the queue as it is.
        harness.playback.runUntil { browser.mediaItemCount == album.size && browser.currentMediaItemIndex == 1 }
        browser.currentMediaItem?.mediaMetadata?.title.toString() shouldBe album[1].name
    }

    @Test
    fun `RS-43a Shuffle all from the browse tree turns shuffle mode on`() {
        val harness = sessionHarness(songs = album, albums = listOf(albumOf(album)))
        val queue = harness.playback.queueOperations
        val browser = harness.connect()

        browser.setMediaItem(MediaItem.Builder().setMediaId(MediaIdHelper.SHUFFLE_ALL_ID).build())
        browser.prepare()
        browser.play()

        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }
        queue.getShuffleMode() shouldBe ShuffleMode.On
        queue.getQueue().map { it.song }.toSet() shouldBe album.toSet()
    }

    @Test
    fun `RS-44a a restored song that can't load shows a controller no player error, until it's played`() {
        val harness = sessionHarness(songs = album)
        val browser = harness.connect()
        val seen = ErrorLog().also { browser.addListener(it) }

        harness.restoreUnreadableSong()

        browser.playerError shouldBe null
        seen.errors.shouldBeEmpty()
        seen.changes.shouldBeEmpty()

        browser.play()
        harness.playback.runUntil { browser.playerError != null }
        seen.errors.size shouldBe 1
    }

    @Test
    fun `RS-44b a failed load the user starts after a restore shows a controller the error`() {
        val harness = sessionHarness(songs = album)
        val browser = harness.connect()
        val seen = ErrorLog().also { browser.addListener(it) }
        harness.restoreUnreadableSong()

        harness.playback.playbackOperations.load(0, skipUnloadable = true, playWhenReady = true) {}
        harness.playback.runUntil { browser.playerError != null }

        seen.errors.size shouldBe 1
    }

    @Test
    fun `RS-44c a listener that saw a player error is told when it clears`() {
        val harness = sessionHarness(songs = album)
        val browser = harness.connect()
        val seen = ErrorLog().also { harness.session.player.addListener(it) }
        harness.restoreUnreadableSong()
        browser.play()
        harness.playback.runUntil { browser.playerError != null }

        harness.playback.run { harness.playback.queueOperations.setQueue(album, position = 0) }
        harness.playback.playbackOperations.load(0) {}
        harness.playback.runUntil { browser.playerError == null }

        seen.changes.last() shouldBe null
    }

    private fun SessionHarness.restoreUnreadableSong() {
        var result: Result<Boolean>? = null
        playback.run { playback.queueOperations.setQueue(listOf(PlaybackHarness.unreadableSong(9)), position = 0) }
        playback.playbackOperations.load(0, skipUnloadable = false) { result = it }
        playback.runUntil { result != null }
        playback.idle()
        result?.isFailure shouldBe true
    }

    private class ErrorLog : Player.Listener {
        val errors = mutableListOf<PlaybackException>()
        val changes = mutableListOf<PlaybackException?>()

        override fun onPlayerError(error: PlaybackException) {
            errors += error
        }

        override fun onPlayerErrorChanged(error: PlaybackException?) {
            changes += error
        }
    }

    @Test
    fun `RS-44 play with no queue loaded resumes the saved queue once it's restored`() {
        // As when a headset's play button starts the app: the saved queue is still being restored.
        val harness = sessionHarness(restored = false)
        val queue = harness.playback.queueOperations
        val saved = listOf(song(1), song(2))
        val browser = harness.connect()

        browser.play()
        harness.playback.idle()
        harness.playback.run { queue.setQueue(saved, position = 1) }
        queue.hasRestoredQueue = true

        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }
        queue.queueStateFlow.value.currentItem?.song shouldBe saved[1]
        queue.getQueue().map { it.song } shouldBe saved
    }

    @Test
    fun `RS-64 the resumption controls get the saved song straight away, and the restored queue once it's there`() {
        // As when the system builds its resumption controls, after a reboot or with S2 not running.
        val harness = sessionHarness(restored = false)
        val queue = harness.playback.queueOperations
        val saved = listOf(song(1), song(2))
        harness.playback.playbackPreferenceManager.nowPlaying = NowPlayingSnapshot.of(saved[1])
        harness.playback.playbackPreferenceManager.playbackPosition = 30_000
        harness.connect()
        val controller = harness.session.connectedControllers.first()

        val offered = harness.await(harness.callback.onPlaybackResumption(harness.session, controller, false))
        offered.mediaItems.map { it.mediaId } shouldBe listOf(saved[1].id.toString())
        offered.mediaItems.single().mediaMetadata.title shouldBe saved[1].name
        offered.startPositionMs shouldBe 30_000

        // To play, it waits for the restored queue.
        val resumed = harness.callback.onPlaybackResumption(harness.session, controller, true)
        harness.playback.idle()
        resumed.isDone shouldBe false
        harness.playback.run { queue.setQueue(saved, position = 1) }
        queue.hasRestoredQueue = true
        harness.await(resumed).mediaItems.size shouldBe 2

        // Once restored, the player's own items answer either way.
        harness.await(harness.callback.onPlaybackResumption(harness.session, controller, false)).mediaItems.size shouldBe 2
    }

    @Test
    fun `RS-45 the shuffle and repeat buttons change the modes and show the ones they're in`() {
        val harness = sessionHarness()
        val queue = harness.playback.queueOperations
        loadPaused(harness, listOf(song(1), song(2), song(3)))
        val browser = harness.connect()
        browser.mediaButtonPreferences.map { it.icon } shouldBe listOf(CommandButton.ICON_SHUFFLE_OFF, CommandButton.ICON_REPEAT_OFF, CommandButton.ICON_HEART_UNFILLED)

        harness.await(browser.sendCustomCommand(SessionCallback.TOGGLE_SHUFFLE, Bundle.EMPTY)).resultCode shouldBe SessionResult.RESULT_SUCCESS
        harness.playback.runUntil { queue.getShuffleMode() == ShuffleMode.On }

        harness.await(browser.sendCustomCommand(SessionCallback.TOGGLE_REPEAT, Bundle.EMPTY))
        queue.getRepeatMode() shouldBe RepeatMode.All
        harness.playback.runUntil { browser.mediaButtonPreferences.map { it.icon } == listOf(CommandButton.ICON_SHUFFLE_ON, CommandButton.ICON_REPEAT_ALL, CommandButton.ICON_HEART_UNFILLED) }

        harness.await(browser.sendCustomCommand(SessionCallback.TOGGLE_REPEAT, Bundle.EMPTY))
        harness.playback.runUntil { browser.mediaButtonPreferences.map { it.icon } == listOf(CommandButton.ICON_SHUFFLE_ON, CommandButton.ICON_REPEAT_ONE, CommandButton.ICON_HEART_UNFILLED) }
    }

    @Test
    fun `RS-45b a movement of a work shows its movement as the title when Classical display is on, and a controller hears when it changes`() {
        val work = listOf(1L, 2L).map { classical(it, "Movement $it", "Symphony No. 5") }
        val harness = sessionHarness(songs = work)
        loadPaused(harness, work)
        val browser = harness.connect()
        val plain = browser.mediaMetadata.title

        harness.classicalDisplay.value = true
        harness.playback.runUntil { browser.mediaMetadata.title.toString() == "I. Movement 1" }
        browser.mediaMetadata.artist.toString() shouldBe "Beethoven: Symphony No. 5 · Kleiber"

        harness.classicalDisplay.value = false
        harness.playback.runUntil { browser.mediaMetadata.title == plain }
    }

    @Test
    fun `RS-45d a listener that was removed no longer hears the metadata change`() {
        val harness = sessionHarness()
        val player = harness.session.player
        var heard = 0
        val listener =
            object : Player.Listener {
                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    heard++
                }
            }
        player.addListener(listener)

        harness.classicalDisplay.value = true
        harness.playback.runUntil { heard == 1 }

        player.removeListener(listener)
        harness.classicalDisplay.value = false
        harness.playback.runUntil { true }
        heard shouldBe 1
    }

    @Test
    fun `RS-45c pop songs sharing a work tag, and a song missing from the queue, keep their own metadata`() {
        val pops = listOf(1L, 2L).map { song(it).copy(name = "Hold On", albumArtist = "Wilson Phillips", composer = "Wilson Phillips", work = "Hold On", genres = listOf("Pop")) }
        val harness = sessionHarness(songs = pops)
        harness.classicalDisplay.value = true
        loadPaused(harness, pops)
        val browser = harness.connect()

        browser.mediaMetadata.title.toString() shouldBe "Hold On"
        browser.mediaMetadata.artist.toString() shouldBe "Wilson Phillips"

        val work = listOf(1L, 2L).map { classical(it, "Movement $it", "Symphony No. 5") }
        val loaded = sessionHarness(songs = work)
        loadPaused(loaded, work)
        val noQueue = object : QueueOperations by loaded.playback.queueOperations {
            override fun getQueue() = emptyList<QueueItem>()
        }
        val player = SessionPlayer(loaded.playback.appPlayer, loaded.playback.playbackOperations, noQueue, CoroutineScope(Dispatchers.Main.immediate), MutableStateFlow(true))
        player.mediaMetadata.title shouldBe loaded.playback.appPlayer.mediaMetadata.title
    }

    @Test
    fun `RS-45a the like button toggles the current song's favourite and shows whether it is one`() {
        val songs = listOf(song(1), song(2), song(3))
        val harness = sessionHarness(songs = songs)
        loadPaused(harness, songs)
        val browser = harness.connect()
        fun icons() = browser.mediaButtonPreferences.map { it.icon }
        harness.playback.runUntil { icons().lastOrNull() == CommandButton.ICON_HEART_UNFILLED }

        harness.await(browser.sendCustomCommand(SessionCallback.TOGGLE_FAVOURITE, Bundle.EMPTY)).resultCode shouldBe SessionResult.RESULT_SUCCESS
        harness.playback.runUntil { harness.songRepository.favouriteChanges.isNotEmpty() }
        harness.songRepository.favouriteChanges.last() shouldBe (listOf(1L) to true)
        harness.playback.runUntil { icons().lastOrNull() == CommandButton.ICON_HEART_FILLED }

        harness.await(browser.sendCustomCommand(SessionCallback.TOGGLE_FAVOURITE, Bundle.EMPTY))
        harness.playback.runUntil { icons().lastOrNull() == CommandButton.ICON_HEART_UNFILLED }
        harness.songRepository.favouriteChanges.last() shouldBe (listOf(1L) to false)
    }

    @Test
    fun `RS-46 a voice search plays what it finds, and adding one adds the songs it names`() {
        val songs = listOf(song(1), song(2), song(3))
        val harness = sessionHarness(songs = songs)
        val queue = harness.playback.queueOperations
        val browser = harness.connect()

        playRequest(harness, browser, searchItem("Song2"))
        queue.getQueue().map { it.song } shouldBe listOf(songs[1])

        // Adding a search or a file to the queue adds the songs they name, as playing them would.
        browser.addMediaItem(searchItem("Song3"))
        harness.playback.runUntil { queue.getQueue().size == 2 }
        browser.addMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(songs[0].path)).build()).build())
        harness.playback.runUntil { queue.getQueue().size == 3 }
        queue.getQueue().map { it.song } shouldBe listOf(songs[1], songs[2], songs[0])
    }

    @Test
    fun `RS-70 a search asked for as the app starts plays, though the app asking disconnects before the saved queue is restored`() {
        // As an app on the old session library asks (#1179): it disconnects a second later, while a large library's
        // saved queue is still being restored.
        val songs = listOf(song(1), song(2), song(3))
        val harness = sessionHarness(songs = songs, restored = false)
        val queue = harness.playback.queueOperations
        val browser = harness.connect()

        browser.setMediaItem(searchItem("Song2"))
        browser.prepare()
        browser.play()
        harness.playback.idle()
        harness.disconnect(browser)
        harness.playback.run { queue.setQueue(listOf(songs[0], songs[2]), position = 1) }
        queue.hasRestoredQueue = true

        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }
        queue.getQueue().map { it.song } shouldBe listOf(songs[1])

        // Past the hold, the service stays started for the playback Media3 started it for.
        harness.passMainTime(RequestHold.SETTLE_MS * 2)
        harness.serviceDestroyed shouldBe false
        harness.serviceStarted shouldBe true
        harness.playback.playbackOperations.playbackStateFlow.value shouldBe PlaybackState.Playing
    }

    @Test
    fun `RS-71 a request that plays nothing, made while music plays, leaves it playing once the app asking disconnects`() {
        // As an assistant asks for something that isn't in the library (#1179 review): the service Media3 started for
        // the music must stay started.
        val songs = listOf(song(1), song(2))
        val harness = sessionHarness(songs = songs)
        val player = harness.connect()
        player.setMediaItem(searchItem("Song1"))
        player.prepare()
        player.play()
        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }
        harness.disconnect(player)
        harness.passMainTime(RequestHold.SETTLE_MS * 2)
        harness.serviceDestroyed shouldBe false

        listOf(searchItem("Nothing like it"), MediaItem.Builder().setMediaId("song-404").build()).forEach { item ->
            val assistant = harness.connect()
            assistant.setMediaItem(item)
            assistant.prepare()
            assistant.play()
            harness.playback.idle()
            harness.disconnect(assistant)
            harness.passMainTime(RequestHold.SETTLE_MS * 2)

            harness.serviceDestroyed shouldBe false
            harness.playback.playbackOperations.playbackStateFlow.value shouldBe PlaybackState.Playing
            harness.playback.queueOperations.getQueue().map { it.song } shouldBe listOf(songs[0])
        }
    }

    @Test
    fun `RS-60 a voice search focused on an artist, album, song, genre or playlist plays the closest match`() {
        val blue = listOf(albumSong(1, track = 1), albumSong(2, track = 2), albumSong(3, track = 3)).map { it.copy(genres = listOf("Folk")) }
        val other = song(4).copy(name = "Harvest Moon", albumArtist = "Neil Young", album = "Harvest Moon", genres = listOf("Rock"))
        val playlist = Playlist(id = 1, name = "Sunday Morning", songCount = 2, duration = 0, sortOrder = PlaylistSongSortOrder.Position, mediaProvider = MediaProviderType.Shuttle, externalId = null)
        val harness = SessionHarness(songs = blue + other, playlists = mapOf(playlist to listOf(other, blue[0]))).also { harnesses += it }
        val queue = harness.playback.queueOperations
        val browser = harness.connect()

        playRequest(harness, browser, searchItem("joni", MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_ARTIST to "Joni"))
        queue.getQueue().map { it.song } shouldBe blue

        playRequest(harness, browser, searchItem("harvest moon", MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_ALBUM to "Harvest Moon"))
        queue.getQueue().map { it.song } shouldBe listOf(other)

        // A song plays with the rest of its album after it; a title heard differently finds the closest.
        playRequest(harness, browser, searchItem("song 2", MediaStore.Audio.Media.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_TITLE to "Song 2"))
        queue.getQueue().map { it.song } shouldBe blue
        queue.queueStateFlow.value.currentItem?.song shouldBe blue[1]

        playRequest(harness, browser, searchItem("folk", MediaStore.Audio.Genres.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_GENRE to "Folk"))
        // A genre plays with shuffle on: the base queue stays in library order, so turning shuffle off restores it.
        queue.getShuffleMode() shouldBe ShuffleMode.On
        queue.getQueue(ShuffleMode.Off).map { it.song } shouldBe blue
        queue.getQueue(ShuffleMode.On).map { it.song }.toSet() shouldBe blue.toSet()

        // Shuffle mode stays on for the next request, so turn it off to read the playlist's own order.
        harness.playback.run { queue.setShuffleMode(ShuffleMode.Off, reshuffle = false) }

        playRequest(harness, browser, searchItem("sunday morning", MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_PLAYLIST to "Sunday Morning"))
        queue.getQueue().map { it.song } shouldBe listOf(other, blue[0])

        // Unstructured: the words alone.
        playRequest(harness, browser, searchItem("Neil Young"))
        queue.getQueue().map { it.song } shouldBe listOf(other)
    }

    @Test
    fun `RS-61 a voice search for nothing in particular resumes the queue, or shuffles the library when there's none`() {
        val songs = (1L..8L).map { song(it) }
        val harness = sessionHarness(songs = songs)
        val queue = harness.playback.queueOperations
        val browser = harness.connect()

        // "Play music" with no queue: every song, shuffled.
        playRequest(harness, browser, searchItem("  "))
        queue.getShuffleMode() shouldBe ShuffleMode.On
        queue.getQueue(ShuffleMode.Off).map { it.song } shouldBe songs
        queue.getQueue(ShuffleMode.On).map { it.song }.toSet() shouldBe songs.toSet()

        // With a queue: it plays as it is, from where it was, whether the search is blank or names nothing at all.
        harness.playback.run { queue.setQueue(songs.take(3), position = 1) }
        playRequest(harness, browser, searchItem(""))
        queue.getQueue().map { it.song } shouldBe songs.take(3)
        queue.queueStateFlow.value.currentItem?.song shouldBe songs[1]
        playRequest(harness, browser, MediaItem.Builder().build())
        queue.getQueue().map { it.song } shouldBe songs.take(3)
        queue.queueStateFlow.value.currentItem?.song shouldBe songs[1]
    }

    @Test
    fun `RS-47 an app that isn't trusted can play and control playback but can't browse or change the queue`() {
        val songs = listOf(song(1), song(2), song(3))
        val harness = sessionHarness(songs = songs, trusted = false)
        val queue = harness.playback.queueOperations
        val browser = harness.connect()

        val root = harness.await(browser.getLibraryRoot(null)).value!!
        children(harness, browser, root.mediaId).shouldBeEmpty()
        browser.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) shouldBe false
        browser.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) shouldBe true
        browser.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) shouldBe true

        playRequest(harness, browser, searchItem("Song2"))
        queue.getQueue().map { it.song } shouldBe listOf(songs[1])

        browser.clearMediaItems()
        browser.addMediaItem(searchItem("Song3"))
        harness.playback.idle()
        queue.getQueue().map { it.song } shouldBe listOf(songs[1])

        // A trusted controller (the system, Android Auto) can.
        val trusted = sessionHarness(songs = songs)
        trusted.playback.run { trusted.playback.queueOperations.setQueue(songs) }
        trusted.connect().clearMediaItems()
        trusted.playback.runUntil { trusted.playback.queueOperations.getQueue().isEmpty() }
    }

    @Test
    fun `RS-57 a file opened from another app that's in the library plays as its library song, on its own`() {
        val path = checkNotNull(Uri.parse(PlaybackHarness.resourceUri(PlaybackHarness.TONE_2S)).path)
        // The same file under both local providers (#420), MediaStore's row first in the library.
        val mediaStoreRow = song(1).copy(path = path, mediaProvider = MediaProviderType.MediaStore)
        val shuttleRow = song(2).copy(path = path, mediaProvider = MediaProviderType.Shuttle)
        val harness = sessionHarness(songs = listOf(mediaStoreRow, shuttleRow, song(3), song(4)))
        val queue = harness.playback.queueOperations
        loadPaused(harness, listOf(song(3), song(4)))

        harness.playRequests.playFromUri(Uri.parse("file://$path"), "audio/wav")
        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }

        queue.getQueue().map { it.song } shouldBe listOf(shuttleRow)
    }

    @Test
    fun `RS-58 a file opened from another app that isn't in the library plays on its own, outside the library`() {
        val uri = PlaybackHarness.resourceUri(PlaybackHarness.TONE_3S)
        val harness = sessionHarness(songs = listOf(song(1), song(2)))
        val queue = harness.playback.queueOperations
        loadPaused(harness, listOf(song(1), song(2)))

        harness.playRequests.playFromUri(Uri.parse(uri), "audio/wav")
        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }

        val opened = queue.getQueue().map { it.song }.single()
        opened.path shouldBe uri
        opened.isInLibrary shouldBe false
        opened.name shouldBe "tone-3s"
    }

    @Test
    fun `RS-68 a car without Shuttle Music Pro browses one upgrade item, and playing it says why it can't`() {
        val harness = sessionHarness(songs = listOf(song(1), song(2)), car = true, entitlement = Entitlement.Free(trialUsed = true))
        val errors = mutableListOf<SessionError>()
        val browser = harness.connect(
            object : MediaBrowser.Listener {
                override fun onError(controller: MediaController, sessionError: SessionError) {
                    errors += sessionError
                }
            }
        )

        val root = harness.await(browser.getLibraryRoot(null)).value!!
        root.mediaId shouldBe SessionCallback.UPGRADE_ROOT_ID
        val upgrade = children(harness, browser, root.mediaId).single()
        upgrade.mediaMetadata.title.toString() shouldBe "Upgrade to Shuttle Music Pro"
        upgrade.mediaMetadata.subtitle.toString() shouldBe UPGRADE_MESSAGE
        // Playable, as Android Auto may hide an item that's neither playable nor browsable.
        upgrade.mediaMetadata.isPlayable shouldBe true
        upgrade.mediaMetadata.isBrowsable shouldBe false

        browser.setMediaItem(MediaItem.Builder().setMediaId(upgrade.mediaId).build())
        harness.playback.runUntil { errors.isNotEmpty() }
        errors.single().code shouldBe SessionError.ERROR_SESSION_PREMIUM_ACCOUNT_REQUIRED
        errors.single().message shouldBe UPGRADE_MESSAGE
        harness.playback.queueOperations.getQueue().shouldBeEmpty()
        harness.trialStarts shouldBe 0
    }

    @Test
    fun `RS-68 a car browses the library with Pro, the trial or a store that hasn't answered, and not once the trial has ended`() {
        val rootFor = listOf(
            Entitlement.Pro(ProSource.Lifetime),
            Entitlement.Trial(Clock.System.now() + 1.days),
            Entitlement.Unknown,
            Entitlement.Free(trialUsed = true)
        ).associateWith { entitlement ->
            val harness = sessionHarness(songs = listOf(song(1)), car = true, entitlement = entitlement)
            harness.await(harness.connect().getLibraryRoot(null)).value!!.mediaId.also { harness.trialStarts shouldBe 0 }
        }

        rootFor.values.toList() shouldBe listOf(MediaIdHelper.ROOT_ID, MediaIdHelper.ROOT_ID, MediaIdHelper.ROOT_ID, SessionCallback.UPGRADE_ROOT_ID)
    }

    @Test
    fun `RS-68 a car's first connection starts the trial once, and browses the library`() {
        val harness = sessionHarness(songs = listOf(song(1)), car = true, entitlement = Entitlement.Free(trialUsed = false))
        val browser = harness.connect()

        harness.await(browser.getLibraryRoot(null)).value!!.mediaId shouldBe MediaIdHelper.ROOT_ID
        harness.await(browser.getLibraryRoot(null)).value!!.mediaId shouldBe MediaIdHelper.ROOT_ID
        children(harness, browser, MediaIdHelper.ROOT_ID).map { it.mediaMetadata.title.toString() } shouldBe listOf("Artists", "Albums", "Playlists", "Shuffle all")

        harness.trialStarts shouldBe 1
        (harness.entitlement.value is Entitlement.Trial) shouldBe true
    }

    @Test
    fun `RS-68 a controller that isn't a car is never gated and never starts the trial`() {
        val harness = sessionHarness(songs = album, albums = listOf(albumOf(album)), entitlement = Entitlement.Free(trialUsed = true))
        val browser = harness.connect()

        harness.await(browser.getLibraryRoot(null)).value!!.mediaId shouldBe MediaIdHelper.ROOT_ID
        children(harness, browser, "media:/album_root/").map { it.mediaMetadata.title.toString() } shouldBe listOf("Blue")
        playRequest(harness, browser, MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("Song2").build()).build())
        harness.playback.queueOperations.queueStateFlow.value.currentItem?.song?.name shouldBe "Song2"

        val untouched = sessionHarness(songs = album, entitlement = Entitlement.Free(trialUsed = false))
        harness.await(untouched.connect().getLibraryRoot(null))
        untouched.trialStarts shouldBe 0
    }

    @Test
    fun `RS-68 a locked car reaches nothing in the library around the upgrade item`() {
        val unlocked = sessionHarness(songs = album, albums = listOf(albumOf(album)), car = true)
        val unlockedBrowser = unlocked.connect()
        val albumId = children(unlocked, unlockedBrowser, "media:/album_root/").single().mediaId
        val songId = children(unlocked, unlockedBrowser, albumId)[1].mediaId

        val harness = sessionHarness(songs = album, albums = listOf(albumOf(album)), car = true, entitlement = Entitlement.Free(trialUsed = true))
        val errors = mutableListOf<SessionError>()
        val browser = harness.connect(
            object : MediaBrowser.Listener {
                override fun onError(controller: MediaController, sessionError: SessionError) {
                    errors += sessionError
                }
            }
        )

        // The real root, an id it kept from before, shows only the upgrade item; any other folder is empty.
        children(harness, browser, MediaIdHelper.ROOT_ID).map { it.mediaId } shouldBe listOf(SessionCallback.UPGRADE_ITEM_ID)
        children(harness, browser, "media:/album_root/").shouldBeEmpty()
        children(harness, browser, albumId).shouldBeEmpty()
        harness.await(browser.getItem(songId)).resultCode shouldBe SessionError.ERROR_NOT_SUPPORTED
        harness.await(browser.search("Song2", null)).resultCode shouldBe SessionError.ERROR_NOT_SUPPORTED
        harness.await(browser.getSearchResult("Song2", 0, 100, null)).value.orEmpty().shouldBeEmpty()

        browser.setMediaItem(MediaItem.Builder().setMediaId(songId).build())
        harness.playback.runUntil { errors.size == 1 }
        browser.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("Song2").build()).build())
        harness.playback.runUntil { errors.size == 2 }
        errors.map { it.code }.distinct() shouldBe listOf(SessionError.ERROR_SESSION_PREMIUM_ACCOUNT_REQUIRED)
        harness.playback.queueOperations.getQueue().shouldBeEmpty()

        // Nor does it resume the saved queue.
        val resumed = harness.callback.onPlaybackResumption(harness.session, harness.session.connectedControllers.first(), true)
        harness.playback.runUntil { resumed.isDone }
        runCatching { resumed.get() }.isFailure shouldBe true
    }

    @Test
    fun `RS-68 a connected car moves to the library on an upgrade, and back to the upgrade item when the trial ends`() {
        val harness = sessionHarness(songs = listOf(song(1)), car = true, entitlement = Entitlement.Free(trialUsed = true))
        val changed = mutableListOf<String>()
        val browser = harness.connect(
            object : MediaBrowser.Listener {
                override fun onChildrenChanged(
                    browser: MediaBrowser,
                    parentId: String,
                    itemCount: Int,
                    params: MediaLibraryService.LibraryParams?
                ) {
                    changed += parentId
                }
            }
        )
        val root = harness.await(browser.getLibraryRoot(null)).value!!.mediaId
        root shouldBe SessionCallback.UPGRADE_ROOT_ID
        harness.await(browser.subscribe(root, null))

        harness.entitlement.value = Entitlement.Pro(ProSource.Lifetime)
        harness.playback.runUntil { root in changed }
        children(harness, browser, root).map { it.mediaMetadata.title.toString() } shouldBe listOf("Artists", "Albums", "Playlists", "Shuffle all")

        // A car that connected during the trial, on the real root, gets the upgrade item once it ends.
        val trial = sessionHarness(songs = listOf(song(1)), car = true, entitlement = Entitlement.Trial(Clock.System.now() + 1.days))
        val trialChanged = mutableListOf<String>()
        val trialBrowser = trial.connect(
            object : MediaBrowser.Listener {
                override fun onChildrenChanged(
                    browser: MediaBrowser,
                    parentId: String,
                    itemCount: Int,
                    params: MediaLibraryService.LibraryParams?
                ) {
                    trialChanged += parentId
                }
            }
        )
        val trialRoot = trial.await(trialBrowser.getLibraryRoot(null)).value!!.mediaId
        trialRoot shouldBe MediaIdHelper.ROOT_ID
        trial.await(trialBrowser.subscribe(trialRoot, null))

        trial.entitlement.value = Entitlement.Free(trialUsed = true)
        trial.playback.runUntil { trialRoot in trialChanged }
        children(trial, trialBrowser, trialRoot).map { it.mediaId } shouldBe listOf(SessionCallback.UPGRADE_ITEM_ID)
    }

    @Test
    fun `RS-68 Android Auto, Android Automotive and the desktop head unit are cars`() {
        val carAccess = CarAccess(ServerAccessGate(MutableStateFlow(Entitlement.Unknown), startTrial = null))
        fun controller(packageName: String) = MediaSession.ControllerInfo.createTestOnlyControllerInfo(packageName, 0, 0, 0, 0, false, Bundle.EMPTY, false)

        listOf("com.google.android.projection.gearhead", "com.android.car.media", "com.google.android.autosimulator", "com.example.player")
            .map { carAccess.isCar(controller(it)) } shouldBe listOf(true, true, true, false)
    }

    @Test
    fun `RS-47 a controller Media3 trusts, Android Auto, Wear OS and Google Assistant are trusted, another app isn't`() {
        fun controller(
            packageName: String,
            trusted: Boolean = false
        ) = MediaSession.ControllerInfo.createTestOnlyControllerInfo(packageName, 0, 0, 0, 0, trusted, Bundle.EMPTY, false)

        TrustedCallers.isTrusted(controller("com.example.player", trusted = true)) shouldBe true
        listOf(
            "com.google.android.projection.gearhead",
            "com.google.android.autosimulator",
            "com.google.android.wearable.app",
            "com.google.android.googlequicksearchbox",
            "com.google.android.carassistant",
            "com.example.player"
        ).map { TrustedCallers.isTrusted(controller(it)) } shouldBe listOf(true, true, true, true, true, false)
    }

    private fun classical(
        id: Long,
        name: String,
        work: String
    ) = song(id).copy(name = name, albumArtist = "Berliner Philharmoniker", composer = "Beethoven", conductor = "Kleiber", work = work, track = id.toInt(), genres = listOf("Classical"))

    private fun sessionHarness(
        songs: List<Song> = emptyList(),
        albums: List<Album> = emptyList(),
        restored: Boolean = true,
        trusted: Boolean = true,
        car: Boolean = false,
        entitlement: Entitlement = Entitlement.Pro(ProSource.Lifetime)
    ) = SessionHarness(songs = songs, albums = albums, restored = restored, trusted = trusted, car = car, entitlement = MutableStateFlow(entitlement)).also { harnesses += it }

    /** Asks the session to play [item], as a voice search or another app does, and waits for it to play. */
    private fun playRequest(
        harness: SessionHarness,
        browser: MediaBrowser,
        item: MediaItem
    ) {
        browser.setMediaItem(item)
        browser.prepare()
        browser.play()
        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Playing }
        browser.pause()
        harness.playback.runUntil { harness.playback.playbackOperations.playbackStateFlow.value == PlaybackState.Paused }
    }

    private fun children(
        harness: SessionHarness,
        browser: MediaBrowser,
        parentId: String
    ): List<MediaItem> = harness.await(browser.getChildren(parentId, 0, 100, null)).value.orEmpty()

    private fun loadPaused(
        harness: SessionHarness,
        songs: List<Song>
    ) {
        val playback = harness.playback.playbackOperations
        harness.playback.run { harness.playback.queueOperations.setQueue(songs) }
        var result: Result<Boolean>? = null
        playback.load(0) { result = it }
        harness.playback.runUntil { result != null && playback.playbackStateFlow.value == PlaybackState.Paused }
    }

    private companion object {
        fun searchItem(query: String): MediaItem = MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).build()).build()

        /** A voice search as Assistant parses one: the words, the kind of thing they name ([focus]), and its [parts]. */
        fun searchItem(
            query: String,
            focus: String,
            vararg parts: Pair<String, String>
        ): MediaItem = MediaItem.Builder()
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setSearchQuery(query)
                    .setExtras(bundleOf(MediaStore.EXTRA_MEDIA_FOCUS to focus, *parts))
                    .build()
            )
            .build()

        fun albumSong(
            id: Long,
            track: Int
        ): Song = song(id).copy(album = "Blue", albumArtist = "Joni", track = track)

        fun albumOf(songs: List<Song>): Album = Album(
            name = "Blue",
            albumArtist = "Joni",
            artists = emptyList(),
            songCount = songs.size,
            duration = songs.sumOf { it.duration },
            year = null,
            playCount = 0,
            lastSongPlayed = null,
            lastSongCompleted = null,
            groupKey = AlbumGroupKey("blue", AlbumArtistGroupKey("joni")),
            mediaProviders = emptyList()
        )
    }
}
