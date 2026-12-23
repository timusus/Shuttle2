package com.simplecityapps.shuttle.sorting

import android.icu.text.Collator
import android.icu.util.ULocale
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A device's `java.text.Collator` is ICU's; the host JDK's orders kana by code point, so it can't stand in here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KanaCollationTest {

    @Test
    fun kanaAndHangulSortedForADeviceGiveEachSectionOnce() {
        val names = listOf(
            "ワルツ", "きのこ", "アイ", "나비", "がらす", "ｻｸﾗ", "うみ", "カメラ", "까치", "さくら", "ヴォイス",
            "ゆめ", "はな", "パン", "가수", "ひかり", "そら", "ソラ", "かぜ",
        )

        listOf(ULocale.US, ULocale.JAPAN).forEach { locale ->
            val collator = Collator.getInstance(locale)
            val sorted = names.sortedWith(Comparator<String> { a, b -> collator.compare(a, b) }.ignoringLeadingWhitespace())

            val letters = letterSections(sorted) { it }.map { it.letter }

            letters.filter { it[0] !in 'ㄱ'..'ㅎ' } shouldBe listOf("あ", "か", "さ", "は", "や", "わ")
            letters.filter { it[0] in 'ㄱ'..'ㅎ' } shouldBe listOf("ㄱ", "ㄲ", "ㄴ")
        }
    }
}
