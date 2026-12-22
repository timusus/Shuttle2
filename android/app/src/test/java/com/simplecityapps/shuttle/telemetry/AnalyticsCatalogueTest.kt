package com.simplecityapps.shuttle.telemetry

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeInstallMilestones
import com.simplecityapps.fakes.FakeMediaSources
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongImportStateProvider
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.playback.CastDevice
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.SongLoadFailure
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.shuttle.analytics.ActivationAnalytics
import com.simplecityapps.shuttle.analytics.ActivationWatcher
import com.simplecityapps.shuttle.analytics.ConnectionKind
import com.simplecityapps.shuttle.analytics.ImportFailureReason
import com.simplecityapps.shuttle.analytics.LocalSourceType
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.OnboardingPath
import com.simplecityapps.shuttle.analytics.PlaybackErrorKind
import com.simplecityapps.shuttle.analytics.PurchaseFailureReason
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.analytics.SignInMethod
import com.simplecityapps.shuttle.analytics.SignInStage
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.PaywallSource
import com.simplecityapps.shuttle.entitlement.ProFeature
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.ui.promo.PodcastsPromo
import com.simplecityapps.shuttle.ui.promo.PromoSurface
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** How often an event may fire: once per install, once per session (process), or once per deliberate user action. */
private enum class Cardinality { Install, Day, Session, Action }

private data class Spec(
    val properties: Set<String>,
    val cardinality: Cardinality
)

/** Every event the app sends. Adding, renaming or widening one means editing this list on purpose. */
private val catalogue: Map<String, Spec> = mapOf(
    "paywall_shown" to Spec(setOf("source", "trial_status", "price"), Cardinality.Action),
    "paywall_dismissed" to Spec(setOf("source"), Cardinality.Action),
    "purchase_started" to Spec(setOf("product", "source"), Cardinality.Action),
    "purchase_completed" to Spec(setOf("product", "source", "price_amount", "price_currency", "storefront"), Cardinality.Action),
    "pro_gate_blocked" to Spec(setOf("feature"), Cardinality.Day),
    "car_locked_row_shown" to Spec(emptySet(), Cardinality.Day),
    "purchase_failed" to Spec(setOf("product", "reason"), Cardinality.Action),
    "purchase_restored" to Spec(setOf("product"), Cardinality.Action),
    "restore_failed" to Spec(emptySet(), Cardinality.Action),
    "restore_found_nothing" to Spec(emptySet(), Cardinality.Action),
    "trial_offer_shown" to Spec(setOf("source"), Cardinality.Install),
    "trial_offer_declined" to Spec(setOf("source"), Cardinality.Install),
    "trial_expired" to Spec(emptySet(), Cardinality.Install),
    "upgrade_outcome" to Spec(setOf("provider", "outcome", "held_legacy_bucket"), Cardinality.Install),
    "trial_started" to Spec(setOf("source"), Cardinality.Install),
    "trial_converted" to Spec(setOf("product"), Cardinality.Install),
    "server_connected" to Spec(setOf("type", "method", "connection"), Cardinality.Action),
    "sign_in_failed" to Spec(setOf("type", "method", "reason", "stage", "connection"), Cardinality.Action),
    "onboarding_completed" to Spec(setOf("path"), Cardinality.Install),
    "entitlement_resolved" to Spec(setOf("source"), Cardinality.Install),
    "source_added" to Spec(setOf("type"), Cardinality.Action),
    "import_completed" to Spec(setOf("provider", "song_count_bucket"), Cardinality.Install),
    "import_failed" to Spec(setOf("provider", "reason"), Cardinality.Session),
    "playback_started" to Spec(setOf("source_type"), Cardinality.Day),
    "playback_error" to Spec(setOf("kind", "network", "source_type"), Cardinality.Session),
    "cast_session_started" to Spec(emptySet(), Cardinality.Install),
    "podcasts_promo_shown" to Spec(setOf("surface"), Cardinality.Install),
    "podcasts_promo_tapped" to Spec(setOf("surface"), Cardinality.Action),
    "podcasts_promo_dismissed" to Spec(setOf("surface"), Cardinality.Install)
)

