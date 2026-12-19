package com.simplecityapps.trial

import com.android.billingclient.api.Purchase
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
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
    fun `an update that doesn't mention a pending purchase keeps it pending`() {
        val pending = OwnedState(owned = emptySet(), pending = setOf(ProductIds.PRO_LIFETIME))

        assertEquals(pending, pending.afterUpdate(emptyList()))
    }
}
