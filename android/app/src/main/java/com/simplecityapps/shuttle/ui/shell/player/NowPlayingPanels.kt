package com.simplecityapps.shuttle.ui.shell.player

import android.text.format.DateUtils
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.simplecityapps.playback.dsp.replaygain.ReplayGainMode
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.LinkSetting
import com.simplecityapps.shuttle.designsystem.component.S2Button
import com.simplecityapps.shuttle.designsystem.component.S2ButtonSize
import com.simplecityapps.shuttle.designsystem.component.S2ButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2ConnectedButtonGroup
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.component.SectionHeader
import com.simplecityapps.shuttle.designsystem.component.SettingsGroup
import com.simplecityapps.shuttle.designsystem.component.SwitchSetting
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.ui.actions.Lyrics
import com.simplecityapps.shuttle.ui.actions.LyricsSource
import com.simplecityapps.shuttle.ui.common.utils.rememberMinutesFormat
import com.simplecityapps.shuttle.ui.screens.settings.EqualizerRoute
import com.simplecityapps.shuttle.ui.screens.settings.SettingsDestinationRoute
import com.simplecityapps.shuttle.ui.screens.settings.model.SettingsDestination
import com.simplecityapps.shuttle.ui.text.label
import com.simplecityapps.shuttle.ui.text.resId
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop

/** The sleep timer's ruler, in minutes: 5 to 3 hours in steps of 5, labelled every half hour. */
private const val SleepMinutesStep = 5
private const val SleepTicks = 36
private const val SleepLabelEvery = 6
private const val DefaultSleepMinutes = 30

/** What "+5 min" adds to a running timer. */
private const val ExtendMinutes = 5

/** The speed chips; a speed set elsewhere that isn't one of them shows as an extra, selected chip. */
private val SpeedPresets = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** The Custom… ruler: 0.5× to 2× in tenths, labelled every half. */
private const val MinSpeed = 0.5f
private const val SpeedStep = 0.1f
private const val SpeedTicks = 16
private const val SpeedLabelEvery = 5
private val ReplayGainModes = listOf(ReplayGainMode.Track, ReplayGainMode.Album, ReplayGainMode.Off)

/**
 * The sleep timer panel (ported from Shuttle Podcasts): the time left and +5 min / Stop on a running
 * timer, or a ruler of lengths, "End of song" and Start to begin one. The panel stays open either way,
 * so starting a timer shows its countdown in place.
 */
@Composable
internal fun SleepTimerPanel(
    player: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag(PlayerTestTags.SleepTimerPanel).padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.medium),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PanelHeading(stringResource(R.string.player_sleep_timer))
        if (player.sleepTimerActive) {
            RunningSleepTimer(player, actions)
        } else {
            NewSleepTimer(player, actions)
        }
    }
}