/** The pending product decisions of #1183's table. An event exists only to answer one. */
private enum class AnalyticsDecision {
    BetaPlaybackReliability,
    UpgradeSafety,
    TrialPerformance,
    PaywallPerformance,
    BuyerSourceMix,
    ProviderInvestment,
    GateValue,
    IosLaunchReadiness,
    Retention,
    CrossPromoValue,
    CastSupport
}

/** Events with no row in #1183's table are left out on purpose; the test below names them. */
private val decisions: Map<String, AnalyticsDecision> = mapOf(
    "paywall_shown" to AnalyticsDecision.PaywallPerformance,
    "paywall_dismissed" to AnalyticsDecision.PaywallPerformance,
    "purchase_started" to AnalyticsDecision.PaywallPerformance,
    "purchase_completed" to AnalyticsDecision.PaywallPerformance,
    "purchase_failed" to AnalyticsDecision.PaywallPerformance,
    "pro_gate_blocked" to AnalyticsDecision.GateValue,
    "car_locked_row_shown" to AnalyticsDecision.GateValue,
    "trial_offer_shown" to AnalyticsDecision.TrialPerformance,
    "trial_offer_declined" to AnalyticsDecision.TrialPerformance,
    "trial_expired" to AnalyticsDecision.TrialPerformance,
    "trial_started" to AnalyticsDecision.TrialPerformance,
    "trial_converted" to AnalyticsDecision.TrialPerformance,
    "upgrade_outcome" to AnalyticsDecision.UpgradeSafety,
    "server_connected" to AnalyticsDecision.ProviderInvestment,
    "sign_in_failed" to AnalyticsDecision.ProviderInvestment,
    "onboarding_completed" to AnalyticsDecision.IosLaunchReadiness,
    "entitlement_resolved" to AnalyticsDecision.BuyerSourceMix,
    "source_added" to AnalyticsDecision.IosLaunchReadiness,
    "import_completed" to AnalyticsDecision.IosLaunchReadiness,
    "import_failed" to AnalyticsDecision.IosLaunchReadiness,
    "playback_started" to AnalyticsDecision.Retention,
    "playback_error" to AnalyticsDecision.BetaPlaybackReliability,
    "purchase_restored" to AnalyticsDecision.UpgradeSafety,
    "restore_failed" to AnalyticsDecision.UpgradeSafety,
    "restore_found_nothing" to AnalyticsDecision.UpgradeSafety,
    "podcasts_promo_shown" to AnalyticsDecision.CrossPromoValue,
    "podcasts_promo_tapped" to AnalyticsDecision.CrossPromoValue,
    "podcasts_promo_dismissed" to AnalyticsDecision.CrossPromoValue,
    "cast_session_started" to AnalyticsDecision.CastSupport
)

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsCatalogueTest {
    private val recorder = RecordingAnalytics()

    @Test
    fun `every event in the catalogue names the decision it answers`() {
        (catalogue.keys - decisions.keys) shouldBe emptySet()
    }

    @Test
    fun `every event the app can send is in the catalogue with exactly its property keys`() {
        val monetisation = MonetisationAnalytics(recorder)
        val activation = ActivationAnalytics(recorder, FakeInstallMilestones())
        val promo = PodcastsPromo(SettingsStore(InMemoryKeyValueStore()), RuntimeEnvironment.getApplication(), recorder) { "2026-10-01" }

        monetisation.paywallShown(PaywallSource.Settings, Entitlement.Free(trialUsed = false), "$9.99")
        monetisation.purchaseStarted("pro")
        monetisation.purchaseCompleted("pro", 9.99, "AUD", "AU")
        monetisation.paywallDismissed(PaywallSource.Settings)
        activation.proGateBlocked(ProFeature.AndroidAuto)
        activation.carLockedRowShown()
        monetisation.purchaseFailed("pro", PurchaseFailureReason.Cancelled)
        monetisation.purchaseRestored("pro")
        monetisation.restoreFailed()
        monetisation.restoreFoundNothing()
        monetisation.trialStarted(PaywallSource.LibraryTrialChip)
        activation.trialOfferShown(PaywallSource.LibraryTrialChip)
        activation.trialOfferDeclined(PaywallSource.LibraryTrialChip)
        monetisation.trialExpired()
        activation.upgradeOutcome(MediaProviderType.Shuttle, heldLegacy = 3)
        monetisation.trialConverted("pro")
        monetisation.serverConnected(MediaProviderType.Plex, SignInMethod.Password, ConnectionKind.LocalHttp)
        monetisation.signInFailed(MediaProviderType.Plex, SignInMethod.Password, SignInFailureReason.Auth, SignInStage.Authenticate, ConnectionKind.LocalHttp)
        monetisation.onboardingCompleted(OnboardingPath.Server)
        monetisation.entitlementResolved(Entitlement.Free(trialUsed = false))
        activation.sourceAdded(LocalSourceType.Saf)
        activation.importCompleted(MediaProviderType.Jellyfin, 500)
        activation.importFailed(MediaProviderType.Jellyfin, ImportFailureReason.Error)
        activation.playbackStarted(MediaProviderType.Jellyfin)
        activation.playbackError(PlaybackErrorKind.Connection, network = true, source = MediaProviderType.Jellyfin)
        activation.castSessionStarted()
        promo.onShown()
        promo.onTapped(PromoSurface.Card)
        promo.onDismissed()

        recorder.events.map { it.name }.toSet() shouldBe catalogue.keys
        recorder.events.forEach { event -> event.properties.keys shouldBe catalogue.getValue(event.name).properties }
    }

    /** One launch of the app: a fresh [ActivationAnalytics] over the install's persisted [milestones]. */
    private fun TestScope.launchApp(
        milestones: FakeInstallMilestones,
        mediaSources: FakeMediaSources = FakeMediaSources(MediaProviderType.Jellyfin)
    ): Triple<FakePlaybackOperations, FakeQueueOperations, FakeSongImportStateProvider> {
        val playback = FakePlaybackOperations()
        val queue = FakeQueueOperations()
        val imports = FakeSongImportStateProvider()
        val songs = FakeSongRepository().also { it.setSongs(listOf(createSong(id = 1, mediaProvider = MediaProviderType.Jellyfin))) }
        ActivationWatcher(ActivationAnalytics(recorder, milestones), playback, queue, imports, mediaSources, songs, backgroundScope).start()
        return Triple(playback, queue, imports)
    }

    private fun playTrack(
        playback: FakePlaybackOperations,
        queue: FakeQueueOperations
    ) {
        val song = createSong(id = 1, mediaProvider = MediaProviderType.Jellyfin)
        val item = QueueItem(1, song, true)
        queue.queueStateFlow.value = QueueState(listOf(item), item, 0)
        playback.playbackStateFlow.value = PlaybackState.Playing
        playback.playbackStateFlow.value = PlaybackState.Paused
    }

    private fun importWithoutError(imports: FakeSongImportStateProvider) {
        imports.setState(SongImportState.ImportProgress(MediaProviderType.Jellyfin, null, null))
        imports.setState(SongImportState.ImportComplete(MediaProviderType.Jellyfin, null))
    }

    @Test
    fun `once per install events are sent on the first launch only`() = runTest(UnconfinedTestDispatcher()) {
        val milestones = FakeInstallMilestones()
        repeat(2) {
            val (playback, queue, imports) = launchApp(milestones)
            importWithoutError(imports)
            playTrack(playback, queue)
            playback.castDeviceFlow.value = CastDevice("tv")
        }

        recorder.names shouldContainExactly listOf("import_completed", "playback_started", "cast_session_started")
    }

    @Test
    fun `playback started is sent once per day, across launches`() {
        val milestones = FakeInstallMilestones()
        var day = "2026-12-01"

        fun launch() = ActivationAnalytics(recorder, milestones) { day }

        launch().apply {
            playbackStarted(MediaProviderType.Plex)
            playbackStarted(MediaProviderType.Plex)
        }
        launch().playbackStarted(MediaProviderType.Plex)
        day = "2026-12-02"
        launch().playbackStarted(MediaProviderType.MediaStore)

        recorder.events.map { it.name to it.properties } shouldContainExactly listOf(
            "playback_started" to mapOf("source_type" to "plex"),
            "playback_started" to mapOf("source_type" to "mediastore")
        )
    }

    @Test
    fun `a blocked Pro gate is reported once per feature per day`() {
        val milestones = FakeInstallMilestones()
        var day = "2026-12-01"

        fun launch() = ActivationAnalytics(recorder, milestones) { day }

        launch().apply {
            proGateBlocked(ProFeature.AndroidAuto)
            proGateBlocked(ProFeature.AndroidAuto)
            proGateBlocked(ProFeature.Servers)
        }
        day = "2026-12-02"
        launch().proGateBlocked(ProFeature.AndroidAuto)

        recorder.events.map { it.properties } shouldContainExactly listOf(
            mapOf("feature" to ProFeature.AndroidAuto.paywallSource.value),
            mapOf("feature" to ProFeature.Servers.paywallSource.value),
            mapOf("feature" to ProFeature.AndroidAuto.paywallSource.value)
        )
    }

    @Test
    fun `a purchase carries the source of the paywall it was made from, and none once that paywall is gone`() {
        val monetisation = MonetisationAnalytics(recorder)

        monetisation.paywallShown(PaywallSource.Settings, Entitlement.Trial(Instant.fromEpochSeconds(0)), null)
        monetisation.purchaseStarted("pro")
        monetisation.purchaseCompleted("pro")
        monetisation.purchaseCompleted("pro")

        recorder.events.map { it.name to it.properties } shouldContainExactly listOf(
            "paywall_shown" to mapOf("source" to PaywallSource.Settings.value, "trial_status" to "trial"),
            "purchase_started" to mapOf("product" to "pro", "source" to PaywallSource.Settings.value),
            "purchase_completed" to mapOf("product" to "pro", "source" to PaywallSource.Settings.value),
            "purchase_completed" to mapOf("product" to "pro")
        )
    }

    @Test
    fun `the car's locked row is reported once per day and a declined offer once per install`() {
        val milestones = FakeInstallMilestones()
        var day = "2026-12-01"

        fun launch() = ActivationAnalytics(recorder, milestones) { day }

        launch().apply {
            carLockedRowShown()
            carLockedRowShown()
            trialOfferDeclined(PaywallSource.LibraryTrialChip)
        }
        launch().apply {
            carLockedRowShown()
            trialOfferDeclined(PaywallSource.LibraryTrialChip)
        }
        day = "2026-12-02"
        launch().carLockedRowShown()

        recorder.names shouldContainExactly listOf("car_locked_row_shown", "trial_offer_declined", "car_locked_row_shown")
    }

    @Test
    fun `the upgrade outcome says whether legacy songs were held, by bucket, once per install`() {
        val milestones = FakeInstallMilestones()

        ActivationAnalytics(recorder, milestones).upgradeOutcome(MediaProviderType.Shuttle, heldLegacy = 250)
        ActivationAnalytics(recorder, milestones).upgradeOutcome(MediaProviderType.Shuttle, heldLegacy = 0)

        recorder.events.map { it.properties } shouldContainExactly listOf(
            mapOf("provider" to "shuttle", "outcome" to "held_legacy", "held_legacy_bucket" to "100-999")
        )
    }

    @Test
    fun `the pro_state super property follows the entitlement with the values iOS uses`() {
        val monetisation = MonetisationAnalytics(recorder)
        val states = listOf(
            Entitlement.Unknown,
            Entitlement.Free(trialUsed = false),
            Entitlement.Free(trialUsed = true),
            Entitlement.Trial(Instant.fromEpochSeconds(0)),
            Entitlement.Pro(ProSource.Lifetime)
        ).map { monetisation.proStateChanged(it).let { recorder.registered.getValue("pro_state") } }

        states shouldContainExactly listOf("unknown", "free", "trial_ended", "trial", "pro")
    }

    @Test
    fun `a playback error carries the failing song's provider type`() = runTest(UnconfinedTestDispatcher()) {
        val (playback, _, _) = launchApp(FakeInstallMilestones())

        playback.loadFailure.value = SongLoadFailure(1, createSong(id = 1, mediaProvider = MediaProviderType.Jellyfin), serverUnreachable = false)

        recorder.events.map { it.properties } shouldContainExactly listOf(mapOf("kind" to "song", "network" to false, "source_type" to "jellyfin"))
    }

    @Test
    fun `events offered before capture is on are sent once it is`() = runTest(UnconfinedTestDispatcher()) {
        val (playback, queue, imports) = launchApp(FakeInstallMilestones())
        recorder.capturingNow = false
        importWithoutError(imports)
        playTrack(playback, queue)
        recorder.names shouldBe emptyList()

        recorder.capturingNow = true
        importWithoutError(imports)
        playTrack(playback, queue)
        importWithoutError(imports)
        playTrack(playback, queue)

        recorder.names shouldContainExactly listOf("import_completed", "playback_started")
    }

    @Test
    fun `fifty tracks and a failing server send exactly the events the catalogue allows`() = runTest(UnconfinedTestDispatcher()) {
        val mediaSources = FakeMediaSources(MediaProviderType.Jellyfin)
        val (playback, queue, imports) = launchApp(FakeInstallMilestones(), mediaSources)
        val monetisation = MonetisationAnalytics(recorder)

        mediaSources.enable(MediaProviderType.MediaStore)
        monetisation.trialConverted("pro")
        repeat(50) { index ->
            val song = createSong(id = index + 1L, mediaProvider = MediaProviderType.Jellyfin)
            val item = QueueItem(index + 1L, song, true)
            queue.queueStateFlow.value = QueueState(listOf(item), item, 0)
            playback.playbackStateFlow.value = PlaybackState.Playing
            playback.playbackStateFlow.value = PlaybackState.Paused
        }
        repeat(20) { index ->
            playback.loadFailure.value = SongLoadFailure(index.toLong(), createSong(id = index + 1L), serverUnreachable = true)
            playback.loadFailure.value = null
        }
        repeat(10) {
            imports.setState(SongImportState.ImportProgress(MediaProviderType.Jellyfin, null, null))
            imports.setState(SongImportState.ImportComplete(MediaProviderType.Jellyfin, "boom"))
        }
        repeat(5) {
            playback.castDeviceFlow.value = CastDevice("tv")
            playback.castDeviceFlow.value = null
        }

        recorder.names.count { it == "playback_started" } shouldBe 1
        recorder.names.count { it == "playback_error" } shouldBe ActivationAnalytics.MAX_FAILURES_PER_KIND
        recorder.names.count { it == "import_failed" } shouldBe ActivationAnalytics.MAX_FAILURES_PER_KIND
        recorder.names.count { it == "cast_session_started" } shouldBe 1
        recorder.names.count { it == "source_added" } shouldBe 1
        recorder.names.count { it == "trial_converted" } shouldBe 1
        recorder.events.size shouldBe 10

        // Whatever the scenario, an event may not outrun its catalogue cardinality
        recorder.names.groupingBy { it }.eachCount().forEach { (name, count) ->
            when (catalogue.getValue(name).cardinality) {
                Cardinality.Install, Cardinality.Day -> count shouldBeLessThanOrEqual 1
                Cardinality.Session -> count shouldBeLessThanOrEqual ActivationAnalytics.MAX_FAILURES_PER_KIND
                Cardinality.Action -> Unit
            }
        }
    }
}
