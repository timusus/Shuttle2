package com.simplecityapps.shuttle.ui.screens.settings.downloads

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownloadOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.AlbumRow
import com.simplecityapps.shuttle.designsystem.component.ArtworkPlaceholder
import com.simplecityapps.shuttle.designsystem.component.ArtworkSize
import com.simplecityapps.shuttle.designsystem.component.EmptyState
import com.simplecityapps.shuttle.designsystem.component.LoadingState
import com.simplecityapps.shuttle.designsystem.component.S2Action
import com.simplecityapps.shuttle.designsystem.component.S2Dialog
import com.simplecityapps.shuttle.designsystem.component.S2IconButton
import com.simplecityapps.shuttle.designsystem.component.S2Menu
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.component.SectionHeader
import com.simplecityapps.shuttle.ui.common.ConfirmEvent
import com.simplecityapps.shuttle.ui.common.onConfirmEvent
import com.simplecityapps.shuttle.ui.screens.library.LibraryArtwork
import com.simplecityapps.shuttle.ui.screens.settings.SettingsScaffold

/** The albums downloaded for offline playback and the storage they use; each album's menu removes it, the top bar's removes every download. */
@Composable
fun DownloadsScreen(
    uiState: DownloadsUiState,
    onNavigateUp: () -> Unit,
    onRemoveAll: () -> Unit,
    onRemoveAlbum: (DownloadedAlbum) -> Unit,
    onOpenAlbum: (DownloadedAlbum) -> Unit,
    modifier: Modifier = Modifier
) {
    val viewState = downloadsViewState(uiState)
    val onEvent = DownloadsCallbacks(onNavigateUp, onRemoveAll, onRemoveAlbum, onOpenAlbum)::onEvent
    var confirmRemoveAll by rememberSaveable { mutableStateOf(false) }
    val confirm = { event: ConfirmEvent ->
        val step = onConfirmEvent(confirmRemoveAll, event)
        confirmRemoveAll = step.showing
        if (step.confirmed) onEvent(DownloadsEvent.RemoveAll)
    }
    var albumToRemove by remember { mutableStateOf<DownloadedAlbum?>(null) }
    val context = LocalContext.current

    SettingsScaffold(
        title = stringResource(R.string.downloads_title),
        onNavigateUp = { onEvent(DownloadsEvent.NavigateUp) },
        modifier = modifier,
        contentPadding = PaddingValues(),
        verticalArrangement = Arrangement.Top,
        actions = {
            if (viewState.showRemoveAll) {
                var menuOpen by remember { mutableStateOf(false) }
                S2IconButton(
                    icon = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.downloads_more_options),
                    onClick = { menuOpen = true }
                )
                S2Menu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    groups = listOf(listOf(S2Action(stringResource(R.string.downloads_remove_all), { confirm(ConfirmEvent.Open) }, destructive = true)))
                )
            }
        }
    ) {
        when (val content = viewState.content) {
            DownloadsViewState.Content.Loading -> item(key = "loading") { LoadingState() }

            DownloadsViewState.Content.Empty -> item(key = "empty") {
                EmptyState(title = stringResource(R.string.downloads_empty), icon = Icons.Rounded.FileDownloadOff)
            }

            is DownloadsViewState.Content.Albums -> {
                item(key = "storage", contentType = "header") {
                    SectionHeader(title = stringResource(R.string.downloads_storage_used, Formatter.formatShortFileSize(context, content.storageBytes)))
                }
                items(content.rows, key = { it.album.key }, contentType = { "album" }) { row ->
                    val album = row.album
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        AlbumRow(
                            title = row.title ?: stringResource(com.simplecityapps.core.R.string.unknown),
                            artist = row.artist,
                            onClick = { onEvent(DownloadsEvent.OpenAlbum(album)) },
                            artwork = { LibraryArtwork(album.cover, ArtworkPlaceholder.Album, size = ArtworkSize.Small) },
                            meta = pluralStringResource(R.plurals.downloads_album_meta, album.songCount, album.songCount, Formatter.formatShortFileSize(context, album.bytes)),
                            onMore = { menuOpen = true }
                        )
                        S2Menu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            groups = listOf(listOf(S2Action(stringResource(R.string.media_action_remove_download), { albumToRemove = album }, destructive = true)))
                        )
                    }
                }
            }
        }
    }

    albumToRemove?.let { album ->
        S2Dialog(
            title = stringResource(
                R.string.downloads_remove_album_title,
                album.name ?: stringResource(com.simplecityapps.core.R.string.unknown),
                Formatter.formatShortFileSize(context, album.bytes)
            ),
            onDismissRequest = { albumToRemove = null },
            confirmLabel = stringResource(R.string.downloads_remove_confirm),
            onConfirm = {
                albumToRemove = null
                onEvent(DownloadsEvent.RemoveAlbum(album))
            },
            dismissLabel = stringResource(android.R.string.cancel)
        ) {
            S2Text(stringResource(R.string.downloads_remove_all_message))
        }
    }

    if (confirmRemoveAll) {
        S2Dialog(
            title = stringResource(R.string.downloads_remove_all_title, Formatter.formatShortFileSize(context, uiState.storageBytes)),
            onDismissRequest = { confirm(ConfirmEvent.Dismiss) },
            confirmLabel = stringResource(R.string.downloads_remove_confirm),
            onConfirm = { confirm(ConfirmEvent.Confirm) },
            dismissLabel = stringResource(android.R.string.cancel)
        ) {
            S2Text(stringResource(R.string.downloads_remove_all_message))
        }
    }
}
