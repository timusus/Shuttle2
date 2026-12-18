package com.simplecityapps.architecture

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

    private companion object {
        val REPOSITORY_MODULES = listOf("android/mediaprovider/local/", "android/domain/")

        /** A library read that has a `load*` twin, followed, across lines too, by `.first` / `.firstOrNull`. */
        val CHAINED_FIRST = Regex("""\w*[Rr]epository\s*\.\s*(observeSongs|getAlbums|getAlbumArtists|getPlaylists)\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)\s*\.\s*(first|firstOrNull)\b""")
    }
}
