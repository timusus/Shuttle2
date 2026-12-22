package com.simplecityapps.shuttle.ui.screens.paywall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.PaywallSource
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.entitlement.StartTrial
import com.simplecityapps.shuttle.entitlement.TrialStart
import com.simplecityapps.shuttle.ui.common.PendingEvent
import com.simplecityapps.shuttle.ui.common.PendingEvents
import com.simplecityapps.trial.Billing
import com.simplecityapps.trial.PaywallOffer
import com.simplecityapps.trial.PaywallOffers
import com.simplecityapps.trial.ProductIds
import com.simplecityapps.trial.RestoreResult
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Where the user stands, as the paywall shows it. */
sealed interface PaywallStatus {
    /** Play hasn't answered yet, so it isn't known whether the user already owns Pro. */
    data object Checking : PaywallStatus

    /** Free, and the trial hasn't been used: the user can start it from here. */
    data object TrialAvailable : PaywallStatus

    /** Free, after the trial. */
    data object TrialEnded : PaywallStatus

    data class Trial(val daysLeft: Int) : PaywallStatus

    /**
     * Bought, but Play is waiting on the payment (cash at a shop, a bank transfer): Pro unlocks by itself once it
     * arrives. Shown in place of the trial states; Pro, once it comes, wins. [trialAvailable] keeps an unused trial
     * startable meanwhile.
     */
    data class PurchasePending(val trialAvailable: Boolean = false) : PaywallStatus

    data class Pro(val source: ProSource) : PaywallStatus {
        /** Pro from a product no longer sold: the user is thanked for an earlier purchase rather than a new one. */
        val isLegacy: Boolean get() = source == ProSource.LegacyLifetime || source == ProSource.LegacySubscription
    }
}

data class PaywallUiState(
    val status: PaywallStatus = PaywallStatus.TrialAvailable,
    val offers: PaywallOffers = PaywallOffers.Loading,
    val restoring: Boolean = false,
    /** A subscription purchase is still owned, even once lifetime has taken over as the Pro source: it still needs cancelling. */
    val ownsSubscription: Boolean = false,
    val events: List<PendingEvent<PaywallUiEvent>> = emptyList()
) {
    /** The lifetime offer, or null while loading or when Play can't sell it. */
    val offer: PaywallOffer? get() = (offers as? PaywallOffers.Available)?.offer

    val offersLoading: Boolean get() = offers == PaywallOffers.Loading

    val offersUnavailable: Boolean get() = offers == PaywallOffers.Unavailable

    /** Whether the purchase button can buy: there is an offer, and no purchase is already waiting on payment. */
    val canPurchase: Boolean get() = offer != null && status !is PaywallStatus.PurchasePending

    /** The trial comes first for a user who hasn't had it, even with a purchase pending; everyone else is offered Pro. */
    val primaryAction: PaywallPrimaryAction
        get() = if (status == PaywallStatus.TrialAvailable || (status as? PaywallStatus.PurchasePending)?.trialAvailable == true) {
            PaywallPrimaryAction.StartTrial
        } else {
            PaywallPrimaryAction.Purchase
        }

    /** Before and during the trial, the paywall says what stops once it ends, so the trial holds no surprise. */
    val explainsTrialEnd: Boolean get() = status == PaywallStatus.TrialAvailable || status is PaywallStatus.Trial
}

/** What the paywall's main button does. */
enum class PaywallPrimaryAction {
    /** Starts the 14-day trial. Buying moves to a second button. */
    StartTrial,

    /** Buys lifetime Pro. */
    Purchase
}

enum class PaywallMessage {
    PurchaseFailed,
    Restored,
    PurchasePending,
    NothingToRestore,
    RestoreFailed,
    ThankYou,
    TrialStartFailed
}

sealed interface PaywallUiEvent {
    /** Open Play's purchase sheet for [offer], then report back through [PaywallViewModel.onPurchaseLaunched]. */
    data class LaunchPurchase(val offer: PaywallOffer) : PaywallUiEvent

    data class ShowMessage(val message: PaywallMessage) : PaywallUiEvent

    /** The trial has started, so the paywall can close; it can't before, as leaving would cancel the start. */
    data object TrialStarted : PaywallUiEvent

    /** A purchase made from the add-server paywall went through, so it closes and the add can carry on. */
    data object PurchaseCompleted : PaywallUiEvent
}

