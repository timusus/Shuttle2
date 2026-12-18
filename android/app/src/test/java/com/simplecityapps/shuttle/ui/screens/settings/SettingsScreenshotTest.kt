package com.simplecityapps.shuttle.ui.screens.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyTaskType
import com.simplecityapps.playback.dsp.equalizer.DefaultEqualizerFrequencyResponse
import com.simplecityapps.playback.dsp.equalizer.Equalizer
import com.simplecityapps.shuttle.settings.ThemeMode
import com.simplecityapps.shuttle.ui.DocsDesignRoborazziOptions
import com.simplecityapps.shuttle.ui.preview.sampleSongs
import com.simplecityapps.shuttle.ui.screens.settings.downloads.DownloadedAlbum
import com.simplecityapps.shuttle.ui.screens.settings.downloads.DownloadsScreen
import com.simplecityapps.shuttle.ui.screens.settings.downloads.DownloadsUiState
import com.simplecityapps.shuttle.ui.screens.settings.equalizer.ComputeFrequencyResponse
import com.simplecityapps.shuttle.ui.screens.settings.equalizer.EqualizerBandState
import com.simplecityapps.shuttle.ui.screens.settings.equalizer.EqualizerScreen
import com.simplecityapps.shuttle.ui.screens.settings.equalizer.EqualizerUiState
import com.simplecityapps.shuttle.ui.screens.settings.excluded.ExcludedSongsScreen
import com.simplecityapps.shuttle.ui.screens.settings.excluded.ExcludedSongsUiState
import com.simplecityapps.shuttle.ui.screens.settings.model.AndroidSettingsCatalog
import com.simplecityapps.shuttle.ui.screens.settings.model.SettingsDestination
import com.simplecityapps.shuttle.ui.screens.sources.SourcesScenarios
import com.simplecityapps.shuttle.ui.screens.sources.sourcesContent
import com.simplecityapps.shuttle.ui.theme.AppThemeState
import com.simplecityapps.shuttle.ui.theme.S2AppTheme
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Records the settings screens at phone size into `docs/design/settings/` for review (#378). A no-op
 * under plain `testDebugUnitTest`; record with
 * `./gradlew :android:app:recordRoborazziDebug --tests '*SettingsScreenshotTest*'`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SettingsScreenshotTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    // Skip the whole render (#538) unless Roborazzi is recording or verifying;
    // verifyRoborazziDebug still renders every board on every landing.
    @Before
    fun skipUnlessRoborazziActive() = assumeTrue(roborazziSystemPropertyTaskType().isEnabled())

    private fun shot(
        name: String,
        theme: AppThemeState = AppThemeState(theme = ThemeMode.Light),
        content: @Composable () -> Unit
    ) {
        composeTestRule.setContent { S2AppTheme(theme, content) }
        composeTestRule.waitForIdle()
        composeTestRule.onRoot().captureRoboImage(
            filePath = File(shotsDir, "$name.png").path,
            roborazziOptions = DocsDesignRoborazziOptions
        )
    }

    private fun destination(
        destination: SettingsDestination,
        uiState: SettingsUiState = SettingsUiState(),
        leadingContent: LazyListScope.() -> Unit = {}
    ): @Composable () -> Unit = {
        SettingsDestinationScreen(
            screen = AndroidSettingsCatalog.screen(destination),
            uiState = uiState,
            onNavigateUp = {},
            onSwitchChange = { _, _ -> },
            onChoiceSelect = { _, _ -> },
            onSliderChange = { _, _ -> },
            onAction = {},
            onOpenLink = {},
            versionName = "2026.09.25",
            leadingContent = leadingContent
        )
    }

    @Test
    fun root() = shot("root") { SettingsRootScreen(uiState = SettingsScenarios.equalizerOn, pro = SettingsProState.Upsell, onNavigateUp = {}, onOpenDestination = {}, onOpenPro = {}) }

    /** Play hasn't answered yet: the Pro row shows just its title, with no copy to flash at a purchaser. */
    @Test
    fun rootChecking() = shot("root-checking") { SettingsRootScreen(uiState = SettingsScenarios.equalizerOn, pro = SettingsProState.Neutral, onNavigateUp = {}, onOpenDestination = {}, onOpenPro = {}) }

    @Test
    fun rootPro() = shot("root-pro") { SettingsRootScreen(uiState = SettingsScenarios.darkPureBlack, pro = SettingsProState.Owned, onNavigateUp = {}, onOpenDestination = {}, onOpenPro = {}) }

    @Test
    fun appearance() = shot("appearance", content = destination(SettingsDestination.Appearance, SettingsScenarios.darkPureBlack))

    @Test
    fun appearanceDark() = shot("appearance-dark", AppThemeState(theme = ThemeMode.Dark), destination(SettingsDestination.Appearance))

    @Test
    fun playbackAndSound() = shot("playback-and-sound", content = destination(SettingsDestination.PlaybackAndSound))

    @Test
    fun sources() = shot(
        "sources",
        content = destination(SettingsDestination.Sources) { sourcesContent(SourcesScenarios.configured, SourcesScenarios.noActions, now = SourcesScenarios.now) }
    )

    /** The catalog's own Sources rows, below the source list the full screen leads with. */
    @Test
    fun sourcesStreamingQuality() = shot(
        "sources-streaming-quality",
        content = destination(SettingsDestination.Sources, SettingsScenarios.streamingCappedOnMobileData)
    )

    @Test
    fun library() = shot("library", content = destination(SettingsDestination.Library, SettingsScenarios.scannedWeekly))

    @Test
    fun privacy() = shot("privacy", content = destination(SettingsDestination.Privacy))

    @Test
    fun about() = shot("about", content = destination(SettingsDestination.About))

    @Test
    fun equalizer() = shot("equalizer") { EqualizerScenario() }

    /** Dark and at the narrowest common phone width, where the eleven sliders have the least room. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun equalizerDarkNarrow() = shot("equalizer-dark-narrow", AppThemeState(theme = ThemeMode.Dark)) { EqualizerScenario() }

    /** A tablet-width landscape window, where the bands spread across the row instead of bunching left. */
    @Test
    @Config(qualifiers = "w1024dp-h768dp-mdpi")
    fun equalizerWide() = shot("equalizer-wide") { EqualizerScenario() }

    @Composable
    private fun EqualizerScenario() {
        val preset = Equalizer.Presets.bassBoost
        val bands = preset.bands.map { EqualizerBandState(it.centerFrequency, it.gain.toFloat()) }
        val response = ComputeFrequencyResponse(DefaultEqualizerFrequencyResponse())(bands, preampGainDb = 3f, outputSampleRateHz = null)
        EqualizerScreen(
            uiState = EqualizerUiState(
                enabled = true,
                selectedPreset = preset,
                bands = bands,
                preampGainDb = 3f,
                frequencyResponse = response.points,
                headroomAttenuationDb = response.headroomAttenuationDb
            ),
            onNavigateUp = {},
            onEnabledChange = {},
            onPresetSelect = {},
            onBandGainChange = { _, _ -> },
            onBandGainChangeFinished = {},
            onPreampGainChange = {}
        )
    }

    @Test
    fun excludedSongs() = shot("excluded-songs") {
        ExcludedSongsScreen(
            uiState = ExcludedSongsUiState(
                songs = sampleSongs(2).map { it.copy(blacklisted = true) },
                loading = false
            ),
            onNavigateUp = {},
            onInclude = {},
            onIncludeAll = {}
        )
    }

    @Test
    fun downloads() = shot("downloads") {
        DownloadsScreen(
            uiState = DownloadsUiState(
                albums = sampleSongs(3).mapIndexed { index, song ->
                    DownloadedAlbum(
                        key = "album-$index",
                        name = song.album,
                        artist = song.friendlyArtistName,
                        songCount = 8 + index,
                        bytes = (60L + index * 25) * 1_000_000,
                        cover = song
                    )
                },
                storageBytes = 240_000_000,
                loading = false
            ),
            onNavigateUp = {},
            onRemoveAll = {},
            onRemoveAlbum = {},
            onOpenAlbum = {}
        )
    }

    private companion object {
        val shotsDir: File by lazy {
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .first { File(it, "gradlew").exists() && File(it, "docs/design").isDirectory }
                .resolve("docs/design/settings")
        }
    }
}
