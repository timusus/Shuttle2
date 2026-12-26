package com.simplecityapps.shuttle.ui.actions

/** A song's lyrics and where they came from. */
data class Lyrics(
    val text: String,
    val source: LyricsSource,
    /** Timed lines in order, or null when the lyrics aren't synced. */
    val lines: List<LyricLine>? = null,
)

enum class LyricsSource {
    /** Stored with the song. */
    Embedded,

    /** Looked up online. */
    Online,
}
