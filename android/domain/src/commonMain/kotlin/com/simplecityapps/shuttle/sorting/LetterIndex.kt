package com.simplecityapps.shuttle.sorting

import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.AlbumArtist
import com.simplecityapps.shuttle.model.Genre
import com.simplecityapps.shuttle.model.Song

/** A run of items whose sort key starts with [letter], beginning at item [firstIndex]. */
data class LetterSection(val letter: String, val firstIndex: Int)

/** The section for keys that start with nothing that can be indexed: digits, symbols, blanks, ideographs. */
const val OTHER_LETTER = "#"

/**
 * The letter [key] files under, from its first non-blank character: a Latin, Greek or Cyrillic letter uppercased with
 * any accent dropped (É under E), a kana's gojuon row (ガ under か), a Hangul syllable's initial consonant (방 under
 * ㅂ), and otherwise "#". Android's fast scroller and iOS's section index both label their sections with it.
 */
fun letterLabel(key: String?): String {
    val first = key?.firstOrNull { !it.isWhitespace() } ?: return OTHER_LETTER
    kanaRow(first)?.let { return it }
    hangulInitial(first)?.let { return it }
    if (!first.isLetter() || !first.isInShortAlphabet()) return OTHER_LETTER
    val base = if (first.code < 128) first else collatedWith[first] ?: baseLetter(first)
    return base.uppercaseChar().toString()
}

/**
 * Ligatures that don't decompose to a base letter but that every platform's collation expands (Æ as "ae", ß as "ss"),
 * so their items sit inside that letter's run. Letters like Ø and Ł sort with O and L under ICU but after Z under the
 * JDK's rules, so they keep their own entry.
 */
private val collatedWith = mapOf('Æ' to 'A', 'æ' to 'a', 'Œ' to 'O', 'œ' to 'o', 'ß' to 's')

/**
 * [items]' letter sections in list order: a new section wherever the letter of [key] changes. The list is already
 * sorted, so this is one pass; a key the sort compares keeps each letter's items together.
 */
fun <T> letterSections(items: List<T>, key: (T) -> String?): List<LetterSection> {
    val sections = mutableListOf<LetterSection>()
    items.forEachIndexed { index, item ->
        val letter = letterLabel(key(item))
        if (sections.lastOrNull()?.letter != letter) sections += LetterSection(letter, index)
    }
    return sections
}

/**
 * The name the songs list indexes by first letter under [sortOrder], the same one the sort compares under [names]; null
 * for a sort that isn't by name, which has no letter index.
 */
fun songLetterKey(sortOrder: SongSortOrder, names: JapaneseNames = JapaneseNames.None): ((Song) -> String?)? = when (sortOrder) {
    SongSortOrder.SongName -> { song -> song.name?.let { names.sortKey(it, song.albumArtistGroupKey) } }

    SongSortOrder.ArtistGroupKey -> { song -> song.albumArtistGroupKey.let { artist -> artist.key?.let { names.sortKey(it, artist) } } }

    SongSortOrder.AlbumGroupKey, SongSortOrder.Default -> { song -> song.albumGroupKey.key?.let { names.sortKey(it, song.albumArtistGroupKey) } }

    SongSortOrder.Year, SongSortOrder.Duration, SongSortOrder.Track, SongSortOrder.PlayCount, SongSortOrder.LastModified,
    SongSortOrder.DateAdded, SongSortOrder.LastCompleted, SongSortOrder.Favourited,
    -> null
}

/** The name the albums list indexes by first letter under [sortOrder]; null for a sort that isn't by name. */
fun albumLetterKey(sortOrder: AlbumSortOrder, names: JapaneseNames = JapaneseNames.None): ((Album) -> String?)? = when (sortOrder) {
    AlbumSortOrder.AlbumName, AlbumSortOrder.Default -> { album -> album.groupKey?.run { key?.let { names.sortKey(it, albumArtistGroupKey) } } }
    AlbumSortOrder.ArtistGroupKey -> { album -> album.groupKey?.albumArtistGroupKey?.let { artist -> artist.key?.let { names.sortKey(it, artist) } } }
    AlbumSortOrder.Year, AlbumSortOrder.PlayCount, AlbumSortOrder.RecentlyPlayed, AlbumSortOrder.DateAdded, AlbumSortOrder.Random -> null
}

/** The name the genres list indexes by first letter under [sortOrder]; null for a sort that isn't by name. */
fun genreLetterKey(sortOrder: GenreSortOrder, names: JapaneseNames = JapaneseNames.None): ((Genre) -> String?)? = when (sortOrder) {
    GenreSortOrder.Default -> { genre -> names.sortKey(genre.name, albumArtist = null) }
    GenreSortOrder.SongCount -> null
}

/**
 * The name the album artists list indexes by first letter under [sortOrder]. The name and play count sorts compare it
 * first (play count only breaks ties); the album count sort doesn't, so it has no index.
 */
fun albumArtistLetterKey(sortOrder: AlbumArtistSortOrder, names: JapaneseNames = JapaneseNames.None): ((AlbumArtist) -> String?)? = when (sortOrder) {
    AlbumArtistSortOrder.Default, AlbumArtistSortOrder.PlayCount -> { albumArtist -> albumArtist.groupKey.key?.let { names.sortKey(it, albumArtist.groupKey) } }
    AlbumArtistSortOrder.AlbumCount -> null
}

