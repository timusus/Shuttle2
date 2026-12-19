package com.simplecityapps.localmediaprovider.local.data.room.dao

import kotlinx.datetime.LocalDate

/**
 * Hands back the first equal instance it has seen, so the songs of one database read share their repeated album, artist
 * and genre values rather than each holding the cursor's own copy. One pool serves one read and is then dropped; it is
 * not thread-safe.
 */
internal class ValuePool {
    private val strings = HashMap<String, String>()
    private val lists = HashMap<List<String>, List<String>>()
    private val dates = HashMap<Int, LocalDate>()

    fun string(value: String?): String? = value?.let { strings.getOrPut(it) { it } }

    fun strings(values: List<String>): List<String> {
        if (values.isEmpty()) return values
        return lists.getOrPut(values) { values.map { strings.getOrPut(it) { it } } }
    }

    fun stringsOrNull(values: List<String>?): List<String>? = values?.let { strings(it) }

    fun yearDate(year: Int?, create: (Int) -> LocalDate?): LocalDate? {
        if (year == null) return null
        dates[year]?.let { return it }
        return create(year)?.also { dates[year] = it }
    }
}
