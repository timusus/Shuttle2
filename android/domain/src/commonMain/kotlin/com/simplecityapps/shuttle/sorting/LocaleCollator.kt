package com.simplecityapps.shuttle.sorting

/** Which differences [localeCollator] tells apart, as `java.text.Collator`'s strengths. */
enum class CollationStrength {
    /** Base letters and accents, ignoring case. */
    Secondary,

    /** Base letters, accents and case. */
    Tertiary
}

/**
 * Orders strings for the device's current locale: `java.text.Collator` on Android, NSString's localized
 * comparison on iOS. Reads the locale when called, so callers create it lazily.
 */
expect fun localeCollator(strength: CollationStrength): Comparator<String>

/** The order of names in the library lists, which agrees with [letterLabel] on where each one starts. */
fun librarySortCollator(): Comparator<String> = localeCollator(CollationStrength.Tertiary).ignoringLeadingWhitespace()

internal fun Comparator<String>.ignoringLeadingWhitespace(): Comparator<String> = Comparator { a, b -> compare(a.trimStart(), b.trimStart()) }
