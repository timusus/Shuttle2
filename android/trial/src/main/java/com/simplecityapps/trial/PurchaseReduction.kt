package com.simplecityapps.trial

import com.android.billingclient.api.Purchase

/** What Play says the user owns ([owned], null until it first answers) and the Pro purchases still waiting on payment. */
internal data class OwnedState(
    val owned: Set<String>?,
    val pending: Set<String>
) {
    /**
     * The state after Play's purchases listener reports [purchases]. A PENDING purchase grants nothing and is remembered
     * as pending; when the same product later arrives PURCHASED it moves to owned. Play reports a cancelled pending
     * purchase only to the next full query, so an update never removes a pending product that isn't in it.
     */
    fun afterUpdate(purchases: List<Purchase>): OwnedState {
        val purchased = purchases.purchasedProductIds()
        val nowOwned = if (purchased.isEmpty()) owned else owned.orEmpty() + purchased
        return OwnedState(
            owned = nowOwned,
            pending = pending + purchases.pendingProProductIds() - nowOwned.orEmpty()
        )
    }
}
