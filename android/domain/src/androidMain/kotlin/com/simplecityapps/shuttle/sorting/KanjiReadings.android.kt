package com.simplecityapps.shuttle.sorting

import android.util.Log
import java.io.DataInputStream
import java.util.zip.InflaterInputStream

/** A Java resource: it needs no Context, and neither R8 nor resource shrinking touches it. */
private const val RESOURCE = "com/simplecityapps/shuttle/sorting/kanji-readings.bin"

internal actual fun inflateKanjiReadings(): ByteArray {
    val stream = checkNotNull(KanjiReadings::class.java.classLoader?.getResourceAsStream(RESOURCE)) { "No resource $RESOURCE" }
    return DataInputStream(stream).use { input ->
        val bytes = ByteArray(input.readInt())
        val inflated = DataInputStream(InflaterInputStream(input))
        inflated.readFully(bytes)
        // Reading to the end also checks the stream's checksum.
        check(inflated.read() == -1) { "Table is longer than it says" }
        bytes
    }
}

internal actual fun logKanjiReadingsError(error: Throwable) {
    Log.e("KanjiReadings", "Couldn't load the kanji reading table", error)
}
