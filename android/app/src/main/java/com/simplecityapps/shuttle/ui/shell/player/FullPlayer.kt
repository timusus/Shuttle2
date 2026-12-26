package com.simplecityapps.shuttle.ui.shell.player

import android.text.format.DateUtils
import android.view.View
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.app.SystemOutputSwitcherDialogController
import androidx.navigation3.runtime.NavKey
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.R as DesignR
import com.simplecityapps.shuttle.designsystem.component.S2Action
import com.simplecityapps.shuttle.designsystem.component.S2Button
import com.simplecityapps.shuttle.designsystem.component.S2ButtonSize
import com.simplecityapps.shuttle.designsystem.component.S2ButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2ExpandableSheetScaffold
import com.simplecityapps.shuttle.designsystem.component.S2IconButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2IconToggleButton
import com.simplecityapps.shuttle.designsystem.component.S2PanelSheet
import com.simplecityapps.shuttle.designsystem.component.S2SheetHandle
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.ui.actions.MediaActionType
import com.simplecityapps.shuttle.ui.actions.MediaSelection
import com.simplecityapps.shuttle.ui.screens.home.route
import com.simplecityapps.shuttle.ui.text.label
import com.simplecityapps.shuttle.ui.text.resId

/**
 * The full-screen player of a compact sheet and the pane (docs/architecture/app-shell.md, section 1):
 * the handle, the artwork, the title, the transport and the bar, fixed to the screen. Nothing in it
 * scrolls, so no gesture opens a panel; the bar's buttons do. A panel open ([PlayerUiState.panel])
 * slides up from the bar in a [PlayerPanel], pushing the song and transport up so the transport stays
 * in view above it ([S2ExpandableSheetScaffold]). On a [tabletopFold] the song sits above the fold,
 * and the transport, or the open panel, below it.
 */
@Composable
internal fun FullPlayer(
    player: PlayerUiState,
    progress: () -> PlayerProgress,
    actions: PlayerActions,
    onCollapse: () -> Unit,
    onOpenRoute: (NavKey) -> Unit,
    modifier: Modifier = Modifier,
    tabletopFold: Rect? = null,
) {
    val closePanel = { actions.showPanel(null) }
    val bar = @Composable {
        NowPlayingBar(
            player = player,
            actions = actions,
            selected = player.panel,
            onPanel = actions::togglePanel,
            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        )
    }
    Column(modifier.fillMaxSize().testTag(PlayerTestTags.NowPlaying).windowInsetsPadding(WindowInsets.statusBars)) {
        if (tabletopFold != null) {
            TabletopPlayer(player, progress, actions, tabletopFold, onCollapse, onOpenRoute, bar)
        } else {
            // The closing panel keeps its content while it slides away.
            val lastPanel = remember { LastPanel() }
            player.panel?.let { lastPanel.value = it }
            S2ExpandableSheetScaffold(
                expanded = player.panel != null,
                bottomBar = bar,
                expandedContent = {
                    lastPanel.value?.let { panel -> PlayerPanel(panel, player, progress, actions, onOpenRoute, onClose = closePanel, modifier = Modifier.fillMaxWidth()) }
                },
                handle = { CollapseHandle(onCollapse) },
                modifier = Modifier.weight(1f),
            ) {
                // An open panel pushes the song up out of view, so accessibility services skip it too.
                val songHidden = if (player.panel != null) Modifier.clearAndSetSemantics { } else Modifier
                // The scaffold slides the song up under the status bar by the panel's height; only the artwork's bottom edge would show there.
                NowPlayingSong(player, actions, gap = S2Spacing.medium, onOpenRoute = onOpenRoute, modifier = Modifier.weight(1f).then(songHidden), artworkFaded = player.panel != null)
                Transport(player, progress, actions, gap = S2Spacing.medium)
            }
        }
    }
}

/**
 * The player split at a horizontal [fold] (a half-opened device on a table): the song above it, the
 * transport, or the open panel, below it, and the [bar] under both. Fills the column it is in.
 */
