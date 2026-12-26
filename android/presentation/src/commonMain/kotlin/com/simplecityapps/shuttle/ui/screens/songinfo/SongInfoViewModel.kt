package com.simplecityapps.shuttle.ui.screens.songinfo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.shuttle.format.formatDuration
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.query.SongQuery
import com.simplecityapps.shuttle.ui.actions.ClearPrimaryCopy
import com.simplecityapps.shuttle.ui.actions.LoadLyrics
import com.simplecityapps.shuttle.ui.actions.LoadSongs
import com.simplecityapps.shuttle.ui.actions.Lyrics
import com.simplecityapps.shuttle.ui.actions.MediaActionMessage
import com.simplecityapps.shuttle.ui.actions.ObserveCopyContext
import com.simplecityapps.shuttle.ui.actions.ObserveSongs
import com.simplecityapps.shuttle.ui.actions.PlayFromCopy
import com.simplecityapps.shuttle.ui.actions.PlaySongs
import com.simplecityapps.shuttle.ui.actions.SetAlbumPrimarySource
import com.simplecityapps.shuttle.ui.actions.SetPrimaryCopy
import com.simplecityapps.shuttle.ui.actions.postSourceChoiceFailure
import com.simplecityapps.shuttle.ui.common.PendingEvent
import com.simplecityapps.shuttle.ui.common.PendingEvents
import com.simplecityapps.shuttle.ui.text.SongInfoString
import com.simplecityapps.shuttle.ui.text.StringKey
import com.simplecityapps.shuttle.ui.text.label
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SongInfoUiState(
    // The copy that plays when the song has several, so the chips and File section describe it.
    val song: Song? = null,
    // Null unless copies are merged and the song has two or more.
    val copies: SongCopyRows? = null,
    // Loaded apart from the song, which doesn't carry its lyrics.
    val lyrics: Lyrics? = null,
    val loading: Boolean = true,
    // Failures to show once, as a snackbar.
    val events: List<PendingEvent<MediaActionMessage>> = emptyList(),
)

/** One song's details, kept current with the library (a tag edit shows up straight away). */
class SongInfoViewModel @AssistedInject constructor(
    @Assisted songId: Long,
    observeSongs: ObserveSongs,
    private val loadSongs: LoadSongs,
    loadLyrics: LoadLyrics,
    observeCopyContext: ObserveCopyContext,
    private val playFromCopy: PlayFromCopy,
    private val setPrimaryCopy: SetPrimaryCopy,
    private val clearPrimaryCopy: ClearPrimaryCopy,
    private val setAlbumPrimarySource: SetAlbumPrimarySource,
) : ViewModel() {
    @AssistedFactory
    @ManualViewModelAssistedFactoryKey(Factory::class)
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(songId: Long): SongInfoViewModel
    }

    private val events = PendingEvents<MediaActionMessage>()

    val uiState: StateFlow<SongInfoUiState> = observeSongs(SongQuery.SongIds(listOf(songId)), includeUnavailable = true)
        .combine(observeCopyContext()) { songs, context ->
            val requested = songs.firstOrNull()
            val rows = requested?.copyRows(context)
            // Rows exist only while merging; with merging off the song is the one asked for.
            val song = if (rows != null) requested.copies.first().copy(copies = requested.copies) else requested
            SongInfoUiState(song = song, copies = rows, lyrics = song?.let { loadLyrics(it) }, loading = false)
        }
        .combine(events.flow) { state, events -> state.copy(events = events) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SongInfoUiState())

    // The song as merged, so the setters see every sibling copy.
    private val merged: Song? get() = uiState.value.song

    fun onEventHandled(id: Long) = events.consume(id)

    fun playCopy(copy: Song) {
        val song = merged ?: return
        viewModelScope.launch {
            val result = playFromCopy(song, copy)
            if (result is PlaySongs.Result.Failure) events.post(MediaActionMessage.PlaybackFailed(result.message))
        }
    }

    fun makePrimary(copy: Song) {
        val song = merged ?: return
        viewModelScope.launch { events.postSourceChoiceFailure(logger) { setPrimaryCopy(song, copy) } }
    }

    fun useAutomaticChoice() {
        val song = merged ?: return
        viewModelScope.launch { events.postSourceChoiceFailure(logger) { clearPrimaryCopy(song) } }
    }

    fun makePrimaryForAlbum(copy: Song) {
        val song = merged ?: return
        viewModelScope.launch {
            events.postSourceChoiceFailure(logger) {
                val albumSongs = loadSongs(SongQuery.AlbumGroupKey(song.albumGroupKey), includeUnavailable = true)
                setAlbumPrimarySource(albumSongs, copy.mediaProvider)
            }
        }
    }
}

