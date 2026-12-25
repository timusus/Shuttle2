package androidx.media3.session

import android.content.Context
import android.os.Process
import androidx.media3.session.legacy.MediaDescriptionCompat
import androidx.media3.session.legacy.MediaSessionCompat
import androidx.media3.session.legacy.MediaSessionManager

/**
 * A legacy controller of [session], as a Bluetooth stack is. Robolectric carries nothing between a platform controller
 * and its session, so this reads what Media3 published to the platform session and calls what the system would call.
 * In Media3's package to reach both.
 */
class LegacyController(
    private val context: Context,
    session: MediaSession
) {
    private val stub = session.impl.mediaSessionLegacyStub
    private val compatImpl: Any = field(stub.sessionCompat, "impl")

    /** The queue as published, which the controller sees as a list. */
    val queue: List<MediaSessionCompat.QueueItem>
        @Suppress("UNCHECKED_CAST")
        get() = field(compatImpl, "queue") as List<MediaSessionCompat.QueueItem>

    fun skipToQueueItem(id: Long) = send { stub.onSkipToQueueItem(id) }

    fun seekTo(positionMs: Long) = send { stub.onSeekTo(positionMs) }

    fun removeQueueItem(description: MediaDescriptionCompat) = send { stub.onRemoveQueueItem(description) }

    private fun send(command: () -> Unit) {
        val setCaller = compatImpl.javaClass.getMethod("setCurrentControllerInfo", MediaSessionManager.RemoteUserInfo::class.java)
        setCaller.isAccessible = true
        setCaller.invoke(compatImpl, MediaSessionManager.RemoteUserInfo(context.packageName, Process.myPid(), Process.myUid()))
        command()
    }

    private fun field(
        target: Any,
        name: String
    ): Any = generateSequence<Class<*>>(target.javaClass) { it.superclass }
        .firstNotNullOf { type -> type.declaredFields.firstOrNull { it.name == name } }
        .apply { isAccessible = true }
        .get(target)!!
}
