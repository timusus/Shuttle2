package com.simplecityapps.trial

import com.android.billingclient.api.Purchase
import com.simplecityapps.shuttle.entitlement.ProSource
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PurchaseReductionTest {
    private fun purchase(
        productId: String,
        state: Int
    ): Purchase = mockk {
        every { products } returns listOf(productId)
        every { purchaseState } returns state
    }

    @Test
    fun `a pending purchase grants nothing and is remembered as pending`() {
        val state = OwnedState(owned = emptySet(), pending = emptySet())
            .afterUpdate(listOf(purchase(ProductIds.PRO_LIFETIME, Purchase.PurchaseState.PENDING)))

        assertEquals(OwnedState(owned = emptySet(), pending = setOf(ProductIds.PRO_LIFETIME)), state)
    }

    @Test
    fun `a pending purchase that completes becomes owned and is no longer pending`() {
        val pending = OwnedState(owned = emptySet(), pending = setOf(ProductIds.PRO_LIFETIME))

        val state = pending.afterUpdate(listOf(purchase(ProductIds.PRO_LIFETIME, Purchase.PurchaseState.PURCHASED)))

        assertEquals(OwnedState(owned = setOf(ProductIds.PRO_LIFETIME), pending = emptySet()), state)
    }

    @Test
    fun `an update before Play has answered leaves owned unknown until a purchase arrives`() {
        val unknown = OwnedState(owned = null, pending = emptySet())

        assertEquals(unknown, unknown.afterUpdate(emptyList()))
        assertEquals(setOf(ProductIds.PRO_LIFETIME), unknown.afterUpdate(listOf(purchase(ProductIds.PRO_LIFETIME, Purchase.PurchaseState.PURCHASED))).owned)
    }

    @Test
    fun `a pending legacy purchase is pending not Pro until it completes, then Pro`() {
        val legacy = ProductIds.LEGACY_LIFETIME
        val pending = OwnedState(owned = emptySet(), pending = emptySet())
            .afterUpdate(listOf(purchase(legacy, Purchase.PurchaseState.PENDING)))

        assertEquals(setOf(legacy), pending.pending)
        assertNull(pending.owned.orEmpty().proSource())

        val purchased = pending.afterUpdate(listOf(purchase(legacy, Purchase.PurchaseState.PURCHASED)))

        assertEquals(ProSource.LegacyLifetime, purchased.owned.orEmpty().proSource())
        assertEquals(emptySet<String>(), purchased.pending)
    }

    @Test
    fun `a stale pending update after the purchase completed doesn't drop Pro or re-add pending`() {
        val legacy = ProductIds.LEGACY_LIFETIME
        val purchased = OwnedState(owned = setOf(legacy), pending = emptySet())

        val state = purchased.afterUpdate(listOf(purchase(legacy, Purchase.PurchaseState.PENDING)))

        assertEquals(setOf(legacy), state.owned)
        assertEquals(emptySet<String>(), state.pending)
    }

    @Test
    fun `an unrelated product grants no Pro and isn't pending`() {
        val state = OwnedState(owned = emptySet(), pending = emptySet())
            .afterUpdate(listOf(purchase("something_else", Purchase.PurchaseState.PURCHASED), purchase("other", Purchase.PurchaseState.PENDING)))

        assertNull(state.owned.orEmpty().proSource())
        assertEquals(emptySet<String>(), state.pending)
    }

    @Test
    fun `an update that doesn't mention a pending purchase keeps it pending`() {
        val pending = OwnedState(owned = emptySet(), pending = setOf(ProductIds.PRO_LIFETIME))

        assertEquals(pending, pending.afterUpdate(emptyList()))
    }
}
