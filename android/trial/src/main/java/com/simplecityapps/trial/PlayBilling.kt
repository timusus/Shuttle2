package com.simplecityapps.trial

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.GetBillingConfigParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.PurchaseFailureReason
import com.simplecityapps.shuttle.di.AppCoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** [Billing] backed by the Play Billing library. */
class PlayBilling internal constructor(
    @AppCoroutineScope private val coroutineScope: CoroutineScope,
    private val analytics: MonetisationAnalytics,
    createClient: (PurchasesUpdatedListener) -> BillingClient
) : Billing {
    constructor(
        context: Context,
        @AppCoroutineScope coroutineScope: CoroutineScope,
        analytics: MonetisationAnalytics
    ) : this(coroutineScope, analytics, { listener ->
        BillingClient.newBuilder(context)
            .setListener(listener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build()
            )
            .build()
    })

    private var retryDelay = INITIAL_RETRY_DELAY

    /** The connection attempt in flight, if any. Only [connect] starts one, so Play never sees two at once. */
    private var connecting: CompletableDeferred<Boolean>? = null

    private val _ownedProductIds = MutableStateFlow<Set<String>?>(null)

    override val ownedProductIds: StateFlow<Set<String>?> = _ownedProductIds.asStateFlow()

    private val _pendingProductIds = MutableStateFlow<Set<String>>(emptySet())

    override val pendingProductIds: StateFlow<Set<String>> = _pendingProductIds.asStateFlow()

    private val _offers = MutableStateFlow<PaywallOffers>(PaywallOffers.Loading)

    override val offers: StateFlow<PaywallOffers> = _offers.asStateFlow()

    /** The details Play returned for each product on sale, which the purchase flow needs. */
    private var productDetails: Map<String, ProductDetails> = emptyMap()

    private val billingClientStateListener =
        object : BillingClientStateListener {
            override fun onBillingServiceDisconnected() {
                finishConnecting(false)
                retryLater()
            }

            override fun onBillingSetupFinished(billingResult: BillingResult) {
                val connected = billingResult.responseCode == BillingClient.BillingResponseCode.OK
                finishConnecting(connected)
                if (connected) {
                    retryDelay = INITIAL_RETRY_DELAY
                    queryPurchases()
                    coroutineScope.launch { queryProductDetails() }
                    billingClient.getBillingConfigAsync(GetBillingConfigParams.newBuilder().build()) { result, config ->
                        if (result.responseCode == BillingClient.BillingResponseCode.OK) storefront = config?.countryCode
                    }
                } else {
                    Timber.e("onBillingSetupFinished (code: ${billingResult.responseCode}, message: ${billingResult.debugMessage})")
                    _offers.value = PaywallOffers.Unavailable
                    retryLater()
                }
            }
        }

    @Synchronized
    private fun finishConnecting(connected: Boolean) {
        connecting?.complete(connected)
        connecting = null
    }

    private fun retryLater() {
        coroutineScope.launch {
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY)
            connect()
        }
    }

    /** Connects unless already connected or connecting; the result says whether the client is ready. */
    @Synchronized
    private fun connect(): Deferred<Boolean> {
        if (billingClient.isReady) return CompletableDeferred(true)
        connecting?.let { return it }
        return CompletableDeferred<Boolean>().also {
            connecting = it
            billingClient.startConnection(billingClientStateListener)
        }
    }

    private val outcomes = PurchaseOutcomeReporter(analytics)

    /** Play's country code for the account, so revenue can be split by market without GeoIP. */
    @Volatile
    private var storefront: String? = null

    /** The product whose purchase sheet is open, so a cancel or failure can say what was being bought. */
    @Volatile
    private var launchedProductId: String? = null

    private val purchasesUpdatedListener =
        PurchasesUpdatedListener { billingResult, purchases ->
            // An update resolves the flow that was launched, so the next one isn't attributed to this product
            outcomes.onPurchasesUpdated(billingResult.responseCode, purchases.orEmpty(), launchedProductId)
            launchedProductId = null
            when (billingResult.responseCode) {
                BillingClient.BillingResponseCode.OK -> {
                    Timber.v("onPurchasesUpdated: found ${purchases.orEmpty().size} purchases")
                    onPurchasesUpdated(purchases.orEmpty())
                }

                BillingClient.BillingResponseCode.USER_CANCELED -> {
                    Timber.v("onPurchasesUpdated: User canceled the purchase")
                }

                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                    Timber.v("onPurchasesUpdated: The user already owns this item")
                    queryPurchases()
                }

                BillingClient.BillingResponseCode.DEVELOPER_ERROR -> {
                    Timber.e("onPurchasesUpdated: Developer error means that Google Play does not recognize the configuration. If you are just getting started, make sure you have configured the application correctly in the Google Play Console. The SKU product ID must match and the APK you are using must be signed with release keys.")
                }
            }
        }

    private val billingClient = createClient(purchasesUpdatedListener)

    override fun start() {
        connect()
    }

    override fun refreshOffers() {
        _offers.value = PaywallOffers.Loading
        if (billingClient.isReady) {
            coroutineScope.launch { queryProductDetails() }
        } else {
            // Setup loads the offers once it connects, or reports them unavailable.
            start()
        }
    }

    override fun launchPurchaseFlow(
        activity: Activity?,
        offer: PaywallOffer
    ): Boolean {
        val details = productDetails[offer.productId]
        if (activity == null || !billingClient.isReady || details == null) {
            Timber.e("Failed to launch purchase flow: no activity, BillingClient not ready, or no details for ${offer.productId}")
            analytics.purchaseFailed(offer.productId, PurchaseFailureReason.Failed)
            return false
        }

        val productDetailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .apply { offer.offerToken?.let(::setOfferToken) }
            .build()

        val result = billingClient.launchBillingFlow(
            activity,
            BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(listOf(productDetailsParams))
                .build()
        )
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            Timber.e("launchBillingFlow failed (code: ${result.responseCode}, message: ${result.debugMessage})")
            analytics.purchaseFailed(offer.productId, PurchaseFailureReason.Failed)
            return false
        }
        launchedProductId = offer.productId
        analytics.purchaseStarted(offer.productId)
        return true
    }

    private suspend fun queryProductDetails() {
        val productList = ProductIds.offered.map { productId ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(productId)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        }
        val result = billingClient.queryProductDetails(QueryProductDetailsParams.newBuilder().setProductList(productList).build())
        val details = if (result.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            result.productDetailsList.orEmpty()
        } else {
            Timber.e("queryProductDetails: ${result.billingResult.responseCode} ${result.billingResult.debugMessage}")
            emptyList()
        }
        productDetails = details.associateBy { it.productId }
        _offers.value = details.toPaywallOffer()?.let(PaywallOffers::Available) ?: PaywallOffers.Unavailable
    }

    override fun queryPurchases() {
        coroutineScope.launch { queryOwnedProducts() }
    }

    override suspend fun restorePurchases(): RestoreResult {
        val owned = queryOwnedProducts()
        if (owned == null) {
            analytics.restoreFailed()
            return RestoreResult.Failed
        }
        owned.restoredProductId()?.let { analytics.purchaseRestored(it) }
        return restoreResult(owned, _pendingProductIds.value).also { if (it == RestoreResult.NothingToRestore) analytics.restoreFoundNothing() }
    }

    /** Asks Play for every owned product and publishes them. Returns null if Play couldn't answer for every product type. */
    private suspend fun queryOwnedProducts(): Set<String>? {
        // Querying a client that isn't ready can crash the billing service, so wait for a connection first.
        // A setup Play never answers would otherwise hang Restore's spinner for good.
        if (withTimeoutOrNull(CONNECT_WAIT_MS) { connect().await() } != true) return null
        val productTypes = listOf(BillingClient.ProductType.INAPP, BillingClient.ProductType.SUBS)
        val pass = OwnedProductsQuery(productTypes.toSet())
        var outcome: OwnedProductsQuery.Outcome = OwnedProductsQuery.Outcome.Pending
        val pending = mutableSetOf<String>()
        productTypes.forEach { productType ->
            val params = QueryPurchasesParams.newBuilder()
                .setProductType(productType)
                .build()
            val result = billingClient.queryPurchasesAsync(params)
            val purchased = if (result.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                acknowledge(result.purchasesList)
                pending += result.purchasesList.pendingProProductIds()
                result.purchasesList.purchasedProductIds()
            } else {
                Timber.e("queryPurchasesAsync($productType): ${result.billingResult.responseCode} ${result.billingResult.debugMessage}")
                null
            }
            outcome = pass.onResult(productType, purchased)
        }
        return onQueryResult(outcome, pending)
    }

    @Synchronized
    private fun onQueryResult(
        outcome: OwnedProductsQuery.Outcome,
        pending: Set<String>
    ): Set<String>? = when (outcome) {
        is OwnedProductsQuery.Outcome.Complete -> outcome.owned.also {
            _ownedProductIds.value = it
            _pendingProductIds.value = pending
        }

        is OwnedProductsQuery.Outcome.Failed -> {
            Timber.e("queryPurchases: ${outcome.failedTypes} failed; keeping the last owned products (${_ownedProductIds.value})")
            null
        }

        OwnedProductsQuery.Outcome.Pending -> null
    }

    @Synchronized
    private fun onPurchasesUpdated(purchases: List<Purchase>) {
        val purchased = purchases.purchasedProductIds()
        purchased.forEach { productId ->
            val price = productDetails[productId]?.oneTimePurchaseOfferDetails
            analytics.purchaseCompleted(productId, price?.let { it.priceAmountMicros / MICROS_PER_UNIT }, price?.priceCurrencyCode, storefront)
        }
        val next = OwnedState(_ownedProductIds.value, _pendingProductIds.value).afterUpdate(purchases)
        _ownedProductIds.value = next.owned
        _pendingProductIds.value = next.pending
        acknowledge(purchases)
    }

    private fun acknowledge(purchases: List<Purchase>) {
        purchases.needingAcknowledgement().forEach { purchase ->
            val params =
                AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchase.purchaseToken)
                    .build()
            billingClient.acknowledgePurchase(params) { billingResult ->
                Timber.d("acknowledgePurchase: ${billingResult.responseCode} ${billingResult.debugMessage}")
            }
        }
    }

    companion object {
        private const val INITIAL_RETRY_DELAY = 1000L
        private const val MAX_RETRY_DELAY = 60_000L
        private const val CONNECT_WAIT_MS = 20_000L
        private const val MICROS_PER_UNIT = 1_000_000.0
    }
}

