package com.simplecityapps.trial

import com.android.billingclient.api.ProductDetails
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaywallOffersTest {
    private fun oneTime(
        productId: String,
        price: String
    ): ProductDetails = mockk {
        every { this@mockk.productId } returns productId
        every { oneTimePurchaseOfferDetails } returns mockk {
            every { formattedPrice } returns price
            every { offerToken } returns null
            every { priceAmountMicros } returns 9_990_000
            every { fullPriceMicros } returns null
        }
        every { oneTimePurchaseOfferDetailsList } returns null
        every { subscriptionOfferDetails } returns null
    }

    private fun offer(
        token: String,
        price: String,
        micros: Long,
        fullMicros: Long? = null
    ): ProductDetails.OneTimePurchaseOfferDetails = mockk {
        every { offerToken } returns token
        every { formattedPrice } returns price
        every { priceAmountMicros } returns micros
        every { fullPriceMicros } returns fullMicros
        every { priceCurrencyCode } returns "USD"
    }

    private fun withOffers(vararg offers: ProductDetails.OneTimePurchaseOfferDetails): ProductDetails = mockk {
        every { productId } returns ProductIds.PRO_LIFETIME
        every { oneTimePurchaseOfferDetails } returns offers.first()
        every { oneTimePurchaseOfferDetailsList } returns offers.toList()
        every { subscriptionOfferDetails } returns null
    }

    @Test
    fun `a single undiscounted offer carries its token and no regular price`() {
        val offer = listOf(withOffers(offer("base", "$9.99", 9_990_000))).toPaywallOffer()

        assertEquals(PaywallOffer(ProductIds.PRO_LIFETIME, "$9.99", "base", null), offer)
    }

    @Test
    fun `a discount is chosen over the regular offer and shows the regular price`() {
        val offer = listOf(
            withOffers(
                offer("base", "$9.99", 9_990_000),
                offer("sale", "$7.99", 7_990_000, fullMicros = 9_990_000)
            )
        ).toPaywallOffer()

        assertEquals(PaywallOffer(ProductIds.PRO_LIFETIME, "$7.99", "sale", "$9.99"), offer)
    }

    @Test
    fun `the cheapest of several offers wins`() {
        val offer = listOf(
            withOffers(
                offer("a", "$8.99", 8_990_000, fullMicros = 9_990_000),
                offer("b", "$6.99", 6_990_000, fullMicros = 9_990_000),
                offer("base", "$9.99", 9_990_000)
            )
        ).toPaywallOffer()

        assertEquals("b", offer?.offerToken)
        assertEquals("$6.99", offer?.formattedPrice)
    }

    @Test
    fun `an empty offer list falls back to the single offer details`() {
        val details = oneTime(ProductIds.PRO_LIFETIME, "$9.99")
        every { details.oneTimePurchaseOfferDetailsList } returns emptyList()

        assertEquals(PaywallOffer(ProductIds.PRO_LIFETIME, "$9.99"), listOf(details).toPaywallOffer())
    }

    private fun subscription(productId: String): ProductDetails = mockk {
        every { this@mockk.productId } returns productId
        every { oneTimePurchaseOfferDetails } returns null
        every { subscriptionOfferDetails } returns emptyList()
    }

    @Test
    fun `offers only the lifetime unlock`() {
        val offer = listOf(
            subscription(ProductIds.PRO_SUBSCRIPTION),
            oneTime(ProductIds.PRO_LIFETIME, "$9.99"),
            oneTime(ProductIds.LEGACY_LIFETIME_LOW, "$4.99")
        ).toPaywallOffer()

        assertEquals(PaywallOffer(ProductIds.PRO_LIFETIME, "$9.99"), offer)
    }

    @Test
    fun `never offers the annual subscription or a legacy product, even when Play returns only those`() {
        val offer = listOf(
            subscription(ProductIds.PRO_SUBSCRIPTION),
            oneTime(ProductIds.LEGACY_LIFETIME, "$3.49"),
            oneTime(ProductIds.LEGACY_LIFETIME_LOW, "$7.99"),
            subscription(ProductIds.LEGACY_SUBSCRIPTION_MONTHLY),
            subscription(ProductIds.LEGACY_SUBSCRIPTION_YEARLY),
            subscription(ProductIds.LEGACY_SUBSCRIPTION_YEARLY_LOW)
        ).toPaywallOffer()

        assertNull(offer)
    }

    @Test
    fun `offers nothing when Play returns no products`() {
        assertNull(emptyList<ProductDetails>().toPaywallOffer())
    }
}