private val logger = Logger.tagged("SongInfoViewModel")

/**
 * One row of song info: a label and the value, or null when the song doesn't have one. The value is a string the song
 * carries, or — for the source's "This device" — [valueKey], a key each platform resolves; never both.
 */
data class SongInfoRow(
    val label: StringKey,
    val value: String?,
    val valueKey: StringKey? = null,
    /** Shown quietly beside the label: where the value came from. */
    val noteKey: StringKey? = null,
)

/** A titled group of song info rows, shown as one card. */
data class SongInfoSection(
    val title: StringKey,
    val rows: List<SongInfoRow>,
)

/** Everything song info shows about [this] song and its [lyrics], grouped into its cards, in order. */
fun Song.infoSections(lyrics: Lyrics?): List<SongInfoSection> = listOf(
    SongInfoSection(
        SongInfoString.SONG_INFO_SECTION_TAGS,
        listOf(
            SongInfoRow(SongInfoString.SONG_INFO_TRACK_TITLE, name),
            SongInfoRow(SongInfoString.SONG_INFO_ARTISTS, artists.takeIf { it.isNotEmpty() }?.joinToString(", ")),
            SongInfoRow(SongInfoString.SONG_INFO_ALBUM, album),
            SongInfoRow(SongInfoString.SONG_INFO_ALBUM_ARTIST, albumArtist),
            SongInfoRow(SongInfoString.SONG_INFO_YEAR, date?.year?.toString()),
            SongInfoRow(SongInfoString.SONG_INFO_TRACK_NUMBER, track?.takeIf { it > 0 }?.toString()),
            SongInfoRow(SongInfoString.SONG_INFO_DISC, disc?.takeIf { it > 0 }?.toString()),
            SongInfoRow(SongInfoString.SONG_INFO_GENRES, genres.takeIf { it.isNotEmpty() }?.joinToString(", ")),
            SongInfoRow(SongInfoString.SONG_INFO_LYRICS, lyrics?.text, noteKey = lyrics?.source?.label),
        ),
    ),
    SongInfoSection(
        SongInfoString.SONG_INFO_SECTION_FILE,
        listOf(
            mediaProvider.songInfoSourceRow(),
            SongInfoRow(SongInfoString.SONG_INFO_PATH, displayPath),
            SongInfoRow(SongInfoString.SONG_INFO_MIME_TYPE, mimeType),
            SongInfoRow(SongInfoString.SONG_INFO_SIZE, "${formatDecimal(size / 1024.0 / 1024.0, 2)} MB"),
            SongInfoRow(SongInfoString.SONG_INFO_DURATION, formatDuration(duration.toLong())),
            SongInfoRow(SongInfoString.SONG_INFO_BIT_RATE, bitRate?.let(::formatBitRate)),
            SongInfoRow(SongInfoString.SONG_INFO_BIT_DEPTH, bitDepth?.let { "$it-bit" }),
            SongInfoRow(SongInfoString.SONG_INFO_SAMPLE_RATE, sampleRate?.let(::formatSampleRate)),
            SongInfoRow(SongInfoString.SONG_INFO_CHANNEL_COUNT, channelCount?.takeIf { it > 0 }?.toString()),
        ),
    ),
    SongInfoSection(
        SongInfoString.SONG_INFO_SECTION_PLAYBACK,
        listOf(
            SongInfoRow(SongInfoString.SONG_INFO_PLAY_COUNT, playCount.toString()),
            SongInfoRow(SongInfoString.SONG_INFO_REPLAY_GAIN_TRACK, replayGainTrack?.let(::formatGain)),
            SongInfoRow(SongInfoString.SONG_INFO_REPLAY_GAIN_ALBUM, replayGainAlbum?.let(::formatGain)),
        ),
    ),
)

