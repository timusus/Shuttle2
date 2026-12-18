package com.simplecityapps.shuttle.ui.screens.settings.downloads

/** What the downloads screen asks of its host. */
sealed interface DownloadsEvent {
    data object NavigateUp : DownloadsEvent

    data object RemoveAll : DownloadsEvent

    data class RemoveAlbum(val album: DownloadedAlbum) : DownloadsEvent

    data class OpenAlbum(val album: DownloadedAlbum) : DownloadsEvent
}

class DownloadsCallbacks(
    val onNavigateUp: () -> Unit,
    val onRemoveAll: () -> Unit,
    val onRemoveAlbum: (DownloadedAlbum) -> Unit,
    val onOpenAlbum: (DownloadedAlbum) -> Unit
) {
    fun onEvent(event: DownloadsEvent) = when (event) {
        DownloadsEvent.NavigateUp -> onNavigateUp()
        DownloadsEvent.RemoveAll -> onRemoveAll()
        is DownloadsEvent.RemoveAlbum -> onRemoveAlbum(event.album)
        is DownloadsEvent.OpenAlbum -> onOpenAlbum(event.album)
    }
}
