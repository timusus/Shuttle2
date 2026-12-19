package com.simplecityapps.shuttle.ui.screens.paywall

import androidx.compose.ui.test.junit4.createComposeRule
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Render tests for [PaywallScreen]: the resolved copy, rendered enabled state and each control reaching its event.
 * The decisions behind them are covered by `PaywallViewStateTest`, and where each event goes by `PaywallEventsTest`.
 */
@RunWith(RobolectricTestRunner::class)
class PaywallScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val robot = PaywallRobot(composeTestRule)

    @Test
    fun `a free user sees the trial offer, the benefits and the lifetime price`() {
        robot.setContent(PaywallScenarios.free)

        robot.assertDisplayed(DISCLOSURE_WITH_TRIAL)
        robot.assertDisplayed(TRIAL_TERMS)
        robot.assertDisplayed("What you get")
        robot.assertDisplayed("Download songs from your server to play offline")
        robot.assertDisplayed("Your whole library in Android Auto")
        robot.assertDisplayed("Jellyfin, Emby, Plex and Navidrome in one app")
        robot.assertDisplayed("Edit the tags of many songs at once")
        robot.assertDisplayed("ReplayGain volume levelling by track or album")
        robot.assertDisplayed("$9.99 once")
        robot.assertNotShown("Yearly")
        robot.assertNotShown("$3.99 / year")
    }

    @Test
    fun `a free user's main button starts the trial, and buying is the second button`() {
        robot.setContent(PaywallScenarios.free)

        robot.assertNotShown("Get Shuttle Music Pro")
        robot.tapText("Start 14-day free trial")
        robot.tapText("Buy once for $9.99")

        robot.trialStarts shouldBe 1
        robot.purchases shouldBe 1
    }

    @Test
    fun `the trial shows the days left, what stops after it, and offers Pro`() {
        robot.setContent(PaywallScenarios.trial)

        robot.assertDisplayed("9 days left in your free trial")
        robot.assertDisplayed(TRIAL_TERMS)
        robot.assertDisplayed(DISCLOSURE_NO_TRIAL)
        robot.assertEnabled("Unlock for $9.99")
        robot.assertNotShown("Start 14-day free trial")
        robot.assertNotShown("Buy once for $9.99")
    }

    @Test
    fun `the privacy policy is linked from the footer`() {
        robot.setContent(PaywallScenarios.pro)

        robot.tapText("Privacy policy")

        robot.privacyPolicyTaps shouldBe 1
    }

    @Test
    fun `before Play answers, the paywall says it is checking rather than offering the trial`() {
        robot.setContent(PaywallScenarios.checking)

        robot.assertDisplayed("Checking your purchases with Google Play…")
        robot.assertNotShown(TRIAL_TERMS)
    }

    @Test
    fun `after the trial the only button buys, and there is no second trial`() {
        robot.setContent(PaywallScenarios.trialEnded)

        robot.assertNotShown("Start 14-day free trial")
        robot.assertNotShown(DISCLOSURE_WITH_TRIAL)
        robot.assertDisplayed(DISCLOSURE_NO_TRIAL)
        robot.tapText("Unlock for $9.99")

        robot.purchases shouldBe 1
    }

    @Test
    fun `a user without Pro can redeem a promo code`() {
        robot.setContent(PaywallScenarios.trialEnded)

        robot.tapText("Redeem a code")

        robot.redeemTaps shouldBe 1
    }

    @Test
    fun `a Pro user is not offered a promo code`() {
        robot.setContent(PaywallScenarios.pro)

        robot.assertNotShown("Redeem a code")
    }

    @Test
    fun `restore and redeem are in view before any scrolling`() {
        robot.setContent(PaywallScenarios.free)

        robot.assertDisplayedWithoutScrolling("Restore purchases")
        robot.assertDisplayedWithoutScrolling("Redeem a code")
    }

    @Test
    fun `restore and back reach the caller`() {
        robot.setContent(PaywallScenarios.trialEnded)

        robot.tapText("Restore purchases")
        robot.tapBack()

        robot.restores shouldBe 1
        robot.closed shouldBe true
    }

    @Test
    fun `while the price loads it shows a placeholder and nothing can be bought`() {
        robot.setContent(PaywallScenarios.loading)

        robot.assertDisplayed("Lifetime")
        robot.assertDisplayed("Loading price…")
        robot.assertEnabled("Start 14-day free trial")
        robot.assertNotEnabled("Buy now")
        robot.assertNotShown(PRICES_UNAVAILABLE)
    }

    @Test
    fun `unavailable prices offer a retry`() {
        robot.setContent(PaywallScenarios.pricesUnavailable)

        robot.assertDisplayed("Your free trial has ended. Upgrade to keep using Shuttle Music Pro.")
        robot.assertDisplayed("Price unavailable")
        robot.assertDisplayed(PRICES_UNAVAILABLE)
        robot.assertNotShown("Get Shuttle Music Pro")
        robot.assertNotShown("Unlock for $9.99")
        robot.tapText("Retry")

        robot.retries shouldBe 1
    }

    @Test
    fun `a Pro user sees their status and no plans`() {
        robot.setContent(PaywallScenarios.pro)

        robot.assertDisplayed("You have Shuttle Music Pro. Thank you for supporting Shuttle Music.")
        robot.assertNotShown(DISCLOSURE_WITH_TRIAL)
        robot.assertNotShown(DISCLOSURE_NO_TRIAL)
        robot.assertNotShown("Get Shuttle Music Pro")
        robot.assertNotShown("Manage subscription")
    }

    @Test
    fun `the pitch says what is free and what Pro costs before anything else`() {
        robot.setContent(PaywallScenarios.free)

        robot.assertDisplayed("Your server, offline and in the car")
        robot.assertDisplayed(DISCLOSURE_WITH_TRIAL)
    }

    @Test
    fun `the free features sit apart from what Pro buys, and the download row does not contradict them`() {
        robot.setContent(PaywallScenarios.free)

        robot.assertDisplayed("Free without Pro")
        robot.assertDisplayed("Local playback, Chromecast, the equalizer and editing one song's tags. Songs you have already downloaded keep playing.")
        robot.assertNotShown("Local playback, Chromecast, the equalizer, editing one song's tags and downloaded songs stay free")
    }

    @Test
    fun `a purchase waiting on payment says so, and another can't be bought meanwhile`() {
        robot.setContent(PaywallScenarios.pending)

        robot.assertDisplayed("Your purchase is waiting for payment. Shuttle Music Pro unlocks as soon as Google Play confirms it.")
        robot.assertNotEnabled("Unlock for $9.99")
        robot.tapText("Restore purchases")

        robot.restores shouldBe 1
    }

    @Test
    fun `an earlier purchase is thanked as already owning Pro`() {
        robot.setContent(PaywallScenarios.legacyPro)

        robot.assertDisplayed("You already own Shuttle Music Pro through your earlier purchase. Thank you for supporting Shuttle Music.")
        robot.assertNotShown("Get Shuttle Music Pro")
        robot.assertNotShown("Manage subscription")
    }

    @Test
    fun `a subscriber can manage their subscription`() {
        robot.setContent(PaywallScenarios.subscriber)

        robot.tapText("Manage subscription")

        robot.manageTaps shouldBe 1
    }

    private companion object {
        const val DISCLOSURE_WITH_TRIAL = "Free for music on this phone. Pro is a one-time unlock, with a 14-day free trial."
        const val DISCLOSURE_NO_TRIAL = "Free for music on this phone. Pro is a one-time unlock."
        const val PRICES_UNAVAILABLE = "Couldn't load prices. Check your connection and that Google Play is signed in."
        const val TRIAL_TERMS = "After the trial, server songs, Android Auto, batch tag editing and turning on ReplayGain ask you to upgrade. Music on this phone and your saved settings keep working."
    }
}
