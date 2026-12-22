package com.simplecityapps.shuttle.ui.screens.paywall

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.simplecityapps.mediaprovider.iconResId
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.S2BottomActionBar
import com.simplecityapps.shuttle.designsystem.component.S2Button
import com.simplecityapps.shuttle.designsystem.component.S2ButtonSize
import com.simplecityapps.shuttle.designsystem.component.S2ButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2LargeTopBar
import com.simplecityapps.shuttle.designsystem.component.S2SnackbarHost
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.theme.S2IconSize
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.ui.screens.sources.ServerTypes

/**
 * The S2 Pro paywall: the pitch and what's free, where the user stands, what Pro unlocks, and the lifetime price from
 * Play. The buy (or trial) button stays pinned at the bottom, so it's in reach wherever the user has scrolled.
 * While Play's price loads or can't be loaded the card shows a placeholder, and nothing can be bought; nor can it
 * while a purchase waits on payment. A user who hasn't had the trial is offered it first, with buying second.
 * Everyone without Pro can restore purchases and redeem a Play promo code. A Pro user sees their status instead of
 * the offer, and a subscriber can manage their subscription.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaywallScreen(
    uiState: PaywallUiState,
    onClose: () -> Unit,
    onPurchase: () -> Unit,
    onRestore: () -> Unit,
    onRedeemCode: () -> Unit,
    onRetry: () -> Unit,
    onManageSubscription: () -> Unit,
    onStartTrial: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val viewState = paywallViewState(uiState)
    val onEvent = PaywallCallbacks(onClose, onPurchase, onRestore, onRedeemCode, onRetry, onManageSubscription, onStartTrial, onOpenPrivacyPolicy)::onEvent
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            S2LargeTopBar(title = stringResource(R.string.paywall_title), onBack = { onEvent(PaywallEvent.Close) }, scrollBehavior = scrollBehavior)
        },
        bottomBar = {
            viewState.purchaseBar?.let { PurchaseBar(it, onEvent) }
        },
        snackbarHost = { S2SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = S2Spacing.medium, vertical = S2Spacing.small),
            verticalArrangement = Arrangement.spacedBy(S2Spacing.medium)
        ) {
            item(key = "pitch") { Pitch(viewState.disclosure) }
            if (viewState.status != null) {
                item(key = "status") { StatusCard(viewState.status, viewState.explainsTrialEnd) }
            } else if (viewState.explainsTrialEnd) {
                item(key = "terms") {
                    S2Text(stringResource(R.string.paywall_trial_terms), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (viewState.showPricesError) {
                item(key = "error") {
                    S2Text(stringResource(R.string.paywall_prices_unavailable), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            // Restore sits above the lists so it is visible without scrolling
            if (viewState.showRestore || viewState.showRedeemCode) {
                item(key = "account") {
                    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
                        if (viewState.showRestore) {
                            S2Button(
                                text = stringResource(R.string.paywall_restore),
                                onClick = { onEvent(PaywallEvent.Restore) },
                                style = S2ButtonStyle.Text,
                                enabled = viewState.restoreEnabled,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (viewState.showRedeemCode) {
                            S2Button(
                                text = stringResource(R.string.paywall_redeem_code),
                                onClick = { onEvent(PaywallEvent.RedeemCode) },
                                style = S2ButtonStyle.Text,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
            item(key = "benefits") { Benefits() }
            item(key = "free") { FreeFeatures() }
            if (viewState.showManageSubscription) {
                item(key = "manage") {
                    S2Button(
                        text = stringResource(R.string.paywall_manage_subscription),
                        onClick = { onEvent(PaywallEvent.ManageSubscription) },
                        style = S2ButtonStyle.Tonal,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            viewState.offer?.let { offer -> item(key = "offer") { LifetimeOffer(offer, viewState.regularPrice, viewState.replacesSubscription) } }
            item(key = "footer") {
                S2Button(
                    text = stringResource(R.string.paywall_privacy_policy),
                    onClick = { onEvent(PaywallEvent.OpenPrivacyPolicy) },
                    style = S2ButtonStyle.Text,
                    size = S2ButtonSize.ExtraSmall,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/** The pitch, then what's free and what Pro costs, in the first lines as Play's disclosure rules expect. */
