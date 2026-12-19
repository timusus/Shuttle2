package com.simplecityapps.localmediaprovider.local.data.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.simplecityapps.localmediaprovider.local.data.room.entity.PlaylistSongData
import com.simplecityapps.localmediaprovider.local.data.room.entity.PlaylistSongJoin
import com.simplecityapps.localmediaprovider.local.data.room.entity.SONG_COLUMNS_QUALIFIED
import com.simplecityapps.shuttle.model.PlaylistSong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
abstract class PlaylistSongJoinDao {
    @Insert
    abstract suspend fun insert(playlistSongJoin: PlaylistSongJoin)

    @Insert
    abstract suspend fun insert(playlistSongJoins: List<PlaylistSongJoin>)

    @Query(
        """
            SELECT $SONG_COLUMNS_QUALIFIED, playlist_song_join.id as playlistSongId, playlist_song_join.sortOrder as sortOrder 
            FROM songs 
            LEFT JOIN playlist_song_join ON songs.id = playlist_song_join.songId AND songs.blacklisted == 0
            WHERE playlist_song_join.playlistId = :playlistId AND songs.blacklisted == 0;
            """
    )
    abstract fun getSongDataForPlaylist(playlistId: Long): Flow<List<PlaylistSongData>>

    /** The playlist's songs; they don't hold their album identities, which the repository adds from the library's index. */
    fun getSongsForPlaylist(playlistId: Long): Flow<List<PlaylistSong>> = getSongDataForPlaylist(playlistId).map { list -> list.toPlaylistSongs() }

    /**
     * One row per distinct album (case-insensitively, by [SongData.album]/[SongData.albumArtist]), the row with the
     * lowest [PlaylistSongJoin.sortOrder] in each group — SQLite's `MIN()` bare-column rule guarantees the other bare
     * columns (`playlist_song_join.id`, `songs.*`) come from that same row, not an arbitrary one in the group.
     *
     * This grouping narrows the candidates by the album and album artist tags alone; the repository then keeps one per
     * album identity, which can gather tag groups (one release under differing tags) into one album.
     *
     * Not limited or ordered for display here: the caller re-sorts by the playlist's own
     * [com.simplecityapps.shuttle.sorting.PlaylistSongSortOrder] before taking a cover count, so this raw join
     * order is only ever a placeholder pre-sort.
     */
    @Query(
        """
            SELECT MIN(playlist_song_join.sortOrder) as sortOrder, playlist_song_join.id as playlistSongId, $SONG_COLUMNS_QUALIFIED
            FROM playlist_song_join
            JOIN songs ON songs.id = playlist_song_join.songId AND songs.blacklisted == 0
            WHERE playlist_song_join.playlistId = :playlistId
            GROUP BY LOWER(songs.album), LOWER(songs.albumArtist)
            """
    )
    abstract fun getCoverSongData(playlistId: Long): Flow<List<PlaylistSongData>>

    fun getCoverSongsForPlaylist(playlistId: Long): Flow<List<PlaylistSong>> = getCoverSongData(playlistId).map { list -> list.toPlaylistSongs() }

    /** Every song in the playlist, excluded ones too, unlike [getSongsForPlaylist]. */
    @Query("SELECT songId FROM playlist_song_join WHERE playlistId = :playlistId")
    abstract suspend fun getSongIds(playlistId: Long): List<Long>

    /** The highest [PlaylistSongJoin.sortOrder] in the playlist, excluded songs included; null when it is empty. */
    @Query("SELECT MAX(sortOrder) FROM playlist_song_join WHERE playlistId = :playlistId")
    abstract suspend fun maxSortOrder(playlistId: Long): Long?

    @Query("DELETE FROM playlist_song_join WHERE playlistId = :playlistId and id IN (:playlistSongIds)")
    abstract suspend fun delete(
        playlistId: Long,
        playlistSongIds: Array<Long>
    )

    @Query("DELETE FROM playlist_song_join WHERE playlistId = :playlistId and songId IN (:songIds)")
    abstract suspend fun deleteSongs(
        playlistId: Long,
        songIds: Array<Long>
    )

    @Update
    abstract suspend fun updateSortOrder(playlistSongJoins: List<PlaylistSongJoin>)
}

private fun List<PlaylistSongData>.toPlaylistSongs(): List<PlaylistSong> {
    val pool = ValuePool()
    return map { PlaylistSong(it.playlistSongId, it.sortOrder, it.songData.toSong(pool)) }
}
