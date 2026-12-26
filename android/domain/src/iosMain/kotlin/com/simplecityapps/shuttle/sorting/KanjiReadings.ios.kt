package com.simplecityapps.shuttle.sorting

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSLog
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy
import platform.zlib.Z_OK
import platform.zlib.uLongfVar
import platform.zlib.uncompress

private const val HEADER = 4

/** A resource of the app bundle (ios/project.yml): a static framework carries none of its own. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun inflateKanjiReadings(): ByteArray {
    val path = checkNotNull(NSBundle.mainBundle.pathForResource("kanji-readings", "bin")) { "kanji-readings.bin isn't in the app bundle" }
    val data = checkNotNull(NSData.dataWithContentsOfFile(path)) { "Couldn't read $path" }
    check(data.length.toInt() > HEADER) { "Table is too short" }
    val file = ByteArray(data.length.toInt())
    file.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    val size = (0 until HEADER).fold(0) { total, i -> total shl 8 or (file[i].toInt() and 0xFF) }
    check(size > 0) { "Bad table size $size" }
    val bytes = ByteArray(size)
    memScoped {
        val written = alloc<uLongfVar>()
        written.value = size.convert()
        val status = file.usePinned { source ->
            bytes.usePinned { target ->
                uncompress(target.addressOf(0).reinterpret(), written.ptr, source.addressOf(HEADER).reinterpret(), (file.size - HEADER).convert())
            }
        }
        check(status == Z_OK && written.value.toInt() == size) { "Couldn't decompress the table, zlib status $status" }
    }
    return bytes
}

internal actual fun logKanjiReadingsError(error: Throwable) {
    NSLog("%@", "Couldn't load the kanji reading table: ${error.message}")
}