@Composable
internal fun ColumnScope.TabletopPlayer(
    player: PlayerUiState,
    progress: () -> PlayerProgress,
    actions: PlayerActions,
    fold: Rect,
    onCollapse: () -> Unit,
    onOpenRoute: (NavKey) -> Unit,
    bar: @Composable () -> Unit,
) {
    FoldSplit(
        fold = fold,
        orientation = Orientation.Vertical,
        modifier = Modifier.weight(1f),
        first = {
            Column(Modifier.fillMaxSize()) {
                CollapseHandle(onCollapse)
                NowPlayingSong(player, actions, gap = S2Spacing.medium, onOpenRoute = onOpenRoute, modifier = Modifier.weight(1f))
            }
        },
        second = {
            val panel = player.panel
            if (panel == null) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) { Transport(player, progress, actions, gap = S2Spacing.medium) }
            } else {
                PlayerPanel(panel, player, progress, actions, onOpenRoute, onClose = { actions.showPanel(null) }, modifier = Modifier.fillMaxSize())
            }
        },
    )
    bar()
}

/** The panel [FullPlayer] last showed, read only while it slides away. */
private class LastPanel {
    var value: NowPlayingPanel? = null
}

/**
 * The open panel in a [S2PanelSheet] inside the player: the queue under its header, or the sleep
 * timer or Playback & sound, scrolling. Dragging it down by its grip or the queue's header, or
 * pulling its content down past the top, closes it ([onClose]). [contentPadding] pads the
 * scrolling content, for a sheet that runs down to the navigation bar.
 */
@Composable
internal fun PlayerPanel(
    panel: NowPlayingPanel,
    player: PlayerUiState,
    progress: () -> PlayerProgress,
    actions: PlayerActions,
    onOpenRoute: (NavKey) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    S2PanelSheet(onDismiss = onClose, modifier = modifier.testTag(PlayerTestTags.PanelSheet), color = PanelColor, washTop = PanelWashTop) { grip ->
        // Switching panels starts the new one at its top, not scrolled to where the last one was.
        val scrollState = key(panel) { rememberScrollState() }
        val scrolling = Modifier.verticalScroll(scrollState).padding(contentPadding)
        when (panel) {
            NowPlayingPanel.Queue -> {
                val mediaActions = LocalPlayerMediaActions.current
                QueueHeader(
                    source = player.queueSource,
                    onOpenSource = { source -> onOpenRoute(source.route) },
                    onSave = { mediaActions.perform(MediaActionType.AddToPlaylist, MediaSelection.Queue) },
                    onClear = actions::clearQueue,
                    modifier = grip,
                )
                QueueList(player.items, actions, Modifier.weight(1f), contentPadding = contentPadding)
            }

            NowPlayingPanel.SleepTimer -> SleepTimerPanel(player, actions, scrolling)

            NowPlayingPanel.PlaybackSound -> PlaybackSoundPanel(player, actions, onOpenRoute, scrolling)

            NowPlayingPanel.Lyrics -> player.lyrics?.let { lyrics ->
                val lines = lyrics.lines
                if (lines == null) {
                    LyricsPanel(lyrics, scrolling)
                } else {
                    // A new song's lyrics start a new list, at its top.
                    key(lines) { SyncedLyricsPanel(lyrics.source, lines, progress, actions::seekTo, contentPadding = contentPadding) }
                }
            }
        }
    }
}

/** The player's [S2SheetHandle]: tapping it collapses the player. */
@Composable
internal fun CollapseHandle(onCollapse: () -> Unit) {
    S2SheetHandle(contentDescription = stringResource(R.string.player_collapse), onClick = onCollapse)
}

/**
 * The player's bar: Playback & sound (the speed when it isn't normal), the sleep timer (its time
 * left while one runs), Cast where it can start, the Queue button, and the overflow with
 * the song's actions and Clear queue. The [selected] panel's button takes a tonal container. Swiping up on the bar
 * opens the queue, when no panel is open.
 */
