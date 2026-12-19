package com.simplecityapps.playback.mediasession

import android.os.Bundle
import android.provider.MediaStore
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistQuery
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistRepository
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.mediaprovider.repository.songs.SongSearchEntry
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.query.SongQuery
import dev.zacsweers.metro.Inject
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

/**
 * A voice search, as Assistant ("play Radiohead on S2") or Android Auto asks for one: the words [query] as spoken, and,
 * when the assistant has parsed them, a [focus] saying what kind of thing is asked for, with its parts ([artist],
 * [album], [title], [genre], [playlist]).
 */
data class VoiceSearch(
    val query: String?,
    val focus: Focus = Focus.Unstructured,
    val artist: String? = null,
    val album: String? = null,
    val title: String? = null,
    val genre: String? = null,
    val playlist: String? = null
) {
    enum class Focus {
        /** Anything that matches: no focus, or the "any" focus with words to match. */
        Unstructured,
        Artist,
        Album,
        Song,
        Genre,
        Playlist
    }

    /** "Play music": no words, and no part named. */
    val isBlank: Boolean
        get() = listOf(query, artist, album, title, genre, playlist).all { it.isNullOrBlank() }

    companion object {
        /** The search [query] and the intent or request [extras] describe, with the focus and parts [MediaStore] defines. */
        fun from(query: String?, extras: Bundle?): VoiceSearch = VoiceSearch(
            query = query,
            focus = focusOf(extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS)),
            artist = extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST),
            album = extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM),
            title = extras?.getString(MediaStore.EXTRA_MEDIA_TITLE),
            genre = extras?.getString(MediaStore.EXTRA_MEDIA_GENRE),
            playlist = extras?.getString(MediaStore.EXTRA_MEDIA_PLAYLIST)
        )

        // The item types are the focuses Android documents; the directory types are accepted as the same focus.
        private fun focusOf(focus: String?): Focus = when (focus) {
            MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE, MediaStore.Audio.Artists.CONTENT_TYPE -> Focus.Artist
            MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE, MediaStore.Audio.Albums.CONTENT_TYPE -> Focus.Album
            MediaStore.Audio.Media.ENTRY_CONTENT_TYPE, MediaStore.Audio.Media.CONTENT_TYPE -> Focus.Song
            MediaStore.Audio.Genres.ENTRY_CONTENT_TYPE, MediaStore.Audio.Genres.CONTENT_TYPE -> Focus.Genre
            MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE, MediaStore.Audio.Playlists.CONTENT_TYPE -> Focus.Playlist
            else -> Focus.Unstructured
        }
    }
}

/** What a [VoiceSearch] resolves to. */
sealed interface VoiceSearchResult {
    /** Play [songs] from [position], in a random order when [shuffled] (a genre has no order of its own). */
    data class Songs(val songs: List<Song>, val position: Int, val shuffled: Boolean = false) : VoiceSearchResult

    /** A search for nothing in particular ([VoiceSearch.isBlank]): play whatever there is. */
    data object Anything : VoiceSearchResult

    /** Nothing to play: the library is empty. */
    data object Empty : VoiceSearchResult
}

/**
 * Resolves a [VoiceSearch] to the songs it asks for, by the closest match in the library: an artist's songs, an
 * album's, a song (with the rest of its album after it), a genre's or a playlist's. A focused search matches that kind
 * of thing, by the part the assistant parsed out, or by the words if it didn't; an unstructured one matches every kind
 * and plays the best. Nothing has to match exactly: a search that matches nothing well still plays the closest thing,
 * as a misheard name should.
 */
