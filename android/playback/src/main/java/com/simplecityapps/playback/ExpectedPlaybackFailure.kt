package com.simplecityapps.playback

import androidx.media3.common.PlaybackException
import com.simplecityapps.mediaprovider.ServerStreamDeniedException
import com.simplecityapps.playback.engine.MusicAccessException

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
    // The documents provider's answer for a missing document
    (this is IllegalArgumentException && message?.startsWith("Failed to determine if") == true)
