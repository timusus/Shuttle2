package com.simplecityapps.localmediaprovider.local.data.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.simplecityapps.shuttle.model.MediaProviderType
import kotlin.time.Instant

/**
 * What a song kept of the user's history when a sync stopped listing it, so the song gets it back if it returns within
 * the retention window. Keyed by where the song lives, not its row id, which a returning song doesn't keep.
 */
@Entity(
    tableName = "removed_songs",
    primaryKeys = ["mediaProvider", "path"]
)
data class RemovedSongData(
    val mediaProvider: MediaProviderType,
    val path: String,
    val externalId: String?,
    val removedAt: Instant,
    val playCount: Int,
    val lastPlayed: Instant?,
    val lastCompleted: Instant?,
    val playbackPosition: Int,
    val blacklisted: Boolean,
    val favouritedAt: Instant?,
    val dateAdded: Instant?,
    /** The unsent or held favourite toggle the song had in `pending_favourites`; all null when it had none. */
    val pendingFavourite: Boolean?,
    val pendingChangedAt: Instant?,
    val pendingState: PendingFavouriteState?
)

/** A removed song's place in a local playlist; a playlist's deletion takes its entries with it. */
@Entity(
    tableName = "removed_playlist_entries",
    indices = [
        Index("playlistId"),
        Index("mediaProvider", "path")
    ],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistData::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class RemovedPlaylistEntryData(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val mediaProvider: MediaProviderType,
    val path: String,
    val sortOrder: Long
)
