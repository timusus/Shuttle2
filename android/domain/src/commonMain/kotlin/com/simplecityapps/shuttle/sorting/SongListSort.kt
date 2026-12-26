package com.simplecityapps.shuttle.sorting

import com.simplecityapps.mediaprovider.repository.songs.SongComparator
import com.simplecityapps.mediaprovider.repository.songs.SongComparators
import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.Song

/**
 * How a detail screen lists songs: the album sorts group them under album sections, each in disc/track order;
 * the rest list them flat. Each screen offers a subset ([ArtistSongSortOrder], [PlaylistKind.sorts]), and every
 * platform lays them out with [songSections], so they render the same thing.
 */
enum class SongListSort {
    /** Albums by their most recently added song, newest first. */
    AlbumNewestAdded,

    /** Albums by year, newest first. */
    AlbumNewest,
    AlbumOldest,
    AlbumTitle,

    /** Albums in the order each first appears in the incoming songs, for lists ranked by play history. */
    AlbumRanked,

    /** The order the songs arrive in: a playlist's stored order or its query's own sort. */
    PlaylistOrder,
    NewestAdded,
    SongTitle,
    Artist,
    MostPlayed,
    ;

    val groupsByAlbum: Boolean get() = albumComparator != null

    /** The order of the album sections, or null for the flat sorts. */
    val albumComparator: Comparator<Album>? get() = albumComparator(ArtistSongComparator)

    /** The order of songs within an album section, or of the whole flat list; null keeps the order they arrive in. */
    val songComparator: Comparator<Song>? get() = songComparator(ArtistSongComparator, SongComparator)

    internal fun albumComparator(comparators: ArtistSongComparators): Comparator<Album>? = when (this) {
        AlbumNewestAdded -> comparators.albumNewestAdded
        AlbumNewest -> comparators.albumNewest
        AlbumOldest -> comparators.albumOldest
        AlbumTitle -> comparators.albumTitle
        AlbumRanked -> arrivalOrder
        PlaylistOrder, NewestAdded, SongTitle, Artist, MostPlayed -> null
    }

    internal fun songComparator(
        comparators: ArtistSongComparators,
        librarySongs: SongComparators,
    ): Comparator<Song>? = when (this) {
        AlbumNewestAdded, AlbumNewest, AlbumOldest, AlbumTitle, AlbumRanked -> comparators.trackOrder
        PlaylistOrder -> null
        NewestAdded -> librarySongs.dateAddedComparator
        SongTitle -> comparators.songTitle
        Artist -> librarySongs.artistGroupKeyComparator
        MostPlayed -> comparators.mostPlayed
    }
}

/** Ties every pair, so the stable sort in [songSections] keeps the albums in the order they arrive. */
private val arrivalOrder: Comparator<Album> = Comparator { _, _ -> 0 }

/** A run of a song list: [album]'s songs in track order, or, with no album, songs listed flat or off every album. */
data class SongSection(val album: Album?, val songs: List<Song>)

/**
 * [songs] laid out in [sort]: one section per album in [albums] that holds any of them, in the sort's album
 * order, then the songs on none of [albums] by title in a trailing section with no album; or, for a flat sort,
 * a single section with no album. [albums] defaults to the albums the songs themselves make up.
 * The sections flatten to the play order. Kanji names sort by their reading where [names] has one.
 */
fun songSections(
    songs: List<Song>,
    sort: SongListSort,
    albums: List<Album> = albumsOf(songs),
    names: JapaneseNames = JapaneseNames.None,
): List<SongSection> {
    if (songs.isEmpty()) return emptyList()
    val order = NameOrder(names)
    val comparators = ArtistSongComparators(order)
    val songComparator = sort.songComparator(comparators, SongComparators(order))
    fun List<Song>.sorted() = songComparator?.let(::sortedWith) ?: this

    val albumComparator = sort.albumComparator(comparators) ?: return listOf(SongSection(album = null, songs = songs.sorted()))
    val songsByAlbum = songs.groupBy { it.albumGroupKey }
    val albumSections = albums.sortedWith(albumComparator).mapNotNull { album ->
        songsByAlbum[album.groupKey]?.let { SongSection(album, it.sorted()) }
    }
    val albumKeys = albums.mapNotNullTo(HashSet()) { it.groupKey }
    val otherSongs = songs.filter { it.albumGroupKey !in albumKeys }.sortedWith(comparators.songTitle)
    return if (otherSongs.isEmpty()) albumSections else albumSections + SongSection(album = null, songs = otherSongs)
}

/**
 * One album per album key among [songs], built from those songs alone: a playlist holds songs, not albums, and
 * its sections only need what the songs say (name, year, newest added, artwork).
 */
fun albumsOf(songs: List<Song>): List<Album> = songs.groupBy { it.albumGroupKey }.map { (key, albumSongs) ->
    val first = albumSongs.first()
    Album(
        name = first.album,
        albumArtist = first.albumArtist,
        artists = albumSongs.flatMap { it.artists }.distinct(),
        songCount = albumSongs.size,
        duration = albumSongs.sumOf { it.duration },
        year = albumSongs.firstNotNullOfOrNull { it.date?.year },
        playCount = albumSongs.sumOf { it.playCount },
        lastSongPlayed = albumSongs.mapNotNull { it.lastPlayed }.maxOrNull(),
        lastSongCompleted = albumSongs.mapNotNull { it.lastCompleted }.maxOrNull(),
        groupKey = key,
        mediaProviders = albumSongs.map { it.mediaProvider }.distinct(),
        artworkVersion = first.artworkVersion,
        dateAdded = albumSongs.mapNotNull { it.dateAdded }.maxOrNull(),
        albumArtistKeys = first.albumArtistKeys,
    )
}
