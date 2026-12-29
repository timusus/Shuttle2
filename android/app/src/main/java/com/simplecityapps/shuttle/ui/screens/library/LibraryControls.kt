package com.simplecityapps.shuttle.ui.screens.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.S2Action
import com.simplecityapps.shuttle.designsystem.component.S2Button
import com.simplecityapps.shuttle.designsystem.component.S2ButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2IconButton
import com.simplecityapps.shuttle.designsystem.component.S2Menu
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.designsystem.theme.S2TouchTarget
import com.simplecityapps.shuttle.designsystem.theme.isLargeText
import dev.zacsweers.metrox.viewmodel.metroViewModel

/** A tab's controls row: its count, sort, view and play actions, each only where the tab offers it. */
class LibraryTabControls(
    val count: String? = null,
    /** The tab's sorts, the current one selected; the sort button names it and opens them as a menu. None for a tab without sorts. */
    val sortOptions: List<S2Action> = emptyList(),
    /** The layout, on a tab that offers a grid and a list; the toggle switches it through [onViewModeChange]. */
    val viewMode: ViewMode? = null,
    val onViewModeChange: (ViewMode) -> Unit = {},
    /** Plays or shuffles the whole tab, on a tab that offers it and has something to play. */
    val onPlay: (() -> Unit)? = null,
    val onShuffle: (() -> Unit)? = null,
    /** Shuffle is a labelled button after Play where the row has room for it, rather than an icon. */
    val labelShuffle: Boolean = false,
) {
    /** Whether the row has nothing to show (Folders), so the page leaves it out. */
    val isEmpty: Boolean get() = count == null && sortOptions.isEmpty() && viewMode == null && onPlay == null && onShuffle == null
}

private const val CONTROLS_KEY = "controls"

/** The controls row as the list's first item, so it scrolls away with the page; nothing when there are none. */
internal fun LazyListScope.controlsItem(controls: LibraryTabControls?) {
    if (controls == null || controls.isEmpty) return
    item(key = CONTROLS_KEY, contentType = CONTROLS_KEY) { LibraryControlsRow(controls) }
}

/**
 * The controls row as the grid's first, full-span item. It bleeds through the grid's [horizontalPadding] so it lines up
 * with the list pages' row.
 */
internal fun LazyGridScope.controlsItem(controls: LibraryTabControls?, horizontalPadding: Dp) {
    if (controls == null || controls.isEmpty) return
    item(key = CONTROLS_KEY, span = { GridItemSpan(maxLineSpan) }, contentType = CONTROLS_KEY) {
        LibraryControlsRow(controls, Modifier.bleed(horizontalPadding))
    }
}

/** Whether [controls] add a leading item to the page's list, which the fast scroller's indices must skip. */
internal fun controlsItemCount(controls: LibraryTabControls?): Int = if (controls == null || controls.isEmpty) 0 else 1

/** The controls row's height when the page shows one, so the fast scroller's track can start below it. */
internal fun controlsRowHeight(controls: LibraryTabControls?): Dp = if (controlsItemCount(controls) == 0) 0.dp else ControlsRowHeight

/** The row's least height; it grows with the text, but its buttons keep the scroller's track clear of them at this much. */
private val ControlsRowHeight = S2TouchTarget.minimum

/** Widens the content by [amount] on each side, past the padding its parent gives it. */
private fun Modifier.bleed(amount: Dp) = layout { measurable, constraints ->
    val extra = amount.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(placeable.width - extra, placeable.height) { placeable.place(-extra / 2, 0) }
}

/**
 * A tab's controls: its count and sort button on the start side; the grid/list toggle, Shuffle and Play on the end side,
 * each only where the tab offers it. A [LibraryTabControls.labelShuffle] row ends with a Shuffle button instead, if that
 * leaves the sort label whole, giving up the count first to make room.
 */
@Composable
internal fun LibraryControlsRow(controls: LibraryTabControls, modifier: Modifier = Modifier) {
    if (controls.labelShuffle && controls.onShuffle != null) {
        FirstThatFits(
            listOf(
                { ControlsRow(controls, labelShuffle = true) },
                { ControlsRow(controls, labelShuffle = true, showCount = false) },
                { ControlsRow(controls, labelShuffle = false) },
            ),
            modifier = modifier,
        )
    } else {
        ControlsRow(controls, labelShuffle = false, modifier = modifier)
    }
}

