package com.simplecityapps.trial

import com.android.billingclient.api.Purchase
import com.simplecityapps.shuttle.analytics.Analytics
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.entitlement.CachedPro
import com.simplecityapps.shuttle.entitlement.DebugEntitlementOverride
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.PaywallSource
import com.simplecityapps.shuttle.entitlement.ProFeature
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.entitlement.ServerAccess
import com.simplecityapps.shuttle.entitlement.ServerAccessGate
import com.simplecityapps.shuttle.entitlement.TrialStart
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EntitlementRepositoryTest {
    private class FakeStore(
        override var serverTrialStartedAt: Instant? = null,
        override var cachedPro: CachedPro? = null,
        override var legacySeedSettled: Boolean = false,
        override var entitlementResolvedLogged: Boolean = false,
        override var trialConvertedLogged: Boolean = false,
        override var trialExpiredLogged: Boolean = false,
        override var pendingDisclosure: ProFeature? = null,
        override var trialOfferDismissed: Boolean = false
    ) : EntitlementStore

    private val start = Instant.fromEpochMilliseconds(1_800_000_000_000)
    private val owned = MutableStateFlow<Set<String>?>(emptySet())
    private val store = FakeStore()
    private var legacyPurchasedAt: Instant? = null
    private val analytics = mockk<MonetisationAnalytics>(relaxed = true).also {
        every { it.entitlementResolved(any()) } returns true
    }

    private fun TestScope.repository(isDebug: Boolean = false): EntitlementRepository {
        val clock = object : Clock {
            override fun now(): Instant = start + testScheduler.currentTime.milliseconds
        }
        return EntitlementRepository(owned, store, analytics, clock, backgroundScope, isDebug, { legacyPurchasedAt }).also { runCurrent() }
    }

    private fun purchase(
        productId: String,
        state: Int
    ): Purchase = mockk {
        every { products } returns listOf(productId)
        every { purchaseState } returns state
    }

    @Test
    fun `entitlement_resolved is logged once the store answers, with what it resolved`() = runTest {
        owned.value = null
        repository()
        verify(exactly = 0) { analytics.entitlementResolved(any()) }

        owned.value = listOf(purchase(ProductIds.LEGACY_SUBSCRIPTION_YEARLY_LOW, Purchase.PurchaseState.PURCHASED)).purchasedProductIds()
        runCurrent()

        verify(exactly = 1) { analytics.entitlementResolved(Entitlement.Pro(ProSource.LegacySubscription)) }
        assertTrue(store.entitlementResolvedLogged)
    }

    @Test
    fun `entitlement_resolved stays unlogged while analytics is opted out, and is sent on a later launch`() = runTest {
        every { analytics.entitlementResolved(any()) } returns false
        repository()
        verify(exactly = 1) { analytics.entitlementResolved(any()) }
        assertFalse(store.entitlementResolvedLogged)

        every { analytics.entitlementResolved(any()) } returns true
        repository()
        verify(exactly = 2) { analytics.entitlementResolved(any()) }
        assertTrue(store.entitlementResolvedLogged)
    }

    @Test
    fun `entitlement_resolved offered before analytics is set up is captured once it is, and only then marked logged`() = runTest {
        val isSetUp = MutableStateFlow(false)
        val events = mutableListOf<String>()
        val setUpAnalytics = MonetisationAnalytics(
            object : Analytics {
                override val isCapturing: Boolean get() = isSetUp.value
                override val capturing: StateFlow<Boolean> get() = isSetUp

                override fun capture(
                    event: String,
                    properties: Map<String, Any>
                ) {
                    events += event
                }

                override fun register(
                    name: String,
                    value: Any
                ) = Unit
            }
        )
        val clock = object : Clock {
            override fun now(): Instant = start + testScheduler.currentTime.milliseconds
        }
        EntitlementRepository(owned, store, setUpAnalytics, clock, backgroundScope, isDebug = false, legacyPurchasedAt = { null })
        runCurrent()
        assertTrue(events.isEmpty())
        assertFalse(store.entitlementResolvedLogged)

        isSetUp.value = true
        runCurrent()

        assertEquals(listOf("entitlement_resolved"), events)
        assertTrue(store.entitlementResolvedLogged)
    }

    @Test
    fun `entitlement_resolved is logged once per install, not on a later launch or change`() = runTest {
        val repository = repository()
        verify(exactly = 1) { analytics.entitlementResolved(Entitlement.Free(trialUsed = false)) }

        repository.startTrialIfEligible(PaywallSource.Settings)
        runCurrent()
        verify(exactly = 1) { analytics.entitlementResolved(any()) }

        // A later launch with the same persisted store
        repository()
        verify(exactly = 1) { analytics.entitlementResolved(any()) }
    }

    @Test
    fun `a pending purchase isn't Pro`() = runTest {
        owned.value = listOf(purchase(ProductIds.PRO_LIFETIME, Purchase.PurchaseState.PENDING)).purchasedProductIds()
        assertEquals(Entitlement.Free(trialUsed = false), repository().entitlement.value)
    }

    @Test
    fun `a pending purchase becomes Pro once it completes`() = runTest {
        val repository = repository()
        owned.value = listOf(purchase(ProductIds.LEGACY_SUBSCRIPTION_YEARLY_LOW, Purchase.PurchaseState.PURCHASED)).purchasedProductIds()
        runCurrent()
        assertEquals(Entitlement.Pro(ProSource.LegacySubscription), repository.entitlement.value)
    }

    @Test
    fun `the trial lasts 14 days from when it starts, then expires`() = runTest {
        val repository = repository()

        assertEquals(TrialStart.Started, repository.startTrialIfEligible(PaywallSource.Settings))
        runCurrent()

        assertEquals(Entitlement.Trial(start + 14.days), repository.entitlement.value)
        assertEquals(start, store.serverTrialStartedAt)
        verify(exactly = 1) { analytics.trialStarted(PaywallSource.Settings) }

        advanceTimeBy(14.days - 1.hours)
        runCurrent()
        assertTrue(repository.entitlement.value is Entitlement.Trial)
        verify(exactly = 0) { analytics.trialExpired() }

        advanceTimeBy(1.hours)
        runCurrent()
        assertEquals(Entitlement.Free(trialUsed = true), repository.entitlement.value)
        verify(exactly = 1) { analytics.trialExpired() }
    }

    @Test
    fun `an expired trial is reported once per install, however often the state is seen again`() = runTest {
        store.serverTrialStartedAt = start - 30.days
        repository()
        repository()

        verify(exactly = 1) { analytics.trialExpired() }
    }

    @Test
    fun `buying Pro during the trial reports a conversion, and buying after it ended does not`() = runTest {
        val repository = repository()
        repository.startTrialIfEligible(PaywallSource.Settings)
        runCurrent()

        owned.value = setOf(ProductIds.PRO_LIFETIME)
        runCurrent()

        verify(exactly = 1) { analytics.trialConverted(ProductIds.PRO_LIFETIME) }

        owned.value = emptySet()
        advanceTimeBy(15.days)
        runCurrent()
        owned.value = setOf(ProductIds.PRO_LIFETIME)
        runCurrent()

        verify(exactly = 1) { analytics.trialConverted(any()) }
    }

    @Test
    fun `a refund and a second purchase during the trial report one conversion per install`() = runTest {
        val repository = repository()
        repository.startTrialIfEligible(PaywallSource.Settings)
        runCurrent()

        owned.value = setOf(ProductIds.PRO_LIFETIME)
        runCurrent()
        owned.value = emptySet()
        runCurrent()
        owned.value = setOf(ProductIds.PRO_LIFETIME)
        runCurrent()

        verify(exactly = 1) { analytics.trialConverted(any()) }
    }

    @Test
    fun `the trial is given only once`() = runTest {
        val repository = repository()
        assertEquals(TrialStart.Started, repository.startTrialIfEligible(PaywallSource.Settings))
        advanceTimeBy(20.days)
        runCurrent()

        assertEquals(TrialStart.NotEligible, repository.startTrialIfEligible(PaywallSource.Settings))
        assertEquals(Entitlement.Free(trialUsed = true), repository.entitlement.value)
        verify(exactly = 1) { analytics.trialStarted(PaywallSource.Settings) }
    }

    @Test
    fun `a trial started on an earlier launch carries over`() = runTest {
        store.serverTrialStartedAt = start - 10.days
        assertEquals(Entitlement.Trial(start + 4.days), repository().entitlement.value)
    }

    @Test
    fun `first uses of several Pro features at once start the trial once and disclose one of them`() = runTest {
        val repository = repository()
        val gate = ServerAccessGate(repository.entitlement, { repository.startTrialIfEligible(PaywallSource.Settings) == TrialStart.Started }, disclosureStore = store)
        val go = CompletableDeferred<Unit>()
        val uses = ProFeature.entries.map { feature ->
            async(Dispatchers.Default) {
                go.await()
                gate.use(feature, askForPaywall = false)
            }
        }
        go.complete(Unit)

        assertEquals(ProFeature.entries.map { ServerAccess.Allowed }, uses.awaitAll())
        verify(exactly = 1) { analytics.trialStarted(PaywallSource.Settings) }
        assertEquals(start, store.serverTrialStartedAt)
        assertTrue(store.pendingDisclosure in ProFeature.entries)
        assertEquals(store.pendingDisclosure, gate.pending.value)
    }

    @Test
    fun `a Pro user doesn't use up the trial`() = runTest {
        owned.value = setOf(ProductIds.LEGACY_LIFETIME)
        val repository = repository()

        assertEquals(TrialStart.NotEligible, repository.startTrialIfEligible(PaywallSource.Settings))
        assertNull(store.serverTrialStartedAt)
    }

    @Test
    fun `starting the trial waits for Play so a Pro user isn't given one`() = runTest {
        owned.value = null
        val repository = repository()

        var started: TrialStart? = null
        backgroundScope.launch { started = repository.startTrialIfEligible(PaywallSource.Settings) }
        runCurrent()
        assertNull(started)

        owned.value = setOf(ProductIds.PRO_SUBSCRIPTION)
        runCurrent()

        assertEquals(TrialStart.NotEligible, started)
        assertEquals(Entitlement.Pro(ProSource.Subscription), repository.entitlement.value)
    }

    @Test
    fun `a purchaser on a fresh offline install never uses up the trial`() = runTest {
        owned.value = null
        val repository = repository()
        assertEquals(Entitlement.Unknown, repository.entitlement.value)

        backgroundScope.launch { repository.startTrialIfEligible(PaywallSource.Settings) }
        advanceTimeBy(1.hours)
        runCurrent()

        assertNull(store.serverTrialStartedAt)
        assertEquals(Entitlement.Unknown, repository.entitlement.value)
        verify(exactly = 0) { analytics.trialStarted(PaywallSource.Settings) }

        owned.value = setOf(ProductIds.LEGACY_LIFETIME)
        runCurrent()

        assertNull(store.serverTrialStartedAt)
        assertEquals(Entitlement.Pro(ProSource.LegacyLifetime), repository.entitlement.value)
    }

    @Test
    fun `a trial asked for while Play stays silent gives up as unavailable, and a retry after Play answers starts it`() = runTest {
        owned.value = null
        val repository = repository()

        var result: TrialStart? = null
        backgroundScope.launch { result = repository.startTrialIfEligible(PaywallSource.Settings) }
        advanceTimeBy(9.seconds)
        runCurrent()
        assertNull(result)

        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(TrialStart.Unavailable, result)
        assertNull(store.serverTrialStartedAt)

        owned.value = emptySet()
        runCurrent()

        assertEquals(TrialStart.Started, repository.startTrialIfEligible(PaywallSource.Settings))
        runCurrent()
        assertEquals(Entitlement.Trial(start + 11.seconds + 14.days), repository.entitlement.value)
    }

    @Test
    fun `a trial asked for before Play answers starts once Play says the user has no Pro`() = runTest {
        owned.value = null
        val repository = repository()

        var result: TrialStart? = null
        backgroundScope.launch { result = repository.startTrialIfEligible(PaywallSource.Settings) }
        advanceTimeBy(5.seconds)
        runCurrent()
        assertNull(result)

        owned.value = emptySet()
        runCurrent()

        assertEquals(TrialStart.Started, result)
        assertEquals(start + 5.seconds, store.serverTrialStartedAt)
    }

    @Test
    fun `Pro from Play is cached, and cleared when Play no longer reports it`() = runTest {
        owned.value = setOf(ProductIds.PRO_LIFETIME)
        repository()
        assertEquals(CachedPro(ProSource.Lifetime, start), store.cachedPro)

        owned.value = emptySet()
        runCurrent()
        assertNull(store.cachedPro)
    }

    @Test
    fun `a legacy purchaser Play hasn't answered for is Pro and may stream`() = runTest {
        owned.value = null
        legacyPurchasedAt = start - 400.days
        val repository = repository()

        assertEquals(Entitlement.Pro(ProSource.LegacyLifetime), repository.entitlement.value)
        val gate = ServerAccessGate(repository.entitlement, startTrial = null)
        assertEquals(ServerAccess.Allowed, gate.use(ProFeature.entries.first(), askForPaywall = false))
    }

    @Test
    fun `Play answering not purchased revokes the legacy seed`() = runTest {
        owned.value = null
        legacyPurchasedAt = start - 400.days
        val repository = repository()

        owned.value = emptySet()
        runCurrent()

        assertEquals(Entitlement.Free(trialUsed = false), repository.entitlement.value)
        assertNull(store.cachedPro)
    }

    @Test
    fun `the legacy record is ignored once Play has answered`() = runTest {
        repository()
        legacyPurchasedAt = start - 400.days
        owned.value = null
        val relaunched = repository()

        assertEquals(Entitlement.Unknown, relaunched.entitlement.value)
        assertNull(store.cachedPro)
    }

    @Test
    fun `without a legacy record an unanswered Play stays Unknown`() = runTest {
        owned.value = null
        val repository = repository()

        assertEquals(Entitlement.Unknown, repository.entitlement.value)
    }

    @Test
    fun `a debug override replaces the resolved entitlement`() = runTest {
        val repository = repository(isDebug = true)
        assertEquals(Entitlement.Pro(ProSource.Debug), repository.entitlement.value)

        repository.setDebugOverride(DebugEntitlementOverride.Free)
        runCurrent()
        assertEquals(Entitlement.Free(trialUsed = false), repository.entitlement.value)

        repository.setDebugOverride(DebugEntitlementOverride.Trial)
        runCurrent()
        assertEquals(Entitlement.Trial(start + 14.days), repository.entitlement.value)

        repository.setDebugOverride(DebugEntitlementOverride.Pro)
        runCurrent()
        assertEquals(Entitlement.Pro(ProSource.Debug), repository.entitlement.value)

        repository.setDebugOverride(DebugEntitlementOverride.None)
        runCurrent()
        assertEquals(Entitlement.Pro(ProSource.Debug), repository.entitlement.value)
    }

    @Test
    fun `the store override resolves a debug build from Play as a release build does`() = runTest {
        val repository = repository(isDebug = true)
        owned.value = emptySet()
        repository.setDebugOverride(DebugEntitlementOverride.Store)
        runCurrent()
        assertEquals(Entitlement.Free(trialUsed = false), repository.entitlement.value)

        owned.value = setOf(ProductIds.PRO_LIFETIME)
        runCurrent()
        assertEquals(Entitlement.Pro(ProSource.Lifetime), repository.entitlement.value)
    }

    @Test(expected = IllegalStateException::class)
    fun `a debug override can only be set on a debug build`() = runTest {
        repository(isDebug = false).setDebugOverride(DebugEntitlementOverride.Pro)
    }
}