// Each list's index, for [songs] (and so on) already in [sortOrder]; null for a sort that isn't by name. One pass over
// the list: the list screens compute it when the list or its sort changes, not on every state they publish. The
// overloads without names are for Swift, which doesn't see default arguments.

fun songLetterIndex(songs: List<Song>, sortOrder: SongSortOrder, names: JapaneseNames): List<LetterSection>? = songLetterKey(sortOrder, names)?.let { letterSections(songs, it) }

fun songLetterIndex(songs: List<Song>, sortOrder: SongSortOrder): List<LetterSection>? = songLetterIndex(songs, sortOrder, JapaneseNames.None)

fun albumLetterIndex(albums: List<Album>, sortOrder: AlbumSortOrder, names: JapaneseNames): List<LetterSection>? = albumLetterKey(sortOrder, names)?.let { letterSections(albums, it) }

fun albumLetterIndex(albums: List<Album>, sortOrder: AlbumSortOrder): List<LetterSection>? = albumLetterIndex(albums, sortOrder, JapaneseNames.None)

fun genreLetterIndex(genres: List<Genre>, sortOrder: GenreSortOrder, names: JapaneseNames): List<LetterSection>? = genreLetterKey(sortOrder, names)?.let { letterSections(genres, it) }

fun genreLetterIndex(genres: List<Genre>, sortOrder: GenreSortOrder): List<LetterSection>? = genreLetterIndex(genres, sortOrder, JapaneseNames.None)

fun albumArtistLetterIndex(albumArtists: List<AlbumArtist>, sortOrder: AlbumArtistSortOrder, names: JapaneseNames): List<LetterSection>? = albumArtistLetterKey(sortOrder, names)?.let { letterSections(albumArtists, it) }

fun albumArtistLetterIndex(albumArtists: List<AlbumArtist>, sortOrder: AlbumArtistSortOrder): List<LetterSection>? = albumArtistLetterIndex(albumArtists, sortOrder, JapaneseNames.None)

/** The gojuon row a hiragana or katakana letter belongs to, half-width ones too; null for any other character. */
internal fun kanaRow(char: Char): String? {
    val code = char.code
    // Katakana repeats the hiragana block 0x60 higher.
    val hiragana = if (code in 0x30A1..0x30F6) code - 0x60 else code
    return when (hiragana) {
        in 0x3041..0x304A, 0x3094, in 0xFF67..0xFF6B, in 0xFF71..0xFF75 -> "あ"
        in 0x304B..0x3054, 0x3095, 0x3096, 0x31F0, in 0xFF76..0xFF7A -> "か"
        in 0x3055..0x305E, 0x31F1, 0x31F2, in 0xFF7B..0xFF7F -> "さ"
        in 0x305F..0x3069, 0x31F3, 0xFF6F, in 0xFF80..0xFF84 -> "た"
        in 0x306A..0x306E, 0x31F4, in 0xFF85..0xFF89 -> "な"
        in 0x306F..0x307D, in 0x31F5..0x31F9, in 0xFF8A..0xFF8E -> "は"
        in 0x307E..0x3082, 0x31FA, in 0xFF8F..0xFF93 -> "ま"
        in 0x3083..0x3088, in 0xFF6C..0xFF6E, in 0xFF94..0xFF96 -> "や"
        in 0x3089..0x308D, in 0x31FB..0x31FF, in 0xFF97..0xFF9B -> "ら"
        in 0x308E..0x3093, in 0x30F7..0x30FA, 0xFF66, 0xFF9C, 0xFF9D -> "わ"
        else -> null
    }
}

/** The leading consonants in the order Unicode arranges the syllables, 588 syllables to each. */
private const val HANGUL_INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"

private fun hangulInitial(char: Char): String? = if (char.code in 0xAC00..0xD7A3) HANGUL_INITIALS[(char.code - 0xAC00) / 588].toString() else null

/** [letter] with its accent or other diacritic dropped: the first character of its canonical decomposition. */
internal expect fun baseLetter(letter: Char): Char

/** Latin, Greek and Cyrillic: scripts whose letters are few enough to index one by one. */
private fun Char.isInShortAlphabet(): Boolean = shortAlphabets.any { code in it }

// isLetter() has already dropped the symbols and digits these blocks also hold.
private val shortAlphabets = listOf(
    0x0041..0x02AF, // Basic Latin through Latin Extended-B, IPA extensions
    0x0370..0x03FF, // Greek and Coptic
    0x0400..0x052F, // Cyrillic and its supplement
    0x1C80..0x1C8F, // Cyrillic Extended-C
    0x1D00..0x1D7F, // Phonetic extensions
    0x1E00..0x1FFF, // Latin Extended Additional, Greek Extended
    0x2C60..0x2C7F, // Latin Extended-C
    0x2DE0..0x2DFF, // Cyrillic Extended-A
    0xA640..0xA69F, // Cyrillic Extended-B
    0xA720..0xA7FF, // Latin Extended-D
    0xAB30..0xAB6F, // Latin Extended-E
    0xFF21..0xFF5A, // Fullwidth Latin letters
)
