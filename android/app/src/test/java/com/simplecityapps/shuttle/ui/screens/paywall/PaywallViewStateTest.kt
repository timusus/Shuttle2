package com.simplecityapps.shuttle.ui.screens.paywall

import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.ui.screens.paywall.PaywallViewState.Button
import com.simplecityapps.shuttle.ui.screens.paywall.PaywallViewState.Copy
import com.simplecityapps.shuttle.ui.screens.paywall.PaywallViewState.Emphasis
import com.simplecityapps.shuttle.ui.screens.paywall.PaywallViewState.Tap
import com.simplecityapps.trial.PaywallOffers
import io.kotest.matchers.shouldBe
import org.junit.Test

class PaywallViewStateTest {
    private val startTrialButton = Button(Copy.Res(R.string.paywall_start_trial), Tap.StartTrial, enabled = true, Emphasis.Filled)

    private fun buy(label: Copy, enabled: Boolean = true, tap: Tap = Tap.Purchase, emphasis: Emphasis) = Button(label, tap, enabled, emphasis)

    @Test
    fun `a free user is offered the trial first with the price on an enabled buy`() {
        val state = paywallViewState(PaywallScenarios.free)

        state.disclosure shouldBe Copy.Res(R.string.paywall_disclosure)
        state.status shouldBe null
        state.explainsTrialEnd shouldBe true
        state.purchaseBar?.buttons shouldBe listOf(startTrialButton, buy(Copy.Res(R.string.paywall_buy_once_price, listOf("$9.99")), emphasis = Emphasis.Tonal))
        state.offer shouldBe Copy.Res(R.string.paywall_price_once, listOf("$9.99"))
        state.showPricesError shouldBe false
        state.showRestore shouldBe true
        state.showRedeemCode shouldBe true
    }

    @Test
    fun `a sale shows the sale price on the buy and the regular price beside the offer`() {
        val state = paywallViewState(PaywallScenarios.sale)

        state.purchaseBar?.buttons shouldBe listOf(
            startTrialButton,
            Button(
                Copy.Res(R.string.paywall_buy_once_price, listOf("$9.99 $7.99")),
                Tap.Purchase,
                enabled = true,
                Emphasis.Tonal,
                struckPrice = "$9.99",
                description = Copy.Res(R.string.paywall_buy_once_sale_description, listOf("$7.99", "$9.99"))
            )
        )
        state.offer shouldBe Copy.Res(R.string.paywall_price_once, listOf("$7.99"))
        state.regularPrice shouldBe "$9.99"
    }

    @Test
    fun `without a sale there is no regular price`() {
        paywallViewState(PaywallScenarios.free).regularPrice shouldBe null
    }

    @Test
    fun `the trial shows the days left and offers Pro`() {
        val state = paywallViewState(PaywallScenarios.trial)

        state.disclosure shouldBe Copy.Res(R.string.paywall_disclosure_no_trial)
        state.status shouldBe Copy.Plural(R.plurals.paywall_status_trial, count = 9)
        state.explainsTrialEnd shouldBe true
        state.purchaseBar?.buttons shouldBe listOf(buy(Copy.Res(R.string.paywall_unlock_price, listOf("$9.99")), emphasis = Emphasis.Filled))
    }

    @Test
    fun `after the trial the only action buys and nothing explains the trial end`() {
        val state = paywallViewState(PaywallScenarios.trialEnded)

        state.disclosure shouldBe Copy.Res(R.string.paywall_disclosure_no_trial)
        state.status shouldBe Copy.Res(R.string.paywall_status_trial_ended)
        state.explainsTrialEnd shouldBe false
        state.purchaseBar?.buttons shouldBe listOf(buy(Copy.Res(R.string.paywall_unlock_price, listOf("$9.99")), emphasis = Emphasis.Filled))
    }

    @Test
    fun `before Play answers it says checking and does not offer the trial`() {
        val state = paywallViewState(PaywallScenarios.checking)

        state.status shouldBe Copy.Res(R.string.paywall_status_checking)
        state.explainsTrialEnd shouldBe false
    }

