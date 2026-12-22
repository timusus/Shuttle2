package com.simplecityapps.shuttle.ui.screens.paywall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.simplecityapps.fakes.FakeBilling
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.PaywallSource
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.entitlement.StartTrial
import com.simplecityapps.shuttle.entitlement.TrialStart
import com.simplecityapps.testing.MainDispatcherRule
import com.simplecityapps.trial.PaywallOffers
import com.simplecityapps.trial.RestoreResult
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verify
import kotlin.reflect.KClass
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class PaywallViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val entitlement = MutableStateFlow<Entitlement>(Entitlement.Free(trialUsed = false))
    private val billing = FakeBilling()
    private val analytics = mockk<MonetisationAnalytics>(relaxed = true)

    private var trialStarts = 0
    private var trialResult = TrialStart.Started
    private val startTrial = StartTrial { _ ->
        trialStarts++
        trialResult
    }

    private fun viewModel(source: PaywallSource = PaywallSource.Settings) = PaywallViewModel(source, entitlement, billing, analytics, startTrial)

    /** A view model whose state is being collected, as the screen would. */
    private fun TestScope.collectedViewModel() = viewModel().also { viewModel -> backgroundScope.launch(mainDispatcherRule.testDispatcher) { viewModel.uiState.collect {} } }

    /** The oldest pending event, consumed as the screen would once it has handled it. */
    private fun PaywallViewModel.takeEvent(): PaywallUiEvent = uiState.value.events.first().also { onEventHandled(it.id) }.value

    @Test
    fun `opening the paywall logs where it was opened from`() {
        viewModel(PaywallSource.ServerPlayback)

        verify { analytics.paywallShown(PaywallSource.ServerPlayback, entitlement.value, any()) }
    }

    /** Closes the paywall as navigating away does, which clears its view model. */
    private fun clearedViewModel(): PaywallViewModel {
        val store = ViewModelStore()
        val viewModel = ViewModelProvider.create(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T = viewModel(PaywallSource.Settings) as T
            }
        )[PaywallViewModel::class]
        store.clear()
        return viewModel
    }

    @Test
    fun `a subscription still owned after lifetime is bought is reported so it can be cancelled`() = runTest {
        val viewModel = collectedViewModel()
        billing.ownedProductIds.value = setOf("s2_pro", "s2_pro_lifetime")
        entitlement.value = Entitlement.Pro(ProSource.Lifetime)

        viewModel.uiState.value.ownsSubscription shouldBe true
        paywallViewState(viewModel.uiState.value).showManageSubscription shouldBe true

        billing.ownedProductIds.value = setOf("s2_pro_lifetime")
        viewModel.uiState.value.ownsSubscription shouldBe false
    }

    @Test
    fun `closing the paywall without buying logs a dismissal`() {
        clearedViewModel()

        verify(exactly = 1) { analytics.paywallDismissed(PaywallSource.Settings) }
    }

    @Test
    fun `closing the paywall after buying Pro is not a dismissal`() {
        val store = ViewModelStore()
        val viewModel = viewModel(PaywallSource.Settings)
        entitlement.value = Entitlement.Pro(ProSource.Lifetime)
        ViewModelProvider.create(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T = viewModel as T
            }
        )[PaywallViewModel::class]
        store.clear()

        verify(exactly = 0) { analytics.paywallDismissed(any()) }
    }

    @Test
    fun `closing the paywall after starting the trial is not a dismissal`() {
        val store = ViewModelStore()
        val viewModel = ViewModelProvider.create(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T = viewModel(PaywallSource.Settings) as T
            }
        )[PaywallViewModel::class]
        viewModel.onStartTrial()
        store.clear()

        verify(exactly = 0) { analytics.paywallDismissed(any()) }
    }

    @Test
    fun `the status follows the entitlement`() = runTest {
        val viewModel = collectedViewModel()
        viewModel.uiState.value.status shouldBe PaywallStatus.TrialAvailable

        entitlement.value = Entitlement.Free(trialUsed = true)
        viewModel.uiState.value.status shouldBe PaywallStatus.TrialEnded

        entitlement.value = Entitlement.Trial(Clock.System.now() + 3.days - 1.hours)
        viewModel.uiState.value.status shouldBe PaywallStatus.Trial(daysLeft = 3)

        entitlement.value = Entitlement.Pro(ProSource.LegacyLifetime)
        viewModel.uiState.value.status shouldBe PaywallStatus.Pro(ProSource.LegacyLifetime)

        entitlement.value = Entitlement.Unknown
        viewModel.uiState.value.status shouldBe PaywallStatus.Checking
    }

    @Test
    fun `a user who hasn't had the trial is offered it ahead of buying, and told what stops after it`() = runTest {
        val viewModel = collectedViewModel()
        viewModel.uiState.value.primaryAction shouldBe PaywallPrimaryAction.StartTrial
        viewModel.uiState.value.explainsTrialEnd shouldBe true

        entitlement.value = Entitlement.Trial(Clock.System.now() + 3.days)
        viewModel.uiState.value.primaryAction shouldBe PaywallPrimaryAction.Purchase
        viewModel.uiState.value.explainsTrialEnd shouldBe true

        listOf(Entitlement.Free(trialUsed = true), Entitlement.Unknown).forEach {
            entitlement.value = it
            viewModel.uiState.value.primaryAction shouldBe PaywallPrimaryAction.Purchase
            viewModel.uiState.value.explainsTrialEnd shouldBe false
        }
    }

    @Test
    fun `the only offer is lifetime`() = runTest {
        collectedViewModel().uiState.value.offer shouldBe FakeBilling.LIFETIME
    }

    @Test
    fun `nothing can be bought while prices load or are unavailable`() = runTest {
        billing.offers.value = PaywallOffers.Loading
        val viewModel = collectedViewModel()
        viewModel.uiState.value.offer shouldBe null
        viewModel.onPurchase()

        billing.offers.value = PaywallOffers.Unavailable
        viewModel.uiState.value.offer shouldBe null
        viewModel.onPurchase()

        // Only the purchase made once the price arrived reaches the screen.
        billing.offers.value = PaywallOffers.Available(FakeBilling.LIFETIME)
        viewModel.onPurchase()
        viewModel.uiState.value.events.map { it.value } shouldBe listOf(PaywallUiEvent.LaunchPurchase(FakeBilling.LIFETIME))
    }

    @Test
    fun `purchasing asks the screen to open Play's sheet for the lifetime offer`() = runTest {
        val viewModel = collectedViewModel()

        viewModel.onPurchase()

        viewModel.takeEvent() shouldBe PaywallUiEvent.LaunchPurchase(FakeBilling.LIFETIME)
    }

    @Test
    fun `starting the trial asks for it, then tells the screen it can close`() = runTest {
        val viewModel = collectedViewModel()

        viewModel.onStartTrial()

        trialStarts shouldBe 1
        viewModel.takeEvent() shouldBe PaywallUiEvent.TrialStarted
    }

    @Test
    fun `a trial Play never answered for shows a message and keeps the paywall open`() = runTest {
        val viewModel = collectedViewModel()
        trialResult = TrialStart.Unavailable

        viewModel.onStartTrial()

        viewModel.takeEvent() shouldBe PaywallUiEvent.ShowMessage(PaywallMessage.TrialStartFailed)
        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `closing the paywall after a trial that never started is a dismissal`() {
        val store = ViewModelStore()
        val viewModel = ViewModelProvider.create(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T = viewModel(PaywallSource.Settings) as T
            }
        )[PaywallViewModel::class]
        trialResult = TrialStart.Unavailable
        viewModel.onStartTrial()
        store.clear()

        verify(exactly = 1) { analytics.paywallDismissed(PaywallSource.Settings) }
    }

    @Test
    fun `a purchase sheet that fails to open shows a message`() = runTest {
        val viewModel = collectedViewModel()

        viewModel.onPurchaseLaunched(false)

        viewModel.takeEvent() shouldBe PaywallUiEvent.ShowMessage(PaywallMessage.PurchaseFailed)
    }

    @Test
    fun `restore reports what Play found`() = runTest {
        val viewModel = collectedViewModel()
        for ((result, message) in listOf(
            RestoreResult.Restored to PaywallMessage.Restored,
            RestoreResult.Pending to PaywallMessage.PurchasePending,
            RestoreResult.NothingToRestore to PaywallMessage.NothingToRestore,
            RestoreResult.Failed to PaywallMessage.RestoreFailed
        )) {
            billing.restoreResult = result
            viewModel.onRestore()
            viewModel.takeEvent() shouldBe PaywallUiEvent.ShowMessage(message)
            viewModel.uiState.value.restoring shouldBe false
        }
    }

    @Test
    fun `a purchase waiting on payment replaces the trial status, blocks another purchase and gives way to Pro`() = runTest {
        entitlement.value = Entitlement.Free(trialUsed = true)
        val viewModel = collectedViewModel()

        billing.pendingProductIds.value = setOf("s2_pro_lifetime")
        viewModel.uiState.value.status shouldBe PaywallStatus.PurchasePending(trialAvailable = false)
        viewModel.uiState.value.canPurchase shouldBe false
        viewModel.uiState.value.primaryAction shouldBe PaywallPrimaryAction.Purchase

        entitlement.value = Entitlement.Pro(ProSource.Lifetime)
        viewModel.uiState.value.status shouldBe PaywallStatus.Pro(ProSource.Lifetime)
    }

    @Test
    fun `a purchase waiting on payment keeps an unused trial startable while buying stays blocked`() = runTest {
        val viewModel = collectedViewModel()

        billing.pendingProductIds.value = setOf("s2_pro_lifetime")
        viewModel.uiState.value.status shouldBe PaywallStatus.PurchasePending(trialAvailable = true)
        viewModel.uiState.value.primaryAction shouldBe PaywallPrimaryAction.StartTrial
        viewModel.uiState.value.canPurchase shouldBe false
    }

    @Test
    fun `a purchase going pending while the paywall is open says so once`() = runTest {
        val viewModel = collectedViewModel()

        billing.pendingProductIds.value = setOf("s2_pro_lifetime")
        billing.pendingProductIds.value = setOf("s2_pro_lifetime")

        viewModel.takeEvent() shouldBe PaywallUiEvent.ShowMessage(PaywallMessage.PurchasePending)
        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `a purchase already pending when the paywall opens shows in the status, not as a message`() = runTest {
        billing.pendingProductIds.value = setOf("s2_pro")
        val viewModel = collectedViewModel()

        viewModel.uiState.value.status shouldBe PaywallStatus.PurchasePending(trialAvailable = true)
        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `Pro from a product no longer sold is legacy`() {
        PaywallStatus.Pro(ProSource.LegacyLifetime).isLegacy shouldBe true
        PaywallStatus.Pro(ProSource.LegacySubscription).isLegacy shouldBe true
        PaywallStatus.Pro(ProSource.Lifetime).isLegacy shouldBe false
        PaywallStatus.Pro(ProSource.Subscription).isLegacy shouldBe false
    }

    @Test
    fun `Pro arriving after a restore reported it is the restore - not a thank you`() = runTest {
        val viewModel = collectedViewModel()
        billing.restoreResult = RestoreResult.Restored

        viewModel.onRestore()
        entitlement.value = Entitlement.Pro(ProSource.Lifetime)

        viewModel.takeEvent() shouldBe PaywallUiEvent.ShowMessage(PaywallMessage.Restored)
        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `a purchase made while the paywall is open is thanked`() = runTest {
        val viewModel = collectedViewModel()

        entitlement.value = Entitlement.Pro(ProSource.Lifetime)

        viewModel.takeEvent() shouldBe PaywallUiEvent.ShowMessage(PaywallMessage.ThankYou)
        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `Play answering late that the user owns Pro is not a thank you`() = runTest {
        entitlement.value = Entitlement.Unknown
        val viewModel = collectedViewModel()

        entitlement.value = Entitlement.Pro(ProSource.LegacyLifetime)

        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `opening the paywall as Pro is not a thank you`() = runTest {
        entitlement.value = Entitlement.Pro(ProSource.Lifetime)
        val viewModel = collectedViewModel()

        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `unavailable prices are fetched again on open and on retry`() {
        billing.offers.value = PaywallOffers.Unavailable
        val viewModel = viewModel()
        billing.offerRefreshes shouldBe 1

        viewModel.onRetry()

        billing.offerRefreshes shouldBe 2
    }

    @Test
    fun `prices that are already loaded are not fetched again`() {
        viewModel()

        billing.offerRefreshes shouldBe 0
    }
}
