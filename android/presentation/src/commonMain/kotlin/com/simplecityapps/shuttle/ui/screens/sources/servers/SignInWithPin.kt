package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.AccountServer
import com.simplecityapps.mediaprovider.server.PinAuthentication
import com.simplecityapps.mediaprovider.server.ServersNotShared
import com.simplecityapps.mediaprovider.server.SignInPin
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInFailureClassifier
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.analytics.SignInMethod
import com.simplecityapps.shuttle.analytics.SignInStage
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Signs in to [MediaProviderType]'s account with a PIN: creates it, shows it, polls until the user approves it on the
 * provider's website (or it runs out, or fails), then lists the account's servers, the user's own first, for
 * [ConnectToAccountServer]. Cancelling the collecting coroutine (the user backs out) stops the polling; nothing here
 * outlives the collector. A failure is recorded for analytics; backing out records nothing.
 */
class SignInWithPin @Inject constructor(
    private val authentications: Map<MediaProviderType, PinAuthentication>,
    private val analytics: MonetisationAnalytics,
    private val classifyFailure: SignInFailureClassifier,
) {
    sealed interface State {
        data class AwaitingApproval(val pin: SignInPin) : State

        /** The PIN was approved: [servers] are the account's, to choose from. Never empty. */
        data class Approved(val servers: List<AccountServer>) : State

        data object Expired : State

        /** [message] says what went wrong, for the user. */
        data class Failed(val message: String) : State
    }

    operator fun invoke(type: MediaProviderType): Flow<State> = flow {
        val authentication = authentications.getValue(type)

        val pin = authentication.createPin().getOrElse { error ->
            failed(type, classifyFailure.classify(error), SignInStage.AuthoriseStart)
            emit(State.Failed(error.message.orEmpty()))
            return@flow
        }
        emit(State.AwaitingApproval(pin))

        var lastNetworkError: Throwable? = null
        val accountToken = withTimeoutOrNull(pin.expiresInSeconds * 1_000L) {
            pollUntilApproved(authentication, pin) { lastNetworkError = it }
        }
        when {
            // Still unreachable at expiry: say so rather than that the user was too slow
            accountToken == null && lastNetworkError != null -> {
                val error = lastNetworkError!!
                failed(type, classifyFailure.classify(error), SignInStage.AuthoriseWait)
                emit(State.Failed(error.message.orEmpty()))
            }

            accountToken == null -> {
                failed(type, SignInFailureReason.Expired, SignInStage.AuthoriseWait)
                emit(State.Expired)
            }

            accountToken.isFailure -> {
                val error = accountToken.exceptionOrNull()!!
                failed(type, classifyFailure.classify(error), SignInStage.AuthoriseWait)
                emit(State.Failed(error.message.orEmpty()))
            }

            else -> authentication.servers(accountToken.getOrThrow()).fold(
                onSuccess = { servers ->
                    if (servers.isEmpty()) {
                        failed(type, SignInFailureReason.Other, SignInStage.Discovery)
                        emit(State.Failed(NO_SERVERS_MESSAGE))
                    } else {
                        emit(State.Approved(servers.sortedWith(compareByDescending<AccountServer> { it.owned }.thenBy { it.name.lowercase() })))
                    }
                },
                onFailure = { error ->
                    failed(type, classifyFailure.classify(error), SignInStage.Discovery)
                    emit(State.Failed(if (error is ServersNotShared) NOT_SHARED_MESSAGE else error.message.orEmpty()))
                },
            )
        }
    }

    /**
     * The account's token once [pin] is approved, or the failure that stopped the polling. A network failure doesn't stop
     * it (the app is backgrounded for the browser, where the OS may cut its network); it goes to [onNetworkError] and
     * polling carries on until the PIN expires. A check that gets through passes [onNetworkError] null.
     */
    private suspend fun pollUntilApproved(
        authentication: PinAuthentication,
        pin: SignInPin,
        onNetworkError: (Throwable?) -> Unit
    ): Result<String> {
        while (true) {
            delay(POLL_INTERVAL_MILLIS)
            val token = authentication.checkPin(pin).getOrElse { error ->
                val reason = classifyFailure.classify(error)
                logger.debug { "checkPin failed: ${error::class.simpleName}, reason: $reason" }
                if (reason !in NETWORK_REASONS) return Result.failure(error)
                onNetworkError(error)
                continue
            }
            onNetworkError(null)
            if (token != null) return Result.success(token)
        }
    }

    private fun failed(type: MediaProviderType, reason: SignInFailureReason, stage: SignInStage) = analytics.signInFailed(type, SignInMethod.Pin, reason, stage)

    companion object {
        private val logger = Logger.tagged("SignInWithPin")

        // The classifier's buckets for a request that never got an HTTP answer
        private val NETWORK_REASONS = setOf(
            SignInFailureReason.Offline,
            SignInFailureReason.Unreachable,
            SignInFailureReason.Timeout,
            SignInFailureReason.Tls,
        )
        private const val POLL_INTERVAL_MILLIS = 2_000L
        private const val NO_SERVERS_MESSAGE = "There's no Plex Media Server on this account."
        private const val NOT_SHARED_MESSAGE =
            "Your Plex account can see a server, but it hasn't been shared with you. Ask the server's owner to share it."
    }
}
