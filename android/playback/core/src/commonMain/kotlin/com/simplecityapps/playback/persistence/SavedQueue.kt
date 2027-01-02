package com.simplecityapps.playback.persistence

import com.simplecityapps.playback.PlaybackPolicy
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.queue.indicesHolding
import com.simplecityapps.playback.queue.queueRun
import com.simplecityapps.shuttle.model.Song

/**
 * The saved queue's format and rules, shared by Android's `QueueStore` (android/playback), which saves from the Media3
 * playlist, and iOS's `IosPlaybackStore` (:shared), which saves from its queue model: the queue in both orders as
 * comma separated song ids, the position in the order the shuffle mode presents, and the song it names. Songs that
 * aren't in the library (files opened from other apps) are left out: there'd be nothing to restore them from.
 */
class SavedQueueWriter(
    private val playbackPreferenceManager: PlaybackPreferenceManager
) {
    /** What [saveNowPlaying] saved last, to leave an unchanged one alone. */
    private var savedNowPlaying: NowPlayingSnapshot? = null

    /**
     * Saves the queue in queue order ([songs]) and shuffled order ([shuffleSongs]), with which items of each were added
     * outside the play context ([marks] and [shuffleMarks], empty for none). What's saved already (the queue a restore
     * just set) is left alone.
     */
    fun saveQueue(
        songs: List<Song>,
        shuffleSongs: List<Song>,
        marks: List<Boolean> = emptyList(),
        shuffleMarks: List<Boolean> = emptyList()
    ) {
        val queueIds = songs.libraryIds()
        if (queueIds != playbackPreferenceManager.queueIds) playbackPreferenceManager.queueIds = queueIds
        val shuffleQueueIds = shuffleSongs.libraryIds()
        if (shuffleQueueIds != playbackPreferenceManager.shuffleQueueIds) playbackPreferenceManager.shuffleQueueIds = shuffleQueueIds
        val queueMarks = songs.libraryMarks(marks)
        if (queueMarks != playbackPreferenceManager.queueMarks) playbackPreferenceManager.queueMarks = queueMarks
        val shuffleQueueMarks = shuffleSongs.libraryMarks(shuffleMarks)
        if (shuffleQueueMarks != playbackPreferenceManager.shuffleQueueMarks) playbackPreferenceManager.shuffleQueueMarks = shuffleQueueMarks
    }

    /**
     * Saves [currentPosition] in [songs] (the queue as the shuffle mode presents it) as a position in the saved queue,
     * and the song it names. Which one that is depends on the songs before it too, once some are left out.
     */
    fun savePosition(
        songs: List<Song>,
        currentPosition: Int?
    ) {
        val savedPosition = savedQueuePosition(songs, currentPosition)
        playbackPreferenceManager.queuePosition = savedPosition?.position
        playbackPreferenceManager.restoreQueuePositionFromStart = savedPosition?.fromStart ?: false
        saveNowPlaying(savedPosition?.let { songs.filter { song -> song.isInLibrary }[it.position] })
    }

    /** Saves [song] as the one the saved position names, unless it's what was saved last. */
    private fun saveNowPlaying(song: Song?) {
        val snapshot = song?.let(NowPlayingSnapshot::of)
        if (snapshot != savedNowPlaying) {
            savedNowPlaying = snapshot
            playbackPreferenceManager.nowPlaying = snapshot
        }
    }

    private fun List<Song>.libraryIds(): String? = filter { song -> song.isInLibrary }.joinToString(",") { song -> song.id.toString() }.ifEmpty { null }

    /** One 0 or 1 for each saved id, or null when none is marked. */
    private fun List<Song>.libraryMarks(marks: List<Boolean>): String? = indices
        .filter { index -> this[index].isInLibrary }
        .joinToString("") { index -> if (marks.getOrNull(index) == true) "1" else "0" }
        .takeIf { '1' in it }
}

/**
 * The saved queue, read back from the library.
 *
 * @param songs the queue in queue order.
 * @param shuffleSongs the saved shuffled order of the same songs, if there is one.
 * @param position the position to restore, in [shuffleSongs] when the saved shuffle mode is on and there is one, else in [songs].
 * @param fromStart true when the song at [position] plays from the beginning rather than the saved playback position.
 * @param marks for each of [songs], whether it was added outside the play context.
 * @param shuffleMarks the same for each of [shuffleSongs], which tells apart two copies of one song.
 */
class SavedQueueSongs(
    val songs: List<Song>,
    val shuffleSongs: List<Song>?,
    val position: Int,
    val fromStart: Boolean,
    val marks: List<Boolean>,
    val shuffleMarks: List<Boolean>?
)

/**
 * Reads the saved queue saved with [shuffleMode] at [queuePosition], looking its songs up with [songsById]. A song
 * gone from the library since the queue was saved is dropped, so the position is found again among the songs that are
 * left, in the list the shuffle mode presents. Null if there's no saved queue, or none of its songs are left.
 *
 * A queue longer than [maxSize] is cut to the run of that many around the position, before its songs are looked up.
 */
