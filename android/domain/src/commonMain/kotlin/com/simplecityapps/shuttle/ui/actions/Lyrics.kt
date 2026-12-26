package com.simplecityapps.shuttle.ui.actions

/** A song's lyrics and where they came from. */
data class Lyrics(
    val text: String,
    val source: LyricsSource,
)

enum class LyricsSource {
    /** Stored with the song. */
    Embedded,

    /** Looked up online. */
    Online,
}
