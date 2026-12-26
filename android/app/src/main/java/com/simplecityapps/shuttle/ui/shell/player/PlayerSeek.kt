package com.simplecityapps.shuttle.ui.shell.player

import com.simplecityapps.shuttle.model.Song

/** 1.0.10's `SkipButton`: seconds seeked per hold-repeat tick on the skip previous/next buttons. */
internal const val SkipHoldSeekSeconds = 15

/** 1.0.10's audiobook/podcast `seekBackwardButton`: seconds seeked per tap. */
internal const val SeekBackwardSeconds = 10

/** 1.0.10's audiobook/podcast `seekForwardButton`: seconds seeked per tap. */
internal const val SeekForwardSeconds = 30

/** Audiobooks and podcasts show seek-back/seek-forward buttons instead of skip, whichever copy is playing. */
internal val Song.isSeekable: Boolean get() = keepsPlace

/** Seeks by [deltaSeconds] (negative to seek backward) from [progress]'s position, clamped to the song's duration. */
internal fun PlayerActions.seekBy(progress: PlayerProgress, deltaSeconds: Int) {
    val target = (progress.positionMs + deltaSeconds * 1000L).coerceIn(0L, progress.durationMs.coerceAtLeast(0L))
    seekTo(target)
}