/**
 * One pass of owned-product queries, one query per product type. Once every type has answered it yields the owned
 * products, or, if any query failed, a failure: a partial set could drop a product the user owns and revoke Pro.
 */
internal class OwnedProductsQuery(private val productTypes: Set<String>) {
    sealed interface Outcome {
        data object Pending : Outcome

        data class Complete(val owned: Set<String>) : Outcome

        data class Failed(val failedTypes: Set<String>) : Outcome
    }

    private val results = mutableMapOf<String, Set<String>?>()

    /** Records [productType]'s purchased products, or null if its query failed. */
    @Synchronized
    fun onResult(
        productType: String,
        purchased: Set<String>?
    ): Outcome {
        results[productType] = purchased
        if (!results.keys.containsAll(productTypes)) return Outcome.Pending
        val failed = results.filterValues { it == null }.keys
        return if (failed.isEmpty()) Outcome.Complete(results.values.flatMap { it.orEmpty() }.toSet()) else Outcome.Failed(failed)
    }
}

/**
 * Products with a completed purchase. A PENDING purchase (e.g. a cash payment that hasn't been made yet) grants
 * nothing; Play calls the purchases listener again once it completes.
 */
internal fun List<Purchase>.purchasedProductIds(): Set<String> = filter { purchase -> purchase.purchaseState == Purchase.PurchaseState.PURCHASED }
    .flatMap { purchase -> purchase.products }
    .toSet()

/** Pro products whose purchase is waiting on payment. */
internal fun List<Purchase>.pendingProProductIds(): Set<String> = filter { purchase -> purchase.purchaseState == Purchase.PurchaseState.PENDING }
    .flatMap { purchase -> purchase.products }
    .filter { productId -> ProductIds.proSource(productId) != null }
    .toSet()

/**
 * What a restore found in [owned]: Pro, or else a Pro purchase still waiting on payment ([pending]), or nothing.
 */
internal fun restoreResult(
    owned: Set<String>,
    pending: Set<String>
): RestoreResult = when {
    owned.proSource() != null -> RestoreResult.Restored
    pending.isNotEmpty() -> RestoreResult.Pending
    else -> RestoreResult.NothingToRestore
}

/**
 * Completed purchases that haven't been acknowledged yet. Only PURCHASED purchases can be acknowledged;
 * Play refunds any that stay unacknowledged for three days.
 */
internal fun List<Purchase>.needingAcknowledgement(): List<Purchase> = filter { purchase ->
    purchase.purchaseState == Purchase.PurchaseState.PURCHASED && !purchase.isAcknowledged
}
