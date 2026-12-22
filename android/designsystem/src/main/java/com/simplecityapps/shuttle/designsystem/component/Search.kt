package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.R
import com.simplecityapps.shuttle.designsystem.preview.S2Preview
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.designsystem.theme.S2TouchTarget
import com.simplecityapps.shuttle.designsystem.theme.heroTitle
import com.simplecityapps.shuttle.designsystem.theme.rowSubtitle

/**
 * The Search destination's field (reached from the Home and Library top bars): the M3 search bar's input field on its
 * container, with a search icon and a clear button while there is text. [focusRequester] lets the screen focus it on
 * arrival.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S2SearchField(
    textFieldState: TextFieldState,
    onSearch: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val hasText = textFieldState.text.isNotEmpty()
    Surface(
        shape = SearchBarDefaults.inputFieldShape,
        color = SearchBarDefaults.colors().containerColor,
        modifier = modifier,
    ) {
        SearchBarDefaults.InputField(
            state = textFieldState,
            onSearch = onSearch,
            expanded = false,
            onExpandedChange = {},
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            placeholder = { Text(placeholder) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = if (hasText) {
                { S2IconButton(Icons.Rounded.Close, stringResource(R.string.ds_clear_search), { textFieldState.clearText() }) }
            } else {
                null
            },
        )
    }
}

/** A recent search in the search view: tap to search it again, or remove it. */
@Composable
fun SearchRecentRow(query: String, onClick: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        onClick = onClick,
        modifier = modifier,
        leadingContent = { Icon(Icons.Rounded.History, contentDescription = null) },
        trailingContent = { S2IconButton(Icons.Rounded.Close, stringResource(R.string.ds_remove_recent_search), onRemove) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(query)
    }
}

/**
 * The best match of a search, lifted over the rows as a card: its [artwork] at feature size, what [kind] of thing it is,
 * its [title] and [subtitle], and a Play button ([playDescription] names the item for a screen reader). Tapping the card
 * opens it; [onLongClick] and [onMore] (the overflow icon) open its actions.
 */
@Composable
fun SearchTopResult(
    kind: String,
    title: AnnotatedString,
    subtitle: AnnotatedString?,
    playLabel: String,
    playDescription: String,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    artwork: @Composable () -> Unit,
) {
    Surface(
        // Inset 16dp like the field and rows. The ⋮ stays inside the card, so it is not on the rows' trailing keyline.
        modifier = modifier.fillMaxWidth().padding(horizontal = S2Spacing.medium),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(
                    onClick = onClick,
                    role = Role.Button,
                    onLongClickLabel = stringResource(R.string.ds_show_actions),
                    onLongClick = onLongClick,
                )
                .padding(
                    start = S2Spacing.large,
                    top = S2Spacing.medium,
                    end = if (onMore != null) S2Spacing.small else S2Spacing.large,
                    bottom = S2Spacing.medium,
                ),
            horizontalArrangement = Arrangement.spacedBy(S2Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            artwork()
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(S2Spacing.tiny)) {
                Text(kind, style = MaterialTheme.typography.rowSubtitle, color = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.heroTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.rowSubtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                S2Button(
                    text = playLabel,
                    onClick = onPlay,
                    style = S2ButtonStyle.Filled,
                    icon = Icons.Rounded.PlayArrow,
                    modifier = Modifier
                        .padding(top = S2Spacing.small)
                        .heightIn(min = S2TouchTarget.minimum)
                        .semantics { contentDescription = playDescription },
                )
            }
            if (onMore != null) {
                // The button's tooltip box hides a scope modifier from the Row, so align the box
                Box(Modifier.align(Alignment.Top)) {
                    S2IconButton(Icons.Rounded.MoreVert, stringResource(R.string.ds_more_options), onMore)
                }
            }
        }
    }
}

/** What the search view shows when [query] matches nothing. */
@Composable
fun SearchNoResults(query: String, modifier: Modifier = Modifier) {
    EmptyState(
        title = stringResource(R.string.ds_search_no_results, query),
        message = stringResource(R.string.ds_search_no_results_message),
        icon = Icons.Rounded.SearchOff,
        modifier = modifier,
    )
}

@Preview
@Composable
private fun S2SearchFieldPreview() {
    S2Preview {
        S2SearchField(
            textFieldState = rememberTextFieldState(),
            onSearch = {},
            placeholder = "Search your library",
        )
    }
}

@Preview
@Composable
private fun SearchTopResultPreview() {
    S2Preview {
        SearchTopResult(
            kind = "Album",
            title = AnnotatedString("Night Bus"),
            subtitle = AnnotatedString("Nightjar"),
            playLabel = "Play",
            playDescription = "Play Night Bus",
            onClick = {},
            onPlay = {},
            onLongClick = {},
            onMore = {},
            artwork = { Artwork(ArtworkPlaceholder.Album, size = ArtworkSize.Feature) },
        )
    }
}
