package com.simplecityapps.shuttle.debug

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StateDumpQueueTest {
    private fun dump(
        titles: List<String>,
        position: Int?
    ): String = JSONObject().apply {
        put("title", "x")
        StateDumpQueue.putQueue(this, titles, titles.indices.map { 1000L + it }, position)
    }.toString()

    @Test
    fun `titles with control characters, tabs, newlines and quotes round-trip as JSON`() {
        val titles = listOf("a\u0001b", "tab\there", "line\nbreak", "say \"hi\" \\ done")
        val text = dump(titles, 0)

        text.none { it.code < 0x20 } shouldBe true
        val parsed = JSONObject(text).getJSONArray("queueTitles")
        (0 until parsed.length()).map { parsed.getString(it) } shouldContainExactly titles
    }

    @Test
    fun `a queue too long for one logcat line is trimmed from the current position`() {
        val titles = (0 until 12_000).map { "Song number $it" }
        val text = dump(titles, 5_000)

        text.toByteArray().size shouldBeLessThanOrEqual StateDumpQueue.MAX_LINE_BYTES
        val json = JSONObject(text)
        json.getBoolean("queueTruncated") shouldBe true
        json.getInt("queueWindowStart") shouldBe 5_000
        json.getJSONArray("queueTitles").getString(0) shouldBe "Song number 5000"
        json.getJSONArray("queueSongIds").length() shouldBe json.getJSONArray("queueTitles").length()
    }

    @Test
    fun `a queue that fits is dumped whole from the start`() {
        val json = JSONObject(dump(listOf("One", "Two", "Three"), 2))

        json.getInt("queueWindowStart") shouldBe 0
        json.has("queueTruncated") shouldBe false
        json.getJSONArray("queueTitles").length() shouldBe 3
    }
}
