package com.simplecityapps.mediaprovider.server

import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

class SessionCheckTest {
    private val session = AuthenticatedCredentials("token", "user", canDownload = true)

    private val store = ServerCredentialStore(SecurePreferenceManager(InMemoryKeyValueStore()), prefix = "jellyfin").apply {
        address = "http://server"
        authenticatedCredentials = session
    }

    private val timeSource = TestTimeSource()

    private var requests = 0

    private var answer: CompletableDeferred<NetworkResult<Any>> = CompletableDeferred(NetworkResult.Success(Unit))

    private val check = SessionCheck(store, timeSource) { _, _ ->
        requests++
        answer.await()
    }

    private fun answers(status: HttpStatusCode) {
        answer = CompletableDeferred(NetworkResult.Failure(RemoteServiceHttpError(status)))
    }

    @Test
    fun `a dead session is signed out`() = runTest {
        answers(HttpStatusCode.Unauthorized)

        check.check()

        store.authenticatedCredentials.shouldBeNull()
    }

    @Test
    fun `a good session stays signed in`() = runTest {
        check.check()

        requests shouldBe 1
        store.authenticatedCredentials shouldBe session
    }

    @Test
    fun `a 403 leaves the session alone`() = runTest {
        answers(HttpStatusCode.Forbidden)

        check.check()

        requests shouldBe 1
        store.authenticatedCredentials shouldBe session
    }

    @Test
    fun `refusals in a row send one request`() = runTest {
        answer = CompletableDeferred()
        repeat(3) { backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { check.check() } }
        answer.complete(NetworkResult.Success(Unit))
        testScheduler.advanceUntilIdle()
        check.check()

        requests shouldBe 1
    }

    @Test
    fun `a session is asked about again after a while`() = runTest {
        check.check()
        timeSource += 6.minutes

        check.check()

        requests shouldBe 2
    }

    @Test
    fun `a new sign-in is asked about straight away`() = runTest {
        check.check()
        store.authenticatedCredentials = session.copy(accessToken = "token-2")

        check.check()

        requests shouldBe 2
    }

    @Test
    fun `nothing is asked when signed out`() = runTest {
        store.authenticatedCredentials = null

        check.check()

        requests shouldBe 0
    }

    @Test
    fun `a refusal is checked with the server that refused`() = runTest {
        val listener = ServerStreamRefusalListener(mapOf(MediaProviderType.Jellyfin to check), TestScope(UnconfinedTestDispatcher(testScheduler)))

        listener.onStreamRefused(MediaProviderType.Subsonic)
        requests shouldBe 0

        listener.onStreamRefused(MediaProviderType.Jellyfin)
        testScheduler.advanceUntilIdle()
        requests shouldBe 1
    }
}
