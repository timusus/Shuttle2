package com.simplecityapps.mediaprovider

/** Splits one GENRE tag value on ';', ',' and '/', except the slash inside a [WHOLE_SLASH_GENRES] name, which keeps the tag's spelling. */
fun splitGenreTag(value: String): List<String> = value.split(';', ',')
    .map { it.trim() }
    .flatMap { part -> if (part.slashKey() in WHOLE_SLASH_GENRES) listOf(part) else part.split('/') }
    .map { it.trim() }
    .filter { it.isNotEmpty() }

private fun String.slashKey() = split('/').joinToString("/") { it.trim() }.lowercase()

// Genre names that really contain a slash; splitting them would break the genre in two.
private val WHOLE_SLASH_GENRES = setOf("r&b/soul", "hip-hop/rap", "singer/songwriter")