    @Test
    fun `while the price loads there is a placeholder and buying is disabled`() {
        val state = paywallViewState(PaywallScenarios.loading)

        state.offer shouldBe Copy.Res(R.string.paywall_price_loading)
        state.purchaseBar?.buttons shouldBe listOf(startTrialButton, buy(Copy.Res(R.string.paywall_buy_now), enabled = false, emphasis = Emphasis.Tonal))
        state.showPricesError shouldBe false
    }

    @Test
    fun `unavailable prices show the error and the buy button becomes retry`() {
        val state = paywallViewState(PaywallScenarios.pricesUnavailable)

        state.offer shouldBe Copy.Res(R.string.paywall_price_unavailable)
        state.purchaseBar?.buttons shouldBe listOf(buy(Copy.Res(R.string.paywall_retry), tap = Tap.Retry, emphasis = Emphasis.Filled))
        state.showPricesError shouldBe true
    }

    @Test
    fun `a purchase waiting on payment says so and cannot be repeated`() {
        val state = paywallViewState(PaywallScenarios.pending)

        state.status shouldBe Copy.Res(R.string.paywall_status_purchase_pending)
        state.explainsTrialEnd shouldBe false
        state.purchaseBar?.buttons?.filter { it.tap == Tap.Purchase }?.map { it.enabled }?.distinct() shouldBe listOf(false)
        state.restoreEnabled shouldBe true
    }

    @Test
    fun `restore is disabled while restoring`() {
        paywallViewState(PaywallScenarios.trialEnded.copy(restoring = true)).restoreEnabled shouldBe false
    }

    @Test
    fun `a lifetime Pro user sees their status and nothing to buy redeem restore or manage`() {
        val state = paywallViewState(PaywallScenarios.pro)

        state.disclosure shouldBe null
        state.status shouldBe Copy.Res(R.string.paywall_status_pro)
        state.purchaseBar shouldBe null
        state.offer shouldBe null
        state.showRedeemCode shouldBe false
        state.showRestore shouldBe false
        state.showPricesError shouldBe false
        state.showManageSubscription shouldBe false
    }

    @Test
    fun `a subscriber can buy lifetime and manage their subscription but not restore or redeem`() {
        val state = paywallViewState(PaywallScenarios.subscriber)

        state.status shouldBe Copy.Res(R.string.paywall_status_pro)
        state.purchaseBar?.buttons shouldBe listOf(buy(Copy.Res(R.string.paywall_unlock_price, listOf("$9.99")), emphasis = Emphasis.Filled))
        state.offer shouldBe Copy.Res(R.string.paywall_price_once, listOf("$9.99"))
        state.replacesSubscription shouldBe Copy.Res(R.string.paywall_replaces_subscription)
        state.showManageSubscription shouldBe true
        state.showRestore shouldBe false
        state.showRedeemCode shouldBe false
    }

    @Test
    fun `a legacy subscriber is offered lifetime during a sale and told when prices fail`() {
        val onSale = paywallViewState(PaywallScenarios.legacySubscriber.copy(offers = PaywallScenarios.sale.offers))
        onSale.regularPrice shouldBe "$9.99"
        onSale.purchaseBar?.buttons?.single()?.struckPrice shouldBe "$9.99"
        onSale.showManageSubscription shouldBe true

        val unavailable = paywallViewState(PaywallScenarios.legacySubscriber.copy(offers = PaywallOffers.Unavailable))
        unavailable.showPricesError shouldBe true
        unavailable.purchaseBar?.buttons shouldBe listOf(buy(Copy.Res(R.string.paywall_retry), tap = Tap.Retry, emphasis = Emphasis.Filled))
    }

    @Test
    fun `an earlier purchase is thanked as legacy Pro with nothing to buy or manage`() {
        val state = paywallViewState(PaywallScenarios.legacyPro)

        state.status shouldBe Copy.Res(R.string.paywall_status_pro_legacy)
        state.purchaseBar shouldBe null
        state.offer shouldBe null
        state.replacesSubscription shouldBe null
        state.showManageSubscription shouldBe false
    }

    @Test
    fun `lifetime bought over a subscription hides the purchase bar but keeps manage until it is cancelled`() {
        val state = paywallViewState(PaywallScenarios.pro.copy(ownsSubscription = true))

        state.purchaseBar shouldBe null
        state.offer shouldBe null
        state.replacesSubscription shouldBe null
        state.showManageSubscription shouldBe true
    }
}
