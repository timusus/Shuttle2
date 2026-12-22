package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.shuttle.coroutines.launchCollectingChanges
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.telemetry.SentryCrashReporting
import com.simplecityapps.shuttle.telemetry.queueSizeBucket
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope

/** Keeps Sentry's `queue_size` tag at the bucket of the queue's size, so a crash says how big the queue was. */
class QueueSizeTagInitializer
@Inject
constructor(
    private val queueOperations: QueueOperations,
    private val crashReporting: SentryCrashReporting,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope
) : AppInitializer {
    override fun init(application: Application) {
        val flow = queueOperations.queueStateFlow
        val initial = flow.value
        crashReporting.setQueueSize(queueSizeBucket(initial.items.size))
        appCoroutineScope.launchCollectingChanges(flow, initial) { _, current ->
            crashReporting.setQueueSize(queueSizeBucket(current.items.size))
        }
    }
}
