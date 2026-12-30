package com.simplecityapps.shuttle.ui.shell.player

import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.mediarouter.app.MediaRouteButton
import androidx.navigation3.runtime.NavKey
import com.google.android.gms.cast.framework.CastButtonFactory
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.R as DesignR
import com.simplecityapps.shuttle.designsystem.component.ArtworkShape
import com.simplecityapps.shuttle.designsystem.component.ArtworkSize
import com.simplecityapps.shuttle.designsystem.component.S2IconToggleButton
import com.simplecityapps.shuttle.designsystem.component.S2PlayerControls
import com.simplecityapps.shuttle.designsystem.component.S2PlayingOn
import com.simplecityapps.shuttle.designsystem.component.S2SeekBar
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.component.S2Tooltip
import com.simplecityapps.shuttle.designsystem.component.artworkShape
import com.simplecityapps.shuttle.designsystem.theme.S2Borders
import com.simplecityapps.shuttle.designsystem.theme.S2IconScrim
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.designsystem.theme.S2TouchTarget
import com.simplecityapps.shuttle.designsystem.theme.isLargeText
import com.simplecityapps.shuttle.designsystem.theme.playerSubtitle
import com.simplecityapps.shuttle.designsystem.theme.playerTitle
import com.simplecityapps.shuttle.model.NowPlayingWork
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.loneComposerSubtitle
import com.simplecityapps.shuttle.ui.actions.MediaActionType
import com.simplecityapps.shuttle.ui.actions.MediaSelection
import com.simplecityapps.shuttle.ui.common.utils.rememberCopyToClipboard
import com.simplecityapps.shuttle.ui.screens.library.ComposerRoute
import com.simplecityapps.shuttle.ui.screens.settings.SettingsDestinationRoute
import com.simplecityapps.shuttle.ui.screens.settings.model.SettingsDestination

/** The name of the Cast device playback plays on, or null while it plays on this one. */
@Composable
internal fun PlayerUiState.castingTo(): String? = castDevice?.let { it.name ?: stringResource(R.string.player_cast_device) }

/**
 * The Cast framework's route button, themed to the player's scheme. Only shown where Cast can start. [onView] hands
 * over the View for a label that clicks it, and leaves it out of accessibility for the label's node.
 */
@Composable
internal fun CastButton(
    modifier: Modifier = Modifier,
    onView: ((View) -> Unit)? = null,
) {
    val description = stringResource(R.string.player_cast)
    val tint = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    AndroidView(
        factory = { context ->
            // The route button and the chooser it opens take their theme from this context, not the host activity's.
            MediaRouteButton(ContextThemeWrapper(context, R.style.Theme_Shuttle_MediaRoute)).also { button ->
                CastButtonFactory.setUpMediaRouteButton(context.applicationContext, button)
                button.contentDescription = description
                if (onView != null) {
                    button.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    onView(button)
                }
            }
        },
        update = { button ->
            ContextCompat.getDrawable(button.context, androidx.mediarouter.R.drawable.mr_button_light)?.mutate()?.let { drawable ->
                drawable.setTint(tint)
                button.setRemoteIndicatorDrawable(drawable)
            }
        },
        modifier = modifier.size(S2TouchTarget.minimum),
    )
}

/**
 * The artwork, square and as large as its slot allows, up to [MaxArtworkSize], with [gap] above and below it. Swiping it sideways skips.
 * It sits at the slot's bottom by default, on the title below; a slot with nothing beneath it passes [alignment] to centre.
 */
