package com.simplecityapps.playback.queue

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import com.simplecityapps.playback.dsp.replaygain.ReplayGain
import com.simplecityapps.playback.dsp.replaygain.replayGain
import com.simplecityapps.playback.engine.SongUriResolver.Companion.isDirect
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.mediaStoreId
import java.util.concurrent.ConcurrentHashMap

/**
 * One entry in the player's playlist, held in [QueueEntries] under its [uid] and keyed from its [MediaItem] by a
 * [QueueKey]. [uid] tells two entries for the same song apart, and is the [QueueItem.uid] the queue publishes.
 * [replayGain] is what [com.simplecityapps.playback.dsp.replaygain.ReplayGainAudioProcessor] applies when the entry's
 * stream starts.
 */
data class QueueEntry(
    val uid: Long,
    val song: Song,
    val replayGain: ReplayGain = song.replayGain,
    /** Queued by Play next or Add to queue: carried in the item's tag, so it survives Cast and the player's own moves. */
    val addedOutsideContext: Boolean = false
) {
    /** The play id its stream URL and its playback reports carry (see [com.simplecityapps.playback.Play]). */
    val playId: String get() = uid.toString()
}

/** A new entry for this song, with a fresh uid. */
fun Song.toQueueEntry(addedOutsideContext: Boolean = false): QueueEntry = QueueEntry(toQueueItem(isCurrent = false).uid, this, addedOutsideContext = addedOutsideContext)

fun QueueEntry.toQueueItem(isCurrent: Boolean): QueueItem = QueueItem(uid, song, isCurrent, addedOutsideContext)

/** What a [MediaItem] carries as its tag: enough to find its [QueueEntry], so a stale timeline pins no [Song]. */
internal data class QueueKey(
    val uid: Long,
    val addedOutsideContext: Boolean
)

/**
 * Every entry the player's playlist holds, by uid: the only place a queue's songs live. Items in the playlist are
 * always present (they're added before the item joins it and dropped by [QueueStatePublisher] once it has left), and
 * a read off the player's thread sees an entry for as long as its item is in the timeline. A [ConcurrentHashMap] gives
 * those readers (loader threads, the audio processor) that without a lock.
 */
internal object QueueEntries {
    private val entries = ConcurrentHashMap<Long, QueueEntry>()

    val size: Int get() = entries.size

    operator fun get(uid: Long): QueueEntry? = entries[uid]

    /** Adds [added], replacing any entry with the same uid. */
    fun put(added: Collection<QueueEntry>) {
        added.forEach { entry -> entries[entry.uid] = entry }
    }

    /** Drops every entry whose uid isn't in [uids]. */
    fun retainOnly(uids: Collection<Long>) {
        // Entries are only added for items that join the playlist, so equal counts mean nothing has left.
        if (uids.size == entries.size) return
        entries.keys.retainAll(uids.toSet())
    }
}

/**
 * The [MediaItem] the player queues for this entry, with the entry recorded in [QueueEntries] so it resolves through
 * [queueEntry]. Use [toUnregisteredMediaItem] to build off the main thread, where the entry must not be recorded before
 * the item joins the playlist.
 */
fun QueueEntry.toMediaItem(): MediaItem {
    QueueEntries.put(listOf(this))
    return toUnregisteredMediaItem()
}

/**
 * The [MediaItem] for this entry, not yet in [QueueEntries]. Its URI is [uri]: a remote song's is resolved to a stream
 * URL only when the player opens it (see [com.simplecityapps.playback.engine.SongUriResolver]). Its cache key is the
 * song's path, which its download is stored under.
 *
 * Its metadata is what the media session shows (the notification, the lock screen, Android Auto). It carries no
 * artwork URI: artwork is loaded by song (see [com.simplecityapps.playback.mediasession.ArtworkBitmapLoader]).
 */
internal fun QueueEntry.toUnregisteredMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(song.id.toString())
    .setUri(uri())
    .setCustomCacheKey(song.path)
    .setMimeType(MimeTypes.normalizeMimeType(song.mimeType))
    .setMediaMetadata(song.toMediaMetadata())
    .setTag(QueueKey(uid, addedOutsideContext))
    .build()