@Composable
internal fun NowPlayingBar(
    player: PlayerUiState,
    actions: PlayerActions,
    selected: NowPlayingPanel?,
    onPanel: (NowPlayingPanel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mediaActions = LocalPlayerMediaActions.current
    val clearQueue = S2Action(label = stringResource(R.string.menu_title_sort_clear_queue), onClick = actions::clearQueue, icon = Icons.Rounded.ClearAll, destructive = true)
    val currentSelected by rememberUpdatedState(selected)
    val currentOnPanel by rememberUpdatedState(onPanel)
    val haptics = LocalHapticFeedback.current
    // Icons only, at every text size: secondary to the transport above, and five labels don't fit at large text.
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .swipeUpToOpen(
                    enabled = { currentSelected == null },
                    onOpen = {
                        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                        currentOnPanel(NowPlayingPanel.Queue)
                    },
                )
                .padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small)
                .testTag(PlayerTestTags.Bar),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val playbackSound = stringResource(R.string.settings_destination_playback_and_sound)
            val openPlaybackSound = { onPanel(NowPlayingPanel.PlaybackSound) }
            val playbackSoundOpen = selected == NowPlayingPanel.PlaybackSound
            if (player.playbackSpeed != 1f) {
                val speed = rememberSpeedFormat()(player.playbackSpeed)
                val description = "$playbackSound, ${stringResource(R.string.player_speed_description, speed)}"
                BarSlot(description, playbackSoundOpen, openPlaybackSound) { buttonModifier ->
                    BarValueButton(speed, Icons.Rounded.GraphicEq, playbackSoundOpen, openPlaybackSound, buttonModifier)
                }
            } else {
                BarSlot(playbackSound, playbackSoundOpen, openPlaybackSound) { buttonModifier ->
                    BarButton(Icons.Rounded.GraphicEq, playbackSoundOpen, openPlaybackSound, buttonModifier)
                }
            }
            val openSleepTimer = { onPanel(NowPlayingPanel.SleepTimer) }
            val sleepTimerOpen = selected == NowPlayingPanel.SleepTimer
            if (player.sleepTimerActive) {
                val remaining by remember(actions) { actions.sleepTimerRemaining() }.collectAsStateWithLifecycle(initialValue = null)
                val left = remaining?.let { if (it > 0) DateUtils.formatElapsedTime(it / 1000) else stringResource(R.string.player_sleep_timer_track_end) }.orEmpty()
                // The slot's node hides the button's text, so TalkBack hears the time left in the description, as with the speed
                val description = listOf(stringResource(R.string.player_sleep_timer_on), left).filter { it.isNotEmpty() }.joinToString(", ")
                BarSlot(description, sleepTimerOpen, openSleepTimer) { buttonModifier ->
                    BarValueButton(
                        text = left,
                        icon = Icons.Rounded.Bedtime,
                        checked = sleepTimerOpen,
                        onClick = openSleepTimer,
                        modifier = buttonModifier,
                    )
                }
            } else {
                BarSlot(stringResource(R.string.player_sleep_timer), sleepTimerOpen, openSleepTimer) { buttonModifier ->
                    BarButton(Icons.Rounded.Bedtime, sleepTimerOpen, openSleepTimer, buttonModifier)
                }
            }
            if (player.castAvailable) {
                // The route button is a View: the slot's click action clicks it, and it's left out of TalkBack for the slot's node.
                var castButton by remember { mutableStateOf<View?>(null) }
                BarSlot(stringResource(R.string.player_cast), selected = null, onClick = { castButton?.performClick() }) { buttonModifier ->
                    CastButton(buttonModifier, onView = { castButton = it })
                }
            } else {
                val context = LocalContext.current
                val showOutputs = { SystemOutputSwitcherDialogController.showDialog(context) }
                BarSlot(stringResource(R.string.player_output), selected = null, onClick = { showOutputs() }) { buttonModifier ->
                    BarButton(Icons.Rounded.SpeakerGroup, checked = false, onClick = { showOutputs() }, modifier = buttonModifier)
                }
            }
            val openQueue = { onPanel(NowPlayingPanel.Queue) }
            val queueOpen = selected == NowPlayingPanel.Queue
            BarSlot(stringResource(R.string.player_queue), queueOpen, openQueue) { buttonModifier ->
                BarButton(Icons.AutoMirrored.Rounded.QueueMusic, queueOpen, openQueue, buttonModifier)
            }
            // Read inside the sheet, so a lyrics lookup that finishes while it is open enables the item.
            val hasLyrics = rememberUpdatedState(player.lyrics != null)
            val lyrics = S2Action(
                label = stringResource(R.string.player_bar_lyrics),
                onClick = { onPanel(NowPlayingPanel.Lyrics) },
                icon = Icons.Rounded.Lyrics,
                enabled = { hasLyrics.value },
                supporting = player.lyrics?.let { stringResource(it.source.label.resId) },
            )
            val extraActions = listOf(lyrics, clearQueue)
            val showMore = { player.current?.let { mediaActions.showActions(it.actionsTarget(extraActions = extraActions)) } ?: Unit }
            BarSlot(stringResource(DesignR.string.ds_more_options), selected = null, onClick = { showMore() }) { buttonModifier ->
                BarButton(Icons.Rounded.MoreVert, checked = false, onClick = { showMore() }, modifier = buttonModifier)
            }
        }
    }
}

