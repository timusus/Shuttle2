package com.simplecityapps.shuttle.ui.screens.paywall

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.entitlement.ProSource

/** What the paywall shows for a [PaywallUiState]: which blocks appear, which buttons are enabled, which copy and which tap does what. */
data class PaywallViewState(
    /** The one line under the headline: what is free and what Pro costs. Null for a Pro user. */
    val disclosure: Copy?,
    /** Null while the trial is on offer: the disclosure already says so. */
    val status: Copy?,
    val explainsTrialEnd: Boolean,
    /** Null for a Pro user with nothing to buy: anyone but a subscriber, who can still buy lifetime. */
    val purchaseBar: PurchaseBar?,
    /** Null when there is nothing to buy, as for [purchaseBar]. */
    val offer: Copy?,
    /** Tells a subscriber that lifetime replaces the subscription and the subscription then needs cancelling. Null otherwise. */
    val replacesSubscription: Copy?,
    /** The undiscounted price, shown struck through beside [offer] while a sale runs. Null otherwise. */
    val regularPrice: String?,
    val showPricesError: Boolean,
    val showRestore: Boolean,
    val showRedeemCode: Boolean,
    val restoreEnabled: Boolean,
    val showManageSubscription: Boolean
) {
    /** Copy the screen resolves from `strings.xml`, so the choice of string is decided (and tested) here. */
    sealed interface Copy {
        data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : Copy

        data class Plural(@PluralsRes val id: Int, val count: Int) : Copy
    }

    data class PurchaseBar(val buttons: List<Button>)

    data class Button(
        val label: Copy,
        val tap: Tap,
        val enabled: Boolean,
        val emphasis: Emphasis,
        /** Struck through inside [label] (which already contains it); [description] is what a screen reader says instead. */
        val struckPrice: String? = null,
        val description: Copy? = null
    )

    enum class Tap { StartTrial, Purchase, Retry }

    enum class Emphasis { Filled, Tonal }
}

fun paywallViewState(uiState: PaywallUiState): PaywallViewState {
    val status = uiState.status
    val isPro = status is PaywallStatus.Pro
    val isSubscriber = status is PaywallStatus.Pro && (status.source == ProSource.Subscription || status.source == ProSource.LegacySubscription)
    // A subscriber can still buy lifetime; every other Pro user has nothing to buy
    val sellsLifetime = !isPro || isSubscriber
    return PaywallViewState(
        disclosure = when (status) {
            is PaywallStatus.Pro -> null
            PaywallStatus.TrialAvailable -> PaywallViewState.Copy.Res(R.string.paywall_disclosure)
            else -> PaywallViewState.Copy.Res(R.string.paywall_disclosure_no_trial)
        },
        status = when (status) {
            PaywallStatus.Checking -> PaywallViewState.Copy.Res(R.string.paywall_status_checking)
            PaywallStatus.TrialAvailable -> null
            PaywallStatus.TrialEnded -> PaywallViewState.Copy.Res(R.string.paywall_status_trial_ended)
            is PaywallStatus.Trial -> PaywallViewState.Copy.Plural(R.plurals.paywall_status_trial, status.daysLeft)
            is PaywallStatus.PurchasePending -> PaywallViewState.Copy.Res(R.string.paywall_status_purchase_pending)
            is PaywallStatus.Pro -> PaywallViewState.Copy.Res(if (status.isLegacy) R.string.paywall_status_pro_legacy else R.string.paywall_status_pro)
        },
        explainsTrialEnd = uiState.explainsTrialEnd,
        purchaseBar = if (sellsLifetime) purchaseBar(uiState) else null,
        offer = if (!sellsLifetime) {
            null
        } else {
            val price = uiState.offer?.formattedPrice
            when {
                price != null -> PaywallViewState.Copy.Res(R.string.paywall_price_once, listOf(price))
                uiState.offersLoading -> PaywallViewState.Copy.Res(R.string.paywall_price_loading)
                else -> PaywallViewState.Copy.Res(R.string.paywall_price_unavailable)
            }
        },
        replacesSubscription = if (isSubscriber) PaywallViewState.Copy.Res(R.string.paywall_replaces_subscription) else null,
        regularPrice = if (sellsLifetime) uiState.offer?.regularPrice else null,
        showPricesError = sellsLifetime && uiState.offersUnavailable,
        showRestore = !isPro,
        showRedeemCode = !isPro,
        restoreEnabled = !uiState.restoring,
        showManageSubscription = isPro && (isSubscriber || uiState.ownsSubscription)
    )
}

/** The buy button names its price; while prices load it says what it does without one, and when they failed it becomes Retry. */
private fun buyButton(uiState: PaywallUiState, withTrial: Boolean): PaywallViewState.Button {
    val emphasis = if (withTrial) PaywallViewState.Emphasis.Tonal else PaywallViewState.Emphasis.Filled
    val price = uiState.offer?.formattedPrice
    val regular = uiState.offer?.regularPrice
    return when {
        price != null && regular != null -> PaywallViewState.Button(
            PaywallViewState.Copy.Res(if (withTrial) R.string.paywall_buy_once_price else R.string.paywall_unlock_price, listOf("$regular $price")),
            PaywallViewState.Tap.Purchase,
            uiState.canPurchase,
            emphasis,
            struckPrice = regular,
            description = PaywallViewState.Copy.Res(
                if (withTrial) R.string.paywall_buy_once_sale_description else R.string.paywall_unlock_sale_description,
                listOf(price, regular)
            )
        )

        price != null -> PaywallViewState.Button(
            PaywallViewState.Copy.Res(if (withTrial) R.string.paywall_buy_once_price else R.string.paywall_unlock_price, listOf(price)),
            PaywallViewState.Tap.Purchase,
            uiState.canPurchase,
            emphasis
        )

        uiState.offersUnavailable -> PaywallViewState.Button(PaywallViewState.Copy.Res(R.string.paywall_retry), PaywallViewState.Tap.Retry, enabled = true, emphasis)

        else -> PaywallViewState.Button(
            PaywallViewState.Copy.Res(if (withTrial) R.string.paywall_buy_now else R.string.paywall_purchase),
            PaywallViewState.Tap.Purchase,
            uiState.canPurchase,
            emphasis
        )
    }
}

private fun purchaseBar(uiState: PaywallUiState): PaywallViewState.PurchaseBar = when (uiState.primaryAction) {
    PaywallPrimaryAction.StartTrial -> PaywallViewState.PurchaseBar(
        listOf(
            PaywallViewState.Button(
                PaywallViewState.Copy.Res(R.string.paywall_start_trial),
                PaywallViewState.Tap.StartTrial,
                enabled = true,
                PaywallViewState.Emphasis.Filled
            ),
            buyButton(uiState, withTrial = true)
        )
    )

    PaywallPrimaryAction.Purchase -> PaywallViewState.PurchaseBar(listOf(buyButton(uiState, withTrial = false)))
}
