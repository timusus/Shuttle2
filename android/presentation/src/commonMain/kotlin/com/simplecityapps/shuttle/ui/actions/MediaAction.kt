package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.model.PlaylistSong
import com.simplecityapps.shuttle.model.Song

/** The kinds of action the shared actions sheet offers; [AvailableMediaActions] lists the ones a selection allows. */
enum class MediaActionType {
    Play,

    /** Opens the copy picker for a merged song, which then sends [MediaAction.PlayFromCopy]. */
    PlayFrom,
    Shuffle,
    PlayNext,

    /** Play next, after the last movement of the work playing now; offered only while the current song is in a work. */
    PlayAfterWork,
    AddToQueue,

    /** Opens the playlist picker, which then sends [MediaAction.AddToPlaylist] or [MediaAction.CreatePlaylist]. */
    AddToPlaylist,

    /** A radio of songs like a single song, album or artist; see [StartRadio]. */
    StartRadio,
    GoToAlbum,
    GoToArtist,
    EditTags,
    SongInfo,
    Share,
    Exclude,
    Delete,
    Download,
    RemoveDownload,
    ;

    /** The action this entry sends when tapped; null for [AddToPlaylist] and [PlayFrom], which need a pick first. */
    fun actionFor(selection: MediaSelection): MediaAction? = when (this) {
        Play -> MediaAction.Play(selection)
        PlayFrom -> null
        Shuffle -> MediaAction.Shuffle(selection)
        PlayNext -> MediaAction.PlayNext(selection)
        PlayAfterWork -> MediaAction.PlayAfterWork(selection)
        AddToQueue -> MediaAction.AddToQueue(selection)
        AddToPlaylist -> null
        StartRadio -> MediaAction.StartRadio(selection)
        GoToAlbum -> MediaAction.GoToAlbum(selection)
        GoToArtist -> MediaAction.GoToArtist(selection)
        EditTags -> MediaAction.EditTags(selection)
        SongInfo -> MediaAction.SongInfo(selection)
        Share -> MediaAction.Share(selection)
        Exclude -> MediaAction.Exclude(selection)
        Delete -> MediaAction.Delete(selection)
        Download -> MediaAction.Download(selection)
        RemoveDownload -> MediaAction.RemoveDownload(selection)
    }
}

/** Something the user asked to do with a [MediaSelection]. [MediaActionHandler] carries it out. */
sealed interface MediaAction {
    val selection: MediaSelection

    /** [context] differs from the selection's only when a detail screen plays its own songs. */
    data class Play(
        override val selection: MediaSelection,
        val position: Int = 0,
        val context: PlayContext = selection.playContext
    ) : MediaAction {
        // Swift sees no default arguments.
        constructor(selection: MediaSelection, position: Int) : this(selection, position, selection.playContext)
    }

    /** Replaces the queue with the selection's songs, shuffled. [context] as for [Play]. */
    data class Shuffle(
        override val selection: MediaSelection,
        val context: PlayContext = selection.playContext
    ) : MediaAction {
        constructor(selection: MediaSelection) : this(selection, selection.playContext)
    }

    /** Replaces the queue with the selection's songs shuffled by work: a work's movements stay together and in order. */
    data class ShuffleWorks(
        override val selection: MediaSelection,
        val context: PlayContext = selection.playContext
    ) : MediaAction {
        constructor(selection: MediaSelection) : this(selection, selection.playContext)
    }

    /** Carries on from [context]'s resume point, or runs [fromStart] when there is none. */
    data class Resume(
        val fromStart: MediaAction,
        val context: PlayContext
    ) : MediaAction {
        override val selection: MediaSelection get() = fromStart.selection
    }

    /** Plays [copy] of the selection's single song now, keeping the queue. */
    data class PlayFromCopy(override val selection: MediaSelection, val copy: Song) : MediaAction

    data class PlayNext(override val selection: MediaSelection) : MediaAction

    data class PlayAfterWork(override val selection: MediaSelection) : MediaAction

    data class AddToQueue(override val selection: MediaSelection) : MediaAction

    /** [ignoreDuplicates] is the snackbar's "Add anyway". */
    data class AddToPlaylist(
        override val selection: MediaSelection,
        val playlist: Playlist,
        val ignoreDuplicates: Boolean = false,
    ) : MediaAction

    /** The picker's "New playlist": creates [name] holding the selection's songs. */
    data class CreatePlaylist(override val selection: MediaSelection, val name: String) : MediaAction

    /** The picker's "Favorites" makes the selection's songs favourites; [favourite] false stops them being ones, with Undo. */
    data class Favourite(override val selection: MediaSelection, val favourite: Boolean = true) : MediaAction

    /** Replaces the queue with a radio seeded from the selection, a single song, album or artist. */
    data class StartRadio(override val selection: MediaSelection) : MediaAction

    data class GoToAlbum(override val selection: MediaSelection) : MediaAction

    data class GoToArtist(override val selection: MediaSelection) : MediaAction

    data class EditTags(override val selection: MediaSelection) : MediaAction

    data class SongInfo(override val selection: MediaSelection) : MediaAction

