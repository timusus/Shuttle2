package com.simplecityapps.shuttle.ui.shell.player

import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.designsystem.theme.S2TouchTarget
import com.simplecityapps.shuttle.ui.actions.LyricLine
import com.simplecityapps.shuttle.ui.actions.LyricsSource
import com.simplecityapps.shuttle.ui.shell.rememberAnimationsEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/** How long after the user's scroll the lyrics go back to following the song. */
private const val ResumeFollowingMs = 4_000L

/**
 * Timed lyrics: the line being sung is picked out and kept a third of the way down, and a line plays
 * from its time when tapped. Scrolling stops the following until a few seconds pass or a line is tapped.
 */
@Composable
internal fun SyncedLyricsPanel(
    source: LyricsSource,
    lines: List<LyricLine>,
    progress: () -> PlayerProgress,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val latestProgress by rememberUpdatedState(progress)
    // The position ticks many times a second; only a change of line gets past this.
    val current by remember(lines) { derivedStateOf { latestProgress().positionMs.let { position -> lines.indexOfLast { it.timeMs <= position } } } }
    val listState = rememberLazyListState()
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var following by remember(lines) { mutableStateOf(true) }
    val animate by rememberUpdatedState(rememberAnimationsEnabled())

    LaunchedEffect(dragged) {
        if (dragged) {
            following = false
        } else if (!following) {
            delay(ResumeFollowingMs)
            following = true
        }
    }
    LaunchedEffect(following, lines) {
        if (!following) return@LaunchedEffect
        snapshotFlow { current to listState.layoutInfo.viewportSize.height }
            .distinctUntilChanged()
            .collectLatest { (line, height) ->
                // The heading is item 0, so a line's item is one past its index.
                val item = line + 1
                val top = if (line < 0) 0 else height / 3
                val shown = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }
                if (shown != null && animate) {
                    listState.animateScrollBy((shown.offset - top).toFloat(), tween())
                } else {
                    listState.scrollToItem(item, -top)
                }
            }
    }

    val playFromHere = stringResource(R.string.player_lyrics_play_from_here)
    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        modifier = modifier.fillMaxWidth().testTag(PlayerTestTags.LyricsPanel),
    ) {
        item { LyricsHeading(source, Modifier.padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small)) }
        itemsIndexed(lines) { index, line ->
            if (line.text.isBlank()) {
                Spacer(Modifier.height(S2Spacing.large))
            } else {
                val isCurrent = index == current
                S2Text(
                    text = line.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = playFromHere, role = Role.Button) {
                            following = true
                            onSeek(line.timeMs)
                        }
                        .semantics { selected = isCurrent }
                        .heightIn(min = S2TouchTarget.minimum)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .padding(horizontal = S2Spacing.medium, vertical = S2Spacing.xsmall),
                )
            }
        }
        // Room below, so the last lines can rise to a third of the way down too.
        item { Spacer(Modifier.fillParentMaxHeight(2f / 3f)) }
    }
}
