package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakePinAuthentication
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.server.ServersNotShared
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInFailureClassifier
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class SignInWithPinTest {
    private val plex = FakePinAuthentication()
    private val analytics = RecordingAnalytics()
    private val signIn = SignInWithPin(
        mapOf(MediaProviderType.Plex to plex),
        MonetisationAnalytics(analytics),
        SignInFailureClassifier { SignInFailureReason.Offline },
    )

    private fun signInFailed(reason: String, stage: String) = RecordingAnalytics.Event("sign_in_failed", mapOf("type" to "plex", "method" to "pin", "reason" to reason, "stage" to stage))

    @Test
    fun `approval lists the account's servers - the user's own first - with the account's token`() = runTest {
        plex.approveAfterChecks = 2
        val shared = FakePinAuthentication.server("shared", "Alpha", owned = false)
        val own = FakePinAuthentication.server("home", "Zulu")
        plex.servers = listOf(shared, own)

        val states = signIn(MediaProviderType.Plex).toList()

        states shouldBe listOf(SignInWithPin.State.AwaitingApproval(plex.pin), SignInWithPin.State.Approved(listOf(own, shared)))
        plex.checkCount shouldBe 3
        plex.serversRequestedWith shouldBe listOf(FakePinAuthentication.ACCOUNT_TOKEN)
        analytics.events shouldBe emptyList()
    }

    @Test
    fun `a PIN nobody approves expires`() = runTest {
        plex.approveAfterChecks = null
        plex.pin = plex.pin.copy(expiresInSeconds = 10)

        val states = signIn(MediaProviderType.Plex).toList()

        states shouldBe listOf(SignInWithPin.State.AwaitingApproval(plex.pin), SignInWithPin.State.Expired)
        analytics.events shouldBe listOf(signInFailed("expired", "authorise_wait"))
    }

    @Test
    fun `a network error the checks recovered from still ends as expired`() = runTest {
        plex.failuresBeforeChecks += IllegalStateException("offline")
        plex.approveAfterChecks = null
        plex.pin = plex.pin.copy(expiresInSeconds = 10)

        val states = signIn(MediaProviderType.Plex).toList()

        states shouldBe listOf(SignInWithPin.State.AwaitingApproval(plex.pin), SignInWithPin.State.Expired)
        analytics.events shouldBe listOf(signInFailed("expired", "authorise_wait"))
    }

    @Test
    fun `a PIN that can't be created fails with its message`() = runTest {
        plex.createFailure = IllegalStateException("Couldn't reach plex.tv.")

        signIn(MediaProviderType.Plex).toList() shouldBe listOf(SignInWithPin.State.Failed("Couldn't reach plex.tv."))
        analytics.events shouldBe listOf(signInFailed("offline", "authorise_start"))
    }

    @Test
    fun `an HTTP error from a check ends the sign-in at once`() = runTest {
        plex.checkFailure = IllegalStateException("plex.tv said no.")
        val httpSignIn = SignInWithPin(mapOf(MediaProviderType.Plex to plex), MonetisationAnalytics(analytics), SignInFailureClassifier { SignInFailureReason.ServerError })

        val states = httpSignIn(MediaProviderType.Plex).toList()

        states shouldBe listOf(SignInWithPin.State.AwaitingApproval(plex.pin), SignInWithPin.State.Failed("plex.tv said no."))
        currentTime shouldBe 2_000
        analytics.events shouldBe listOf(signInFailed("server_error", "authorise_wait"))
    }

    @Test
    fun `network errors from the checks are retried until the PIN is approved`() = runTest {
        plex.failuresBeforeChecks += listOf(IllegalStateException("offline"), IllegalStateException("offline"))
        plex.approveAfterChecks = 0

        val states = signIn(MediaProviderType.Plex).toList()

        states.last() shouldBe SignInWithPin.State.Approved(plex.servers)
        currentTime shouldBe 6_000
        analytics.events shouldBe emptyList()
    }

    @Test
    fun `network errors until the PIN expires end as offline rather than expired`() = runTest {
        plex.checkFailure = IllegalStateException("Couldn't reach plex.tv.")
        plex.pin = plex.pin.copy(expiresInSeconds = 10)

        val states = signIn(MediaProviderType.Plex).toList()

        states shouldBe listOf(SignInWithPin.State.AwaitingApproval(plex.pin), SignInWithPin.State.Failed("Couldn't reach plex.tv."))
        currentTime shouldBe 10_000
        analytics.events shouldBe listOf(signInFailed("offline", "authorise_wait"))
    }

    @Test
    fun `an account with no servers fails`() = runTest {
        plex.servers = emptyList()

        val states = signIn(MediaProviderType.Plex).toList()

        states.last() shouldBe SignInWithPin.State.Failed("There's no Plex Media Server on this account.")
        analytics.events shouldBe listOf(signInFailed("other", "discovery"))
    }

    @Test
    fun `an account whose servers aren't shared with it says so`() = runTest {
        plex.serversFailure = ServersNotShared()

        signIn(MediaProviderType.Plex).toList().last() shouldBe SignInWithPin.State.Failed(
            "Your Plex account can see a server, but it hasn't been shared with you. Ask the server's owner to share it.",
        )
    }

    @Test
    fun `a failure listing the servers is a discovery failure`() = runTest {
        plex.serversFailure = IllegalStateException("Couldn't reach plex.tv.")

        signIn(MediaProviderType.Plex).toList().last() shouldBe SignInWithPin.State.Failed("Couldn't reach plex.tv.")
        analytics.events shouldBe listOf(signInFailed("offline", "discovery"))
    }

    @Test
    fun `backing out stops the polling and records nothing`() = runTest {
        plex.approveAfterChecks = null
        val job = launch { signIn(MediaProviderType.Plex).collect {} }
        advanceTimeBy(6_001)
        runCurrent()
        val checks = plex.checkCount

        job.cancel()
        advanceTimeBy(60_000)

        plex.checkCount shouldBe checks
        analytics.events shouldBe emptyList()
    }
}
