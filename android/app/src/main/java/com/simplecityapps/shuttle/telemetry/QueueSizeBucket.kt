package com.simplecityapps.shuttle.telemetry

/** The `queue_size` Sentry tag for a queue of [size] songs: a bucket, so the exact size never leaves the device. */
fun queueSizeBucket(size: Int): String = when {
    size <= 0 -> "0"
    size < 1_000 -> "1-999"
    size < 5_000 -> "1k-5k"
    size < 15_000 -> "5k-15k"
    else -> "15k+"
}