/** The S2 Pro paywall: the user's entitlement, the lifetime price, trial start, purchase and restore. */
class PaywallViewModel @AssistedInject constructor(
    @Assisted private val source: PaywallSource,
    private val entitlement: @JvmSuppressWildcards StateFlow<Entitlement>,
    private val billing: Billing,
    private val analytics: MonetisationAnalytics,
    private val startTrial: StartTrial
) : ViewModel() {
    @AssistedFactory
    @ManualViewModelAssistedFactoryKey(Factory::class)
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(source: PaywallSource): PaywallViewModel
    }

    private val restoring = MutableStateFlow(false)

    // A restore that found Pro: the entitlement may turn Pro after it says so, and that's the restore, not a purchase
    private var restored = false

    private val events = PendingEvents<PaywallUiEvent>()

    private val status = combine(entitlement, billing.pendingProductIds) { entitlement, pending -> entitlement.toStatus(pending) }

    private val ownsSubscription = billing.ownedProductIds.map { it.ownsSubscription() }

    val uiState: StateFlow<PaywallUiState> = combine(status, billing.offers, restoring, ownsSubscription, events.flow) { status, offers, restoring, ownsSubscription, events ->
        PaywallUiState(status, offers, restoring, ownsSubscription, events)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PaywallUiState(
            entitlement.value.toStatus(billing.pendingProductIds.value),
            billing.offers.value,
            ownsSubscription = billing.ownedProductIds.value.ownsSubscription()
        )
    )

    // Unlike iOS, which logs a dismissal for a user who opened it as Pro, a paywall opened as Pro is never a dismissal
    private var converted = entitlement.value is Entitlement.Pro

    init {
        analytics.paywallShown(source, entitlement.value, (billing.offers.value as? PaywallOffers.Available)?.offer?.formattedPrice)
        if (billing.offers.value == PaywallOffers.Unavailable) billing.refreshOffers()
        viewModelScope.launch { thankPurchaser() }
        viewModelScope.launch { reportPendingPurchase() }
    }

    /** Says so when a purchase made while the paywall is open goes pending, since Play's sheet closes without Pro. */
    private suspend fun reportPendingPurchase() {
        var previous = billing.pendingProductIds.value
        billing.pendingProductIds.collect { current ->
            if ((current - previous).isNotEmpty() && entitlement.value !is Entitlement.Pro) {
                events.post(PaywallUiEvent.ShowMessage(PaywallMessage.PurchasePending))
            }
            previous = current
        }
    }

    /**
     * Says thank you once when Free or Trial turns into Pro while the paywall is open: a purchase or a promo code just
     * went through. Not from Unknown (Play answering late says nothing of a purchase made now), and not for a restore,
     * which has its own message, whether the entitlement changes while it runs or after it reports Pro restored.
     */
    private suspend fun thankPurchaser() {
        var previous = entitlement.value
        entitlement.collect { current ->
            if (current is Entitlement.Pro && (previous is Entitlement.Free || previous is Entitlement.Trial) && !restoring.value && !restored) {
                events.post(PaywallUiEvent.ShowMessage(PaywallMessage.ThankYou))
                if (source == PaywallSource.AddServer) events.post(PaywallUiEvent.PurchaseCompleted)
            }
            previous = current
        }
    }

    fun onPurchase() {
        val offer = uiState.value.offer ?: return
        events.post(PaywallUiEvent.LaunchPurchase(offer))
    }

    /**
     * The trial button is the paywall's conversion, as on iOS: closing it after the trial has started is not a
     * dismissal. If Play doesn't answer in time the paywall stays open with a message, and the user can tap again.
     */
    fun onStartTrial() {
        viewModelScope.launch {
            when (startTrial(source)) {
                TrialStart.Started -> {
                    converted = true
                    events.post(PaywallUiEvent.TrialStarted)
                }

                // The entitlement already says why (Pro, or the trial used elsewhere); the paywall only closes
                TrialStart.NotEligible -> events.post(PaywallUiEvent.TrialStarted)

                TrialStart.Unavailable -> events.post(PaywallUiEvent.ShowMessage(PaywallMessage.TrialStartFailed))
            }
        }
    }

    /** Whether Play's purchase sheet opened. The entitlement updates by itself once the purchase completes. */
    fun onPurchaseLaunched(launched: Boolean) {
        if (!launched) events.post(PaywallUiEvent.ShowMessage(PaywallMessage.PurchaseFailed))
    }

    fun onRestore() {
        if (restoring.value) return
        restoring.value = true
        viewModelScope.launch {
            val message = when (billing.restorePurchases()) {
                RestoreResult.Restored -> PaywallMessage.Restored.also { restored = true }
                RestoreResult.Pending -> PaywallMessage.PurchasePending
                RestoreResult.NothingToRestore -> PaywallMessage.NothingToRestore
                RestoreResult.Failed -> PaywallMessage.RestoreFailed
            }
            restoring.value = false
            events.post(PaywallUiEvent.ShowMessage(message))
        }
    }

    fun onRetry() {
        billing.refreshOffers()
    }

    fun onEventHandled(id: Long) = events.consume(id)

    /** Leaving the paywall without having bought Pro is a dismissal; a purchase made here is not. */
    override fun onCleared() {
        if (converted || entitlement.value is Entitlement.Pro) return
        analytics.paywallDismissed(source)
    }
}

private fun Set<String>?.ownsSubscription() = this?.any { it in ProductIds.subscriptions } == true

private fun Entitlement.toStatus(pendingProductIds: Set<String>): PaywallStatus = when {
    this is Entitlement.Pro -> PaywallStatus.Pro(source)
    pendingProductIds.isNotEmpty() -> PaywallStatus.PurchasePending(trialAvailable = this is Entitlement.Free && !trialUsed)
    this is Entitlement.Free -> if (trialUsed) PaywallStatus.TrialEnded else PaywallStatus.TrialAvailable
    this is Entitlement.Trial -> PaywallStatus.Trial(daysRemaining())
    else -> PaywallStatus.Checking
}
