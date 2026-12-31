package com.simplecityapps.shuttle.ui.shell.player

import com.simplecityapps.playback.SongLoadFailure
import com.simplecityapps.shuttle.model.MediaProviderType

/** Why the current song can't play, which the player says in place of its seek bar. */
sealed interface LoadFailure {
    /** The song's server couldn't be reached; the message opens Sources. */
    data class ServerUnreachable(val provider: MediaProviderType) : LoadFailure

    /** Android no longer lets the app open the song's folder; the message opens Sources, where it can be granted again. */
    data object FolderAccessLost : LoadFailure

    /** The app may not read the device's music; the message opens Sources. */
    data object MusicAccessLost : LoadFailure

    /** The song's server refused to stream it (401, 403); the message opens Sources, to sign in again. */
    data class Refused(val provider: MediaProviderType) : LoadFailure

    /** The song's file on this device isn't there; the message rescans the library. */
    data object FileMissing : LoadFailure

    /** [FileMissing] while this device is being scanned. */
    data object Rescanning : LoadFailure

    data object CantPlay : LoadFailure
}

internal fun SongLoadFailure.toLoadFailure(scanning: Boolean): LoadFailure = when {
    refused -> LoadFailure.Refused(song.mediaProvider)
    serverUnreachable && song.mediaProvider.remote -> LoadFailure.ServerUnreachable(song.mediaProvider)
    folderAccessLost -> LoadFailure.FolderAccessLost
    musicAccessLost -> LoadFailure.MusicAccessLost
    fileMissing -> if (scanning) LoadFailure.Rescanning else LoadFailure.FileMissing
    else -> LoadFailure.CantPlay
}
