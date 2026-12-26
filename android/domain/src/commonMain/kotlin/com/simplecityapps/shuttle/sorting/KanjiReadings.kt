package com.simplecityapps.shuttle.sorting

/** How kanji text is read, for filing it under a kana. */
object KanjiReadings {
    private val table = KanjiReadingTable(::inflateKanjiReadings, ::logKanjiReadingsError)

    /**
     * The first one or two hiragana of [text], from the longest word in the table that starts it; null when its first
     * non-blank character isn't a kanji the table knows.
     */
    fun kanjiReading(text: String): String? = table.kanjiReading(text)
}

/** The longest key support/kanji-index writes. */
private const val MAX_KEY = 12

/** Keys pack their shared-prefix and suffix lengths into a nibble each. */
private const val MAX_STORED_KEY = 15

/** Every BLOCK-th entry is written whole, as support/kanji-index/generate.py has it. */
private const val BLOCK = 16

/**
 * The table of support/kanji-index, searched as it's stored: sorted entries of a byte holding the lengths shared with
 * the previous key and added to it, the added characters in UTF-16LE, then two bytes for the two kana.
 */
internal class KanjiReadingTable(
    private val inflate: () -> ByteArray,
    private val onError: (Throwable) -> Unit,
) {
    private class Entries(val bytes: ByteArray, val blocks: IntArray)

    // lazy is synchronised, so concurrent first lookups load once.
    private val entries: Entries? by lazy {
        runCatching { index(inflate()) }.onFailure(onError).getOrNull()
    }

    fun kanjiReading(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !trimmed.first().isKanji()) return null
        val entries = entries ?: return null
        // `$` marks the reading a word has only when it's the whole title.
        val query = CharArray(minOf(trimmed.length + 1, MAX_KEY)) { if (it < trimmed.length) trimmed[it].halfWidth() else '$' }
        val key = CharArray(MAX_STORED_KEY)
        for (length in query.size downTo 1) {
            entries.find(query, length, key)?.let { return it }
        }
        return null
    }

    /** Finds each block's offset, checking every entry so that lookups can't run off a corrupt table. */
    private fun index(bytes: ByteArray): Entries {
        val blocks = ArrayList<Int>()
        var offset = 0
        var count = 0
        var previousLength = 0
        while (offset < bytes.size) {
            val lengths = bytes[offset].toInt() and 0xFF
            val shared = lengths shr 4
            val suffix = lengths and 0xF
            if (count % BLOCK == 0) {
                check(shared == 0) { "Entry $count should start a block" }
                blocks.add(offset)
            }
            check(shared <= previousLength && shared + suffix in 1..MAX_STORED_KEY) { "Bad key lengths at entry $count" }
            previousLength = shared + suffix
            offset += 1 + suffix * 2 + 2
            count++
        }
        check(count > 0 && offset == bytes.size) { "Truncated table" }
        return Entries(bytes, blocks.toIntArray())
    }

    /** The kana stored for the first [length] characters of [query]; [key] is scratch for unpacking keys. */
    private fun Entries.find(query: CharArray, length: Int, key: CharArray): String? {
        // The last block that starts at or before the query
        var low = 0
        var high = blocks.lastIndex
        while (low < high) {
            val middle = (low + high + 1) / 2
            val keyLength = readKey(blocks[middle], key)
            if (compare(key, keyLength, query, length) <= 0) low = middle else high = middle - 1
        }
        var offset = blocks[low]
        val end = if (low == blocks.lastIndex) bytes.size else blocks[low + 1]
        while (offset < end) {
            val keyLength = readKey(offset, key)
            val value = offset + 1 + (bytes[offset].toInt() and 0xF) * 2
            val order = compare(key, keyLength, query, length)
            if (order == 0) return kana(value)
            if (order > 0) return null
            offset = value + 2
        }
        return null
    }

    /** Unpacks the key at [offset] over the previous one in [key], and returns its length. */
    private fun Entries.readKey(offset: Int, key: CharArray): Int {
        val lengths = bytes[offset].toInt() and 0xFF
        val shared = lengths shr 4
        val suffix = lengths and 0xF
        for (i in 0 until suffix) {
            val at = offset + 1 + i * 2
            key[shared + i] = ((bytes[at].toInt() and 0xFF) or (bytes[at + 1].toInt() and 0xFF shl 8)).toChar()
        }
        return shared + suffix
    }

    private fun compare(key: CharArray, keyLength: Int, query: CharArray, queryLength: Int): Int {
        for (i in 0 until minOf(keyLength, queryLength)) {
            if (key[i] != query[i]) return key[i].compareTo(query[i])
        }
        return keyLength - queryLength
    }

    /** Each byte is the low byte of a U+30xx kana; 0 pads a one-kana reading. */
    private fun Entries.kana(offset: Int): String {
        val chars = CharArray(2) { (0x3000 + (bytes[offset + it].toInt() and 0xFF)).toChar() }
        return chars.concatToString(0, if (bytes[offset + 1].toInt() == 0) 1 else 2)
    }
}

private fun Char.isKanji(): Boolean = this in '\u4e00'..'\u9fff' || this in '\u3400'..'\u4dbf' || this == '々'

/** The table's keys are NFKC normalised, which narrows full-width ASCII. */
private fun Char.halfWidth(): Char = if (this in '\uFF01'..'\uFF5E') this - 0xFEE0 else this

/** The bundled table, decompressed; throws if it's missing or damaged. */
internal expect fun inflateKanjiReadings(): ByteArray

internal expect fun logKanjiReadingsError(error: Throwable)