/** Shows the first of [candidates] that fits the width at its natural size, else the last. */
@Composable
private fun FirstThatFits(candidates: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    SubcomposeLayout(modifier) { constraints ->
        var chosen = 0
        while (chosen < candidates.lastIndex) {
            // The probe is never placed, so it mustn't be findable or read out.
            val probe = subcompose("probe$chosen") { Box(Modifier.clearAndSetSemantics {}) { candidates[chosen]() } }.single()
            if (probe.maxIntrinsicWidth(constraints.maxHeight) <= constraints.maxWidth) break
            chosen++
        }
        val placeable = subcompose(chosen, candidates[chosen]).single().measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

@Composable
private fun ControlsRow(controls: LibraryTabControls, labelShuffle: Boolean, modifier: Modifier = Modifier, showCount: Boolean = true) {
    val largeText = isLargeText()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ControlsRowHeight)
            .padding(start = S2Spacing.medium, end = S2Spacing.small)
            .then(if (largeText) Modifier.padding(vertical = S2Spacing.small) else Modifier)
            .testTag("library-controls"),
        verticalAlignment = Alignment.CenterVertically,
        // The labelled row needs the width, and its buttons' own padding already keeps them apart.
        horizontalArrangement = if (labelShuffle) Arrangement.Start else Arrangement.spacedBy(S2Spacing.small),
    ) {
        // The start group takes what the end actions leave. At large text the count sits above the sort so the sort label,
        // which says how the list is ordered, always stays.
        val startGroup: @Composable (Modifier) -> Unit = { sortModifier ->
            controls.count?.takeIf { showCount }?.let { count ->
                S2Text(
                    count,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (largeText) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (controls.sortOptions.isNotEmpty()) {
                Box(sortModifier) {
                    var sorting by remember { mutableStateOf(false) }
                    val current = controls.sortOptions.firstOrNull { it.selected == true }?.label
                    val description = current?.let { stringResource(R.string.library_sort_current, it) } ?: stringResource(R.string.library_sort)
                    S2Button(
                        text = current ?: stringResource(R.string.library_sort),
                        onClick = { sorting = true },
                        style = S2ButtonStyle.Text,
                        icon = Icons.Rounded.SwapVert,
                        scaleIconWithText = largeText,
                        modifier = Modifier
                            // Starting the row, it pulls its own start padding back so its icon sits on the margin.
                            .then(if (largeText || !showCount) Modifier.offset(x = -S2Spacing.smallMedium) else Modifier)
                            .heightIn(min = S2TouchTarget.minimum)
                            .semantics { contentDescription = description }
                            .testTag("library-sort"),
                    )
                    S2Menu(expanded = sorting, onDismissRequest = { sorting = false }, groups = listOf(controls.sortOptions))
                }
            }
        }
        if (largeText) {
            Column(Modifier.weight(1f)) { startGroup(Modifier) }
        } else {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
                startGroup(Modifier.weight(1f, fill = false))
            }
        }
        controls.viewMode?.let { mode -> ViewModeButton(mode, controls.onViewModeChange) }
        if (!labelShuffle) {
            controls.onShuffle?.let { S2IconButton(icon = Icons.Rounded.Shuffle, contentDescription = stringResource(R.string.menu_title_shuffle), onClick = it) }
        }
        controls.onPlay?.let { S2IconButton(icon = Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.menu_title_play), onClick = it) }
        if (labelShuffle) {
            controls.onShuffle?.let {
                S2Button(
                    text = stringResource(R.string.menu_title_shuffle),
                    onClick = it,
                    style = S2ButtonStyle.Tonal,
                    icon = Icons.Rounded.Shuffle,
                    scaleIconWithText = largeText,
                )
            }
        }
    }
}

/** The layout button: shows the current [mode]'s icon and opens the three layouts as a menu, the current one checked. */
@Composable
private fun ViewModeButton(mode: ViewMode, onViewModeChange: (ViewMode) -> Unit) {
    Box {
        var choosing by remember { mutableStateOf(false) }
        S2IconButton(
            icon = mode.icon,
            contentDescription = stringResource(R.string.library_view_mode_current, stringResource(mode.label)),
            onClick = { choosing = true },
            modifier = Modifier.testTag("library-view-mode"),
        )
        val options = ViewMode.entries.map { option ->
            S2Action(stringResource(option.label), { onViewModeChange(option) }, option.icon, selected = option == mode)
        }
        S2Menu(expanded = choosing, onDismissRequest = { choosing = false }, groups = listOf(options))
    }
}

private val ViewMode.icon: ImageVector
    get() = when (this) {
        ViewMode.List -> Icons.AutoMirrored.Rounded.ViewList
        ViewMode.Grid -> Icons.Rounded.GridView
        ViewMode.CompactGrid -> Icons.Rounded.Apps
    }

private val ViewMode.label: Int
    get() = when (this) {
        ViewMode.List -> R.string.library_view_mode_list
        ViewMode.Grid -> R.string.library_view_mode_grid
        ViewMode.CompactGrid -> R.string.library_view_mode_compact_grid
    }

@Composable
internal fun <T> sortOptions(current: T, options: List<Pair<T, Int>>, onSelect: (T) -> Unit): List<S2Action> = options.map { (order, label) ->
    S2Action(stringResource(label), { onSelect(order) }, selected = order == current)
}
