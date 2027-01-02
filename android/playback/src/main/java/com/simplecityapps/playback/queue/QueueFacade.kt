package com.simplecityapps.playback.queue

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import com.simplecityapps.mediaprovider.repository.songs.LoadedSongs
import com.simplecityapps.playback.engine.PlayerThread
import com.simplecityapps.playback.engine.S2ShuffleOrder
import com.simplecityapps.playback.engine.SongUriResolver
import com.simplecityapps.playback.settings.PlaybackSettings
import com.simplecityapps.shuttle.di.FatalErrors
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * [QueueOperations] over [player]'s playlist, which is the queue. The playlist holds the whole queue in its unshuffled
 * order, each item keyed to its [QueueEntry]; its [S2ShuffleOrder] is the shuffled order, and its current item is
 * the queue's current item. Nothing is stored here that the player doesn't hold. Calls are forwarded to the pieces
 * that do the work: [QueueStatePublisher] derives the flows from player events, [PlaylistEditor] makes each change on
 * the player, and [QueueBuilder] builds new items off the main thread and applies them in the order they were made.
 *
 * [player] is the local player, and holds the whole queue while casting too; a Cast receiver holds a window of it
 * (see [com.simplecityapps.playback.chromecast.CastQueue]).
 *
 * Callable from any thread, on [PlayerThread]'s rule: the player lives on the main thread, and calls that change the
 * queue run there (a suspend call switches to it, and any other call made off it is posted to it). Reads are safe from
 * any thread, and return the last published state.
 */
