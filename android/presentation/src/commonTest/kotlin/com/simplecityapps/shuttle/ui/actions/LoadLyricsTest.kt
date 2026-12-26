package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

class LoadLyricsTest {
    private val songRepository = FakeSongRepository()
    private val asked = mutableListOf<Long>()
    private var online: String? = "from online"
    private val onlineSource = object : OnlineLyricsSource {
        override val enabled: Flow<Boolean> = flowOf(true)

        override suspend fun lookup(song: Song): String? {
            asked += song.id
            return online
        }
    }
    private val loadLyrics = LoadLyrics(songRepository, onlineSource)

    @Test
    fun `stored lyrics win and online is not asked`() = runTest {
        songRepository.lyrics[1] = "embedded"

        loadLyrics(createSong(id = 1)) shouldBe Lyrics("embedded", LyricsSource.Embedded)

        asked shouldBe emptyList()
    }

    @Test
    fun `a song with none stored falls back to online`() = runTest {
        loadLyrics(createSong(id = 2)) shouldBe Lyrics("from online", LyricsSource.Online)

        asked shouldBe listOf(2L)
    }

    @Test
    fun `synced lyrics carry timed lines and text without stamps`() = runTest {
        online = "[00:01.00] la la\n[00:03.50] lo lo"

        loadLyrics(createSong(id = 4)) shouldBe
            Lyrics("la la\nlo lo", LyricsSource.Online, listOf(LyricLine(1_000, "la la"), LyricLine(3_500, "lo lo")))
    }

    @Test
    fun `nowhere to be found is null`() = runTest {
        online = null

        loadLyrics(createSong(id = 3)) shouldBe null
    }
}
