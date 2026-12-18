package com.simplecityapps.architecture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A one-shot read of the song, album, album artist or playlist library goes through its `load*` function. Taking
 * `.first()` of the observing flow is how reads used to race a not-yet-loaded library.
 */
class RepositoryReadRules {

    @Test
    fun `no first or firstOrNull on a repository flow outside the repository modules`() {
        val violations = Production.scope.files
            .filterNot { file -> REPOSITORY_MODULES.any { file.relativePath.startsWith(it) } }
            .flatMap { file ->
                CHAINED_FIRST.findAll(file.text).map { match -> file.violation("${file.fqn}: ${match.groupValues[1]}(...).${match.groupValues[2]}()") }
            }
        Baseline.assertMatches(
            "repository-first-reads",
            "Read a repository once with its load* function (loadSongs, loadAlbums, ...), not .first()/.firstOrNull() on get*/observe*",
            violations,
        )
    }

    @Test
    fun `the chained first pattern matches library reads on any receiver`() {
        listOf(
            "songRepository.observeSongs(SongQuery.All()).first()",
            "songs.observeSongs(q).first()",
            "albumRepository\n    .getAlbums(AlbumQuery.All())\n    .firstOrNull()",
            "playlists.getPlaylists(PlaylistQuery.All(mediaProviderType = null)).first()",
            "artists.getAlbumArtists(AlbumArtistQuery.Credited()).first()",
        ).forEach { source -> assertTrue(source, CHAINED_FIRST.containsMatchIn(source)) }
    }

    @Test
    fun `the chained first pattern ignores reads that are not one-shot`() {
        listOf(
            "songRepository.observeSongs(SongQuery.All()).map { it.size }.first()",
            "songRepository.observeSongs(SongQuery.All()).collect { }",
            "songRepository.loadSongs(SongQuery.All()).first()",
            "genreRepository.getGenres(GenreQuery.All()).first()",
        ).forEach { source -> assertFalse(source, CHAINED_FIRST.containsMatchIn(source)) }
    }

    private companion object {
        /** Where the reads are defined and implemented, and so may call each other freely. */
        val REPOSITORY_MODULES = listOf(
            "android/mediaprovider/local/",
            "android/domain/src/commonMain/kotlin/com/simplecityapps/mediaprovider/repository/",
        )

        /** A library read that has a `load*` twin, on any receiver, followed, across lines too, by `.first` / `.firstOrNull`. */
        val CHAINED_FIRST = Regex("""\b(observeSongs|getAlbums|getAlbumArtists|getPlaylists)\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)\s*\.\s*(first|firstOrNull)\b""")
    }
}
