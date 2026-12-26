package com.simplecityapps.shuttle.sorting

import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KanjiReadingsTest {
    private val errors = mutableListOf<Throwable>()

    /** Entries written whole, as the start of a block is; the keys must be in order. */
    private fun entries(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        var previous = ""
        entries.forEachIndexed { index, (key, kana) ->
            val shared = if (index % 16 == 0) 0 else key.commonPrefixWith(previous).length
            out.write(shared shl 4 or (key.length - shared))
            out.write(key.substring(shared).toByteArray(Charsets.UTF_16LE))
            out.write(kana[0].code and 0xFF)
            out.write(if (kana.length > 1) kana[1].code and 0xFF else 0)
            previous = key
        }
        return out.toByteArray()
    }

    private fun table(bytes: () -> ByteArray) = KanjiReadingTable(bytes) { errors += it }

    @Test
    fun `reads known words from the bundled table`() {
        assertEquals("とう", KanjiReadings.kanjiReading("東京"))
        assertEquals("おお", KanjiReadings.kanjiReading("大阪"))
        assertEquals("さく", KanjiReadings.kanjiReading("桜"))
        assertEquals("よぞ", KanjiReadings.kanjiReading("夜空ノムコウ"))
    }

    @Test
    fun `leading blanks are skipped`() {
        assertEquals("とう", KanjiReadings.kanjiReading(" \u3000東京"))
    }

    @Test
    fun `text that doesn't start with a known kanji has no reading`() {
        listOf("", "  ", "とうきょう", "トウキョウ", "Tokyo", "Tokyo 東京", "1番", "\u9fff").forEach {
            assertNull(KanjiReadings.kanjiReading(it), it)
        }
    }

    @Test
    fun `the longest matching prefix wins`() {
        val table = table { entries("東" to "ひが", "東$" to "あ", "東京" to "とう", "東京都" to "み") }
        assertEquals("み", table.kanjiReading("東京都庁"))
        assertEquals("とう", table.kanjiReading("東京タワー"))
        assertEquals("ひが", table.kanjiReading("東風"))
        assertEquals("あ", table.kanjiReading("東 "))
    }

    @Test
    fun `finds entries in every block`() {
        val words = (0 until 50).map { "亜" + ('\u4e00' + it) }
        val table = table { entries(*words.map { it to "あ" }.toTypedArray()) }
        words.forEach { assertEquals("あ", table.kanjiReading(it), it) }
        assertNull(table.kanjiReading("亜"))
    }

    @Test
    fun `concurrent first lookups load once`() {
        val loads = AtomicInteger()
        val table = table {
            loads.incrementAndGet()
            // codehealth-ignore tests-kotlin-thread-sleep: holds the first load open so the other threads race it
            Thread.sleep(50)
            entries("東" to "ひが")
        }
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val readings = List(threads) {
            pool.submit<String?> {
                start.await()
                table.kanjiReading("東")
            }
        }
        start.countDown()

        assertEquals(List(threads) { "ひが" }, readings.map { it.get() })
        assertEquals(1, loads.get())
        pool.shutdown()
    }

    @Test
    fun `a table that can't be loaded gives no reading and one error`() {
        val missing = table { error("missing") }
        repeat(3) { assertNull(missing.kanjiReading("東")) }
        assertEquals(1, errors.size)
    }

    @Test
    fun `a damaged table gives no reading and one error`() {
        val truncated = table { entries("東" to "ひが").dropLast(1).toByteArray() }
        repeat(3) { assertNull(truncated.kanjiReading("東")) }
        assertEquals(1, errors.size)
    }
}