class VoiceSearchResolver
@Inject
constructor(
    private val songRepository: SongRepository,
    private val playlistRepository: PlaylistRepository,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) {
    suspend fun resolve(search: VoiceSearch): VoiceSearchResult {
        if (search.isBlank) return VoiceSearchResult.Anything
        // Scoring a big library is CPU work, so it stays off the caller's (main) thread along with the load.
        return withContext(ioDispatcher) {
            val library = Library(
                songRepository.loadSearchEntries(),
                playlistRepository.loadPlaylists(PlaylistQuery.All(mediaProviderType = null))
            )
            val focused = when (search.focus) {
                VoiceSearch.Focus.Unstructured -> emptyList()
                VoiceSearch.Focus.Artist -> library.artists(search.artist ?: search.query)
                VoiceSearch.Focus.Album -> library.albums(search.album ?: search.query, artistHint = search.artist)
                VoiceSearch.Focus.Song -> library.songs(search.title ?: search.query, artistHint = search.artist)
                VoiceSearch.Focus.Genre -> library.genres(search.genre ?: search.query)
                VoiceSearch.Focus.Playlist -> library.playlists(search.playlist ?: search.query)
            }
            // A focus with nothing of its kind to play (no playlists, or only empty ones, say) is searched as if unstructured.
            focused.bestPlayable()
                ?: library.everything(search.query ?: listOfNotNull(search.title, search.album, search.artist, search.genre, search.playlist).joinToString(" ")).bestPlayable()
                ?: VoiceSearchResult.Empty
        }
    }

    /** The songs of the best match that has any: an empty playlist plays nothing, so the next best plays instead. */
    private suspend fun List<Candidate>.bestPlayable(): VoiceSearchResult.Songs? = sortedByDescending { it.score }
        .firstNotNullOfOrNull { candidate -> candidate.songs().takeIf { it.songs.isNotEmpty() } }

    /** A thing in the library a search might mean, how well it matches, and the songs to play for it. */
    private class Candidate(val score: Double, val songs: suspend () -> VoiceSearchResult.Songs)

    /** Matches by [SongSearchEntry]; only the chosen match's songs are read whole, by id, in the library's order. */
    private inner class Library(val entries: List<SongSearchEntry>, val playlists: List<Playlist>) {
        // A library repeats artists, albums and genres across thousands of songs; each name is normalised once.
        private val keys = HashMap<String, String>()
        private fun String.key(): String = keys.getOrPut(this) { searchKey() }

        private suspend fun load(entries: Collection<SongSearchEntry>): List<Song> {
            val ids = entries.mapTo(LinkedHashSet()) { it.id }.toList()
            return if (ids.isEmpty()) emptyList() else songRepository.loadSongs(SongQuery.SongIds(ids, withCopies = true))
        }

        fun artists(query: String?, bonus: Double = 0.0): List<Candidate> {
            val key = query?.searchKey().orEmpty()
            return entries
                .flatMap { entry -> entry.artistNames().map { name -> name.key() to entry } }
                .groupBy({ (name, _) -> name }, { (_, entry) -> entry })
                .filterKeys { name -> name.isNotEmpty() }
                .map { (name, matched) -> Candidate(matchScore(key, name) + bonus) { VoiceSearchResult.Songs(load(matched), 0) } }
        }

        fun albums(query: String?, artistHint: String? = null, bonus: Double = 0.0): List<Candidate> {
            val key = query?.searchKey().orEmpty()
            return entries
                .filter { entry -> !entry.album.isNullOrBlank() }
                .groupBy { entry -> entry.albumGroupKey }
                .values
                .map { albumEntries ->
                    val entry = albumEntries.first()
                    Candidate(nameScore(key, entry.album!!, albumEntries.flatMap { it.artistNames() }.distinct(), artistHint) { it.key() } + bonus) {
                        VoiceSearchResult.Songs(load(albumEntries), 0)
                    }
                }
        }

        /** Each song, to play with the rest of its album after it, or on its own if it isn't on one. */
        fun songs(query: String?, artistHint: String? = null, bonus: Double = 0.0): List<Candidate> {
            val key = query?.searchKey().orEmpty()
            val albums by lazy { entries.filter { entry -> !entry.album.isNullOrBlank() }.groupBy { entry -> entry.albumGroupKey } }
            return entries
                .filter { entry -> !entry.name.isNullOrBlank() }
                .map { entry ->
                    Candidate(nameScore(key, entry.name!!, entry.artistNames(), artistHint) { it.key() } + bonus) {
                        val album = if (entry.album.isNullOrBlank()) null else albums[entry.albumGroupKey]
                        val songs = load(album ?: listOf(entry))
                        VoiceSearchResult.Songs(songs, songs.indexOfFirst { it.id == entry.id }.coerceAtLeast(0))
                    }
                }
        }

        fun genres(query: String?, bonus: Double = 0.0): List<Candidate> {
            val key = query?.searchKey().orEmpty()
            return entries
                .flatMap { entry -> entry.genres.map { genre -> genre.key() to entry } }
                .groupBy({ (genre, _) -> genre }, { (_, entry) -> entry })
                .filterKeys { genre -> genre.isNotEmpty() }
                .map { (genre, matched) -> Candidate(matchScore(key, genre) + bonus) { VoiceSearchResult.Songs(load(matched), 0, shuffled = true) } }
        }

        fun playlists(query: String?, bonus: Double = 0.0): List<Candidate> {
            val key = query?.searchKey().orEmpty()
            val stored = playlists.map { playlist ->
                Candidate(matchScore(key, playlist.name.searchKey()) + bonus) {
                    val songs = withContext(ioDispatcher) { playlistRepository.getSongsForPlaylist(playlist).firstOrNull().orEmpty().map { it.song } }
                    VoiceSearchResult.Songs(songs, 0)
                }
            }
            // Favourites is a flag on each song, so it isn't among [playlists]; both spellings match, as a voice search can use either.
            val favouritesScore = max(matchScore(key, "favorites"), matchScore(key, "favourites"))
            val favourites = Candidate(favouritesScore + bonus) {
                val favourites = entries.filter { it.favouritedAt != null }.sortedByDescending { it.favouritedAt }
                val loaded = load(favourites).associateBy { it.id }
                VoiceSearchResult.Songs(favourites.mapNotNull { loaded[it.id] }, 0)
            }
            return stored + favourites
        }

        /** Every kind of thing; where two match as well, an artist wins over an album, then a playlist, a song, a genre. */
        fun everything(query: String?): List<Candidate> = artists(query, bonus = 0.004) +
            albums(query, bonus = 0.003) +
            playlists(query, bonus = 0.002) +
            songs(query, bonus = 0.001) +
            genres(query)
    }
}

