package com.simplecityapps.shuttle.ui.shell.player

import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.ui.actions.LoadLyrics
import com.simplecityapps.shuttle.ui.actions.Lyrics
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart

/** The current song's [lyrics], or why it has none ([missing]); neither is set while a lookup runs or with no song. */
data class LyricsLookup(
    val lyrics: Lyrics? = null,
    val missing: MissingLyrics? = null,
)

/**
 * The lyrics of the current song. Songs don't carry their lyrics, so this is empty until loaded and loading never
 * holds the rest of the player back. The online setting re-runs the lookup, which never blanks shown lyrics, so
 * toggling it doesn't flash them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveLyrics @Inject constructor(
    private val loadLyrics: LoadLyrics,
) {
    /** [onMissing] runs when a lookup for a song finds no lyrics. */
    operator fun invoke(
        songs: Flow<Song?>,
        onMissing: () -> Unit,
    ): Flow<LyricsLookup> = flow {
        var shownId: Any? = Any()
        var shown: Lyrics? = null
        emitAll(
            combine(
                songs.distinctUntilChanged { old, new -> old?.id == new?.id },
                loadLyrics.onlineEnabled.distinctUntilChanged(),
            ) { song, online -> song to online }.flatMapLatest { (song, online) ->
                val blankFirst = song?.id != shownId || shown == null
                shownId = song?.id
                if (song == null) {
                    flowOf(LyricsLookup())
                } else {
                    flow {
                        shown = load(song)
                        if (shown == null) onMissing()
                        val missing = if (online) MissingLyrics.SearchedOnline else MissingLyrics.SearchedSong
                        emit(LyricsLookup(shown, missing.takeIf { shown == null }))
                    }.onStart { if (blankFirst) emit(LyricsLookup()) }
                }
            },
        )
    }.distinctUntilChanged()

    private suspend fun load(song: Song): Lyrics? = try {
        loadLyrics(song)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
