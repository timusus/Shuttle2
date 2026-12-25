package com.simplecityapps.shuttle.analytics

import com.simplecityapps.shuttle.entitlement.PaywallSource
import com.simplecityapps.shuttle.entitlement.ProFeature
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.atomics.AtomicReference
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The install-to-playback funnel and its failures. Properties are enums or buckets, never urls, names or paths.
 * The milestones go out once per install and the failures at most [MAX_FAILURES_PER_KIND] per kind per session (one
 * instance lives for the process), so a broken server can't flood PostHog whatever the call sites do. Nothing is
 * counted until [Analytics.isCapturing]: an event offered before capture is on stays available for later.
 * Not for the main thread: the milestone flags are read from preferences.
 */
@SingleIn(AppScope::class)
class ActivationAnalytics(
    private val analytics: Analytics,
    private val milestones: InstallMilestones,
    private val today: () -> String
) {
    @Inject
    constructor(
        analytics: Analytics,
        milestones: InstallMilestones
    ) : this(analytics, milestones, { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString() })

    /** What this process has already handled: milestones (sent now or found reported), and failures per kind. */
    private data class Sent(
        val milestones: Set<String> = emptySet(),
        val failures: Map<String, Int> = emptyMap()
    )

    private val sent = AtomicReference(Sent())

    /** Applies [change] to [sent] and returns whether it did: null from [change] means nothing to send. */
    private fun claim(change: (Sent) -> Sent?): Boolean {
        while (true) {
            val current = sent.load()
            val next = change(current) ?: return false
            if (sent.compareAndSet(current, next)) return true
        }
    }

    /** A local source was switched on by the user; servers report through [MonetisationAnalytics.serverConnected]. */
    fun sourceAdded(type: LocalSourceType) = analytics.capture("source_added", mapOf("type" to type.value))

    /** The first import that ended without error on this install, not one per sync. */
    fun importCompleted(
        provider: MediaProviderType,
        songCount: Int
    ) = captureOnce("import_completed", mapOf("provider" to provider.analyticsValue, "song_count_bucket" to songCountBucket(songCount)))

    fun importFailed(
        provider: MediaProviderType,
        reason: ImportFailureReason
    ) = captureFailure("import_failed:${provider.analyticsValue}:${reason.value}", "import_failed", mapOf("provider" to provider.analyticsValue, "reason" to reason.value))

    /** The trial offer was first on screen on this install: the denominator for `trial_started` from the same [source]. */
    fun trialOfferShown(source: PaywallSource) = captureOnce("trial_offer_shown", mapOf("source" to source.value))

    /** The user chose "Not now" on the trial offer shown at [source]. */
    fun trialOfferDeclined(source: PaywallSource) = captureOnce("trial_offer_declined", mapOf("source" to source.value))

    /** Android Auto showed a locked car the upgrade row, at most once per local day. */
    fun carLockedRowShown() = captureOnce("car_locked_row_shown", emptyMap(), key = "car_locked_row_shown:${today()}")

    /**
     * How the first import after the upgrade from 1.0.10 left the songs stored under a legacy document path: [heldLegacy]
     * is how many no file matched, which stay in the library unconfirmed. Once per install, only the count's bucket is sent.
     * Returns whether this call sent it.
     */
    fun upgradeOutcome(
        provider: MediaProviderType,
        heldLegacy: Int
    ): Boolean = sendOnce(
        "upgrade_outcome",
        mapOf("provider" to provider.analyticsValue, "outcome" to if (heldLegacy > 0) "held_legacy" else "remapped", "held_legacy_bucket" to songCountBucket(heldLegacy))
    )

    /** A Pro feature refused without opening a paywall, at most once per [feature] per local day. */
    fun proGateBlocked(feature: ProFeature) = captureOnce(
        "pro_gate_blocked",
        mapOf("feature" to feature.paywallSource.value),
        key = "pro_gate_blocked:${feature.name}:${today()}"
    )

    /** The first song to play on each local calendar day, so the event doubles as the retention signal. */
    fun playbackStarted(source: MediaProviderType) = captureOnce("playback_started", mapOf("source_type" to source.analyticsValue), key = "playback_started:${today()}")

    /**
     * [kind] is the server refusing the song, a connection error or the song itself; [network] is whether it was a
     * connection error; [source] is the failing song's provider.
     */
    fun playbackError(
        kind: PlaybackErrorKind,
        network: Boolean,
        source: MediaProviderType
    ) = captureFailure(
        "playback_error:${kind.value}",
        "playback_error",
        mapOf("kind" to kind.value, "network" to network, "source_type" to source.analyticsValue)
    )

    /** The first Cast session on this install. */
    fun castSessionStarted() = captureOnce("cast_session_started", emptyMap())

    /** [key] is what is remembered as sent: the event name for once per install, or the name plus a day for once per day. */
    private fun captureOnce(
        event: String,
        properties: Map<String, Any>,
        key: String = event
    ) {
        sendOnce(event, properties, key)
    }

    /** True only for the call that sent the event; later calls, opt-out and already-reported installs return false. */
    private fun sendOnce(
        event: String,
        properties: Map<String, Any>,
        key: String = event
    ): Boolean {
        if (!analytics.isCapturing) return false
        if (key in sent.load().milestones) return false
        if (milestones.isReported(key)) {
            claim { if (key in it.milestones) null else it.copy(milestones = it.milestones + key) }
            return false
        }
        if (!claim { if (key in it.milestones) null else it.copy(milestones = it.milestones + key) }) return false
        analytics.capture(event, properties)
        milestones.markReported(key)
        return true
    }

    private fun captureFailure(
        key: String,
        event: String,
        properties: Map<String, Any>
    ) {
        if (!analytics.isCapturing) return
        val sentOne = claim {
            val seen = it.failures[key] ?: 0
            if (seen >= MAX_FAILURES_PER_KIND) null else it.copy(failures = it.failures + (key to seen + 1))
        }
        if (sentOne) analytics.capture(event, properties)
    }

    private val MediaProviderType.analyticsValue: String get() = name.lowercase()

    companion object {
        /** Failures of one kind sent per session. */
        const val MAX_FAILURES_PER_KIND = 3
    }
}

/** A bucket, so the library's exact size is never sent. */
fun songCountBucket(count: Int): String = when {
    count <= 0 -> "0"
    count < 100 -> "1-99"
    count < 1_000 -> "100-999"
    count < 10_000 -> "1000-9999"
    else -> "10000+"
}

/** Which local source the user added. */
enum class LocalSourceType(
    val value: String
) {
    /** The device's media library. */
    Local("local"),

    /** Folders granted through the Storage Access Framework. */
    Saf("saf"),
}

/** Why an import failed, as a bucket: the error's own text never leaves the device. */
enum class ImportFailureReason(
    val value: String
) {
    /** The importer reported an error. */
    Error("error"),

    /** The import finished without an error but found no songs. */
    Empty("empty"),
}

/** What went wrong playing a song. */
enum class PlaybackErrorKind(
    val value: String
) {
    /** A connection error reaching a server or file. */
    Connection("connection"),

    /** The song itself couldn't be loaded or decoded. */
    Song("song"),

    /** The server refused the request for the song. */
    Refused("refused"),
}