@Composable
private fun Pitch(disclosure: PaywallViewState.Copy?) {
    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        S2Text(stringResource(R.string.paywall_headline), style = MaterialTheme.typography.headlineSmall)
        if (disclosure != null) {
            S2Text(
                disclosure.resolve(),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The main action, pinned below the list: start the trial with buying second, or buy lifetime Pro. */
@Composable
private fun PurchaseBar(
    bar: PaywallViewState.PurchaseBar,
    onEvent: (PaywallEvent) -> Unit
) {
    S2BottomActionBar {
        bar.buttons.forEach { button ->
            S2Button(
                text = button.label.resolve().withStruck(button.struckPrice),
                contentDescription = button.description?.resolve(),
                onClick = { onEvent(button.tap.event()) },
                style = when (button.emphasis) {
                    PaywallViewState.Emphasis.Filled -> S2ButtonStyle.Filled
                    PaywallViewState.Emphasis.Tonal -> S2ButtonStyle.Tonal
                },
                size = S2ButtonSize.Medium,
                enabled = button.enabled,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun StatusCard(
    status: PaywallViewState.Copy,
    explainsTrialEnd: Boolean
) {
    val text = status.resolve()
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(S2Spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(S2Spacing.medium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, modifier = Modifier.size(HeroIconSize))
            Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
                S2Text(text, style = MaterialTheme.typography.bodyLarge)
                if (explainsTrialEnd) S2Text(stringResource(R.string.paywall_trial_terms), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Benefits() {
    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.smallMedium)) {
        SectionTitle(stringResource(R.string.paywall_benefits_heading))
        // Offline and the car lead: that's what Plex Pass and Emby Premiere charge for, while streaming alone is free elsewhere
        Benefit(stringResource(R.string.paywall_benefit_downloads)) { BenefitIcon(Icons.Rounded.CloudDownload) }
        Benefit(stringResource(R.string.paywall_benefit_android_auto)) { BenefitIcon(Icons.Rounded.DirectionsCar) }
        Benefit(stringResource(R.string.paywall_benefit_streaming), below = { ServerMarks() }) { BenefitIcon(Icons.Rounded.Dns) }
        Benefit(stringResource(R.string.paywall_benefit_batch_tag_edit)) { BenefitIcon(Icons.Rounded.Edit) }
    }
}

/** What stays free, apart from the list of what Pro buys. */
@Composable
private fun FreeFeatures() {
    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        SectionTitle(stringResource(R.string.paywall_free_heading))
        S2Text(stringResource(R.string.paywall_free_features), style = MaterialTheme.typography.bodyLarge)
    }
}

/** A benefit: [leading] in a fixed-width slot so every row's text lines up, with [below] under the text. */
@Composable
private fun Benefit(
    text: String,
    below: (@Composable () -> Unit)? = null,
    leading: @Composable () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(S2Spacing.medium), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(S2IconSize.medium), contentAlignment = Alignment.Center) { leading() }
        Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
            S2Text(text, style = MaterialTheme.typography.bodyLarge)
            below?.invoke()
        }
    }
}

@Composable
private fun BenefitIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
}

/** The Jellyfin, Emby, Plex and Subsonic marks, in their own colours. Decorative: the benefit's text names them. */
@Composable
private fun ServerMarks() {
    Row(horizontalArrangement = Arrangement.spacedBy(ServerMarkSpacing)) {
        ServerTypes.forEach { type ->
            Image(painterResource(type.iconResId()), contentDescription = null, modifier = Modifier.size(ServerMarkSize))
        }
    }
}

private val ServerMarkSize = 20.dp
private val ServerMarkSpacing = 4.dp

/** The premium glyph beside the heading. */
private val HeroIconSize = 32.dp

@Composable
private fun PaywallViewState.Copy.resolve(): String = when (this) {
    is PaywallViewState.Copy.Res -> stringResource(id, *args.toTypedArray())
    is PaywallViewState.Copy.Plural -> pluralStringResource(id, count, count)
}

private fun String.withStruck(struck: String?): AnnotatedString = buildAnnotatedString {
    append(this@withStruck)
    val start = struck?.let { this@withStruck.indexOf(it) } ?: -1
    if (start >= 0) addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, start + struck!!.length)
}

@Composable
private fun SectionTitle(text: String) {
    S2Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** The one-time unlock with Play's price, or a placeholder while prices load or can't be loaded. */
@Composable
private fun LifetimeOffer(
    offer: PaywallViewState.Copy,
    regularPrice: String?,
    replacesSubscription: PaywallViewState.Copy?
) {
    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        SectionTitle(stringResource(R.string.paywall_offer_heading))
        if (replacesSubscription != null) {
            S2Text(replacesSubscription.resolve(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(S2Spacing.medium)) {
                S2Text(stringResource(R.string.paywall_plan_lifetime), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
                    S2Text(
                        offer.resolve(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (regularPrice != null) {
                        S2Text(
                            regularPrice,
                            style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