@Composable
private fun RunningSleepTimer(
    player: PlayerUiState,
    actions: PlayerActions,
) {
    val remaining by remember(actions) { actions.sleepTimerRemaining() }.collectAsStateWithLifecycle(initialValue = null)
    val formatMinutes = rememberMinutesFormat()
    val counting = (remaining ?: 0) > 0
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = remaining?.let { if (it > 0) DateUtils.formatElapsedTime(it / 1000) else stringResource(if (player.sleepTimerAtEndOfWork) R.string.sleep_timer_waiting_work_end else R.string.sleep_timer_waiting_track_end) }.orEmpty(),
            style = if (counting) MaterialTheme.typography.displayMedium else MaterialTheme.typography.titleLarge,
        )
        if (counting && player.sleepTimerPlayToEnd) {
            S2Text(stringResource(R.string.sleep_timer_play_to_track_end), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        // Extending would replace the end-of-work timer with a fixed-length one.
        if (!player.sleepTimerAtEndOfWork) {
            S2Button(
                text = stringResource(R.string.player_sleep_timer_extend, formatMinutes(ExtendMinutes)),
                onClick = { actions.startSleepTimer((remaining ?: 0) + ExtendMinutes * DateUtils.MINUTE_IN_MILLIS, player.sleepTimerPlayToEnd) },
                style = S2ButtonStyle.Tonal,
                size = S2ButtonSize.Medium,
                icon = Icons.Rounded.Add,
                modifier = Modifier.weight(1f),
            )
        }
        S2Button(
            text = stringResource(R.string.sleep_timer_dialog_button_stop_timer),
            onClick = actions::stopSleepTimer,
            size = S2ButtonSize.Medium,
            icon = Icons.Rounded.Stop,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun NewSleepTimer(
    player: PlayerUiState,
    actions: PlayerActions,
) {
    var minutes by rememberSaveable { mutableIntStateOf(DefaultSleepMinutes) }
    var playToEnd by rememberSaveable { mutableStateOf(player.sleepTimerPlayToEnd) }
    var dragged by rememberSaveable { mutableStateOf(false) }
    val formatMinutes = rememberMinutesFormat()
    RulerValue(formatMinutes(minutes))
    RulerSlider(
        value = minutes / SleepMinutesStep - 1,
        count = SleepTicks,
        onValueChange = {
            dragged = true
            minutes = (it + 1) * SleepMinutesStep
        },
        contentDescription = stringResource(R.string.player_sleep_timer_length),
        stateDescription = formatMinutes(minutes),
        tickLabel = { index -> if ((index + 1) % SleepLabelEvery == 0) formatMinutes((index + 1) * SleepMinutesStep) else null },
    )
    if (!dragged) {
        S2Text(stringResource(R.string.player_sleep_timer_drag_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsGroup(
        rows = listOf(
            { shapes ->
                SwitchSetting(
                    title = stringResource(R.string.sleep_timer_play_to_track_end),
                    summary = stringResource(R.string.sleep_timer_play_to_track_end_summary),
                    checked = playToEnd,
                    onCheckedChange = { playToEnd = it },
                    shapes = shapes,
                )
            },
        ),
    )
    val stopAfterSong = @Composable { modifier: Modifier ->
        S2Button(
            text = stringResource(R.string.sleep_timer_stop_after_song),
            onClick = { actions.startSleepTimer(0, playToEnd = true) },
            style = S2ButtonStyle.Tonal,
            size = S2ButtonSize.Medium,
            modifier = modifier,
        )
    }
    val start = @Composable { modifier: Modifier ->
        S2Button(
            text = stringResource(R.string.player_sleep_timer_start),
            onClick = { actions.startSleepTimer(minutes * DateUtils.MINUTE_IN_MILLIS, playToEnd) },
            size = S2ButtonSize.Medium,
            icon = Icons.Rounded.Bedtime,
            modifier = modifier,
        )
    }
    // The longer label gets the wider share; at large text the two stack so neither wraps or clips.
    if (LocalDensity.current.fontScale > LargeTextFontScale) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
            stopAfterSong(Modifier.fillMaxWidth())
            start(Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
            stopAfterSong(Modifier.weight(1.2f))
            start(Modifier.weight(1f))
        }
    }
    if (player.work != null) {
        S2Button(
            text = stringResource(R.string.player_sleep_timer_work_end),
            onClick = actions::startSleepTimerAtEndOfWork,
            style = S2ButtonStyle.Tonal,
            size = S2ButtonSize.Medium,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Playback & sound (owner decision 2, the speed UI ported from Shuttle Podcasts): a link to the
 * Equalizer, the speed as a row of preset chips, the ReplayGain mode, and a link to the rest of
 * Settings' Playback & sound, so those screens stay the one home of their settings.
 */
@Composable
internal fun PlaybackSoundPanel(
    player: PlayerUiState,
    actions: PlayerActions,
    onOpenRoute: (NavKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val formatSpeed = rememberSpeedFormat()
    Column(
        modifier = modifier.fillMaxWidth().testTag(PlayerTestTags.PlaybackSoundPanel).padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.medium),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PanelHeading(stringResource(R.string.settings_destination_playback_and_sound))
        SettingsGroup(
            rows = listOf(
                { shapes ->
                    LinkSetting(
                        title = stringResource(R.string.dsp_equalizer_title),
                        onClick = { onOpenRoute(EqualizerRoute) },
                        icon = Icons.Rounded.Equalizer,
                        shapes = shapes,
                    )
                },
            ),
        )
        SpeedChooser(player.playbackSpeed, actions::setPlaybackSpeed, formatSpeed)
        Column {
            SectionHeader(stringResource(R.string.dsp_replay_gain_title), containerColor = Color.Transparent)
            val replayGainLabels = replayGainLabels
            S2ConnectedButtonGroup(
                options = ReplayGainModes,
                selected = player.replayGainMode,
                onSelect = actions::setReplayGainMode,
                label = replayGainLabels::getValue,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SettingsGroup(
            rows = listOf(
                { shapes ->
                    LinkSetting(
                        title = stringResource(R.string.player_more_sound_settings),
                        summary = stringResource(R.string.player_more_sound_settings_summary),
                        onClick = { onOpenRoute(SettingsDestinationRoute(SettingsDestination.PlaybackAndSound)) },
                        icon = Icons.Rounded.Settings,
                        shapes = shapes,
                    )
                },
            ),
        )
    }
}

/**
 * The speed as a connected button group (0.5× to 2×), with the current speed as an extra selected segment when it isn't one of them, and
 * Custom… to reveal a ruler of tenths for anything in between.
 */
@Composable
private fun SpeedChooser(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    formatSpeed: (Float) -> String,
) {
    var showRuler by rememberSaveable { mutableStateOf(false) }
    val chips = remember(speed) {
        if (SpeedPresets.any { it.isSpeed(speed) }) SpeedPresets else (SpeedPresets + speed).sorted()
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        SectionHeader(stringResource(R.string.player_speed), containerColor = Color.Transparent)
        S2ConnectedButtonGroup(
            options = chips,
            selected = chips.first { it.isSpeed(speed) },
            onSelect = onSpeedChange,
            label = formatSpeed,
            modifier = Modifier.fillMaxWidth(),
        )
        S2Button(
            text = stringResource(R.string.player_speed_custom),
            onClick = { showRuler = !showRuler },
            style = S2ButtonStyle.Text,
            size = S2ButtonSize.Small,
        )
        if (showRuler) {
            RulerValue(formatSpeed(speed))
            RulerSlider(
                value = ((speed - MinSpeed) / SpeedStep).roundToInt(),
                count = SpeedTicks,
                onValueChange = { onSpeedChange(speedAt(it)) },
                contentDescription = stringResource(R.string.player_speed),
                stateDescription = formatSpeed(speed),
                tickLabel = { index -> if (index % SpeedLabelEvery == 0) formatSpeed(speedAt(index)) else null },
            )
        }
    }
}

/** Whether this preset is [speed], allowing for float drift in a stored speed. */
private fun Float.isSpeed(speed: Float): Boolean = abs(this - speed) < 0.005f

/** Rounds to tenths, so the ruler's float steps land on 0.8 rather than 0.80000001. */
private fun speedAt(index: Int): Float = ((MinSpeed + index * SpeedStep) * 10).roundToInt() / 10f

/** The song's lyrics as plain text under the panel's heading; [modifier] scrolls them. */
@Composable
internal fun LyricsPanel(
    lyrics: Lyrics,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag(PlayerTestTags.LyricsPanel).padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.medium),
    ) {
        LyricsHeading(lyrics.source)
        S2Text(text = lyrics.text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The lyrics panel's title, over where the words came from. */
@Composable
internal fun LyricsHeading(
    source: LyricsSource,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        PanelHeading(stringResource(R.string.player_bar_lyrics))
        S2Text(
            text = stringResource(source.label.resId),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The panel's title, where focus lands when it opens; one style for every player panel, the queue's included. */
@Composable
internal fun PanelHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().semantics { heading() },
    )
}

/** The ruler's value, large, over the marker that points at the ruler's centre. */
@Composable
private fun RulerValue(text: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = text, style = MaterialTheme.typography.displaySmall)
        Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

private val RulerTickSpacing = 30.dp
private val RulerTickHeight = 40.dp
private val RulerTickWidth = 3.dp
private val RulerHeight = 72.dp

/**
 * A ruler of [count] ticks that slides under a fixed centre, snapping to the tick nearest it (the
 * Shuttle Podcasts range slider). Ticks fade towards the edges and [tickLabel] labels some of them.
 * The ruler is drawn, reading its offset only in the draw phase, so a drag never recomposes. TalkBack
 * sees one slider, adjustable in steps.
 */
@Composable
internal fun RulerSlider(
    value: Int,
    count: Int,
    onValueChange: (Int) -> Unit,
    contentDescription: String,
    stateDescription: String,
    tickLabel: (Int) -> String?,
    modifier: Modifier = Modifier,
) {
    val spacing = with(LocalDensity.current) { RulerTickSpacing.toPx() }
    val current = value.coerceIn(0, count - 1)
    val state = remember(count, spacing) {
        AnchoredDraggableState(initialValue = current, anchors = DraggableAnchors { repeat(count) { it at -it * spacing } })
    }
    val flingBehavior = AnchoredDraggableDefaults.flingBehavior(state, positionalThreshold = { it * 0.5f }, animationSpec = spring())
    val latestValue by rememberUpdatedState(current)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(state, current) {
        if (state.settledValue != current) state.animateTo(current)
    }
    LaunchedEffect(state) {
        snapshotFlow { state.settledValue }.drop(1).collect { if (it != latestValue) latestOnValueChange(it) }
    }

    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    // Numbers read left to right in either direction.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(RulerHeight)
                .semantics {
                    this.contentDescription = contentDescription
                    this.stateDescription = stateDescription
                    progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), 0f..(count - 1).toFloat(), steps = (count - 2).coerceAtLeast(0))
                    setProgress { target ->
                        latestOnValueChange(target.roundToInt().coerceIn(0, count - 1))
                        true
                    }
                }.anchoredDraggable(state, Orientation.Horizontal, flingBehavior = flingBehavior)
                .drawWithCache {
                    val labels = List(count) { index -> tickLabel(index)?.let { textMeasurer.measure(it, labelStyle) } }
                    val tickHeight = RulerTickHeight.toPx()
                    val tickWidth = RulerTickWidth.toPx()
                    val labelGap = S2Spacing.xsmall.toPx()
                    onDrawBehind {
                        val offset = state.offset.takeUnless { it.isNaN() } ?: 0f
                        val half = size.width / 2
                        for (index in 0 until count) {
                            val x = half + index * spacing + offset
                            if (x < -spacing * 3 || x > size.width + spacing * 3) continue
                            val alpha = (1f - abs(x - half) / half * 0.75f).coerceIn(0.25f, 1f)
                            drawLine(color.copy(alpha = alpha), Offset(x, 0f), Offset(x, tickHeight), strokeWidth = tickWidth, cap = StrokeCap.Round)
                            labels[index]?.let { label ->
                                drawText(label, color = color, topLeft = Offset(x - label.size.width / 2f, tickHeight + labelGap), alpha = alpha)
                            }
                        }
                    }
                },
        )
    }
}

private val replayGainLabels: Map<ReplayGainMode, String>
    @Composable get() = mapOf(
        ReplayGainMode.Track to stringResource(R.string.dsp_replay_gain_track),
        ReplayGainMode.Album to stringResource(R.string.dsp_replay_gain_album),
        ReplayGainMode.Off to stringResource(R.string.dsp_replay_gain_off),
    )

/** Formats a speed as "1×", "1.25×" or "0.5×", in the user's locale. */
@Composable
internal fun rememberSpeedFormat(): (Float) -> String {
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()
    val template = stringResource(R.string.player_speed_value)
    return remember(locale, template) {
        val number = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }
        val formatSpeed: (Float) -> String = { speed -> template.format(number.format(speed.toDouble())) }
        formatSpeed
    }
}