/** How far a swipe up on the bar has to travel to open the queue. */
private val BarSwipeDistance = 32.dp

/**
 * Calls [onOpen] when a swipe up travels [BarSwipeDistance], while [enabled]. Only a drag that starts
 * upwards is taken: one that starts downwards is left unconsumed, so the sheet's own drag collapses it.
 */
private fun Modifier.swipeUpToOpen(
    enabled: () -> Boolean,
    onOpen: () -> Unit,
): Modifier = pointerInput(Unit) {
    val swipeDistance = BarSwipeDistance.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var swiped = 0f
        val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, overSlop ->
            if (overSlop < 0f && enabled()) {
                change.consume()
                swiped = overSlop
            }
        } ?: return@awaitEachGesture
        val completed = verticalDrag(drag.id) { change ->
            swiped += change.positionChange().y
            change.consume()
        }
        if (completed && swiped <= -swipeDistance && enabled()) onOpen()
    }
}

/**
 * One of the bar's even slots. TalkBack reads one node, [description], selected while [selected];
 * [content] takes the modifier that replaces the button's own semantics with this node's.
 */
@Composable
private fun RowScope.BarSlot(
    description: String,
    selected: Boolean?,
    onClick: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        content(
            Modifier.clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                if (selected != null) this.selected = selected
                onClick {
                    onClick()
                    true
                }
            },
        )
    }
}

/** Above this font scale the title wraps to two lines and the sleep-timer panel stacks its buttons. */
internal const val LargeTextFontScale = 1.3f

@Composable
private fun BarButton(
    icon: ImageVector,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    S2IconToggleButton(
        icon = icon,
        contentDescription = null,
        checked = checked,
        enabled = enabled,
        onCheckedChange = { onClick() },
        style = if (checked) S2IconButtonStyle.Tonal else S2IconButtonStyle.Standard,
        modifier = modifier,
    )
}

/** A bar button that shows its panel's state, the speed or the time left, beside its icon. */
@Composable
private fun BarValueButton(
    text: String,
    icon: ImageVector,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    S2Button(
        text = text,
        onClick = onClick,
        style = if (checked) S2ButtonStyle.Tonal else S2ButtonStyle.Text,
        size = S2ButtonSize.ExtraSmall,
        textContentColor = if (checked) PlayerTextButtonColor else MaterialTheme.colorScheme.onSurfaceVariant,
        icon = icon,
        modifier = modifier,
    )
}
