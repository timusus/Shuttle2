package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import java.nio.charset.Charset
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class M3uTextTest {
    @Test
    fun `a file in any code page is read as the names in the library`() {
        listOf(
            "windows-1252" to "Beyoncé/Déjà Vu.mp3",
            "windows-1250" to "Myslovitz/Długość dźwięku samotności.mp3",
            "windows-1251" to "Кино/Группа крови.mp3",
            "windows-932" to "久石譲/となりのトトロ.mp3",
            "windows-936" to "现代城市/流行.mp3",
            "windows-949" to "아이유/좋은 날.mp3"
        ).forEach { (charset, path) ->
            val text = "#EXTM3U\r\n#EXTINF:180,$path\r\nD:\\Music\\${path.replace('/', '\\')}\r\n"

            decodeM3u(text.toByteArray(Charset.forName(charset)), library("/storage/emulated/0/Music/$path")) shouldBe text
        }
    }

    @Test
    fun `the songs in the library decide between code pages`() {
        // Read as windows-1252 these bytes are a plausible name too
        val bytes = "Жар.mp3\n".toByteArray(Charset.forName("windows-1251"))

        decodeM3u(bytes, library("/music/Жар.mp3")) shouldBe "Жар.mp3\n"
        decodeM3u(bytes, library("/music/Æàð.mp3")) shouldBe "Æàð.mp3\n"
    }

    @Test
    fun `a line in UTF-8 is kept when another is not`() {
        val bytes = "Björk/Jóga.mp3\n".toByteArray() + "Sigur Rós/Ára bátur.mp3\n".toByteArray(Charsets.ISO_8859_1)

        decodeM3u(bytes, library("/music/Björk/Jóga.mp3", "/music/Sigur Rós/Ára bátur.mp3")) shouldBe "Björk/Jóga.mp3\nSigur Rós/Ára bátur.mp3\n"
    }

    @Test
    fun `a file whose songs are not in the library is still read`() {
        val text = "#EXTM3U\n#EXTINF:200,Die Ärzte - Männer sind Schweine\nDie Ärzte/Männer sind Schweine.mp3\n"

        decodeM3u(text.toByteArray(Charsets.ISO_8859_1), library()) shouldBe text
    }

    private fun library(vararg paths: String) = M3uEntryMatcher.sanitisedPathsByFilename(paths.mapIndexed { index, path -> song(index.toLong(), path) })

    private fun song(
        id: Long,
        path: String
    ) = Song(
        id = id,
        name = "Song",
        albumArtist = "Artist",
        artists = listOf("Artist"),
        album = "Album",
        track = null,
        disc = null,
        duration = 180_000,
        date = null,
        genres = emptyList(),
        path = path,
        size = 0,
        mimeType = "audio/mpeg",
        lastModified = null,
        lastPlayed = null,
        lastCompleted = null,
        playCount = 0,
        playbackPosition = 0,
        blacklisted = false,
        mediaProvider = MediaProviderType.Shuttle,
        lyrics = null,
        grouping = null,
        bitRate = null,
        bitDepth = null,
        sampleRate = null,
        channelCount = null
    )
}
