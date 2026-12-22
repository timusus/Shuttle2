package com.simplecityapps.shuttle.telemetry

import io.kotest.matchers.shouldBe
import org.junit.Test

class QueueSizeBucketTest {
    @Test
    fun `sizes fall into their bucket at each boundary`() {
        listOf(
            0 to "0",
            1 to "1-999",
            999 to "1-999",
            1_000 to "1k-5k",
            4_999 to "1k-5k",
            5_000 to "5k-15k",
            14_999 to "5k-15k",
            15_000 to "15k+"
        ).forEach { (size, bucket) -> queueSizeBucket(size) shouldBe bucket }
    }
}
