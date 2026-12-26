package com.simplecityapps.localmediaprovider.local.data.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import kotlin.time.Instant

/** Where a `pending_favourites` row has got to. */
enum class PendingFavouriteState {
    /** A toggle the listener made, to send. */
    Unsent,

    /** To send, but queued by an upgrade rather than a tap, so it mustn't replace a rating on the server. */
    Upgrade,

    /** Never to be sent: the server's own rating stays, and the heart is kept here. */
    Held,

    /** The server has taken it, but a sync that was already listing its songs may not show it. */
    Sent
}

/**
 * A favourite toggle on a remote song that a sync may not show yet; its merge skips songs with one, so it isn't undone.
 * [changedAt] is when the listener toggled, or for [PendingFavouriteState.Sent] when the server took it.
 */
@Entity(
    tableName = "pending_favourites",
    foreignKeys = [
        ForeignKey(
            entity = SongData::class,
            parentColumns = ["id"],
            childColumns = ["songId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class PendingFavouriteData(
    @PrimaryKey val songId: Long,
    val favourite: Boolean,
    val changedAt: Instant,
    val state: PendingFavouriteState = PendingFavouriteState.Unsent
)
