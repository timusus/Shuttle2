package com.simplecityapps.playback.queue

import com.simplecityapps.shuttle.model.Song
import kotlin.uuid.Uuid

class QueueItem(
    val uid: Long,
    val song: Song,
    val isCurrent: Boolean,
    /** Queued by Play next or Add to queue, so it isn't part of the queue's play context. */
    val addedOutsideContext: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QueueItem) return false

        // The mark counts so a state flow re-emits when only it changes.
        return uid == other.uid && addedOutsideContext == other.addedOutsideContext
    }

    override fun hashCode(): Int = uid.hashCode()

    override fun toString(): String = "QueueItem(song=${song.name}, isCurrent=$isCurrent)"
}

fun Song.toQueueItem(isCurrent: Boolean): QueueItem = QueueItem(Uuid.random().toLongs { mostSignificantBits, _ -> mostSignificantBits } and Long.MAX_VALUE, this, isCurrent)

fun QueueItem.clone(
    uid: Long = this.uid,
    song: Song = this.song,
    isCurrent: Boolean = this.isCurrent
): QueueItem = QueueItem(uid, song, isCurrent, addedOutsideContext)