@Composable
internal fun NowPlayingArtwork(
    player: PlayerUiState,
    actions: PlayerActions,
    gap: Dp,
    modifier: Modifier = Modifier,
    faded: Boolean = false,
    alignment: Alignment = Alignment.BottomCenter,
) {
    var boxModifier = modifier.fillMaxWidth().padding(horizontal = S2Spacing.medium, vertical = gap).testTag(PlayerTestTags.NowPlayingArtwork)
    if (player.current != null) boxModifier = boxModifier.skipSwipe(onNext = actions::skipToNext, onPrevious = actions::skipToPrevious)
    Box(boxModifier, contentAlignment = alignment) {
        player.current?.let { current ->
            val alpha by animateFloatAsState(if (faded) 0f else 1f, label = "artworkAlpha")
            // Same shape as Artwork's clip, so the corners match; keeps a cover of the ground's own tone distinct from it.
            val edge = Modifier.border(S2Borders.hairline, MaterialTheme.colorScheme.outlineVariant, artworkShape(ArtworkShape.Rounded, ArtworkSize.Hero))
            // This box is the cover's own size, so the lyrics button sits on its corner in every layout.
            Box(Modifier.widthIn(max = MaxArtworkSize).aspectRatio(1f, matchHeightConstraintsFirst = true)) {
                SongArtwork(current.song, Modifier.alpha(alpha).fillMaxSize().then(edge), size = ArtworkSize.Hero, image = player.nowPlayingImage)
                AnimatedVisibility(
                    visible = player.lyrics != null && !faded,
                    // The circle sits 8dp inside its touch target, which makes up the rest of the inset.
                    modifier = Modifier.align(Alignment.BottomEnd).padding(S2Spacing.xsmall),
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    ArtworkLyricsButton(onClick = { actions.togglePanel(NowPlayingPanel.Lyrics) })
                }
            }
        }
    }
}

/** Dark under light in both themes, as it sits on the cover rather than on a themed surface. */
@Composable
private fun ArtworkLyricsButton(onClick: () -> Unit) {
    val description = stringResource(R.string.player_bar_lyrics)
    val interactionSource = remember { MutableInteractionSource() }
    // Drawn here because it is smaller than any S2IconButton size.
    S2Tooltip(text = description) {
        Box(
            Modifier.size(S2TouchTarget.minimum).clickable(interactionSource, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(32.dp).clip(S2IconScrim.shape).background(S2IconScrim.overImage).indication(interactionSource, ripple()),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Lyrics, description, Modifier.size(18.dp), tint = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}

/**
 * The title, the artist and album, and the quality line beside the favourite toggle, sitting directly on the
 * seek bar. While casting, the Cast device playback plays on takes the quality line's place.
 */
@Composable
internal fun NowPlayingTitle(
    playerState: PlayerUiState,
    actions: PlayerActions,
    onOpenRoute: (NavKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val playerSong = playerState.current
    // At large text the quality line gives way, so what's playing stays readable.
    val largeText = isLargeText()
    val songTitleStyle = MaterialTheme.typography.playerTitle
    val songTitleLineHeight = with(LocalDensity.current) {
        songTitleStyle.lineHeight.roundToPx()
    }
    // A long title stays readable at large text.
    val songTitleMaxLines = if (LocalDensity.current.fontScale > LargeTextFontScale) 2 else 1
    val afterSong = Modifier.padding(top = S2Spacing.xsmall)
    val copyToClipboard = rememberCopyToClipboard()

    Row(
        // Above the seek bar in z-order, so its links keep the taps where the seek bar's touch inset overlaps them.
        modifier.zIndex(1f).fillMaxWidth()
            .padding(
                start = S2Spacing.medium + S2Spacing.xsmall,
                end = S2Spacing.small,
            ),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            val work = playerState.work
            if (work != null && playerSong != null) {
                ClassicalTitle(
                    work,
                    onComposerClick = {
                        playerSong.song.composer?.let {
                            onOpenRoute(ComposerRoute(it))
                        }
                    }
                )
            } else {
                SongTitle(
                    playerSong = playerSong,
                    style = songTitleStyle,
                    maxLines = songTitleMaxLines,
                    copyToClipboard = copyToClipboard
                )
                if (playerSong != null) {
                    Spacer(Modifier.height(S2Spacing.tiny))
                    val artist = playerSong.song.loneComposerSubtitle(playerSong.artist) ?: playerSong.artist
                    if (!artist.isNullOrBlank()) {
                        SongLink(
                            text = artist,
                            song = playerSong.song,
                            destination = MediaActionType.GoToArtist,
                            clickLabel = stringResource(R.string.media_action_go_to_artist),
                            color = MaterialTheme.colorScheme.onSurface,
                            copyToClipboard = copyToClipboard,
                        )
                    }
                    playerSong.album?.takeIf { it.isNotBlank() }?.let { album ->
                        SongLink(
                            text = album,
                            song = playerSong.song,
                            destination = MediaActionType.GoToAlbum,
                            clickLabel = stringResource(R.string.menu_title_view_album),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            copyToClipboard = copyToClipboard,
                        )
                    }
                }
            }
            val castingTo = playerState.castingTo()
            val loadFailure = playerState.loadFailure
            if (loadFailure != null) {
                LoadFailureMessage(
                    loadFailure,
                    onOpenSources = {
                        onOpenRoute(SettingsDestinationRoute(SettingsDestination.Sources))
                    },
                    modifier = afterSong,
                )
            } else if (castingTo != null) {
                S2PlayingOn(
                    castingTo,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = afterSong,
                )
            } else if (!largeText) {
                playerSong?.song?.qualityLine(playerState.delivered)?.let { quality ->
                    Text(
                        text = quality,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = afterSong,
                    )
                }
            }
        }
        S2IconToggleButton(
            icon = Icons.Rounded.FavoriteBorder,
            checkedIcon = Icons.Rounded.Favorite,
            contentDescription = stringResource(R.string.menu_title_favorite),
            checked = playerState.favourite,
            onCheckedChange = { actions.toggleFavourite() },
            enabled = playerSong != null,
            // Centred on the title's line, not on the whole block: the button takes only that line's height from the row.
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, songTitleLineHeight) { placeable.place(0, (songTitleLineHeight - placeable.height) / 2) }
            },
        )
    }
}

/** The song title; long-pressing it, or TalkBack's Copy action, copies it. */
@Composable
private fun SongTitle(
    playerSong: PlayerSong?,
    style: TextStyle,
    maxLines: Int,
    copyToClipboard: (String) -> Unit,
) {
    val songTitle = playerSong?.title.orEmpty()
    val copyLabel = stringResource(R.string.player_copy)

    S2Text(
        text = songTitle,
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .pointerInput(songTitle) { detectTapGestures(onLongPress = { copyToClipboard(songTitle) }) }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(copyLabel) {
                        copyToClipboard(songTitle)
                        true
                    },
                )
            },
    )
}

