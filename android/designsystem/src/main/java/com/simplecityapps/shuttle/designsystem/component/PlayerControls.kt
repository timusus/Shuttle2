package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.R
import com.simplecityapps.shuttle.designsystem.preview.S2Preview
import com.simplecityapps.shuttle.designsystem.theme.S2IconSize
import com.simplecityapps.shuttle.designsystem.theme.S2TouchTarget
import com.simplecityapps.shuttle.ui.shell.player.S2RepeatMode
import kotlin.math.roundToInt

/**
 * The transport's scale. [Regular] fits the 360 dp pane; [Large] is the phone's Now Playing, with bare
 * skip icons so the play disc is the only filled shape. [width] is the natural width: the buttons plus the group's gaps.
 */
enum class S2PlayerControlsSize(
    internal val toggle: Dp,
    internal val toggleIcon: Dp,
    internal val skip: S2IconButtonSize,
    internal val skipContainer: Dp?,
    internal val playPause: Dp,
    internal val width: Dp,
) {
    Regular(toggle = 48.dp, toggleIcon = 24.dp, skip = S2IconButtonSize.Medium, skipContainer = null, playPause = 80.dp, width = 336.dp),

    // The Large icon button's 32 dp icon in a bare 48 dp target, rather than its 96 dp container, so the row fits a 360 dp phone.
    Large(toggle = 48.dp, toggleIcon = 24.dp, skip = S2IconButtonSize.Large, skipContainer = 48.dp, playPause = 72.dp, width = 312.dp),
}

/** The full player's play/pause, the one transport button with a filled container. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun S2PlayPauseButton(
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buffering: Boolean = false,
    size: Dp = S2PlayerControlsSize.Regular.playPause,
    interactionSource: MutableInteractionSource? = null,
) {
    val label = stringResource(if (playing) R.string.ds_pause else R.string.ds_play)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable(interactionSource = interactionSource, indication = ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (buffering) {
            LoadingIndicator(color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(size * 0.6f))
        } else {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(size * 0.45f),
            )
        }
    }
}

/** Mini player play/pause: always shows its icon, so a tap still pauses while buffering. */
@Composable
fun S2PlayPauseIconButton(
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(if (playing) R.string.ds_pause else R.string.ds_play)
    IconButton(onClick = onClick, modifier = modifier.size(S2TouchTarget.minimum).semantics { contentDescription = label }) {
        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = null)
    }
}

