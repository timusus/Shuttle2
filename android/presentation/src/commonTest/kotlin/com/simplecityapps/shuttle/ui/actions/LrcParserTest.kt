package com.simplecityapps.shuttle.ui.actions

import io.kotest.matchers.shouldBe
import kotlin.test.Test

class LrcParserTest {
    @Test
    fun `every stamp form is read to the millisecond`() {
        val parsed = parseLrc("[00:01]a\n[00:02.5]b\n[00:03.45]c\n[01:04.567]d\n[02:05:89]e")

        parsed.lines shouldBe listOf(LyricLine(1_000, "a"), LyricLine(2_500, "b"), LyricLine(3_450, "c"), LyricLine(64_567, "d"), LyricLine(125_890, "e"))
        parsed.text shouldBe "a\nb\nc\nd\ne"
    }

    @Test
    fun `several stamps on a line repeat it and lines are sorted`() {
        parseLrc("[00:30.00][00:10.00] chorus\n[00:20.00] verse").lines shouldBe
            listOf(LyricLine(10_000, "chorus"), LyricLine(20_000, "verse"), LyricLine(30_000, "chorus"))
    }

    @Test
    fun `id tags and word stamps are dropped and blank timed lines stay as gaps`() {
        val parsed = parseLrc("[ar: Someone]\n[ti:Song]\n[00:01.00]<00:01.00>one <00:01.50>two\n[00:05.00]\n[00:09.00] three")

        parsed.lines shouldBe listOf(LyricLine(1_000, "one two"), LyricLine(5_000, ""), LyricLine(9_000, "three"))
        parsed.text shouldBe "one two\n\nthree"
    }

    @Test
    fun `a positive offset shows lines sooner and never before the start`() {
        parseLrc("[offset:+500]\n[00:00.20]a\n[00:02.00]b").lines shouldBe listOf(LyricLine(0, "a"), LyricLine(1_500, "b"))
        parseLrc("[offset:-500]\n[00:01.00]a\n[00:02.00]b").lines shouldBe listOf(LyricLine(1_500, "a"), LyricLine(2_500, "b"))
    }

    @Test
    fun `an unstamped line between stamped ones stays with the line before it`() {
        parseLrc("[00:01.00]one\nand a half\n[00:02.00]two").lines shouldBe listOf(LyricLine(1_000, "one and a half"), LyricLine(2_000, "two"))
    }

    @Test
    fun `fewer than two stamped lines is plain text without the stamp`() {
        val parsed = parseLrc("[ar:Someone]\n[00:01.00] only\nrest")

        parsed.lines shouldBe null
        parsed.text shouldBe "only\nrest"
    }

    @Test
    fun `plain lyrics are left as written`() {
        val text = "[Chorus]\n  indented\n\n[Verse 2: Someone]\nlast\n"

        parseLrc(text) shouldBe ParsedLyrics(text, null)
    }
}
