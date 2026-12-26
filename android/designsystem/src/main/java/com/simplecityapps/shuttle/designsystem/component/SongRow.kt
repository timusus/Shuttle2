package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.R
import com.simplecityapps.shuttle.designsystem.preview.S2Preview
import com.simplecityapps.shuttle.designsystem.theme.S2IconSize
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.fixtures.SampleLibrary

/** Offline state of a remote song, shown ahead of the secondary line. */
enum class SongOfflineState { None, Downloading, Offline }

/**
 * A song in a list. Leading is the [artwork] slot, or the [trackNumber] on an album's track list.
 * [playing] marks the current song; [enabled] false greys out a song whose file is missing. A null [subtitle] drops
 * the secondary line, as an album's track list does for its own artist, unless a playing or offline mark needs it.
 */
@Composable
fun SongRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: (@Composable () -> Unit)? = null,
    trackNumber: Int? = null,
    duration: String? = null,
    playing: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    offlineState: SongOfflineState = SongOfflineState.None,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    tabularDuration: Boolean = false,
) = SongRow(
    AnnotatedString(title),
    subtitle?.let(::AnnotatedString),
    onClick,
    modifier,
    artwork,
    trackNumber,
    duration,
    playing,
    selected,
    enabled,
    offlineState,
    onLongClick,
    onMore,
    tabularDuration,
)

/** A [SongRow] with styled [title] and [subtitle], such as a search query's matches in bold. */
@Composable
fun SongRow(
    title: AnnotatedString,
    subtitle: AnnotatedString?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: (@Composable () -> Unit)? = null,
    trackNumber: Int? = null,
    duration: String? = null,
    playing: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    offlineState: SongOfflineState = SongOfflineState.None,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    tabularDuration: Boolean = false,
) {
    // On a track list the playing mark takes the track number's place, keeping the secondary line for the offline mark
    val nowPlaying = stringResource(R.string.ds_now_playing)
    val playingInLeading = playing && artwork == null && trackNumber != null
    val playingOnLine = playing && !playingInLeading
    MediaRow(
        title = title,
        onClick = onClick,
        modifier = modifier.semantics { if (playing) stateDescription = nowPlaying },
        // The playing and offline marks sit on the secondary line, so it stays for them even without a subtitle
        supporting = subtitle ?: AnnotatedString("").takeIf { playingOnLine || offlineState != SongOfflineState.None },
        meta = duration,
        leading = when {
            artwork != null -> artwork

            trackNumber != null -> {
                { TrackNumber(trackNumber, playing) }
            }

            else -> null
        },
        supportingLeading = if (playingOnLine || offlineState != SongOfflineState.None) {
            {
                if (playingOnLine) SupportingIcon(Icons.Rounded.GraphicEq, stringResource(R.string.ds_now_playing), MaterialTheme.colorScheme.primary)
                when (offlineState) {
                    SongOfflineState.None -> Unit
                    SongOfflineState.Downloading -> SupportingIcon(Icons.Rounded.Downloading, stringResource(R.string.ds_downloading))
                    SongOfflineState.Offline -> SupportingIcon(Icons.Rounded.DownloadDone, stringResource(R.string.ds_available_offline))
                }
            }
        } else {
            null
        },
        selected = selected,
        enabled = enabled,
        onLongClick = onLongClick,
        onMore = onMore,
        tabularMeta = tabularDuration,
        compact = artwork == null && trackNumber != null,
    )
}

@Composable
private fun TrackNumber(trackNumber: Int, playing: Boolean) {
    Box(Modifier.size(ArtworkSize.Small.dp), contentAlignment = Alignment.Center) {
        if (playing) {
            Icon(Icons.Rounded.GraphicEq, stringResource(R.string.ds_now_playing), Modifier.size(S2IconSize.small), tint = MaterialTheme.colorScheme.primary)
        } else {
            Text(
                text = trackNumber.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SupportingIcon(icon: ImageVector, contentDescription: String, tint: Color = LocalContentColor.current) {
    Icon(icon, contentDescription, Modifier.size(S2IconSize.small), tint = tint)
    Spacer(Modifier.width(S2Spacing.xsmall))
}

@Preview
@Composable
private fun SongRowPreview() {
    val song = SampleLibrary.queue(1).single()
    S2Preview {
        SongRow(
            title = song.title,
            subtitle = "${song.artist} · ${song.album}",
            onClick = {},
            artwork = { Artwork(ArtworkPlaceholder.Song, size = ArtworkSize.Small, model = song) },
            duration = song.duration,
            playing = true,
            onMore = {},
        )
    }
}
