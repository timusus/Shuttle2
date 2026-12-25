package com.simplecityapps.shuttle.sorting

import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlin.test.Test

class KanaCollationIosTest {
    private val rows = listOf(
        // Each gojuon row in hiragana, katakana, half-width, voiced and small forms.
        listOf("ぁ", "あめ", "イルカ", "ｳﾐ", "ヴォイス", "ゔ", "ェ", "おと"),
        listOf("かぜ", "ガラス", "ｷﾉｺ", "ぐみ", "ヶ", "こい"),
        listOf("さくら", "ジャズ", "ｽｽﾞ", "せかい", "ゾウ"),
        listOf("たいよう", "ヂ", "っぽい", "ﾃﾞｰﾄ", "とり"),
        listOf("なつ", "ニジ", "ﾇﾏ", "ねこ", "のはら"),
        listOf("はな", "パン", "ﾋﾞﾙ", "ふね", "ボタン"),
        listOf("まち", "ミライ", "ﾑｼ", "め", "もり"),
        listOf("ゃ", "やま", "ﾕﾒ", "ヨル"),
        listOf("らく", "リズム", "ﾙﾋﾞｰ", "れもん", "ロック"),
        listOf("ゎ", "ワルツ", "ｦ", "ん"),
    ).flatten()

    private val others = listOf(
        "가수", "가을", "까치", "나비", "커피", "하늘",
        "Apple", "zebra",
        "10cc", "7 Days",
        "一番", "坂道", "東京",
    )

    private fun sections(names: List<String>): List<Pair<String, List<String>>> {
        val collator = librarySortCollator()
        val sorted = names.shuffled(Random(1263)).sortedWith(Comparator { a, b -> collator.compare(a, b) })
        val sections = letterSections(sorted) { it }
        return sections.mapIndexed { index, section ->
            section.letter to sorted.subList(section.firstIndex, sections.getOrNull(index + 1)?.firstIndex ?: sorted.size)
        }
    }

    // Digits and ideographs share "#" at opposite ends of the list.
    @Test
    fun `each kana row and Hangul initial is one section`() {
        val sections = sections(rows + others)

        sections.map { it.first } shouldBe listOf("#", "A", "Z", "ㄱ", "ㄲ", "ㄴ", "ㅋ", "ㅎ", "あ", "か", "さ", "た", "な", "は", "ま", "や", "ら", "わ", "#")
        sections.first().second shouldBe listOf("10cc", "7 Days")
        sections.last().second shouldBe listOf("一番", "坂道", "東京")
    }

    // The jamo gets a "#" of its own ahead of the syllables with its consonant; the mark joins the leading "#".
    @Test
    fun `a bare jamo and a leading long vowel mark split no section`() {
        val sections = sections(rows + others + listOf("ㅋㅋㅋ", "ーラ"))

        sections.map { it.first } shouldBe listOf("#", "A", "Z", "ㄱ", "ㄲ", "ㄴ", "#", "ㅋ", "ㅎ", "あ", "か", "さ", "た", "な", "は", "ま", "や", "ら", "わ", "#")
        sections.first().second shouldBe listOf("ーラ", "10cc", "7 Days")
        sections[6].second shouldBe listOf("ㅋㅋㅋ")
    }
}
