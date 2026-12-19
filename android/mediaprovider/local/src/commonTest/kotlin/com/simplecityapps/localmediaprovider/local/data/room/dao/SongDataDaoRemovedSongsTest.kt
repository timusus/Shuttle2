package com.simplecityapps.localmediaprovider.local.data.room.dao

import androidx.room.useReaderConnection
import com.simplecityapps.localmediaprovider.local.data.room.database.InMemoryDatabaseTest
import com.simplecityapps.localmediaprovider.local.data.room.database.inMemoryMediaDatabaseBuilder
import com.simplecityapps.localmediaprovider.local.data.room.entity.PendingFavouriteData
import com.simplecityapps.localmediaprovider.local.data.room.entity.PlaylistData
import com.simplecityapps.localmediaprovider.local.data.room.entity.PlaylistSongJoin
import com.simplecityapps.localmediaprovider.local.data.room.entity.SongData
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.sorting.PlaylistSongSortOrder
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** A song a sync stops listing keeps its history for 30 days and gets it back if it returns. */
class SongDataDaoRemovedSongsTest : InMemoryDatabaseTest() {
    private val database = inMemoryMediaDatabaseBuilder().build()
    private val dao = database.songDataDao()
    private val playlists = database.playlistDataDao()

    private val day0 = Instant.fromEpochSeconds(1_000_000)

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun `a local song that returns gets its stats back`() = runTest {
        val song = insert("/a.mp3", playCount = 7, lastPlayed = day0, lastCompleted = day0, playbackPosition = 55, excluded = true, favouritedAt = day0, dateAdded = day0)

        remove(song, day0)
        dao.get() shouldBe emptyList()
        dao.insertUpdateAndDelete(listOf(song(path = "/a.mp3", dateAdded = day0 + 5.days)), emptyList(), emptyList(), now = day0 + 5.days)

        dao.get().single().run {
            playCount shouldBe 7
            lastPlayed shouldBe day0
            lastCompleted shouldBe day0
            playbackPosition shouldBe 55
            excluded shouldBe true
            favouritedAt shouldBe day0
            dateAdded shouldBe day0
        }
    }

    @Test
    fun `a returning local song takes its old places in local playlists`() = runTest {
        val song = insert("/a.mp3")
        val other = insert("/b.mp3")
        val playlist = playlist(song to 0L, other to 1L)

        remove(song, day0)
        dao.insertUpdateAndDelete(listOf(song(path = "/a.mp3")), emptyList(), emptyList(), now = day0 + 1.days)

        val returned = dao.get().first { it.path == "/a.mp3" }
        playlists.getSongIds(playlist) shouldBe listOf(returned.id, other.id)
    }

    @Test
    fun `a taken position appends after the last song`() = runTest {
        val song = insert("/a.mp3")
        val other = insert("/b.mp3")
        val playlist = playlist(song to 0L, other to 1L)

        remove(song, day0)
        playlists.insertSongJoins(listOf(PlaylistSongJoin(playlist, other.id, 0L)))
        dao.insertUpdateAndDelete(listOf(song(path = "/a.mp3")), emptyList(), emptyList(), now = day0 + 1.days)

        val returned = dao.get().first { it.path == "/a.mp3" }
        playlists.getSongIds(playlist).last() shouldBe returned.id
    }

    @Test
    fun `a provider playlist entry is not duplicated on return`() = runTest {
        val song = insert("emby://a", provider = MediaProviderType.Emby, externalId = "a")
        val playlist = playlist(song to 0L, externalId = "server-playlist")

        remove(song, day0)
        playlists.getSongIds(playlist) shouldBe emptyList()
        dao.insertUpdateAndDelete(listOf(song(path = "emby://a", provider = MediaProviderType.Emby, externalId = "a")), emptyList(), emptyList(), now = day0 + 1.days)

        playlists.getSongIds(playlist) shouldBe emptyList()
    }

    @Test
    fun `a remote song max-merges its stats and keeps the server's favourite`() = runTest {
        val song = insert("emby://a", provider = MediaProviderType.Emby, externalId = "a", playCount = 9, lastPlayed = day0 + 3.days)

        remove(song, day0)
        dao.insertUpdateAndDelete(
            listOf(song(path = "emby://a", provider = MediaProviderType.Emby, externalId = "a", playCount = 4, lastPlayed = day0 + 1.days, favouritedAt = day0 + 2.days)),
            emptyList(),
            emptyList(),
            now = day0 + 4.days
        )

        dao.get().single().run {
            playCount shouldBe 9
            lastPlayed shouldBe day0 + 3.days
            favouritedAt shouldBe day0 + 2.days
        }
        dao.getPendingFavourites() shouldBe emptyList()
    }

    @Test
    fun `a favourite pending when the remote song went is re-queued and wins over the server`() = runTest {
        val song = insert("emby://a", provider = MediaProviderType.Emby, externalId = "a")
        dao.enqueuePendingFavourite(PendingFavouriteData(song.id, favourite = true, changedAt = day0 + 1.days))

        remove(song, day0 + 2.days)
        dao.insertUpdateAndDelete(listOf(song(path = "emby://a", provider = MediaProviderType.Emby, externalId = "a", favouritedAt = null)), emptyList(), emptyList(), now = day0 + 3.days)

        val returned = dao.get().single()
        returned.favouritedAt shouldBe day0 + 1.days
        dao.getPendingFavourites() shouldBe listOf(PendingFavouriteData(returned.id, favourite = true, changedAt = day0 + 1.days))
    }