    data class Share(override val selection: MediaSelection) : MediaAction

    /** Hides the selection's songs straight away; the result's Undo sends [Include]. */
    data class Exclude(override val selection: MediaSelection) : MediaAction

    /** Brings excluded songs back: Exclude's Undo. */
    data class Include(override val selection: MediaSelection) : MediaAction

    /** Takes [entries] out of [playlist]; the result's Undo is a [RestoreToPlaylist]. */
    data class RemoveFromPlaylist(val playlist: Playlist, val entries: List<PlaylistSong>, val before: List<PlaylistSong>) : MediaAction {
        override val selection: MediaSelection get() = MediaSelection.Songs(entries.map { it.song })
    }

    /** Puts [entries] back into [playlist] in the order [before] had. */
    data class RestoreToPlaylist(val playlist: Playlist, val entries: List<PlaylistSong>, val before: List<PlaylistSong>) : MediaAction {
        override val selection: MediaSelection get() = MediaSelection.Songs(entries.map { it.song })
    }

    /** Deletes the song files. Unconfirmed, it asks for a confirmation that sends it again with [confirmed] true. */
    data class Delete(override val selection: MediaSelection, val confirmed: Boolean = false) : MediaAction

    data class Download(override val selection: MediaSelection) : MediaAction

    data class RemoveDownload(override val selection: MediaSelection) : MediaAction
}

/** What the UI should do once a [MediaAction] has run. */
sealed interface MediaActionResult {
    /** Done; nothing to show. */
    data object None : MediaActionResult

    /** Show a snackbar with [message], and [action] as its button if there is one. */
    data class Message(val message: MediaActionMessage, val action: SnackbarAction? = null) : MediaActionResult

    data class Navigate(val target: NavigationTarget) : MediaActionResult

    /** Ask the user to confirm [message]; on yes, send [confirmAction]. */
    data class ConfirmationRequired(val message: MediaActionMessage, val confirmAction: MediaAction) : MediaActionResult

    /** Open the share sheet with `Intent.createChooser(request.toIntent(), null)`. */
    data class Share(val request: ShareRequest) : MediaActionResult
}

/** A snackbar button, and the action it sends. */
data class SnackbarAction(val label: Label, val action: MediaAction) {
    enum class Label { Undo, AddAnyway }
}

/** A screen a [MediaAction] opens. */
sealed interface NavigationTarget {
    data class Album(val album: com.simplecityapps.shuttle.model.Album) : NavigationTarget

    data class AlbumArtist(val albumArtist: com.simplecityapps.shuttle.model.AlbumArtist) : NavigationTarget

    /** The tag editor, for the selection's songs whose provider supports tag editing. */
    data class TagEditor(val songs: List<Song>) : NavigationTarget

    data class SongInfo(val song: Song) : NavigationTarget
}

/** The text of a snackbar or confirmation, as data; [format] turns it into a string. */
sealed interface MediaActionMessage {
    data object NoSongs : MediaActionMessage

    data class PlaybackFailed(val reason: String?) : MediaActionMessage

    data class AddedToQueue(val songCount: Int) : MediaActionMessage

    /** Only the first [songCount] fitted. */
    data class AddedToFullQueue(val songCount: Int) : MediaActionMessage

    data object QueueFull : MediaActionMessage

    data class AddedToPlaylist(val playlistName: String, val songCount: Int) : MediaActionMessage

    /** "2 already in playlist", offered with "Add anyway". */
    data class AlreadyInPlaylist(val playlistName: String, val duplicateCount: Int) : MediaActionMessage

    data class AddToPlaylistFailed(val reason: String?) : MediaActionMessage

    data class PlaylistCreated(val playlistName: String) : MediaActionMessage

    data class AddedToFavourites(val songCount: Int) : MediaActionMessage

    data class RemovedFromFavourites(val songCount: Int) : MediaActionMessage

    data class Excluded(val songCount: Int) : MediaActionMessage
    data class RemovedFromPlaylist(val playlistName: String, val songCount: Int) : MediaActionMessage

    /** The Delete confirmation: [itemName] for a single song, else [songCount]. */
    data class ConfirmDelete(val itemName: String?, val songCount: Int) : MediaActionMessage

    /** The Delete confirmation for albums: [albumName] is the one album's, if it has one. */
    data class ConfirmDeleteAlbums(val albumName: String?, val albumCount: Int, val songCount: Int) : MediaActionMessage

    data class Deleted(val songCount: Int) : MediaActionMessage

    data class DeletedSome(val deletedCount: Int, val failedCount: Int) : MediaActionMessage

    data class DeleteFailed(val songCount: Int) : MediaActionMessage

    data class DownloadQueued(val songCount: Int) : MediaActionMessage

    data class DownloadFailed(val songCount: Int) : MediaActionMessage

    data class DownloadRemoved(val songCount: Int) : MediaActionMessage

    /** Go to album/artist found nothing, e.g. the song's album is excluded. */
    data object NotFound : MediaActionMessage

    /** Saving which copy or source is primary failed. */
    data object SourceChoiceFailed : MediaActionMessage
}