/**
 * The Source row: the provider a song comes from, as people know it. A local library reads "This device" (localised,
 * as the Sources screen words it); a server keeps its brand name. The song doesn't carry which server it came from.
 */
internal fun MediaProviderType.songInfoSourceRow(): SongInfoRow = when (this) {
    MediaProviderType.Shuttle, MediaProviderType.MediaStore -> SongInfoRow(SongInfoString.SONG_INFO_SOURCE, value = null, valueKey = SongInfoString.SONG_INFO_SOURCE_THIS_DEVICE)
    MediaProviderType.Jellyfin -> SongInfoRow(SongInfoString.SONG_INFO_SOURCE, value = "Jellyfin")
    MediaProviderType.Emby -> SongInfoRow(SongInfoString.SONG_INFO_SOURCE, value = "Emby")
    MediaProviderType.Plex -> SongInfoRow(SongInfoString.SONG_INFO_SOURCE, value = "Plex")
    MediaProviderType.Subsonic -> SongInfoRow(SongInfoString.SONG_INFO_SOURCE, value = "Subsonic")
}

/** The file's headline facts under the artwork, those the song has: its format, bit rate and sample rate. */
fun Song.infoChips(): List<String> = listOfNotNull(
    formatLabel(),
    bitRate?.let(::formatBitRate),
    sampleRate?.let(::formatSampleRate),
)

internal fun Song.formatLabel(): String? = audioCodec?.takeIf { it.startsWith("pcm_", ignoreCase = true) }?.let { "PCM" } ?: formatName(mimeType)

/**
 * The song's path as a person reads it: a Storage Access Framework document URI becomes the path inside its
 * volume ("Music/Album/01 Song.flac"); a file path is shown as it is.
 */
val Song.displayPath: String
    get() {
        if (!path.startsWith("content://") || "/document/" !in path) return path
        return runCatching { path.decodePercentEncoding().substringAfterLast(':') }.getOrDefault(path)
    }

/** A sample rate in Hz as kHz: 44100 as "44.1 kHz", 22050 as "22.05 kHz", 48000 as "48 kHz". */
internal fun formatSampleRate(hz: Int): String = if (hz % 1000 == 0) "${hz / 1000} kHz" else "${formatDecimal(hz / 1000.0, 2).trimEnd('0')} kHz"

internal fun formatBitRate(kbps: Int): String = "$kbps kbps"

/** A MIME type as the format people know it: "audio/flac" as "FLAC", "audio/mpeg" as "MP3"; null when it names none. */
internal fun formatName(mimeType: String): String? {
    val subtype = mimeType.substringAfter('/', missingDelimiterValue = "").substringBefore(';').removePrefix("x-").trim().lowercase()
    return when (subtype) {
        "", "*" -> null
        "mpeg", "mp3" -> "MP3"
        "mp4", "m4a", "mp4a-latm" -> "M4A"
        "vorbis" -> "OGG"
        else -> subtype.uppercase()
    }
}

internal fun formatGain(db: Double): String = "${formatDecimal(db, 2, forceSign = true)} dB"

/** Percent-decodes [this] (RFC 3986 / `application/x-www-form-urlencoded`-style `+`) as UTF-8. */
private fun String.decodePercentEncoding(): String {
    val bytes = ArrayList<Byte>(length)
    var i = 0
    while (i < length) {
        when (val c = this[i]) {
            '%' -> {
                if (i + 2 >= length) return this
                bytes.add(substring(i + 1, i + 3).toInt(16).toByte())
                i += 3
            }

            '+' -> {
                bytes.add(' '.code.toByte())
                i += 1
            }

            else -> {
                bytes.add(c.code.toByte())
                i += 1
            }
        }
    }
    return bytes.toByteArray().decodeToString()
}

/** Formats [value] with a fixed number of [decimals], without locale-dependent formatting. */
private fun formatDecimal(value: Double, decimals: Int, forceSign: Boolean = false): String {
    val negative = value < 0
    val factor = 10.0.pow(decimals)
    val rounded = round(abs(value) * factor) / factor
    val whole = rounded.toLong()
    val fraction = round((rounded - whole) * factor).toLong().toString().padStart(decimals, '0')
    val sign = when {
        negative -> "-"
        forceSign -> "+"
        else -> ""
    }
    return "$sign$whole.$fraction"
}