    @Test
    fun `a song returning after 30 days with no import in between starts fresh`() = runTest {
        val song = insert("/a.mp3", playCount = 3)
        val playlist = playlist(song to 0L)

        remove(song, day0)
        dao.insertUpdateAndDelete(listOf(song(path = "/a.mp3")), emptyList(), emptyList(), now = day0 + 31.days)

        dao.get().single().playCount shouldBe 0
        playlists.getSongIds(playlist) shouldBe emptyList()
    }

    @Test
    fun `a removed song that never returns leaves no visible row and ages out after 30 days`() = runTest {
        val song = insert("/a.mp3", playCount = 3)
        val playlist = playlist(song to 0L)

        remove(song, day0)
        dao.get() shouldBe emptyList()
        playlists.getSongIds(playlist) shouldBe emptyList()

        dao.insertUpdateAndDelete(emptyList(), emptyList(), emptyList(), now = day0 + 31.days)
        dao.insertUpdateAndDelete(listOf(song(path = "/a.mp3")), emptyList(), emptyList(), now = day0 + 32.days)

        dao.get().single().playCount shouldBe 0
        playlists.getSongIds(playlist) shouldBe emptyList()
    }

    @Test
    fun `a song within 30 days is kept by a later pass`() = runTest {
        val song = insert("/a.mp3", playCount = 3)

        remove(song, day0)
        dao.insertUpdateAndDelete(emptyList(), emptyList(), emptyList(), now = day0 + 29.days)
        dao.insertUpdateAndDelete(listOf(song(path = "/a.mp3")), emptyList(), emptyList(), now = day0 + 29.days)

        dao.get().single().playCount shouldBe 3
    }

    @Test
    fun `deleting a playlist drops the places held for its removed songs`() = runTest {
        val song = insert("/a.mp3")
        val playlist = playlist(song to 0L)

        remove(song, day0)
        playlists.delete(playlist)
        val recreated = playlist()
        dao.insertUpdateAndDelete(listOf(song(path = "/a.mp3")), emptyList(), emptyList(), now = day0 + 1.days)

        playlists.getSongIds(recreated) shouldBe emptyList()
        database.useReaderConnection { connection ->
            connection.usePrepared("SELECT COUNT(*) FROM removed_playlist_entries") { statement ->
                statement.step()
                statement.getLong(0)
            }
        } shouldBe 0L
    }

    @Test
    fun `thousands of removals are tombstoned and restored`() = runTest {
        val songs = (1..2_500).map { song(path = "/s$it.mp3", playCount = it) }
        dao.insert(songs)
        val stored = dao.get()

        dao.insertUpdateAndDelete(emptyList(), emptyList(), stored, now = day0)
        dao.insertUpdateAndDelete(songs.map { it.copy(playCount = 0) }, emptyList(), emptyList(), now = day0 + 1.days)

        dao.get().sumOf { it.playCount } shouldBe (1..2_500).sum()
    }

    private suspend fun remove(
        song: SongData,
        at: Instant
    ) {
        dao.insertUpdateAndDelete(emptyList(), emptyList(), listOf(song), now = at)
    }

    private suspend fun playlist(
        vararg entries: Pair<SongData, Long>,
        externalId: String? = null
    ): Long {
        val id = playlists.insert(PlaylistData(name = "P", sortOrder = PlaylistSongSortOrder.Position, externalId = externalId))
        playlists.insertSongJoins(entries.map { (song, order) -> PlaylistSongJoin(id, song.id, order) })
        return id
    }

    private suspend fun insert(
        path: String,
        provider: MediaProviderType = MediaProviderType.Shuttle,
        externalId: String? = null,
        playCount: Int = 0,
        lastPlayed: Instant? = null,
        lastCompleted: Instant? = null,
        playbackPosition: Int = 0,
        excluded: Boolean = false,
        favouritedAt: Instant? = null,
        dateAdded: Instant? = null
    ): SongData {
        dao.insert(listOf(song(path, provider, externalId, playCount, lastPlayed, lastCompleted, playbackPosition, excluded, favouritedAt, dateAdded)))
        return dao.get().first { it.path == path }
    }

    private fun song(
        path: String,
        provider: MediaProviderType = MediaProviderType.Shuttle,
        externalId: String? = null,
        playCount: Int = 0,
        lastPlayed: Instant? = null,
        lastCompleted: Instant? = null,
        playbackPosition: Int = 0,
        excluded: Boolean = false,
        favouritedAt: Instant? = null,
        dateAdded: Instant? = null
    ) = SongData(
        name = "Song",
        track = 1,
        disc = 1,
        duration = 180_000,
        year = null,
        genres = emptyList(),
        path = path,
        albumArtist = "Artist",
        artists = listOf("Artist"),
        album = "Album",
        size = 0,
        mimeType = "audio/mpeg",
        lastModified = Instant.fromEpochMilliseconds(0),
        lyrics = null,
        grouping = null,
        bitRate = null,
        bitDepth = null,
        sampleRate = null,
        channelCount = null,
        externalId = externalId,
        mediaProvider = provider,
        playCount = playCount,
        lastPlayed = lastPlayed,
        lastCompleted = lastCompleted,
        playbackPosition = playbackPosition,
        excluded = excluded,
        favouritedAt = favouritedAt,
        dateAdded = dateAdded
    )
}
