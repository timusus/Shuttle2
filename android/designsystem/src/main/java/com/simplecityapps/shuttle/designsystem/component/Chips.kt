package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.R
import com.simplecityapps.shuttle.designsystem.preview.S2Preview
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing

/**
 * A row of chips that scrolls sideways when they don't fit, fading the edge that has more to reveal so a clipped chip
 * reads as scrollable. A selected [S2FilterChip] inside scrolls itself fully into view.
 */
@Composable
fun S2ChipRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    Row(
        horizontalArrangement = Arrangement.spacedBy(S2Spacing.small),
        modifier = modifier
            .fadingHorizontalEdges(scrollState)
            .horizontalScroll(scrollState)
            .padding(horizontal = S2Spacing.medium),
        content = content,
    )
}

private val EdgeFadeWidth = 24.dp

/** Fades the start and end edges toward transparent while [scrollState] has more content beyond them. */
private fun Modifier.fadingHorizontalEdges(scrollState: ScrollState): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = EdgeFadeWidth.toPx().coerceAtMost(size.width / 2)
        val fraction = fade / size.width
        if (scrollState.canScrollBackward) {
            drawRect(
                brush = Brush.horizontalGradient(0f to Color.Transparent, fraction to Color.Black, endX = size.width),
                blendMode = BlendMode.DstIn,
            )
        }
        if (scrollState.canScrollForward) {
            drawRect(
                brush = Brush.horizontalGradient(1f - fraction to Color.Black, 1f to Color.Transparent, endX = size.width),
                blendMode = BlendMode.DstIn,
            )
        }
    }

/** A toggleable list filter ("Downloaded", "Favourites"): a `FilterChip` that shows a check while [selected]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun S2FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) {
        if (selected) {
            // The scroll range is unknown until the row's first layout
            withFrameNanos { }
            bringIntoView.bringIntoView()
        }
    }
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = modifier.bringIntoViewRequester(bringIntoView),
        enabled = enabled,
        leadingIcon = if (selected) {
            { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        },
    )
}

/**
 * One of a single-select row of choices (the Library's sections): a `FilterChip` without the
 * check, so the row keeps its width as the selection moves and only the fill marks [selected].
 */
@Composable
fun S2ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = modifier,
    )
}

/** An applied filter that the user removes rather than toggles (a source such as "Jellyfin"): an `InputChip` with a close icon. */
@Composable
fun S2InputChip(
    label: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(label) },
        modifier = modifier,
        enabled = enabled,
        trailingIcon = {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.ds_remove_filter), modifier = Modifier.size(InputChipDefaults.IconSize))
        },
    )
}

/** A tappable prompt that isn't a filter (a trial's days left in a top bar): a `SuggestionChip` that runs [onClick]. */
@Composable
fun S2ActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SuggestionChip(
        onClick = onClick,
        label = { Text(label) },
        modifier = modifier,
    )
}

/**
 * A read-only fact about an item ("FLAC", "96 kHz"): a `SuggestionChip` that can't be tapped. M3
 * chips are all clickable, so it is the disabled chip drawn in the enabled chip's colours, and it
 * reads as its [label] alone rather than as a disabled button.
 */
@Composable
fun S2InfoChip(
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    SuggestionChip(
        onClick = {},
        label = { Text(label) },
        modifier = modifier.clearAndSetSemantics { text = AnnotatedString(label) },
        enabled = false,
        colors = SuggestionChipDefaults.suggestionChipColors(disabledLabelColor = colors.onSurfaceVariant),
        border = SuggestionChipDefaults.suggestionChipBorder(enabled = false, disabledBorderColor = colors.outlineVariant),
    )
}

@Preview
@Composable
private fun ChipsPreview() {
    S2Preview {
        Row(horizontalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
            S2FilterChip("Downloaded", selected = true, onClick = {})
            S2InputChip("Jellyfin", onRemove = {})
            S2InfoChip("FLAC")
        }
    }
}