class QueueFacade(
    private val player: ExoPlayer,
    private val playbackSettings: PlaybackSettings,
    songUriResolver: SongUriResolver,
    /** Where new queue entries are built: off the main thread, as a long queue takes a while. */
    buildContext: CoroutineContext,
    private val mainImmediateDispatcher: CoroutineDispatcher,
    fatalErrors: FatalErrors,
    /** The player the app plays through: [player] itself, or a Cast player around it. */
    activePlayer: Player = player,
    /** Called on the main thread after song data was replaced, which fires no player event when the items stay equal. */
    private val onSongsChanged: () -> Unit = {},
    /** The most songs the queue holds. */
    internal val maxSize: Int = MAX_QUEUE_SIZE
) : QueueOperations {
    private val playerThread = PlayerThread(player, fatalErrors)

    private val publisher = QueueStatePublisher(player, songUriResolver).also(player::addListener)

    private val editor = PlaylistEditor(player, activePlayer, playbackSettings, songUriResolver, publisher)

    private val builder = QueueBuilder(buildContext, mainImmediateDispatcher)

    override val shuffleModeFlow: StateFlow<ShuffleMode> = publisher.shuffleModeFlow

    override val repeatModeFlow: StateFlow<RepeatMode> = publisher.repeatModeFlow

    override val queueStateFlow: StateFlow<QueueState> = publisher.queueStateFlow

    /** Set on the main thread, with the queue it goes with; read from any thread. Published as [QueueState.playContext]. */
    override var playContext: PlayContext
        get() = publisher.playContext
        private set(value) {
            publisher.playContext = value
        }

    override var hasRestoredQueue: Boolean
        get() = publisher.isRestored
        set(value) {
            publisher.isRestored = value
            playerThread.run(publisher::publish)
        }

    override suspend fun setQueue(
        songs: List<Song>,
        shuffleSongs: List<Song>?,
        position: Int,
        context: PlayContext
    ): Boolean = builder.buildThenApply({
        val mode = NewQueueOrder.shuffleModeAfter(
            requested = null,
            current = shuffleModeFlow.value,
            hasSavedShuffle = shuffleSongs != null,
            retainShuffle = playbackSettings.retainShuffleOnNewQueue.value
        )
        val trimmed = trimQueue(songs, shuffleSongs, position, shuffled = mode == ShuffleMode.On, max = maxSize)
        // A cut queue's position only names the chosen song in the mode it was cut for, so that mode is set with it.
        val cutFor = mode.takeIf { trimmed.songs.size < songs.size }
        PreparedQueue.build(trimmed.songs, trimmed.shuffleSongs, trimmed.position) to cutFor
    }) { (queue, mode) ->
        playerThread.guarded {
            playContext = context
            editor.setQueue(queue, mode)
        }
    }

    /** Builds a queue for [setQueueIfContentVersion], off the main thread: a long queue takes a while to build. */
    internal suspend fun buildQueue(
        songs: List<Song>,
        shuffleSongs: List<Song>?,
        position: Int,
        marks: List<Boolean> = emptyList(),
        shuffleMarks: List<Boolean>? = null
    ): PreparedQueue = builder.build(songs, shuffleSongs, position, marks, shuffleMarks)

    /**
     * Sets [queue] as [setQueue] does, only if the queue's [QueueState.contentVersion] is still [contentVersion], and
     * sets the shuffle mode to [shuffleMode] with it: the mode says which order [NewQueueOrder.position] is in, so it's
     * the caller's, not whatever the player's mode happens to be. Main thread only, so the check and the set are one
     * step, which no other change can come between, and a caller can do more in that same step. The queue's
     * [playContext] becomes [context].
     *
     * @return the content version the queue is left at, or null if it had changed and was left alone.
     */
    internal fun setQueueIfContentVersion(
        contentVersion: Long,
        queue: PreparedQueue,
        shuffleMode: ShuffleMode,
        context: PlayContext = PlayContext.None
    ): Long? {
        check(playerThread.isCurrent) { "setQueueIfContentVersion is main thread only" }
        if (queueStateFlow.value.contentVersion != contentVersion) return null
        playerThread.guarded {
            playContext = context
            editor.setQueue(queue, shuffleMode)
        }
        return queueStateFlow.value.contentVersion
    }

    override fun getQueue(): List<QueueItem> = queueStateFlow.value.items

    override fun getQueue(shuffleMode: ShuffleMode): List<QueueItem> = publisher.lists.get(shuffleMode)

    override fun getCurrentItem(): QueueItem? = queueStateFlow.value.currentItem

    override fun getCurrentPosition(): Int? = queueStateFlow.value.currentPosition

    override fun getSize(): Int = publisher.lists.base.size

    override fun setCurrentItem(currentItem: QueueItem) {
        playerThread.run { editor.setCurrent(currentItem.uid) }
    }

    /**
     * The item after the current one, as the player would play it. [ignoreRepeat] treats the repeat mode as
     * [RepeatMode.All]. From the last published queue, as [skipToNext] finds it on the player's timeline.
     */
    override fun getNext(ignoreRepeat: Boolean): QueueItem? = queueStateFlow.value.next(if (ignoreRepeat) RepeatMode.All else repeatModeFlow.value)

    /** The item before the current one, from the last published queue, as [skipToPrevious] finds it on the player's timeline. */
    override fun getPrevious(): QueueItem? = queueStateFlow.value.previous()

    /**
     * The playlist index of the item after the current one, from the player's timeline under its repeat mode
     * ([Player.REPEAT_MODE_ALL] if [ignoreRepeat]) and shuffle order; null if there's none. On the player's thread.
     */
    private fun nextIndex(ignoreRepeat: Boolean): Int? = adjacentIndex { timeline, index ->
        timeline.getNextWindowIndex(index, if (ignoreRepeat) Player.REPEAT_MODE_ALL else player.repeatMode, player.shuffleModeEnabled)
    }

    /**
     * The playlist index of the item before the current one, from the player's timeline in its shuffle order; null at
     * the first. It doesn't wrap round, whatever the repeat mode. On the player's thread.
     */
    private fun previousIndex(): Int? = adjacentIndex { timeline, index ->
        timeline.getPreviousWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
    }

    private fun adjacentIndex(step: (timeline: Timeline, index: Int) -> Int): Int? {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return null
        return step(timeline, player.currentMediaItemIndex).takeIf { it != C.INDEX_UNSET }
    }

    /** Off the player's thread, posted to it, returning whether the last published queue has a next item. */
    override fun skipToNext(ignoreRepeat: Boolean): Boolean {
        if (!playerThread.isCurrent) {
            playerThread.run { skipToNext(ignoreRepeat) }
            return getNext(ignoreRepeat) != null
        }
        Timber.v("skipToNext()")
        val next = nextIndex(ignoreRepeat)
        if (next == null) {
            Timber.v("No next track to skip to")
            return false
        }
        editor.seekTo(next)
        return true
    }

    override fun skipToPrevious() = playerThread.run {
        Timber.v("skipToPrevious()")
        previousIndex()?.let(editor::seekTo) ?: Timber.v("No previous track to skip to")
    }

    override fun skipTo(position: Int) {
        getQueue().getOrNull(position)?.let(::setCurrentItem) ?: Timber.e("Couldn't skip to position $position, no associated queue item found")
    }

    override suspend fun addToQueue(songs: List<Song>, addedOutsideContext: Boolean): QueueAddition = addFitting(songs, addedOutsideContext, room = { maxSize - player.mediaItemCount }, add = editor::add)

    // Playing next drops other songs to fit, so only the current item takes room.
    override suspend fun addToNext(songs: List<Song>): QueueAddition = addFitting(
        songs,
        addedOutsideContext = true,
        room = { if (player.mediaItemCount == 0) maxSize else maxSize - 1 },
        add = { added, new -> editor.addNext(added, new, maxSize) }
    )

    /** Builds entries off the main thread, then has [add] take as many of the first [songs] as there's [room] for. */
    private suspend fun addFitting(
        songs: List<Song>,
        addedOutsideContext: Boolean,
        room: () -> Int,
        add: (List<Song>, NewItems) -> Boolean
    ): QueueAddition = builder.buildThenApply({ NewItems.of(songs.take(maxSize), addedOutsideContext) }) { new ->
        playerThread.guarded {
            // The room is read as the items are added: the queue can change during the build.
            val count = room().coerceIn(0, new.items.size)
            if (count == 0) QueueAddition(0) else QueueAddition(count, add(songs.take(count), new.take(count)))
        }
    }

    override fun updateSongs(songs: List<Song>) {
        val songsById = songs.associateBy { it.id }
        if (songsById.isEmpty()) return
        playerThread.run {
            editor.updateSongs(songsById)
            onSongsChanged()
        }
    }

    /** Has the queue hold [library]'s instances of the songs it holds equal copies of, so it holds no second copy of them. */
    fun shareSongs(library: LoadedSongs) = playerThread.run { editor.shareSongs(library) }

    /** Plays [song] in place of the entry [uid]'s, keeping its uid and place: another copy of the same song. Main thread only. */
    internal fun replaceSong(
        uid: Long,
        song: Song
    ) = playerThread.guarded {
        editor.replaceSong(uid, song)
        onSongsChanged()
    }

    override fun move(
        from: Int,
        to: Int
    ) {
        playerThread.run { editor.move(from, to) }
    }

    override fun remove(items: List<QueueItem>) {
        val uids = items.map { it.uid }.toSet()
        playerThread.run { editor.remove(uids) }
    }

    override fun remove(song: Song) {
        remove(getQueue().filter { it.song.id == song.id })
    }

    override fun clear() {
        Timber.v("clear()")
        playerThread.run {
            playContext = PlayContext.None
            editor.clear()
        }
    }

    override fun getShuffleMode(): ShuffleMode = shuffleModeFlow.value

    override suspend fun setShuffleMode(
        shuffleMode: ShuffleMode,
        reshuffle: Boolean
    ) = withContext(mainImmediateDispatcher) { playerThread.guarded { editor.setShuffleMode(shuffleMode, reshuffle) } }

    override suspend fun toggleShuffleMode() = when (getShuffleMode()) {
        ShuffleMode.Off -> setShuffleMode(ShuffleMode.On, reshuffle = true)
        ShuffleMode.On -> setShuffleMode(ShuffleMode.Off, reshuffle = false)
    }

    override fun getRepeatMode(): RepeatMode = repeatModeFlow.value

    override fun setRepeatMode(repeatMode: RepeatMode) {
        playerThread.run { editor.setRepeatMode(repeatMode) }
    }

    override fun toggleRepeatMode() {
        when (getRepeatMode()) {
            RepeatMode.Off -> setRepeatMode(RepeatMode.All)
            RepeatMode.All -> setRepeatMode(RepeatMode.One)
            RepeatMode.One -> setRepeatMode(RepeatMode.Off)
        }
    }
}
