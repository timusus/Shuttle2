package com.simplecityapps.shuttle.ui.text

import com.simplecityapps.shuttle.ui.actions.LyricsSource

/** How every surface that shows lyrics names where they came from. */
val LyricsSource.label: SongInfoString
    get() = when (this) {
        LyricsSource.Embedded -> SongInfoString.SONG_INFO_LYRICS_EMBEDDED
        LyricsSource.Online -> SongInfoString.SONG_INFO_LYRICS_ONLINE
    }

/** Song info labels. */
enum class SongInfoString : StringKey {
    SONG_INFO_SECTION_TAGS,
    SONG_INFO_SECTION_FILE,
    SONG_INFO_SECTION_PLAYBACK,
    SONG_INFO_TRACK_TITLE,
    SONG_INFO_ARTISTS,
    SONG_INFO_ALBUM,
    SONG_INFO_ALBUM_ARTIST,
    SONG_INFO_YEAR,
    SONG_INFO_TRACK_NUMBER,
    SONG_INFO_DISC,
    SONG_INFO_GENRES,
    SONG_INFO_LYRICS,
    SONG_INFO_LYRICS_EMBEDDED,
    SONG_INFO_LYRICS_ONLINE,
    SONG_INFO_SOURCE,
    SONG_INFO_SOURCE_THIS_DEVICE,
    SONG_INFO_PATH,
    SONG_INFO_MIME_TYPE,
    SONG_INFO_SIZE,
    SONG_INFO_DURATION,
    SONG_INFO_BIT_RATE,
    SONG_INFO_BIT_DEPTH,
    SONG_INFO_SAMPLE_RATE,
    SONG_INFO_CHANNEL_COUNT,
    SONG_INFO_PLAY_COUNT,
    SONG_INFO_REPLAY_GAIN_TRACK,
    SONG_INFO_REPLAY_GAIN_ALBUM,
}
