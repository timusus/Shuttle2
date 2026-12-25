package com.simplecityapps.shuttle.ui.common.components

import com.simplecityapps.shuttle.sorting.LetterSection
import io.kotest.matchers.shouldBe
import org.junit.Test

// The sections' letters are tested with them in :android:domain (LetterIndexTest).
class LetterIndexTest {

    @Test
    fun `an item maps to the section it falls in`() {
        val sections = listOf(LetterSection("A", 0), LetterSection("B", 3), LetterSection("C", 10))

        sectionIndexOf(sections, 0) shouldBe 0
        sectionIndexOf(sections, 2) shouldBe 0
        sectionIndexOf(sections, 3) shouldBe 1
        sectionIndexOf(sections, 9) shouldBe 1
        sectionIndexOf(sections, 500) shouldBe 2
        sectionIndexOf(sections, -1) shouldBe 0
    }

    @Test
    fun `a drag fraction picks a section evenly along the track`() {
        sectionIndexAt(sectionCount = 5, fraction = 0f) shouldBe 0
        sectionIndexAt(sectionCount = 5, fraction = 0.5f) shouldBe 2
        sectionIndexAt(sectionCount = 5, fraction = 1f) shouldBe 4
        sectionIndexAt(sectionCount = 5, fraction = 1.4f) shouldBe 4
        sectionIndexAt(sectionCount = 1, fraction = 0.7f) shouldBe 0
    }

    @Test
    fun `a long section splits into even stops that end at the last item`() {
        scrollStops(listOf(LetterSection("#", 0)), itemCount = 100) shouldBe
            listOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 99).map { LetterSection("#", it) }
    }

    @Test
    fun `a stop in a long section covers at most a fortieth of the list`() {
        scrollStops(listOf(LetterSection("A", 0), LetterSection("#", 1900)), itemCount = 2000).map { it.firstIndex } shouldBe
            (0..1850 step 50) + 1900
        scrollStops(listOf(LetterSection("#", 0), LetterSection("A", 210)), itemCount = 2000) shouldBe listOf(
            LetterSection("#", 0),
            LetterSection("#", 50),
            LetterSection("#", 100),
            LetterSection("#", 150),
            LetterSection("#", 200),
        ) + (210..1960 step 50).map { LetterSection("A", it) } + LetterSection("A", 1999)
    }

    @Test
    fun `sections of up to a tenth of the list keep one stop each`() {
        val sections = ('A'..'J').mapIndexed { i, letter -> LetterSection(letter.toString(), i * 100) }

        scrollStops(sections, itemCount = 1000) shouldBe sections
    }

    @Test
    fun `a small list keeps one stop per section`() {
        val sections = listOf(LetterSection("A", 0), LetterSection("B", 4), LetterSection("#", 5))

        scrollStops(sections, itemCount = 15) shouldBe sections
    }
}
