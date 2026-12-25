package com.simplecityapps.shuttle.ui.common.components

import com.simplecityapps.shuttle.sorting.LetterSection
import kotlin.math.roundToInt

// The sections themselves (letterLabel, letterSections) are shared with iOS's section index, in :android:domain.

private const val MIN_ITEMS_PER_STOP = 10

/**
 * Where the scroller stops: once per section, or evenly through one holding over a tenth of the list, which would
 * otherwise be out of the thumb's reach past its start. A split last section also stops at the last item.
 */
fun scrollStops(sections: List<LetterSection>, itemCount: Int): List<LetterSection> {
    val itemsPerStop = (itemCount / 40).coerceAtLeast(MIN_ITEMS_PER_STOP)
    return buildList {
        sections.forEachIndexed { index, section ->
            val end = sections.getOrNull(index + 1)?.firstIndex ?: itemCount
            val size = end - section.firstIndex
            if (size <= itemsPerStop || size <= itemCount / 10) {
                add(section)
            } else {
                (section.firstIndex until end step itemsPerStop).mapTo(this) { section.copy(firstIndex = it) }
                if (index == sections.lastIndex && last().firstIndex != itemCount - 1) add(section.copy(firstIndex = itemCount - 1))
            }
        }
    }
}

/** The index of the section item [itemIndex] falls in; items before the first section fall in it. */
fun sectionIndexOf(sections: List<LetterSection>, itemIndex: Int): Int {
    val found = sections.binarySearch { it.firstIndex.compareTo(itemIndex) }
    return if (found >= 0) found else (-found - 2).coerceAtLeast(0)
}

/** The section at [fraction] of the way down a track that spaces [sectionCount] sections evenly. */
fun sectionIndexAt(sectionCount: Int, fraction: Float): Int = (fraction.coerceIn(0f, 1f) * (sectionCount - 1).coerceAtLeast(0)).roundToInt()

/** Where section [sectionIndex] sits along the track, from 0 (top) to 1 (bottom). */
fun sectionFraction(sectionIndex: Int, sectionCount: Int): Float = if (sectionCount < 2) 0f else sectionIndex.toFloat() / (sectionCount - 1)
