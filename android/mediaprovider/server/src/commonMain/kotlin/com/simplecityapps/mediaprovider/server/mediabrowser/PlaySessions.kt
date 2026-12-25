package com.simplecityapps.mediaprovider.server.mediabrowser

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.uuid.Uuid

/**
 * The `PlaySessionId` of the stream opened last for each play: the play's own id, unless [server] needs a new one for
 * a stream started part-way. Safe to use from any thread.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class PlaySessions(private val server: MediaBrowserServer) {
    // Only plays whose session isn't their own id, oldest first. Outlives the play: its stop report is sent after it ends.
    private val replaced = AtomicReference(emptyMap<String, String>())

    fun open(
        playId: String,
        startPositionMs: Long
    ): String {
        val session = if (startPositionMs > 0 && server.reopensNeedNewSession) Uuid.random().toString() else playId
        replaced.update { sessions ->
            val others = sessions - playId
            when {
                session == playId -> others
                others.size < MAX_PLAYS -> others + (playId to session)
                else -> others - others.keys.first() + (playId to session)
            }
        }
        return session
    }

    fun current(playId: String): String = replaced.load()[playId] ?: playId

    private companion object {
        const val MAX_PLAYS = 64
    }
}
