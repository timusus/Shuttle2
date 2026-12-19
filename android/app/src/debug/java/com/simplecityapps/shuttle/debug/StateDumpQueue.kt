package com.simplecityapps.shuttle.debug

import org.json.JSONArray
import org.json.JSONObject

/**
 * DUMP_STATE goes out as one logcat line, and logd cuts a line at about 4 KB, which leaves a large
 * queue's JSON unparseable. The queue lists are trimmed to what fits, from the current position when
 * the whole queue doesn't.
 */
object StateDumpQueue {
    const val MAX_LINE_BYTES = 3500

    /** Adds `queueTitles`, `queueSongIds`, `queueWindowStart` and, when trimmed, `queueTruncated`. */
    fun putQueue(
        json: JSONObject,
        titles: List<String?>,
        songIds: List<Long>,
        position: Int?,
        maxBytes: Int = MAX_LINE_BYTES
    ) {
        var budget = maxBytes - json.toString().toByteArray().size - RESERVED_BYTES
        val start = if (titles.indices.sumOf { entryBytes(titles[it], songIds[it]) } <= budget) 0 else (position ?: 0).coerceIn(0, titles.size)
        var end = start
        while (end < titles.size && budget >= entryBytes(titles[end], songIds[end])) {
            budget -= entryBytes(titles[end], songIds[end])
            end++
        }
        json.put("queueTitles", JSONArray(titles.subList(start, end)))
        json.put("queueSongIds", JSONArray(songIds.subList(start, end)))
        json.put("queueWindowStart", start)
        if (start > 0 || end < titles.size) json.put("queueTruncated", true)
    }

    // Worst case per char: six bytes for an escaped or non-ASCII char, two otherwise; plus quotes, commas and the id.
    private fun entryBytes(
        title: String?,
        id: Long
    ) = title.orEmpty().sumOf { if (it.code in 0x20..0x7e) 2 else 6 } + 3 + id.toString().length + 1

    private const val RESERVED_BYTES = 120
}
