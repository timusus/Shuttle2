package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.ServerProbe
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.analytics.SignInMethod
import com.simplecityapps.shuttle.analytics.SignInStage
import com.simplecityapps.shuttle.analytics.connectionKind
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Finds the URL of a [type][invoke] server from what was typed, without sending credentials: every candidate URL is
 * probed at once, and the best one that answers as that type wins. A failure is recorded for analytics.
 */
class FindServerAddress @Inject constructor(
    private val probes: Map<MediaProviderType, ServerProbe>,
    private val analytics: MonetisationAnalytics,
) {
    sealed interface Result {
        data class Found(val address: String) : Result

        /** The most telling [verdict] of any candidate, and the [address] that gave it. Never a match for the type asked for. */
        data class NotFound(val address: String, val verdict: ProbeVerdict) : Result
    }

    /** [prepare] is given every candidate before any is contacted. [typed] must be an address [serverAddress] accepts. */
    suspend operator fun invoke(
        type: MediaProviderType,
        typed: String,
        method: SignInMethod,
        prepare: (List<String>) -> Unit,
    ): Result {
        // An address with parts no candidate may carry is still tried as typed
        val candidates = serverAddressCandidates(type, typed).ifEmpty { listOfNotNull(serverAddress(typed)) }
        val probe = probes.getValue(type)
        val verdicts = contactByScheme(candidates, prepare) { probeUntilFound(probe, type, it) }
        val result = verdicts.firstOrNull { (_, verdict) -> verdict.isA(type) }?.let { Result.Found(it.first) }
            ?: verdicts.map { (address, verdict) -> Result.NotFound(address, verdict) }.maxBy { usefulness(it.verdict) }
        if (result is Result.NotFound) {
            val reason = when (result.verdict) {
                is ProbeVerdict.Found -> SignInFailureReason.WrongServerType
                is ProbeVerdict.TlsFailed -> SignInFailureReason.Tls
                ProbeVerdict.NotAMediaServer -> SignInFailureReason.Other
                ProbeVerdict.NoAnswer -> SignInFailureReason.Unreachable
            }
            analytics.signInFailed(type, method, reason, SignInStage.Discovery, connectionKind(result.address))
        }
        return result
    }

    /** Probes the [addresses] at once, returning verdicts in their order up to the first of [type]'s. */
    private suspend fun probeUntilFound(probe: ServerProbe, type: MediaProviderType, addresses: List<String>): List<Pair<String, ProbeVerdict>> = coroutineScope {
        val pending = addresses.map { address -> address to async { probe.probe(address) } }
        val verdicts = mutableListOf<Pair<String, ProbeVerdict>>()
        for ((address, deferred) in pending) {
            val verdict = deferred.await()
            verdicts += address to verdict
            if (verdict.isA(type)) break
        }
        pending.forEach { it.second.cancel() }
        verdicts
    }

    private fun ProbeVerdict.isA(type: MediaProviderType) = this is ProbeVerdict.Found && this.type == type

    /** A certificate that can be offered for trust tells the user more than one that can't. */
    private fun usefulness(verdict: ProbeVerdict): Int = when (verdict) {
        is ProbeVerdict.Found -> 4
        is ProbeVerdict.TlsFailed -> if (verdict.fingerprint != null) 3 else 2
        ProbeVerdict.NotAMediaServer -> 1
        ProbeVerdict.NoAnswer -> 0
    }
}
