package com.simplecityapps.playback.fakes

import com.simplecityapps.shuttle.di.FatalErrors
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RecordingFatalErrors : FatalErrors {
    val raised = CopyOnWriteArrayList<Throwable>()

    private val first = CountDownLatch(1)

    override fun raise(t: Throwable) {
        raised += t
        first.countDown()
    }

    fun awaitRaised(): Boolean = first.await(5, TimeUnit.SECONDS)
}
