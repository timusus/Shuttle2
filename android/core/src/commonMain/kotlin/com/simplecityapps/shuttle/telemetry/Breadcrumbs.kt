package com.simplecityapps.shuttle.telemetry

import kotlin.concurrent.Volatile

/**
 * Where playback code leaves a trail for crash reports ("play", "pause", "skip", "error", "cast", "service") without
 * depending on a crash SDK. Does nothing until a [sink] is installed, which the app does only while crash reporting is
 * allowed, so the consent gate holds.
 */
object Breadcrumbs {
    @Volatile
    var sink: ((category: String, message: String) -> Unit)? = null

    fun record(
        category: String,
        message: String
    ) {
        sink?.invoke(category, message)
    }
}
