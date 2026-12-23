package com.simplecityapps.shuttle.analytics

import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.PaywallSource
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.first

/** Properties are enum values, product ids or provider types, never free text, so no error text or address is sent. */
@SingleIn(AppScope::class)
class MonetisationAnalytics
@Inject
constructor(
    private val analytics: Analytics
) {
    /** The paywall that is open, so a purchase made from it says where it came from; iOS's calls keep their signatures. */
    @Volatile
    private var openPaywall: PaywallSource? = null

    fun paywallShown(source: PaywallSource) {
        openPaywall = source
        analytics.capture("paywall_shown", mapOf("source" to source.value))
    }

    /** `trial_status` is the `pro_state` of [entitlement] when the paywall opened; [price] is the store's own formatted price, or null while it hasn't loaded. */
    fun paywallShown(
        source: PaywallSource,
        entitlement: Entitlement,
        price: String?
    ) {
        openPaywall = source
        val properties = mutableMapOf<String, Any>("source" to source.value, "trial_status" to entitlement.proState)
        if (price != null) properties["price"] = price
        analytics.capture("paywall_shown", properties)
    }

    /** The paywall closed without a purchase or a trial. */
    fun paywallDismissed(source: PaywallSource) {
        openPaywall = null
        analytics.capture("paywall_dismissed", mapOf("source" to source.value))
    }

    fun purchaseStarted(productId: String) = analytics.capture("purchase_started", withSource(mapOf("product" to productId)))

    private fun withSource(properties: Map<String, Any>): Map<String, Any> = openPaywall?.let { properties + ("source" to it.value) } ?: properties

    /**
     * [priceAmount] is in [currency] (Play's own, never converted), or null when the product's details weren't loaded.
     * [storefront] is the country of the Play account's storefront, or null before Play has said.
     */
    fun purchaseCompleted(
        productId: String,
        priceAmount: Double? = null,
        currency: String? = null,
        storefront: String? = null
    ) {
        val properties = withSource(mapOf("product" to productId)).toMutableMap()
        openPaywall = null
        if (storefront != null) properties["storefront"] = storefront
        if (priceAmount != null && currency != null) {
            properties["price_amount"] = priceAmount
            properties["price_currency"] = currency
        }
        analytics.capture("purchase_completed", properties)
    }

    /** Pro was bought while the trial was running. */
    fun trialConverted(productId: String) = analytics.capture("trial_converted", mapOf("product" to productId))

    fun purchaseFailed(
        productId: String,
        reason: PurchaseFailureReason
    ) = analytics.capture("purchase_failed", mapOf("product" to productId, "reason" to reason.value))

    /** A restore found an earlier purchase or trial of [productId]. */
    fun purchaseRestored(productId: String) = analytics.capture("purchase_restored", mapOf("product" to productId))

    /** A restore couldn't reach the store, so it says nothing about what the user owns. */
    fun restoreFailed() = analytics.capture("restore_failed")

    /** A restore reached the store and found no purchase, pending or complete. */
    fun restoreFoundNothing() = analytics.capture("restore_found_nothing")

    /** The trial ran out without Pro; the caller sends it once per install. */
    fun trialExpired() = analytics.capture("trial_expired")

    /** The overload without a source is iOS's, where the trial is a store purchase with no paywall source to report. */
    fun trialStarted() = analytics.capture("trial_started")

    fun trialStarted(source: PaywallSource) = analytics.capture("trial_started", mapOf("source" to source.value))

    /** [connection] is how the server was reached, or null when unknown. */
    fun serverConnected(
        type: MediaProviderType,
        method: SignInMethod = SignInMethod.Password,
        connection: ConnectionKind? = null
    ) {
        val properties = mutableMapOf<String, Any>("type" to type.analyticsValue, "method" to method.value)
        if (connection != null) properties["connection"] = connection.value
        analytics.capture("server_connected", properties)
    }

    /** [stage] is the step that failed; [connection] is the kind of address in use, or null before one is known. */
    fun signInFailed(
        type: MediaProviderType,
        method: SignInMethod,
        reason: SignInFailureReason,
        stage: SignInStage,
        connection: ConnectionKind? = null
    ) {
        val properties = mutableMapOf<String, Any>(
            "type" to type.analyticsValue,
            "method" to method.value,
            "reason" to reason.value,
            "stage" to stage.value
        )
        if (connection != null) properties["connection"] = connection.value
        analytics.capture("sign_in_failed", properties)
    }

    /** The first-run setup finished: [path] is how (iOS only; Android has no first run). */
    fun onboardingCompleted(path: OnboardingPath) = analytics.capture("onboarding_completed", mapOf("path" to path.value))

    /**
     * The first time the entitlement is known on this install; [source] is where it came from: none, trial, pro, legacy
     * (an old purchase) or debug. Tells how many existing buyers there are, with [mediaSourcesChanged] for what they use.
     * Returns whether an enabled backend took the event; false means the caller should offer it again later.
     * Call it after [awaitCapturing]: analytics is set up after the first frame, so earlier it would only drop the event.
     */
    fun entitlementResolved(entitlement: Entitlement): Boolean {
        if (!analytics.isCapturing) return false
        analytics.capture("entitlement_resolved", mapOf("source" to entitlement.analyticsSource))
        return true
    }

    /** The `pro_state` property sent with every later event, with the values iOS sends: unknown, free, trial, trial_ended or pro. */
    fun proStateChanged(entitlement: Entitlement) = analytics.register("pro_state", entitlement.proState)

    /** Suspends until events reach a backend: analytics is set up and the user has opted in. */
    suspend fun awaitCapturing() {
        analytics.capturing.first { it }
    }

    /** The `media_sources` property: which kinds of source are set up, sent with every later event. */
    fun mediaSourcesChanged(types: Collection<MediaProviderType>) = analytics.register("media_sources", mediaSourcesValue(types))

    private val MediaProviderType.analyticsValue: String get() = name.lowercase()
}

