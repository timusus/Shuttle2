package com.simplecityapps.playback

import androidx.media3.common.PlaybackException
import com.simplecityapps.mediaprovider.ServerStreamDeniedException
import com.simplecityapps.playback.engine.MusicAccessException
import java.io.FileNotFoundException

/**
 * Whether a playback error comes from the library, permissions or server rather than the app: a missing or unplayable file,
 * a lost grant, or a refused or failed stream.
 */
fun Throwable.isExpectedPlaybackFailure(): Boolean {
    val chain = generateSequence(this) { it.cause?.takeIf { cause -> cause !== it } }.take(10).toList()
    val playbackErrors = chain.filterIsInstance<PlaybackException>()
    if (playbackErrors.isEmpty()) return false
    return playbackErrors.any { it.errorCode in EXPECTED_ERROR_CODES } || chain.any { it.isExpectedCause() }
}

private val EXPECTED_ERROR_CODES = setOf(
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
)

private fun Throwable.isExpectedCause(): Boolean = this is MusicAccessException ||
    this is SecurityException ||
    this is ServerStreamDeniedException ||
    isMissingDocument()

/** The documents provider's answer for a missing document. */
private fun Throwable.isMissingDocument(): Boolean = this is IllegalArgumentException && message?.startsWith("Failed to determine if") == true

/** Whether this failed because the file isn't there, as opposed to one the app isn't allowed to open. */
internal fun Throwable.isFileMissing(): Boolean {
    val chain = generateSequence(this) { it.cause?.takeIf { cause -> cause !== it } }.take(10).toList()
    if (chain.any { it.isPermissionFailure() }) return false
    return chain.any { it.isMissingDocument() || (it is FileNotFoundException && it.isNoSuchFile()) }
}

private fun Throwable.isPermissionFailure(): Boolean = this is MusicAccessException ||
    this is SecurityException ||
    PERMISSION_ERRNOS.any { message?.contains(it) == true }

// The message includes the path, so an errno counts only where the message states it.
private val PERMISSION_ERRNOS = listOf("open failed: EACCES", "open failed: EPERM")

// A file path's failure carries its errno, of which only ENOENT means missing; a provider's has its own wording.
private fun FileNotFoundException.isNoSuchFile(): Boolean = message?.let { "open failed: " !in it || "open failed: ENOENT" in it } != false