/**
 * The now-playing transport as a `ButtonGroup`: shuffle and repeat toggles either side of
 * previous, the [S2PlayPauseButton] and next. Pressing a button widens it and squeezes
 * its neighbours; the toggles morph round to square when on.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun S2PlayerControls(
    playing: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    shuffle: Boolean,
    onShuffleChange: (Boolean) -> Unit,
    repeatMode: S2RepeatMode,
    onRepeatClick: () -> Unit,
    modifier: Modifier = Modifier,
    buffering: Boolean = false,
    size: S2PlayerControlsSize = S2PlayerControlsSize.Regular,
    previousIcon: ImageVector = Icons.Rounded.SkipPrevious,
    previousContentDescription: String = stringResource(R.string.ds_previous),
    /** Holding the previous button repeats this instead of calling [onPrevious] (1.0.10's `SkipButton`). */
    onPreviousHold: (() -> Unit)? = null,
    nextIcon: ImageVector = Icons.Rounded.SkipNext,
    nextContentDescription: String = stringResource(R.string.ds_next),
    /** Holding the next button repeats this instead of calling [onNext] (1.0.10's `SkipButton`). */
    onNextHold: (() -> Unit)? = null,
) {
    val sources = remember { List(5) { MutableInteractionSource() } }
    val skipModifier = size.skipContainer?.let { Modifier.size(it) } ?: Modifier
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // Extra width up to MaxWidth goes into the gaps, so the toggles sit near the seek bar's ends.
        val buttons = size.width - ButtonGap * 4
        // Whole dp, rounded down: a gap that rounds up in pixels overflows the group, and it drops Repeat.
        val gap = ((maxWidth.coerceAtMost(MaxWidth) - buttons) / 4).value.toInt().dp.coerceAtLeast(ButtonGap)
        ButtonGroup(
            overflowIndicator = {},
            modifier = Modifier.scaleDownToFit(buttons + gap * 4),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            customItem(
                buttonGroupContent = {
                    ToggleIcon(Icons.Rounded.Shuffle, stringResource(R.string.ds_shuffle), shuffle, onShuffleChange, Modifier.animateWidth(sources[0]), sources[0], size)
                },
                menuContent = {},
            )
            customItem(
                buttonGroupContent = {
                    S2TransportButton(
                        previousIcon,
                        previousContentDescription,
                        onPrevious,
                        Modifier.animateWidth(sources[1]).then(skipModifier),
                        onHold = onPreviousHold,
                        size = size.skip,
                        interactionSource = sources[1],
                    )
                },
                menuContent = {},
            )
            customItem(
                buttonGroupContent = {
                    S2PlayPauseButton(playing, onPlayPause, Modifier.animateWidth(sources[2]), buffering = buffering, size = size.playPause, interactionSource = sources[2])
                },
                menuContent = {},
            )
            customItem(
                buttonGroupContent = {
                    S2TransportButton(
                        nextIcon,
                        nextContentDescription,
                        onNext,
                        Modifier.animateWidth(sources[3]).then(skipModifier),
                        onHold = onNextHold,
                        size = size.skip,
                        interactionSource = sources[3],
                    )
                },
                menuContent = {},
            )
            customItem(
                buttonGroupContent = {
                    ToggleIcon(
                        icon = if (repeatMode == S2RepeatMode.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = stringResource(
                            when (repeatMode) {
                                S2RepeatMode.Off -> R.string.ds_repeat_off
                                S2RepeatMode.All -> R.string.ds_repeat_all
                                S2RepeatMode.One -> R.string.ds_repeat_one
                            },
                        ),
                        checked = repeatMode != S2RepeatMode.Off,
                        onCheckedChange = { onRepeatClick() },
                        modifier = Modifier.animateWidth(sources[4]),
                        interactionSource = sources[4],
                        size = size,
                    )
                },
                menuContent = {},
            )
        }
    }
}

/** `ButtonGroup`'s own gap, which [S2PlayerControlsSize.width] assumes. */
private val ButtonGap = 12.dp

/** The widest the transport spreads; beyond it the row stays centred rather than stretching under a wide seek bar. */
private val MaxWidth = 400.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ToggleIcon(
    icon: ImageVector,
    contentDescription: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier,
    interactionSource: MutableInteractionSource,
    size: S2PlayerControlsSize,
) {
    IconToggleButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        shapes = IconButtonDefaults.toggleableShapes(),
        modifier = modifier.size(size.toggle),
        colors = IconButtonDefaults.iconToggleButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        interactionSource = interactionSource,
    ) {
        Icon(icon, contentDescription, Modifier.size(size.toggleIcon))
    }
}

/**
 * Below [natural] width, lays the content out at [natural] and scales it down to fit. `ButtonGroup`
 * otherwise drops the buttons that don't fit (clipping Repeat), and throws once it can't fit its
 * first three; a narrow pane or split screen can get there.
 */
private fun Modifier.scaleDownToFit(natural: Dp): Modifier = layout { measurable, constraints ->
    val naturalPx = natural.roundToPx()
    if (constraints.maxWidth >= naturalPx) {
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    } else {
        val scale = constraints.maxWidth.toFloat() / naturalPx
        val placeable = measurable.measure(Constraints.fixedWidth(naturalPx))
        val height = (placeable.height * scale).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(constraints.maxWidth, height) {
            placeable.placeWithLayer(0, 0) {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }
}

@Preview
@Composable
private fun S2PlayerControlsPreview() {
    S2Preview {
        S2PlayerControls(
            playing = true,
            onPlayPause = {},
            onPrevious = {},
            onNext = {},
            shuffle = true,
            onShuffleChange = {},
            repeatMode = S2RepeatMode.All,
            onRepeatClick = {},
        )
    }
}