/**
 * The artist or album line under the title: tapping runs the song's Go to [destination] action, long-pressing copies
 * [text].
 */
@Composable
private fun SongLink(
    text: String,
    song: Song,
    destination: MediaActionType,
    clickLabel: String,
    color: Color,
    copyToClipboard: (String) -> Unit,
) {
    val mediaActions = LocalPlayerMediaActions.current
    // Wrap-content width: Compose widens the 24dp line to a 48dp target wherever no sibling is hit first.
    S2Text(
        text = text,
        style = MaterialTheme.typography.playerSubtitle,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = clickLabel,
            onLongClickLabel = stringResource(R.string.player_copy),
            onClick = { mediaActions.perform(destination, MediaSelection.Songs(song)) },
            onLongClick = { copyToClipboard(text) },
        ),
    )
}

/**
 * A song inside a work: the composer in accent caps, the work largest with its key and catalogue under it, then the
 * movement as the title, which alone crossfades as the movement changes, and the performers.
 */
@Composable
private fun ClassicalTitle(
    work: NowPlayingWork,
    onComposerClick: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    work.composer?.let { composer ->
        val openComposer = stringResource(R.string.composer_open, composer)
        S2Text(
            text = composer.uppercase(),
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = ComposerLetterSpacing),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clickable(role = Role.Button, onClick = onComposerClick)
                .semantics { contentDescription = openComposer }
                .padding(bottom = S2Spacing.xsmall),
        )
    }
    S2Text(text = work.work, style = MaterialTheme.typography.playerTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
    work.detail?.let { S2Text(text = it, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    Crossfade(targetState = work.movement, label = "movement") { movement ->
        S2Text(
            text = movement,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    work.performers?.let { S2Text(text = it, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

private val ComposerLetterSpacing = 1.5.sp

/**
 * The artwork over the title, at least [gap] from the edges and from each other. The artwork takes
 * the height the title leaves, up to its square, and any spare height goes above it: the cover sits
 * on the title, which stays at the bottom as one group with the seek bar and transport under it.
 */
@Composable
internal fun NowPlayingSong(
    player: PlayerUiState,
    actions: PlayerActions,
    gap: Dp,
    onOpenRoute: (NavKey) -> Unit,
    modifier: Modifier = Modifier,
    artworkFaded: Boolean = false,
) {
    Column(modifier = modifier) {
        NowPlayingArtwork(player, actions, gap, Modifier.weight(1f), faded = artworkFaded)
        NowPlayingTitle(player, actions, onOpenRoute)
    }
}

/**
 * The seek bar over the transport controls, [gap] below them. The controls spread to the seek bar's width
 * (up to their maximum), and scale down where they don't fit.
 */
@Composable
internal fun Transport(
    player: PlayerUiState,
    progress: () -> PlayerProgress,
    actions: PlayerActions,
    gap: Dp,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(bottom = gap).testTag(PlayerTestTags.Transport),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        player.work?.let { WorkRibbonBar(it, player, progress, actions, Modifier.padding(bottom = S2Spacing.medium)) }
        Box(Modifier.pullUp(SeekTitleOverlap)) { SeekBar(player, progress, actions) }
        Box(Modifier.padding(horizontal = S2Spacing.small), contentAlignment = Alignment.Center) {
            val seekable = player.current?.song?.isSeekable == true
            // The play disc keeps primary; the skips and toggles take the artwork's controls colour.
            CompositionLocalProvider(LocalContentColor provides PlayerControlsColor) {
                S2PlayerControls(
                    playing = player.playing,
                    onPlayPause = actions::togglePlayback,
                    onPrevious = if (seekable) {
                        { actions.seekBy(progress(), -SeekBackwardSeconds) }
                    } else {
                        actions::skipToPrevious
                    },
                    onNext = if (seekable) {
                        { actions.seekBy(progress(), SeekForwardSeconds) }
                    } else {
                        actions::skipToNext
                    },
                    shuffle = player.shuffle,
                    onShuffleChange = { actions.toggleShuffle() },
                    repeatMode = player.repeatMode,
                    onRepeatClick = actions::cycleRepeatMode,
                    buffering = player.buffering,
                    previousIcon = if (seekable) Icons.Rounded.Replay10 else Icons.Rounded.SkipPrevious,
                    previousContentDescription = if (seekable) stringResource(R.string.player_seek_backward) else stringResource(DesignR.string.ds_previous),
                    onPreviousHold = if (seekable) {
                        null
                    } else {
                        { actions.seekBy(progress(), -SkipHoldSeekSeconds) }
                    },
                    nextIcon = if (seekable) Icons.Rounded.Forward30 else Icons.Rounded.SkipNext,
                    nextContentDescription = if (seekable) stringResource(R.string.player_seek_forward) else stringResource(DesignR.string.ds_next),
                    onNextHold = if (seekable) {
                        null
                    } else {
                        { actions.seekBy(progress(), SkipHoldSeekSeconds) }
                    },
                )
            }
        }
    }
}

/** The slider's empty 48dp touch inset above its track is pulled this far under the title, so the title reads as sitting on the seek bar. */
private val SeekTitleOverlap = S2Spacing.small

private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = by.roundToPx()
    layout(placeable.width, placeable.height - shift) { placeable.place(0, -shift) }
}

/** Reads the ticking position in its own scope, so only the seek bar recomposes with it. */
@Composable
private fun SeekBar(
    player: PlayerUiState,
    progress: () -> PlayerProgress,
    actions: PlayerActions,
) {
    val current = progress()
    S2SeekBar(
        positionMs = current.positionMs,
        durationMs = current.durationMs,
        onSeek = actions::seekTo,
        enabled = player.current != null && player.loadFailure == null,
        buffering = player.buffering,
        bufferedMs = current.bufferedMs,
        showRemaining = player.showRemainingTime,
        onToggleRemaining = { actions.setShowRemainingTime(!player.showRemainingTime) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = S2Spacing.medium),
    )
}

/** The largest the Now Playing artwork grows, however much room there is. */
internal val MaxArtworkSize = 480.dp
