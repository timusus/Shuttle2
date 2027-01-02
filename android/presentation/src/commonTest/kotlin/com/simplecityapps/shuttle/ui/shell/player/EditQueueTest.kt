package com.simplecityapps.shuttle.ui.shell.player

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class EditQueueTest {
    private val queue = FakeQueueOperations()
    private val playback = FakePlaybackOperations()
    private val editQueue = EditQueue(playback, queue)

    @Test
    fun `undoing a removal on a full queue moves nothing`() = runTest {
        queue.queueStateFlow.value = QueueState(items = (1L..3L).map { QueueItem(uid = it, song = createSong(id = it), isCurrent = it == 1L) }, currentItem = null, currentPosition = 0)
        playback.room = 0

        editQueue(QueueEdit.Reinsert(createSong(id = 4), index = 0, addedOutsideContext = false))

        playback.calls shouldBe emptyList()
    }
}