/** New entries and their items, built off the main thread for [PlaylistEditor] to record and add. */
internal class NewItems(
    val entries: List<QueueEntry>,
    val items: List<MediaItem>
) {
    companion object {
        fun of(
            songs: List<Song>,
            addedOutsideContext: Boolean = false
        ): NewItems {
            val entries = songs.map { song -> song.toQueueEntry(addedOutsideContext) }
            return of(entries)
        }

        /** Entries for [songs], each marked as its place in [marks] says; unmarked past the end of it. */
        fun marked(
            songs: List<Song>,
            marks: List<Boolean>
        ): NewItems = of(songs.mapIndexed { index, song -> song.toQueueEntry(marks.getOrNull(index) == true) })

        @JvmName("ofEntries")
        private fun of(entries: List<QueueEntry>) = NewItems(entries, entries.map { entry -> entry.toUnregisteredMediaItem() })
    }
}

/** An item for a song a media session controller asked to play, which [requestedSong] reads back. It never joins the playlist. */
fun Song.toRequestedItem(): MediaItem = toQueueEntry().toUnregisteredMediaItem().buildUpon().setTag(this).build()

/** The song a controller's request item (see [toRequestedItem]) is for. */
val MediaItem.requestedSong: Song? get() = localConfiguration?.tag as? Song

/** This item as part of the queue's play context; itself if it already is. */
internal fun MediaItem.withoutMark(): MediaItem {
    val key = localConfiguration?.tag as? QueueKey ?: return this
    return if (key.addedOutsideContext) buildUpon().setTag(key.copy(addedOutsideContext = false)).build() else this
}

/** Whether [other] opens the same stream, whatever song data its tag and metadata carry. */
fun MediaItem.sameStreamAs(other: MediaItem): Boolean {
    val a = localConfiguration
    val b = other.localConfiguration
    return a != null && b != null && a.uri == b.uri && a.mimeType == b.mimeType && a.customCacheKey == b.customCacheKey
}

/** What a media session shows for this song. */
internal fun Song.toMediaMetadata(): MediaMetadata = MediaMetadata.Builder()
    .setTitle(name)
    .setArtist(friendlyArtistName ?: albumArtist)
    .setAlbumTitle(album)
    .setAlbumArtist(albumArtist)
    .setTrackNumber(track)
    .setDiscNumber(disc)
    .setDurationMs(duration.toLong().takeIf { it > 0 })
    .setIsBrowsable(false)
    .setIsPlayable(true)
    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
    .build()

/** The entry [toMediaItem] built this item for. Every item in the playlist has one. */
val MediaItem.queueEntry: QueueEntry
    get() = checkNotNull(queueEntryOrNull) { "MediaItem $mediaId has no queue entry" }

/**
 * The entry this item is keyed to, if any. None for a Cast receiver's item it hasn't reported in full yet or another
 * sender queued, or an item that has left the queue.
 */
val MediaItem.queueEntryOrNull: QueueEntry?
    get() = queueUid?.let { uid -> QueueEntries[uid] }

/** The uid of the entry this item is keyed to, which needs no lookup, so it survives the entry leaving the queue. */
val MediaItem.queueUid: Long?
    get() = (localConfiguration?.tag as? QueueKey)?.uid

/**
 * A path is either an absolute file path or a URI. A MediaStore song opens by its row, which the audio permission covers
 * where its file path may not be readable (see [com.simplecityapps.playback.engine.DeviceAudio]).
 */
fun Song.uri(): Uri {
    if (!path.startsWith("/")) return Uri.parse(path)
    val row = mediaStoreId() ?: return Uri.fromFile(java.io.File(path))
    return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, row)
}

/**
 * The URI the player opens for this entry: the song's own, and for a remote song's `jellyfin://`, `emby://`, `plex://`
 * or `subsonic://` URI one per entry, with its [QueueEntry.playId] as the fragment, so each copy resolves its own stream.
 */
fun QueueEntry.uri(): Uri {
    val uri = song.uri()
    return if (uri.isDirect()) uri else uri.buildUpon().fragment(playId).build()
}
