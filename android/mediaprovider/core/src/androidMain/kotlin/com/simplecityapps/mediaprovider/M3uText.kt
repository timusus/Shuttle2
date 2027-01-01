package com.simplecityapps.mediaprovider

import java.nio.charset.Charset

/** The code pages a Windows PC can be set to, the most common first. */
private val windowsCodePages = listOf(1252, 1250, 1251, 1253, 1254, 1255, 1256, 1257, 1258, 874, 932, 936, 949, 950)

/**
 * Decodes the [bytes] of an m3u file. Lines that aren't UTF-8 are in the code page of the PC that wrote them, as Winamp and
 * many other players save .m3u files. The file doesn't say which, so the one that brings the entries closest to the songs in
 * [index] is used, or the most common if none of them do.
 */
fun decodeM3u(
    bytes: ByteArray,
    index: M3uEntryMatcher.Index
): String {
    val lines = bytes.toString(Charsets.ISO_8859_1).split('\n').map { line -> line.toByteArray(Charsets.ISO_8859_1) }
    val notUtf8 = lines.filter { line -> line.decodeUtf8() == null }
    if (notUtf8.isEmpty()) return bytes.decodeToString()

    val codePage = windowsCodePages.map { page -> "windows-$page" }.filter { name -> Charset.isSupported(name) }.map { name -> Charset.forName(name) }
        .maxBy { charset ->
            val text = notUtf8.joinToString("\n") { line -> line.toString(charset) }
            M3uParser().parse(path = "", fileName = "", text = text).entries.sumOf { entry -> M3uEntryMatcher.sharedSegments(entry, index) }
        }
    return lines.joinToString("\n") { line -> line.decodeUtf8() ?: line.toString(codePage) }
}

private fun ByteArray.decodeUtf8(): String? = try {
    decodeToString(throwOnInvalidSequence = true)
} catch (e: CharacterCodingException) {
    null
}
