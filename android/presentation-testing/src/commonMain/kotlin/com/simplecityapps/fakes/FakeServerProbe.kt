package com.simplecityapps.fakes

import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.ServerProbe
import com.simplecityapps.shuttle.model.MediaProviderType
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** A network of servers: [answers] per address, [otherwise] for the rest (null: a server of [type] is everywhere). */
class FakeServerProbe(
    var type: MediaProviderType,
) : ServerProbe {
    val answers = mutableMapOf<String, ProbeVerdict>()
    var otherwise: ProbeVerdict? = null

    /** How long each address takes to answer. */
    val delays = mutableMapOf<String, Long>()

    /** Runs as each probe reaches the network. */
    var onProbe: (String) -> Unit = {}

    /** Addresses that never answer. */
    val silent = mutableSetOf<String>()

    /** The [silent] addresses whose probe the caller has given up on. */
    val cancelled = mutableListOf<String>()

    override suspend fun probe(address: String): ProbeVerdict {
        onProbe(address)
        if (address in silent) {
            try {
                awaitCancellation()
            } finally {
                cancelled += address
            }
        }
        delays[address]?.let { delay(it) }
        return answers[address] ?: otherwise ?: ProbeVerdict.Found(type, "Server", "1.0")
    }
}
