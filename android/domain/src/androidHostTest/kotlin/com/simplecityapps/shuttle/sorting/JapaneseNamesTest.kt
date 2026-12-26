package com.simplecityapps.shuttle.sorting

import android.icu.text.Collator
import android.icu.util.ULocale
import com.simplecityapps.mediaprovider.repository.albums.AlbumComparators
import com.simplecityapps.mediaprovider.repository.albums.from
import com.simplecityapps.mediaprovider.repository.artists.AlbumArtistComparators
import com.simplecityapps.mediaprovider.repository.artists.from
import com.simplecityapps.mediaprovider.repository.genres.GenreComparators
import com.simplecityapps.mediaprovider.repository.genres.from
import com.simplecityapps.mediaprovider.repository.songs.SongComparators
import com.simplecityapps.mediaprovider.repository.songs.from
import com.simplecityapps.shuttle.model.AlbumArtist
import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.Genre
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sorted by ICU's collator, as a device sorts; the host JDK's orders kana by code point. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JapaneseNamesTest {
    private val library = listOf(
        // Japanese by one kana title each.
        song("東京", "夜空楽団", "大阪"),
        song("さくら", "夜空楽団", "大阪"),
        song("夢の中", "夜空楽団", "春夏秋冬"),
        song("桜", "山下", "花火"),
        song("ﾕｷ", "山下", "花火"),
        song("カメラ", "あおい", "ワルツ"),
        song("海", "あおい", "ワルツ"),
        song("99 夜", "あおい", "ワルツ"),
        // Chinese, some with the characters above.
        song("東京", "周杰倫", "范特西"),
        song("夜曲", "周杰倫", "十一月的蕭邦"),
        song("海", "張學友", "吻別"),
        song("가수", "나비", "하늘"),
        song("나비", "까치", "바다"),
        song("Tokyo", "Abba", "Zoo"),
        song("élan", "Émile", "Zebra"),
        song(" moby", "The Yard", "Year"),
        song("123", "50 Cent", "99"),
        song("  ", "  ", "  "),
        song(null, null, null),
    )

    private val locales = listOf(ULocale.US, ULocale.JAPAN, ULocale.CHINA)

    private val answers = listOf(JapaneseNames(japaneseArtists(library)), JapaneseNames(japaneseArtists(library), deviceIsJapanese = true))

    private fun order(names: JapaneseNames, locale: ULocale): NameOrder {
        val collator = Collator.getInstance(locale)
        return NameOrder(names, Comparator<String> { a, b -> collator.compare(a, b) }.ignoringLeadingWhitespace())
    }

    private fun songs(names: JapaneseNames, songs: List<Song> = library, sort: SongSortOrder = SongSortOrder.SongName, locale: ULocale = ULocale.US): List<Song> = songs.sortedWith(sort.from(SongComparators(order(names, locale))))

    private fun <T> List<T>.byLetter(sections: List<LetterSection>?): List<Pair<String, List<T>>> = checkNotNull(sections).mapIndexed { index, section -> section.letter to subList(section.firstIndex, sections.getOrNull(index + 1)?.firstIndex ?: size) }

    /** "#" comes before the letters for digits and after them for Han, so only it may come twice. */
    private fun List<LetterSection>?.shouldHoldEachLetterOnce() {
        val letters = checkNotNull(this).map { it.letter }.filter { it != OTHER_LETTER }
        letters.shouldBeUnique()
        letters shouldContain "あ"
    }

    private fun forEachAnswer(check: (JapaneseNames, ULocale) -> Unit) = answers.forEach { names ->
        locales.forEach { locale -> withClue("$locale, Japanese device ${names.deviceIsJapanese}") { check(names, locale) } }
    }

    @Test
    fun `every name sort of songs gives each letter one section`() = forEachAnswer { names, locale ->
        SongSortOrder.entries.filter { songLetterKey(it) != null }.forEach { sort ->
            withClue(sort) { songLetterIndex(songs(names, sort = sort, locale = locale), sort, names).shouldHoldEachLetterOnce() }
        }
    }

    @Test
    fun `every name sort of albums gives each letter one section`() = forEachAnswer { names, locale ->
        AlbumSortOrder.entries.filter { albumLetterKey(it) != null }.forEach { sort ->
            val sorted = albumsOf(library).sortedWith(sort.from(AlbumComparators(order(names, locale)), seed = 0))
            withClue(sort) { albumLetterIndex(sorted, sort, names).shouldHoldEachLetterOnce() }
        }
    }

    @Test
    fun `every name sort of album artists gives each letter one section`() = forEachAnswer { names, locale ->
        AlbumArtistSortOrder.entries.filter { albumArtistLetterKey(it) != null }.forEach { sort ->
            val sorted = albumArtists().sortedWith(sort.from(AlbumArtistComparators(order(names, locale))))
            withClue(sort) { albumArtistLetterIndex(sorted, sort, names).shouldHoldEachLetterOnce() }
        }
    }

    @Test
    fun `genres file kanji under kana only on a Japanese device`() = locales.forEach { locale ->
        val genres = listOf("Rock", "演歌", "アニメ", "夜", "ゆめ", "가요", "1990s", "").map { Genre(it, 1, 1, emptyList()) }

        fun letters(names: JapaneseNames): List<Pair<String, List<String>>> {
            val sorted = genres.sortedWith(GenreSortOrder.Default.from(GenreComparators(order(names, locale))))
            return sorted.byLetter(genreLetterIndex(sorted, GenreSortOrder.Default, names)).map { (letter, items) -> letter to items.map { it.name } }
        }

        withClue(locale) {
            val japanese = letters(JapaneseNames(emptySet(), deviceIsJapanese = true)).toMap()
            japanese["あ"] shouldBe listOf("アニメ", "演歌")
            japanese["や"] shouldBe listOf("ゆめ", "夜")
            japanese["#"] shouldBe listOf("", "1990s")

            letters(JapaneseNames.None).filter { it.first == "#" }.flatMap { it.second }.toSet() shouldBe setOf("", "1990s", "演歌", "夜")
        }
    }

    @Test
    fun `one kana title files all of an artist's kanji titles under their readings`() {
        val songs = listOf(song("東京", "山下", "花"), song("大阪", "山下", "花"), song("桜", "山下", "花"), song("すみれ", "山下", "花"))
        val names = JapaneseNames(japaneseArtists(songs))
        val sorted = songs(names, songs)

        sorted.byLetter(songLetterIndex(sorted, SongSortOrder.SongName, names)).map { (letter, items) -> letter to items.map { it.name } } shouldBe listOf(
            "あ" to listOf("大阪"),
            "さ" to listOf("桜", "すみれ"),
            "た" to listOf("東京"),
        )
    }

    @Test
    fun `an artist with only Chinese titles stays under the other letter beside a Japanese one`() {
        val names = JapaneseNames(japaneseArtists(library))
        val sorted = songs(names)
        val other = sorted.byLetter(songLetterIndex(sorted, SongSortOrder.SongName, names)).filter { it.first == OTHER_LETTER }.flatMap { it.second }

        other shouldContainAll library.filter { it.albumArtist == "周杰倫" || it.albumArtist == "張學友" }
        other shouldNotContain library.first { it.albumArtist == "夜空楽団" }
    }

    @Test
    fun `on a Japanese device a kanji name needs no kana beside it`() {
        val chinese = listOf(song("東京", "周杰倫", "范特西"))

        songLetterIndex(chinese, SongSortOrder.SongName, JapaneseNames(japaneseArtists(chinese))) shouldBe listOf(LetterSection("#", 0))
        songLetterIndex(chinese, SongSortOrder.SongName, JapaneseNames(emptySet(), deviceIsJapanese = true)) shouldBe listOf(LetterSection("た", 0))
    }

    @Test
    fun `kana in a title or album or artist makes an album artist Japanese`() {
        val before = listOf(song("東京", "山下", "花火"))

        japaneseArtists(before) shouldBe emptySet()
        listOf(song("ｻｸﾗ", "山下", "花火"), song("桜", "山下", "ワルツ"), song("桜", "山下", "花火", artist = "あおい")).forEach { added ->
            japaneseArtists(before + added) shouldBe setOf(before.single().albumArtistGroupKey)
        }
    }

    @Test
    fun `a Japanese artist's joint credit is Japanese but the other artist's own albums aren't`() {
        val own = song("すみれ", "中島", "花")
        val joint = song("東京", "中島 feat. 林", "大阪")
        val guestsOwn = song("北京", "林", "上海")

        listOf(own, joint, guestsOwn).let { listOf(it, it.reversed()) }.forEach { songs ->
            japaneseArtists(songs) shouldBe setOf(AlbumArtistGroupKey("中島"), AlbumArtistGroupKey("中島 feat 林"))
        }
    }

    @Test
    fun `equal readings keep the order of their own names whichever way they arrive`() {
        val names = JapaneseNames(emptySet(), deviceIsJapanese = true)
        val songs = listOf(song("東京", "a", "a"), song("東京都", "a", "a"), song("東京駅", "a", "a"))

        songs(names, songs).map { it.name } shouldBe songs(names, songs.reversed()).map { it.name }
    }

    @Test
    fun `an artist's albums and songs sort by reading on their page`() {
        val songs = listOf(song("東京", "山下", "東京"), song("さくら", "山下", "東京"), song("大阪", "山下", "大阪"), song("桜", "山下", "桜"))
        val names = JapaneseNames(japaneseArtists(songs))

        songSections(songs, SongListSort.AlbumTitle, names = names).map { it.album?.name } shouldBe listOf("大阪", "桜", "東京")
        songSections(songs.filter { it.name != "さくら" }, SongListSort.SongTitle, names = names).single().songs.map { it.name } shouldBe listOf("大阪", "桜", "東京")
    }

    private fun albumArtists(): List<AlbumArtist> = library.groupBy { it.albumArtistGroupKey }.map { (key, songs) ->
        AlbumArtist(songs.first().albumArtist, songs.first().artists, 1, songs.size, 0, key, emptyList())
    }

    private fun song(name: String?, albumArtist: String?, album: String?, artist: String? = albumArtist) = Song(
        id = 0, name = name, albumArtist = albumArtist, artists = listOfNotNull(artist), album = album, track = 1, disc = 1, duration = 1,
        date = null, genres = emptyList(), path = "/music/$albumArtist/$album/$name.mp3", size = 0, mimeType = "audio/mpeg",
        lastModified = null, lastPlayed = null, lastCompleted = null, playCount = 0, playbackPosition = 0, blacklisted = false,
        mediaProvider = MediaProviderType.Shuttle, lyrics = null, grouping = null, bitRate = null, bitDepth = null,
        sampleRate = null, channelCount = null,
    )
}