/** The names a song's artist goes by: its album artist and each of its artists. */
private fun SongSearchEntry.artistNames(): List<String> = (listOfNotNull(albumArtist) + artists).filter { it.isNotBlank() }.distinct()

/**
 * How well the search key [key] matches something called [name] by one of [artists]. The key may be the name alone
 * ("Creep") or the name with an artist ("Creep by Radiohead", "Radiohead Creep"); an [artistHint] the assistant parsed
 * out counts for a quarter of the score.
 */
private fun nameScore(
    key: String,
    name: String,
    artists: List<String>,
    artistHint: String?,
    keyOf: (String) -> String
): Double {
    val nameKey = keyOf(name)
    val artistKeys = artists.map(keyOf).filter { it.isNotEmpty() }
    if (!artistHint.isNullOrBlank()) {
        val hint = keyOf(artistHint)
        return 0.75 * matchScore(key, nameKey) + 0.25 * (artistKeys.maxOfOrNull { matchScore(hint, it) } ?: 0.0)
    }
    val withoutBy = key.split(' ').filter { it != "by" }.joinToString(" ")
    return artistKeys.fold(matchScore(key, nameKey)) { best, artist ->
        max(best, max(matchScore(withoutBy, "$nameKey $artist"), matchScore(withoutBy, "$artist $nameKey")))
    }
}

/**
 * How well two search keys match, from 0 to 1: 1 when they're the same; above 0.8 when one is the other with words
 * added ("OK Computer" and "OK Computer OKNOTOK"), the closer in length the higher; otherwise at most 0.8, by how alike
 * they're spelled (Jaro-Winkler), so a misheard or misspelt name still finds the closest.
 */
internal fun matchScore(key: String, candidate: String): Double {
    if (key.isEmpty() || candidate.isEmpty()) return 0.0
    if (key == candidate) return 1.0
    val (shorter, longer) = if (key.length <= candidate.length) key to candidate else candidate to key
    if (" $longer ".contains(" $shorter ")) return 0.8 + 0.15 * shorter.length / longer.length
    return 0.8 * jaroWinkler(key, candidate)
}

/**
 * [this] as a search key: lower case, without accents, apostrophes or punctuation, "&" as "and", single spaced, and
 * without a leading "the", "a" or "an".
 */
internal fun String.searchKey(): String {
    val words = Normalizer.normalize(lowercase(), Normalizer.Form.NFD)
        .replace(combiningMarks, "")
        .replace("&", " and ")
        .replace(apostrophes, "")
        .replace(nonWordCharacters, " ")
        .split(' ')
        .filter { it.isNotEmpty() }
    return (if (words.size > 1 && words.first() in articles) words.drop(1) else words).joinToString(" ")
}

private val combiningMarks = Regex("\\p{Mn}+")
private val apostrophes = Regex("['’`]")
private val nonWordCharacters = Regex("[^\\p{L}\\p{N}]+")
private val articles = setOf("the", "a", "an")

/** The Jaro-Winkler similarity of [a] and [b], from 0 (nothing alike) to 1 (the same). */
internal fun jaroWinkler(a: String, b: String): Double {
    if (a == b) return 1.0
    if (a.isEmpty() || b.isEmpty()) return 0.0
    val window = max(0, max(a.length, b.length) / 2 - 1)
    val aMatched = BooleanArray(a.length)
    val bMatched = BooleanArray(b.length)
    var matches = 0
    for (i in a.indices) {
        for (j in max(0, i - window)..min(b.length - 1, i + window)) {
            if (!bMatched[j] && a[i] == b[j]) {
                aMatched[i] = true
                bMatched[j] = true
                matches++
                break
            }
        }
    }
    if (matches == 0) return 0.0
    var transpositions = 0
    var j = 0
    for (i in a.indices) {
        if (!aMatched[i]) continue
        while (!bMatched[j]) j++
        if (a[i] != b[j]) transpositions++
        j++
    }
    val m = matches.toDouble()
    val jaro = (m / a.length + m / b.length + (m - transpositions / 2.0) / m) / 3
    val prefix = a.zip(b).take(4).takeWhile { (x, y) -> x == y }.size
    return jaro + prefix * 0.1 * (1 - jaro)
}
