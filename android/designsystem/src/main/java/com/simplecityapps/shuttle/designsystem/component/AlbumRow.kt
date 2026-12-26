package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.preview.S2Preview
import com.simplecityapps.shuttle.fixtures.SampleLibrary

/** An album in a list: rounded [artwork], the artist as the secondary line, and [meta] (year, song count). */
@Composable
fun AlbumRow(
    title: String,
    artist: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: (@Composable () -> Unit)? = null,
    meta: String? = null,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    edgeInset: Dp = 0.dp,
    expanded: Boolean? = null,
) = AlbumRow(AnnotatedString(title), AnnotatedString(artist), onClick, modifier, artwork, meta, selected, onLongClick, onMore, edgeInset, expanded)

/** An [AlbumRow] with styled [title] and [artist], such as a search query's matches in bold. */
@Composable
fun AlbumRow(
    title: AnnotatedString,
    artist: AnnotatedString,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: (@Composable () -> Unit)? = null,
    meta: String? = null,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    edgeInset: Dp = 0.dp,
    expanded: Boolean? = null,
) {
    MediaRow(
        title = title,
        onClick = onClick,
        modifier = modifier,
        supporting = artist,
        meta = meta,
        leading = artwork,
        selected = selected,
        onLongClick = onLongClick,
        onMore = onMore,
        edgeInset = edgeInset,
        expanded = expanded,
    )
}

@Preview
@Composable
private fun AlbumRowPreview() {
    val album = SampleLibrary.albums.first()
    S2Preview {
        AlbumRow(
            title = album.title,
            artist = album.artist,
            onClick = {},
            artwork = { Artwork(ArtworkPlaceholder.Album, size = ArtworkSize.Small, model = album) },
            meta = album.year.toString(),
            onMore = {},
        )
    }
}
