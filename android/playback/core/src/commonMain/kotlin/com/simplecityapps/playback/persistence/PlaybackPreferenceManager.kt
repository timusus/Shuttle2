package com.simplecityapps.playback.persistence

import com.simplecityapps.playback.equalizer.EqualizerPresetStore
import com.simplecityapps.playback.equalizer.KeyValueEqualizerPresetStore
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.persistence.KeyValueStore
import com.simplecityapps.shuttle.persistence.putBoolean
import com.simplecityapps.shuttle.persistence.putInt
import com.simplecityapps.shuttle.persistence.putString
import kotlinx.serialization.json.Json

class PlaybackPreferenceManager(
    private val store: KeyValueStore
) : EqualizerPresetStore by KeyValueEqualizerPresetStore(store) {
    /**
     * A comma separated list of song ids
     */
    var queueIds: String?
        set(value) {
            store.putString("queue_ids", value ?: "")
        }
        get() {
            val queueIds = store.getString("queue_ids", "")!!
            return if (queueIds.isEmpty()) null else queueIds
        }

    /**
     * A comma separated list of song ids
     */
    var shuffleQueueIds: String?
        set(value) {
            store.putString("shuffle_queue_ids", value ?: "")
        }
        get() {
            val queueIds = store.getString("shuffle_queue_ids", "")!!
            return if (queueIds.isEmpty()) null else queueIds
        }

    /** Which of [queueIds] were added outside the play context: a 0 or 1 for each, or null when none was. */
    var queueMarks: String?
        set(value) {
            store.putString("queue_marks", value ?: "")
        }
        get() = store.getString("queue_marks", "")!!.ifEmpty { null }

    /** [queueMarks] for [shuffleQueueIds]. */
    var shuffleQueueMarks: String?
        set(value) {
            store.putString("shuffle_queue_marks", value ?: "")
        }
        get() = store.getString("shuffle_queue_marks", "")!!.ifEmpty { null }

    var queuePosition: Int?
        set(value) {
            store.putInt("queue_position", value ?: -1)
        }
        get() {
            val queuePosition = store.getInt("queue_position", -1)
            return if (queuePosition == -1) null else queuePosition
        }

    /**
     * True when the saved [queuePosition] doesn't name the song that was playing (a file opened from another
     * app, which isn't saved with the queue), so [playbackPosition] isn't its position and a restore starts
     * the song from the beginning.
     */
    var restoreQueuePositionFromStart: Boolean
        set(value) {
            store.putBoolean("restore_queue_position_from_start", value)
        }
        get() {
            return store.getBoolean("restore_queue_position_from_start", false)
        }

    var playbackPosition: Int?
        set(value) {
            store.putInt("playback_position", value ?: -1)
        }
        get() {
            val playbackPosition = store.getInt("playback_position", -1)
            return if (playbackPosition == -1) null else playbackPosition
        }

    /** What the saved queue was started from; [PlayContext.None] when nothing is saved. */
    var playContext: PlayContext
        set(value) {
            store.putString("play_context_type", value.type)
            store.putString("play_context_id", value.id ?: "")
        }
        get() = PlayContext.decode(store.getString("play_context_type", null), store.getString("play_context_id", null))

    var shuffleMode: ShuffleMode
        set(value) {
            store.putInt("shuffle_mode", value.ordinal)
        }
        get() {
            return ShuffleMode.init(store.getInt("shuffle_mode", -1))
        }

    var repeatMode: RepeatMode
        set(value) {
            store.putInt("repeat_mode", value.ordinal)
        }
        get() {
            return RepeatMode.init(store.getInt("repeat_mode", -1))
        }

    var mediaProviderTypes: List<MediaProviderType>
        set(value) {
            store.putString("media_providers", value.map { it.ordinal }.joinToString(","))
        }
        get() {
            // A fresh install scans this device with the S2 scanner; an empty saved value means every source was turned off.
            return store.getString("media_providers", MediaProviderType.Shuttle.ordinal.toString())!!
                .split(",")
                .filter { it.isNotEmpty() }
                .map {
                    MediaProviderType.init(it.toInt())
                }
        }

    /**
     * The song the saved queue position names, saved as the position is; null with no saved queue. Read back with the
     * position it resumes from: the saved playback position, or the start when the saved song isn't the one that
     * was playing.
     */
    var nowPlaying: NowPlayingSnapshot?
        set(value) {
            store.putString("now_playing", value?.let { json.encodeToString(NowPlayingSnapshot.serializer(), it) } ?: "")
        }
        get() {
            val saved = store.getString("now_playing", "")!!.ifEmpty { return null }
            val snapshot = runCatching { json.decodeFromString(NowPlayingSnapshot.serializer(), saved) }.getOrNull() ?: return null
            return snapshot.copy(positionMs = if (restoreQueuePositionFromStart) 0 else playbackPosition ?: 0)
        }

    companion object {
        /** Reads the JSON Moshi wrote before: nulls left out, unknown fields ignored, enums by name. */
        internal val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }
    }
}
