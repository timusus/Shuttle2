package com.simplecityapps.trial

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PurchasesResponseListener
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayBillingTest {
    private fun result(code: Int) = BillingResult.newBuilder().setResponseCode(code).build()

    /** A Play client whose connection attempts answer with [setupCodes] in order, then OK. */
    private class FakePlay(
        setupCodes: List<Int>,
        okResult: BillingResult,
        private val resultFor: (Int) -> BillingResult
    ) {
        val client = mockk<BillingClient>(relaxed = true)
        var ready = false
        var connectAttempts = 0
        private val codes = setupCodes.toMutableList()

        init {
            every { client.isReady } answers { ready }
            every { client.startConnection(any()) } answers {
                connectAttempts++
                val code = codes.removeFirstOrNull() ?: BillingClient.BillingResponseCode.OK
                ready = code == BillingClient.BillingResponseCode.OK
                firstArg<BillingClientStateListener>().onBillingSetupFinished(resultFor(code))
            }
            every { client.queryPurchasesAsync(any<com.android.billingclient.api.QueryPurchasesParams>(), any()) } answers {
                secondArg<PurchasesResponseListener>().onQueryPurchasesResponse(okResult, emptyList())
            }
        }
    }

    private fun play(vararg setupCodes: Int) = FakePlay(setupCodes.toList(), result(BillingClient.BillingResponseCode.OK), ::result)

    private fun billing(
        play: FakePlay,
        scope: kotlinx.coroutines.CoroutineScope
    ) = PlayBilling(scope, mockk(relaxed = true)) { play.client }

    @Test
    fun `a failed first setup is retried and resolves the owned set`() = runTest {
        val play = play(BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE)
        val billing = billing(play, backgroundScope)

        billing.start()
        runCurrent()
        assertNull(billing.ownedProductIds.value)

        advanceTimeBy(1_001)
        runCurrent()

        assertEquals(2, play.connectAttempts)
        assertEquals(emptySet<String>(), billing.ownedProductIds.value)
    }

    @Test
    fun `restore after a failed setup reconnects and returns a real result`() = runTest {
        val play = play(BillingClient.BillingResponseCode.BILLING_UNAVAILABLE)
        val billing = billing(play, backgroundScope)

        billing.start()
        runCurrent()

        assertEquals(RestoreResult.NothingToRestore, billing.restorePurchases())
    }

    @Test
    fun `restore fails instead of hanging when Play never answers setup`() = runTest {
        val play = play()
        every { play.client.startConnection(any()) } answers { play.connectAttempts++ }
        val billing = billing(play, backgroundScope)

        assertEquals(RestoreResult.Failed, billing.restorePurchases())
    }

    @Test
    fun `refreshing offers while a connection is in flight does not connect again`() = runTest {
        val play = play()
        play.ready = false
        every { play.client.startConnection(any()) } answers { play.connectAttempts++ }
        val billing = billing(play, backgroundScope)

        billing.start()
        billing.refreshOffers()
        billing.refreshOffers()

        assertEquals(1, play.connectAttempts)
    }
}
