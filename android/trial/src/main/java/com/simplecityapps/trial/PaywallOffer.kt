package com.simplecityapps.trial

import com.android.billingclient.api.ProductDetails
import java.text.NumberFormat
import java.util.Currency

/**
 * The one thing the paywall sells: the lifetime unlock, at Play's [formattedPrice] for the user's region.
 * [offerToken] selects the Play offer to buy; [regularPrice] is the undiscounted price, set only while [formattedPrice] is a sale price.
 */
data class PaywallOffer(
    val productId: String,
    val formattedPrice: String,
    val offerToken: String? = null,
    val regularPrice: String? = null
)

/** The offer for [this] product details, from the [ProductIds.offered] product only; null if Play didn't return it. */
internal fun List<ProductDetails>.toPaywallOffer(): PaywallOffer? = firstOrNull { it.productId in ProductIds.offered }
    ?.let { details ->
        val offers = details.oneTimePurchaseOfferDetailsList.orEmpty().ifEmpty { listOfNotNull(details.oneTimePurchaseOfferDetails) }
        offers.minByOrNull { it.priceAmountMicros }?.toPaywallOffer(details.productId, offers)
    }

private fun ProductDetails.OneTimePurchaseOfferDetails.toPaywallOffer(
    productId: String,
    offers: List<ProductDetails.OneTimePurchaseOfferDetails>
): PaywallOffer {
    val fullMicros = fullPriceMicros?.takeIf { it > priceAmountMicros }
    // Billing 9.x exposes the full price only as micros; reuse Play's own string when the regular offer is listed.
    val regular = fullMicros?.let { full ->
        offers.firstOrNull { it.priceAmountMicros == full }?.formattedPrice ?: formatMicros(full, priceCurrencyCode)
    }
    return PaywallOffer(productId, formattedPrice, offerToken, regular)
}

private fun formatMicros(
    micros: Long,
    currencyCode: String
): String = NumberFormat.getCurrencyInstance().apply { currency = Currency.getInstance(currencyCode) }.format(micros / 1_000_000.0)