suspend fun PlaybackPreferenceManager.readSavedQueue(
    shuffleMode: ShuffleMode,
    queuePosition: Int,
    maxSize: Int = Int.MAX_VALUE,
    songsById: suspend (songIds: List<Long>) -> Map<Long, Song>
): SavedQueueSongs? {
    var songIds = queueIds.toSongIds().orEmpty()
    if (songIds.isEmpty()) return null
    var shuffleSongIds = shuffleQueueIds.toSongIds()

    var marks = queueMarks.toMarks(songIds.size)
    var shuffleMarks = shuffleSongIds?.let { ids -> shuffleQueueMarks.toMarks(ids.size) }
    // Marks that disagree between the two orders were saved with another queue, and would misplace songs in the shuffled one.
    shuffleSongIds?.let { ids ->
        if (markedIds(songIds, marks) != markedIds(ids, shuffleMarks.orEmpty())) {
            marks = List(songIds.size) { false }
            shuffleMarks = List(ids.size) { false }
        }
    }

    val shuffled = shuffleMode == ShuffleMode.On && shuffleSongIds != null
    var position = queuePosition
    val presentedSize = if (shuffled) shuffleSongIds.orEmpty().size else songIds.size
    if (maxOf(songIds.size, shuffleSongIds?.size ?: 0) > maxSize) {
        // A position outside the saved queue stays outside the run, so it still reads as none.
        val run = queueRun(presentedSize, queuePosition, maxSize, before = maxSize / 2)
        val keys = songIds.zip(marks)
        val shuffleKeys = shuffleSongIds?.zip(shuffleMarks.orEmpty())
        val kept = (if (shuffled) checkNotNull(shuffleKeys) else keys).slice(run)
        val indices = if (shuffled) indicesHolding(keys, kept) else run.toList()
        val shuffleIndices = shuffleKeys?.let { if (shuffled) run.toList() else indicesHolding(it, kept) }
        songIds = songIds.slice(indices)
        marks = marks.slice(indices)
        shuffleSongIds = shuffleIndices?.let { checkNotNull(shuffleSongIds).slice(it) }
        shuffleMarks = shuffleIndices?.let { checkNotNull(shuffleMarks).slice(it) }
        position = queuePosition - run.first
    }

    val found = songsById((songIds + shuffleSongIds.orEmpty()).distinct())

    val songs = songIds.mapNotNull { songId -> found[songId] }
    val shuffleSongs = shuffleSongIds?.mapNotNull { songId -> found[songId] }
    val positionIds = if (shuffled) checkNotNull(shuffleSongIds) else songIds
    val restoredPosition = restoredQueuePosition(positionIds, position, found.keys) ?: return null

    return SavedQueueSongs(
        songs = songs,
        shuffleSongs = shuffleSongs,
        position = restoredPosition.position,
        fromStart = restoredPosition.fromStart || restoreQueuePositionFromStart,
        marks = marks.filterIndexed { index, _ -> songIds[index] in found },
        shuffleMarks = shuffleMarks?.filterIndexed { index, _ -> checkNotNull(shuffleSongIds)[index] in found }
    )
}

/** The mark of each of [size] saved ids; none for a value that's missing or doesn't fit them. */
private fun String?.toMarks(size: Int): List<Boolean> = if (this?.length == size) map { it == '1' } else List(size) { false }

private fun markedIds(
    ids: List<Long>,
    marks: List<Boolean>
): List<Long> = ids.filterIndexed { index, _ -> marks.getOrNull(index) == true }.sorted()

/** Where to resume [song] from: the saved position, else where the song itself says to start ([PlaybackPolicy.startOf]). */
fun PlaybackPreferenceManager.resumePosition(song: Song?): Int = playbackPosition ?: song?.let(PlaybackPolicy::startOf) ?: 0

/**
 * A queue position to save or restore.
 *
 * @param fromStart true when the song at [position] isn't the one that was playing, so the saved playback
 * position isn't its position and it starts from the beginning.
 */
data class QueuePosition(
    val position: Int,
    val fromStart: Boolean
)

/**
 * The position to save for [currentPosition] in [songs] (the queue as the shuffle mode presents it), once the
 * songs that aren't in the library are left out of the saved queue. When the current song is itself one of those,
 * it's the library song after it, or failing that the one before. Null when there's no position, or no library
 * song to save.
 */
fun savedQueuePosition(
    songs: List<Song>,
    currentPosition: Int?
): QueuePosition? = currentPosition?.let {
    remainingQueuePosition(songs.map { song -> song.isInLibrary }, currentPosition)
}

/**
 * The position to restore [savedPosition] in [savedIds] to, once the songs missing from [restoredIds] are dropped.
 * When the saved song is itself missing, it's the restored song after it, or failing that the one before. Null
 * when the position is out of range or nothing was restored.
 */
fun restoredQueuePosition(
    savedIds: List<Long>,
    savedPosition: Int,
    restoredIds: Set<Long>
): QueuePosition? = remainingQueuePosition(savedIds.map { songId -> songId in restoredIds }, savedPosition)

/** Where [position] lands once the items [kept] marks false are removed; see [savedQueuePosition]. */
private fun remainingQueuePosition(
    kept: List<Boolean>,
    position: Int
): QueuePosition? {
    if (position !in kept.indices) return null
    val keptCount = kept.count { it }
    if (keptCount == 0) return null
    val keptBefore = kept.take(position).count { it }
    return QueuePosition(position = minOf(keptBefore, keptCount - 1), fromStart = !kept[position])
}

// An entry that isn't an id is skipped rather than failing the whole restore
private fun String?.toSongIds(): List<Long>? = this?.split(',')?.mapNotNull { id -> id.toLongOrNull() }
