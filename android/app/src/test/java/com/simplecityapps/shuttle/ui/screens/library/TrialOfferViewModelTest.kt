package com.simplecityapps.shuttle.ui.screens.library

import com.simplecityapps.fakes.FakeInstallMilestones
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.shuttle.analytics.ActivationAnalytics
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.PaywallSource
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.entitlement.StartTrial
import com.simplecityapps.shuttle.entitlement.TrialOfferDismissal
import com.simplecityapps.shuttle.entitlement.TrialStart
import com.simplecityapps.testing.MainDispatcherRule
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class TrialOfferViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val entitlement = MutableStateFlow<Entitlement>(Entitlement.Free(trialUsed = false))

    private var trialStarts = 0
    private var trialResult = TrialStart.Started
    private val startedFrom = mutableListOf<PaywallSource>()
    private val startTrial = StartTrial { source ->
        trialStarts++
        startedFrom += source
        trialResult
    }
    private val recorder = RecordingAnalytics()
    private val activation = ActivationAnalytics(recorder, FakeInstallMilestones())

    private class FakeDismissal(override var dismissed: Boolean = false) : TrialOfferDismissal {
        override fun dismiss() {
            dismissed = true
        }
    }

    private val dismissal = FakeDismissal()

    private fun TestScope.collectedViewModel() = TrialOfferViewModel(entitlement, startTrial, dismissal, activation, mainDispatcherRule.testDispatcher).also { viewModel ->
        backgroundScope.launch(mainDispatcherRule.testDispatcher) { viewModel.uiState.collect {} }
    }

    @Test
    fun `the offer shows with no Pro and no trial used`() = runTest {
        collectedViewModel().uiState.value.offered shouldBe true
    }

    @Test
    fun `the offer is hidden once the trial has been used`() = runTest {
        entitlement.value = Entitlement.Free(trialUsed = true)

        collectedViewModel().uiState.value.offered shouldBe false
    }

    @Test
    fun `the offer is hidden for a Pro user`() = runTest {
        entitlement.value = Entitlement.Pro(ProSource.Debug)

        collectedViewModel().uiState.value.offered shouldBe false
    }

    @Test
    fun `the offer goes away when the entitlement changes`() = runTest {
        val viewModel = collectedViewModel()

        entitlement.value = Entitlement.Pro(ProSource.Debug)

        viewModel.uiState.value.offered shouldBe false
    }

    @Test
    fun `Not now hides the offer and keeps it hidden on the next visit`() = runTest {
        val viewModel = collectedViewModel()

        viewModel.onDismiss()

        viewModel.uiState.value.offered shouldBe false
        trialStarts shouldBe 0
        collectedViewModel().uiState.value.offered shouldBe false
    }

    @Test
    fun `an offer dismissed earlier stays hidden`() = runTest {
        dismissal.dismissed = true

        collectedViewModel().uiState.value.offered shouldBe false
    }

    @Test
    fun `the offer is reported shown once per install and the trial starts from the same source`() = runTest {
        val first = TrialOfferViewModel(entitlement, startTrial, dismissal, activation, mainDispatcherRule.testDispatcher)
        TrialOfferViewModel(entitlement, startTrial, dismissal, activation, mainDispatcherRule.testDispatcher)
        first.onStartTrial()

        recorder.events.map { it.name to it.properties } shouldBe listOf("trial_offer_shown" to mapOf("source" to "library_trial_chip"))
        startedFrom shouldBe listOf(PaywallSource.LibraryTrialChip)
    }

    @Test
    fun `a hidden offer is not reported shown`() = runTest {
        dismissal.dismissed = true

        collectedViewModel()

        recorder.names shouldBe emptyList()
    }

    @Test
    fun `nothing starts the trial until the user taps`() = runTest {
        val viewModel = collectedViewModel()

        trialStarts shouldBe 0
        viewModel.onStartTrial()

        trialStarts shouldBe 1
        viewModel.uiState.value.startFailed shouldBe false
    }

    @Test
    fun `a trial Play never answered for shows a failure, and the next tap clears it`() = runTest {
        val viewModel = collectedViewModel()
        trialResult = TrialStart.Unavailable

        viewModel.onStartTrial()
        viewModel.uiState.value.startFailed shouldBe true

        trialResult = TrialStart.Started
        viewModel.onStartTrial()

        viewModel.uiState.value.startFailed shouldBe false
        trialStarts shouldBe 2
    }
}
