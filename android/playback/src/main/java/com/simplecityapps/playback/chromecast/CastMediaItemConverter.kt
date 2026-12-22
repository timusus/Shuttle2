package com.simplecityapps.playback.chromecast

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import androidx.media3.cast.MediaItemConverter
import androidx.media3.common.MediaItem
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.common.images.WebImage
import com.simplecityapps.playback.queue.queueEntry
import com.simplecityapps.playback.queue.queueEntryOrNull
import com.simplecityapps.playback.queue.queueUid
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/**
 * Turns queue items into what a Cast receiver loads, and back. Every song streams from the phone's [HttpServer], at a
 * URL carrying the session's key: a local song as its file, a remote-provider song as a redirect to its server's
 * stream. A remote-provider song's stream is resolved before it's sent (see [CastStreams]), so it goes out with the
 * content type the receiver plays it as, and converting never waits on a server.
 *
 * Each entry's stream URL, which is its content id, ends in the entry's uid: Media3 keys the items it sent by content
 * id, so two entries for the same song must differ, and the server opens each entry's stream under its own play id
 * (see [CastStreams]). The uid also rides in the custom
 * data, and an item the receiver reports back is the entry's own [MediaItem] (tagged with its queue entry) for as
 * long as it was last sent. The song id rides there too, so a song this phone sent before S2 was last stopped, whose
 * entry is gone, is still known by its song (see [castSongId]).
 */
class CastMediaItemConverter(
    /** The phone's address on the network the receiver streams from. */
    private val hostAddress: () -> String,
    /** The session key every URL carries, and each song's resolved content type. */
    private val streams: CastStreams,
    /** Stands in for a missing artist, album or title. */
    private val unknown: String
) : MediaItemConverter {
    private val sent = ConcurrentHashMap<Long, MediaItem>()

    override fun toMediaQueueItem(mediaItem: MediaItem): MediaQueueItem {
        val entry = mediaItem.queueEntry
        val song = entry.song
        sent[entry.uid] = mediaItem

        val host = hostAddress()
        val key = streams.key
        val metadata =
            MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                putString(MediaMetadata.KEY_ARTIST, song.friendlyArtistName ?: unknown)
                putString(MediaMetadata.KEY_ALBUM_TITLE, song.album ?: unknown)
                putString(MediaMetadata.KEY_TITLE, song.name ?: unknown)
                addImage(WebImage(Uri.parse(artworkUrl(host, key, song.id))))
            }
        val url = audioUrl(host, key, song.id, entry.uid)
        val mediaInfo =
            MediaInfo.Builder(url)
                .setContentUrl(url)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(streams.contentType(entry))
                .setStreamDuration(song.duration.toLong())
                .setMetadata(metadata)
                .setCustomData(JSONObject().put(KEY_UID, entry.uid).put(KEY_SONG_ID, song.id))
                .build()
        return MediaQueueItem.Builder(mediaInfo).build()
    }

    /**
     * The entry's own item, if it's among those last sent; else one that plays its stream, with no queue entry, and
     * with its song (see [castSongId]) if this phone sent it: before S2 was last stopped, or before a new queue.
     */
    override fun toMediaItem(mediaQueueItem: MediaQueueItem): MediaItem {
        val mediaInfo = mediaQueueItem.media
        val customData = mediaInfo?.customData
        val uid = customData?.optLong(KEY_UID, NO_UID)?.takeIf { it != NO_UID }
        uid?.let(sent::get)?.takeIf { it.queueEntryOrNull != null }?.let { return it }
        val url = mediaInfo?.contentUrl ?: mediaInfo?.contentId
        val songId = customData?.optLong(KEY_SONG_ID, NO_UID)?.takeIf { it != NO_UID && Uri.parse(url.orEmpty()).host == hostAddress() }
        return MediaItem.Builder()
            .setMediaId(mediaInfo?.contentId ?: MediaItem.DEFAULT_MEDIA_ID)
            .setUri(url)
            .setTag(songId?.let(::SentSong))
            .build()
    }

    /** Forgets every sent item but those in [items], before a new queue is sent. */
    fun retainOnly(items: List<MediaItem>) {
        val keep = items.mapNotNullTo(HashSet()) { it.queueUid }
        sent.keys.retainAll(keep)
    }

    companion object {
        const val PORT = 5000
        private const val KEY_UID = "uid"
        private const val KEY_SONG_ID = "songId"
        private const val NO_UID = Long.MIN_VALUE

        fun audioUrl(
            host: String,
            key: String,
            songId: Long,
            uid: Long
        ) = "http://$host:$PORT/$key/songs/$songId/audio/$uid"

        fun artworkUrl(
            host: String,
            key: String,
            songId: Long
        ) = "http://$host:$PORT/$key/songs/$songId/artwork"

        /** The dotted form of a [WifiManager] IPv4 address, whose first octet is its lowest byte. */
        fun formatIpAddress(address: Int): String = "%d.%d.%d.%d".format(
            address and 0xFF,
            address shr 8 and 0xFF,
            address shr 16 and 0xFF,
            address shr 24 and 0xFF
        )

        /** The phone's Wi-Fi address, read when an item is sent, as it changes when the phone changes network. */
        @Suppress("DEPRECATION")
        fun wifiAddress(context: Context): () -> String {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            return { formatIpAddress(wifiManager.connectionInfo.ipAddress) }
        }
    }
}

/** The song of an item this phone sent a receiver whose queue entry this converter no longer knows. */
private data class SentSong(val songId: Long)

/**
 * The song this item from a Cast receiver plays, if this phone sent it: its entry's, or else the one it was sent for
 * (see [CastMediaItemConverter.toMediaItem]). Null for an item another sender queued.
 */
val MediaItem.castSongId: Long?
    get() = queueEntryOrNull?.song?.id ?: (localConfiguration?.tag as? SentSong)?.songId