/** The `media_sources` value: the configured source kinds, sorted and comma-separated; "none" when there are no sources. */
fun mediaSourcesValue(types: Collection<MediaProviderType>): String = types
    .map { if (it.remote) it.name.lowercase() else "local" }
    .distinct()
    .sorted()
    .joinToString(",")
    .ifEmpty { "none" }

private val Entitlement.proState: String
    get() = when (this) {
        Entitlement.Unknown -> "unknown"
        is Entitlement.Free -> if (trialUsed) "trial_ended" else "free"
        is Entitlement.Trial -> "trial"
        is Entitlement.Pro -> "pro"
    }

private val Entitlement.analyticsSource: String
    get() = when (this) {
        // Callers never pass Unknown; the branch only keeps the `when` exhaustive.
        is Entitlement.Unknown, is Entitlement.Free -> "none"

        is Entitlement.Trial -> "trial"

        is Entitlement.Pro -> when (source) {
            ProSource.Lifetime, ProSource.Subscription -> "pro"
            ProSource.LegacyLifetime, ProSource.LegacySubscription -> "legacy"
            ProSource.Debug -> "debug"
        }
    }

/** Why a purchase didn't complete. */
enum class PurchaseFailureReason(
    val value: String
) {
    /** The user backed out of the store's sheet. */
    Cancelled("cancelled"),

    /** Waiting on approval (Ask to Buy, a deferred payment). */
    Pending("pending"),

    /** The store refused it, couldn't be reached, or the transaction didn't verify. */
    Failed("error"),
}

/** How a server sign-in was made. */
enum class SignInMethod(
    val value: String
) {
    /** Username and password. */
    Password("password"),

    /** Jellyfin Quick Connect: a code approved in another client. */
    QuickConnect("quick_connect"),

    /** Plex: a plex.tv PIN approved on the web, then one of the account's servers. */
    Pin("pin"),
}

/** The sign-in step that failed, one vocabulary for every provider and method. */
enum class SignInStage(
    val value: String
) {
    /** Creating the Plex PIN or the Jellyfin Quick Connect code. */
    AuthoriseStart("authorise_start"),

    /** Polling for approval of that PIN or code. */
    AuthoriseWait("authorise_wait"),

    /** The password request, or exchanging an approved code for a token. */
    Authenticate("authenticate"),

    /** Plex listing the account's servers and probing them. */
    Discovery("discovery"),

    /** The first request to the chosen server. */
    Connect("connect"),
}

/** Why a server sign-in failed, as a bucket: the error's own text never leaves the device. */
enum class SignInFailureReason(
    val value: String
) {
    /** The address didn't answer: a wrong host or port, or the server is down. */
    Unreachable("unreachable"),

    /** The device has no internet connection. */
    Offline("offline"),

    /** The TLS handshake failed: an untrusted or mismatched certificate. */
    Tls("tls"),

    Timeout("timeout"),

    /** The server refused the credentials (401 or 403). */
    Auth("auth"),

    /** The server answered with a 5xx. */
    ServerError("server_error"),

    /** A Quick Connect code or sign-in PIN ran out before it was approved. */
    Expired("expired"),

    /** A Quick Connect code was denied in the other client. */
    Denied("denied"),

    /** The address is a different kind of server than the one being signed in to. */
    WrongServerType("wrong_server_type"),

    Other("other"),
}

/** Sorts a sign-in failure into its [SignInFailureReason]; bound where the network's error types are visible. */
fun interface SignInFailureClassifier {
    fun classify(error: Throwable): SignInFailureReason
}

/** How the first-run setup finished. */
enum class OnboardingPath(
    val value: String
) {
    /** A Jellyfin, Emby or Plex server was connected. */
    Server("server"),

    /** The music on this device was chosen. */
    ThisDevice("local"),

    /** The user skipped or closed the setup. */
    Skipped("skipped"),
}
