package com.simplecityapps.shuttle.ui.screens.paywall

import com.simplecityapps.fakes.FakeBilling
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.trial.PaywallOffer
import com.simplecityapps.trial.PaywallOffers

/** Paywall UI states the characterisation and screenshot tests render. */
object PaywallScenarios {
    val free = PaywallUiState(status = PaywallStatus.TrialAvailable, offers = PaywallOffers.Available(FakeBilling.LIFETIME))

    val sale = free.copy(offers = PaywallOffers.Available(PaywallOffer("s2_pro_lifetime", "$7.99", "token", regularPrice = "$9.99")))

    val checking = free.copy(status = PaywallStatus.Checking, offers = PaywallOffers.Loading)

    val trialEnded = free.copy(status = PaywallStatus.TrialEnded)

    val trial = free.copy(status = PaywallStatus.Trial(daysLeft = 9))

    val pro = PaywallUiState(status = PaywallStatus.Pro(ProSource.Lifetime), offers = PaywallOffers.Available(FakeBilling.LIFETIME))

    val subscriber = pro.copy(status = PaywallStatus.Pro(ProSource.Subscription))

    val legacySubscriber = pro.copy(status = PaywallStatus.Pro(ProSource.LegacySubscription))

    val legacyPro = pro.copy(status = PaywallStatus.Pro(ProSource.LegacyLifetime))

    val pending = free.copy(status = PaywallStatus.PurchasePending())

    val loading = free.copy(offers = PaywallOffers.Loading)

    val pricesUnavailable = trialEnded.copy(offers = PaywallOffers.Unavailable)
}
