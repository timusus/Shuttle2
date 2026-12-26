package com.simplecityapps.shuttle.sorting

import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.Song

/**
 * Which kanji names file under their Japanese reading; a Chinese name looks the same, so the rest stay under "#".
 * Immutable: give one instance to both a list's sort and its letter index, and they agree.
 */
data class JapaneseNames(
    /** Decided per album artist rather than per song, which would split an artist's rows. */
    val artists: Set<AlbumArtistGroupKey>,
    val deviceIsJapanese: Boolean = false,
) {
    /** Whether no name has a reading, so a sort needs only the names. */
    val isEmpty: Boolean get() = artists.isEmpty() && !deviceIsJapanese

    /** What [name], of an album artist's song or album, sorts and is labelled by: its reading, else the name itself. */
    fun sortKey(name: String, albumArtist: AlbumArtistGroupKey?): String = if (reads(albumArtist)) KanjiReadings.kanjiReading(name) ?: name else name

    internal fun reads(albumArtist: AlbumArtistGroupKey?): Boolean = deviceIsJapanese || (albumArtist != null && albumArtist in artists)

    companion object {
        val None = JapaneseNames(emptySet())

        /** For names with no album artist, such as genres: only the device's language says they're Japanese. */
        fun ofDevice() = JapaneseNames(emptySet(), deviceLanguageIsJapanese())
    }
}

/** The album artists of [songs] with kana in any song's title, album or artist, and the joint credits they share. */
fun japaneseArtists(songs: List<Song>): Set<AlbumArtistGroupKey> {
    val artists = HashSet<AlbumArtistGroupKey>()
    songs.forEach { song ->
        if (song.name.hasKana() || song.album.hasKana() || song.albumArtist.hasKana() || song.artists.any { it.hasKana() }) {
            // The key songs and albums sort by, and the Artists list's, which differ for "A feat. B".
            artists += song.albumArtistGroupKey
            artists += song.albumArtistKeys
        }
    }
    if (artists.isEmpty()) return artists
    // A joint credit files with its Japanese artist. Only its own key is added, or the guest's albums would follow.
    return songs.filter { song -> song.albumArtistKeys.any { it in artists } }.mapTo(HashSet(artists)) { it.albumArtistGroupKey }
}

private fun String?.hasKana(): Boolean = this != null && any { kanaRow(it) != null }

internal expect fun deviceLanguageIsJapanese(): Boolean

/**
 * Orders names by [JapaneseNames.sortKey], then by the name, so equal readings keep one order. Remembers each name's
 * key without locking, so unless [names] is empty an instance is for one sort.
 */
internal class NameOrder(
    private val names: JapaneseNames,
    private val collator: Comparator<String> = librarySortCollator(),
) {
    private val keys = HashMap<String, String>()

    /** Compares [name]s, with null ones first or last. */
    fun <T> by(
        nullsFirst: Boolean = false,
        albumArtist: (T) -> AlbumArtistGroupKey?,
        name: (T) -> String?,
    ): Comparator<T> = Comparator { a, b ->
        val nameA = name(a)
        val nameB = name(b)
        when {
            nameA == null && nameB == null -> 0

            nameA == null -> if (nullsFirst) -1 else 1

            nameB == null -> if (nullsFirst) 1 else -1

            names.isEmpty -> collator.compare(nameA, nameB)

            else -> {
                val keyA = key(nameA, albumArtist(a))
                val keyB = key(nameB, albumArtist(b))
                val order = collator.compare(keyA, keyB)
                if (order != 0 || (keyA === nameA && keyB === nameB)) order else collator.compare(nameA, nameB)
            }
        }
    }

    private fun key(name: String, albumArtist: AlbumArtistGroupKey?): String = if (names.reads(albumArtist)) keys.getOrPut(name) { names.sortKey(name, albumArtist) } else name
}
