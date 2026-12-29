package com.simplecityapps.shuttle.ui.shell.player

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.R as DesignR
import com.simplecityapps.shuttle.designsystem.component.S2MiniPlayer
import com.simplecityapps.shuttle.designsystem.component.S2MiniPlayerHeight
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far the mini player must be swiped sideways to skip. */
private val SkipSwipeThreshold = 72.dp

/**
 * The mini player (app-shell.md, section 1): tap to expand, play/pause and next in place, and a
 * sideways swipe to skip, towards the start for next and towards the end for previous. Composed
 * only while [interactive]: past half way it has faded out and Now Playing takes the taps.
 */
@Composable
internal fun MiniPlayer(
    player: PlayerUiState,
    progress: () -> PlayerProgress,
    actions: PlayerActions,
    interactive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().height(S2MiniPlayerHeight).testTag(PlayerTestTags.MiniPlayer)) {
        val current = player.current
        if (interactive && current != null) {
            val previousLabel = stringResource(DesignR.string.ds_previous)
            val seekable = current.song.isSeekable
            S2MiniPlayer(
                title = player.work?.miniTitle ?: current.title,
                subtitle = player.loadFailure?.message() ?: player.work?.miniSubtitle ?: current.artist.orEmpty(),
                playing = player.playing,
                progress = { progress().fraction },
                onPlayPause = actions::togglePlayback,
                onNext = if (seekable) {
                    { actions.seekBy(progress(), SeekForwardSeconds) }
                } else {
                    actions::skipToNext
                },
                onClick = onClick,
                modifier = Modifier
                    .fillMaxSize()
                    .skipSwipe(onNext = actions::skipToNext, onPrevious = actions::skipToPrevious)
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(previousLabel) {
                                actions.skipToPrevious()
                                true
                            },
                        )
                    },
                artwork = { SongArtwork(current.song, image = player.nowPlayingImage) },
                buffering = player.bufferingDelayed,
                nextIcon = if (seekable) Icons.Rounded.Forward30 else Icons.Rounded.SkipNext,
                nextContentDescription = if (seekable) stringResource(R.string.player_seek_forward) else stringResource(DesignR.string.ds_next),
                onNextHold = if (seekable) {
                    null
                } else {
                    { actions.seekBy(progress(), SkipHoldSeekSeconds) }
                },
                castingTo = player.castingTo(),
            )
        }
    }
}

/**
 * How fast a flick must be, per second, to skip however far it travelled. It's the fling speed Compose's pager snaps at;
 * the platform's own minimum is low enough for a slow drag to pass.
 */
private const val SkipFlickDpPerSecond = 400f

internal enum class SwipeSkip { Next, Previous }

/**
 * What a sideways drag of [travelled] pixels, let go at [velocity] pixels a second, skips to: a drag of at least
 * [distanceThreshold] or a flick of at least [flickThreshold], unless it's flung back the way it came. Towards the start
 * (left, or right in RTL) is next.
 */
internal fun swipeSkip(
    travelled: Float,
    velocity: Float,
    ltr: Boolean,
    distanceThreshold: Float,
    flickThreshold: Float,
): SwipeSkip? {
    val flung = abs(velocity) >= flickThreshold
    if (travelled == 0f || (flung && velocity * travelled < 0f)) return null
    if (!flung && abs(travelled) < distanceThreshold) return null
    return if ((travelled < 0f) == ltr) SwipeSkip.Next else SwipeSkip.Previous
}

/** A sideways drag that follows the finger, skipping as [swipeSkip] says and springing back if it doesn't. */
@Composable
internal fun Modifier.skipSwipe(
    onNext: () -> Unit,
    onPrevious: () -> Unit,
): Modifier {
    var dragX by remember { mutableFloatStateOf(0f) }
    // This drag's own travel: one that interrupts a spring back starts with the cover already off centre.
    var travelled by remember { mutableFloatStateOf(0f) }
    var springBack by remember { mutableStateOf<Job?>(null) }
    val state = rememberDraggableState { delta ->
        dragX += delta
        travelled += delta
    }
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val density = LocalDensity.current
    val distanceThreshold = with(density) { SkipSwipeThreshold.toPx() }
    val flickThreshold = SkipFlickDpPerSecond * density.density
    val haptics = LocalHapticFeedback.current
    return draggable(
        state = state,
        orientation = Orientation.Horizontal,
        onDragStarted = { springBack?.cancel() },
        onDragStopped = { velocity ->
            val skip = swipeSkip(travelled, velocity, ltr, distanceThreshold, flickThreshold)
            travelled = 0f
            if (skip == null) {
                springBack = launch { animate(dragX, 0f, animationSpec = spec) { value, _ -> dragX = value } }
            } else {
                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                if (skip == SwipeSkip.Next) onNext() else onPrevious()
                // No spring back: it would slide the outgoing cover back in from the side it left by.
                dragX = 0f
            }
        },
    ).graphicsLayer { translationX = dragX }
}
