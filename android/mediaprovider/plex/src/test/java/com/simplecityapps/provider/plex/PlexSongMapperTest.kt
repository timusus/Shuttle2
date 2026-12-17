package com.simplecityapps.provider.plex

import com.simplecityapps.provider.plex.http.QueryResult
import com.squareup.moshi.Moshi
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test

class PlexSongMapperTest {
    private fun parse(json: String) = Moshi.Builder().build().adapter(QueryResult::class.java).fromJson(json)!!
        .mediaContainer.metadata.orEmpty()

    @Test
    fun `track missing album, artist and duration still imports`() {
        val metadata =
            parse(
                """{"MediaContainer":{"Metadata":[{"key":"/library/metadata/1","type":"track","title":"Song",
                "Media":[{"id":1,"duration":1234,"Part":[{"id":2,"key":"/library/parts/2/file.mp3","size":3000000000}]}]}]}}"""
            )

        val songs = metadata.mapNotNull { it.toSong() }

        songs shouldHaveSize 1
        songs[0].album.shouldBeNull()
        songs[0].albumArtist.shouldBeNull()
        songs[0].duration shouldBe 1234
        songs[0].size shouldBe 3000000000L
    }

    @Test
    fun `track without a part is skipped`() {
        val metadata = parse("""{"MediaContainer":{"Metadata":[{"key":"/library/metadata/1","type":"track","title":"Song"}]}}""")

        metadata.mapNotNull { it.toSong() } shouldHaveSize 0
    }
}
