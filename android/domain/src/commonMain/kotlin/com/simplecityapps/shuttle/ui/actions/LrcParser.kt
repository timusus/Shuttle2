package com.simplecityapps.shuttle.ui.actions

/** A lyric line and when in the song it is sung; blank [text] is a gap. */
data class LyricLine(
    val timeMs: Long,
    val text: String,
)

/** [text] never shows a stamp; [lines] are in time order, or null when the lyrics aren't synced. */
data class ParsedLyrics(
    val text: String,
    val lines: List<LyricLine>?,
)

// Only the tags LRC defines, so headings such as "[Chorus]" or "[Verse 1: Someone]" survive
private val idTag = Regex("""^\[(ar|al|ti|au|by|offset|re|ve|length|tool|la|#)\s*:(.*)]$""", RegexOption.IGNORE_CASE)
private val lineStamp = Regex("""\s*\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val wordStamp = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

/** Reads LRC lyrics; text with no stamps or tags comes back untouched. */
fun parseLrc(raw: String): ParsedLyrics {
    val kept = mutableListOf<String>()
    val timed = mutableListOf<Pair<List<Long>, String>>()
    var offsetMs = 0L
    var stripped = false
    for (line in raw.lines()) {
        val tag = idTag.matchEntire(line.trim())
        if (tag != null) {
            stripped = true
            if (tag.groupValues[1].equals("offset", ignoreCase = true)) offsetMs = tag.groupValues[2].trim().toLongOrNull() ?: 0L
            continue
        }
        val times = mutableListOf<Long>()
        var end = 0
        while (true) {
            val stamp = lineStamp.matchAt(line, end) ?: break
            times += stamp.timeMs()
            end = stamp.range.last + 1
        }
        val rest = line.substring(end)
        val words = rest.replace(wordStamp, "")
        if (times.isEmpty() && words == rest) {
            kept += line
        } else {
            stripped = true
            kept += words.trim()
        }
        if (times.isNotEmpty()) {
            timed += times to words.trim()
        } else if (words.isNotBlank() && timed.isNotEmpty()) {
            val (lastTimes, lastText) = timed.last()
            timed[timed.lastIndex] = lastTimes to "$lastText ${words.trim()}".trim()
        }
    }
    if (timed.size < 2) return ParsedLyrics(if (stripped) kept.joinToString("\n").trim() else raw, null)
    // A positive offset shows the lyrics sooner
    val lines = timed
        .flatMap { (times, text) -> times.map { LyricLine((it - offsetMs).coerceAtLeast(0), text) } }
        .sortedBy { it.timeMs }
    return ParsedLyrics(lines.joinToString("\n") { it.text }.trim(), lines)
}

private fun MatchResult.timeMs(): Long {
    val (minutes, seconds, fraction) = destructured
    return (minutes.toLong() * 60 + seconds.toLong()) * 1000 + fraction.padEnd(3, '0').toLong()
}
