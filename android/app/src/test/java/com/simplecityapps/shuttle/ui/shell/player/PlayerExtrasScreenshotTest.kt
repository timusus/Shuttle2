package com.simplecityapps.shuttle.ui.shell.player

import androidx.activity.ComponentActivity
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyTaskType
import com.simplecityapps.shuttle.ui.DocsDesignRoborazziOptions
import com.simplecityapps.shuttle.ui.SampleArtworkCoil
import com.simplecityapps.shuttle.ui.actions.LyricLine
import com.simplecityapps.shuttle.ui.actions.Lyrics
import com.simplecityapps.shuttle.ui.actions.LyricsSource
import com.simplecityapps.shuttle.ui.settlingClock
import com.simplecityapps.shuttle.ui.shell.AppShellRobot
import com.simplecityapps.shuttle.ui.shell.PhoneSystemBars
import com.simplecityapps.shuttle.ui.shell.classicalShellQueue
import com.simplecityapps.shuttle.ui.shell.sampleShellQueue
import com.simplecityapps.shuttle.ui.shell.windowInfo
import java.io.File
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Records Now Playing's extras on a phone into `docs/design/player-extras/` for review (#377, #400):
 * the artwork scheme under three contrasting covers and a dark one, the sleep timer and Playback & sound. A no-op
 * under plain `testDebugUnitTest`; record with
 * `./gradlew :android:app:recordRoborazziDebug --tests '*PlayerExtrasScreenshotTest*'`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PlayerExtrasScreenshotTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val robot = AppShellRobot(composeTestRule)

    // Skip the whole render (#538) unless Roborazzi is recording or verifying;
    // verifyRoborazziDebug still renders every board on every landing.
    @Before
    fun skipUnlessRoborazziActive() = assumeTrue(roborazziSystemPropertyTaskType().isEnabled())

    @Before
    fun installSampleArtwork() = SampleArtworkCoil.install(ApplicationProvider.getApplicationContext())

    @After
    fun uninstallSampleArtwork() = SampleArtworkCoil.uninstall()

    // ArtworkTheme animates the colour scheme via a spring (animateColorScheme) on every Now
    // Playing render. It's a spring, not a fixed-duration tween, so plain waitForIdle() can chase
    // it past a loaded host's real-time idle budget (AppNotIdleException, #532): pause the clock
    // and step it forward a fixed amount instead of waiting for exact rest.
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shot(name: String) {
        composeTestRule.settlingClock()
        captureScreenRoboImage(
            filePath = File(shotsDir, "$name.png").path,
            roborazziOptions = DocsDesignRoborazziOptions,
        )
    }

    private fun nowPlaying(playing: Int) {
        robot.setContent(queue = sampleShellQueue(size = 16, playing = playing), window = windowInfo(411, 891), systemBars = PhoneSystemBars)
        robot.tapMiniPlayer()
    }

    @Test
    fun artworkSchemes() {
        nowPlaying(ArtworkCovers.first())
        ArtworkCovers.forEachIndexed { index, playing ->
            robot.setQueue(sampleShellQueue(size = 16, playing = playing))
            shot("now-playing-artwork-${index + 1}")
        }
    }

    @Test
    fun darkArtworkScheme() {
        nowPlaying(DarkCover)
        shot("now-playing-artwork-dark")
    }

    @Test
    fun mutedArtworkScheme() {
        nowPlaying(MutedCover)
        shot("now-playing-artwork-muted")
    }

    @Test
    fun lyricsButton() {
        nowPlaying(ArtworkCovers.first())
        shot("lyrics-button-none")
        (ArtworkCovers + DarkCover + MutedCover).zip(listOf("1", "2", "3", "dark", "muted")).forEach { (playing, name) ->
            robot.setQueue(queueWithLyrics(playing))
            shot("lyrics-button-$name")
        }
    }

    @Test
    @Config(fontScale = 2f)
    fun lyricsButtonLargestText() {
        lyricsButtonShot("lyrics-button-largest-text", windowInfo(411, 891))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun lyricsButtonTablet() {
        lyricsButtonShot("lyrics-button-tablet", windowInfo(1280, 800))
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun lyricsButtonLandscape() {
        lyricsButtonShot("lyrics-button-landscape", windowInfo(891, 411))
    }

    @Test
    fun lyricsButtonTabletop() {
        // A separating horizontal hinge across the middle, in window pixels.
        val hinge = HingeInfo(bounds = Rect(0f, 889f, 822f, 893f), isFlat = false, isVertical = false, isSeparating = true, isOccluding = false)
        lyricsButtonShot("lyrics-button-tabletop", windowInfo(411, 891, Posture(isTabletop = true, hingeList = listOf(hinge))))
    }

    private fun lyricsButtonShot(
        name: String,
        window: WindowAdaptiveInfo,
    ) {
        robot.setContent(queue = queueWithLyrics(ArtworkCovers.first()), window = window, systemBars = PhoneSystemBars)
        robot.tapMiniPlayer()
        robot.assertLyricsIcon(shown = true)
        shot(name)
    }

    private fun queueWithLyrics(playing: Int) = sampleShellQueue(size = 16, playing = playing)
        .copy(lyrics = Lyrics("Streetlights count the hours down", LyricsSource.Embedded))

    @Test
    fun classicalNowPlaying() {
        nowPlaying(ArtworkCovers[0])
        robot.setQueue(classicalShellQueue())
        shot("now-playing-classical")
    }

    @Test
    fun classicalMiniPlayer() {
        robot.setContent(queue = classicalShellQueue(), window = windowInfo(411, 891), systemBars = PhoneSystemBars)
        shot("mini-player-classical")
    }

    @Test
    fun classicalTwoMovements() {
        nowPlaying(ArtworkCovers[0])
        robot.setQueue(classicalShellQueue(movements = 2, playing = 0))
        shot("now-playing-classical-2-movements")
    }

    @Test
    fun classicalTwelveMovements() {
        nowPlaying(ArtworkCovers[0])
        robot.setQueue(classicalShellQueue(movements = 12, playing = 5))
        shot("now-playing-classical-12-movements")
    }

    @Test
    fun classicalManyMovements() {
        nowPlaying(ArtworkCovers[0])
        robot.setQueue(classicalShellQueue(movements = 30, playing = 12))
        shot("now-playing-classical-30-movements")
    }

    @Test
    fun classicalMovementList() {
        nowPlaying(ArtworkCovers[0])
        robot.setQueue(classicalShellQueue())
        composeTestRule.onNodeWithText("II of IV", substring = true).performClick()
        composeTestRule.onNodeWithText("Scherzo").assertIsDisplayed()
        shot("now-playing-classical-movements")
    }

    @Test
    fun classicalMovementListSplitFinale() {
        nowPlaying(ArtworkCovers[0])
        robot.setQueue(classicalShellQueue(movements = 7, playing = 4, splitFinale = true))
        composeTestRule.onNodeWithText("IV of IV", substring = true).performClick()
        composeTestRule.onNodeWithText("Allegro, part 2").assertIsDisplayed()
        shot("now-playing-classical-movements-split-finale")
    }

    @Test
    fun sleepTimer() {
        nowPlaying(ArtworkCovers[0])
        robot.tapPanelButton(NowPlayingPanel.SleepTimer)
        shot("sleep-timer-new")
        robot.tapText("Start timer")
        shot("sleep-timer-running")
    }

    @Test
    @Config(fontScale = 1.3f)
    fun sleepTimerLargeText() {
        nowPlaying(ArtworkCovers[0])
        robot.tapPanelButton(NowPlayingPanel.SleepTimer)
        composeTestRule.onNodeWithText("Start timer").performScrollTo()
        shot("sleep-timer-new-large-text")
    }

    @Test
    @Config(fontScale = 2f)
    fun sleepTimerLargestText() {
        nowPlaying(ArtworkCovers[0])
        robot.tapPanelButton(NowPlayingPanel.SleepTimer)
        composeTestRule.onNodeWithText("Start timer").performScrollTo()
        shot("sleep-timer-new-largest-text")
    }

    @Test
    fun playbackAndSound() {
        nowPlaying(ArtworkCovers[1])
        robot.setQueue(sampleShellQueue(size = 16, playing = ArtworkCovers[1]).copy(playbackSpeed = 1.25f))
        shot("playback-speed-bar")
        robot.tapPanelButton(NowPlayingPanel.PlaybackSound)
        shot("playback-sound")
    }

    @Test
    fun syncedLyrics() {
        openSyncedLyrics()
        shot("synced-lyrics")
    }

    @Test
    @Config(qualifiers = "+night")
    fun syncedLyricsDark() {
        openSyncedLyrics()
        shot("synced-lyrics-dark")
    }

    private fun openSyncedLyrics() {
        val words = listOf(
            "Streetlights count the hours down",
            "Every window keeps a secret",
            "I was waiting by the water",
            "While the last train left the town",
            "",
            "Hold the morning back a little",
            "Let the radio play slow",
            "All the roads that we were given",
            "Lead to places that we know",
            "",
            "Paper boats along the gutter",
            "Carry everything we said",
        )
        val lines = words.mapIndexed { index, text -> LyricLine(index * 10_000L, text) }
        val queue = sampleShellQueue(size = 16, playing = ArtworkCovers[0])
            .copy(lyrics = Lyrics(words.joinToString("\n"), LyricsSource.Online, lines))
        robot.setContent(queue = queue, window = windowInfo(411, 891), systemBars = PhoneSystemBars, progress = PlayerProgress(65_000, 180_000))
        robot.tapMiniPlayer()
        robot.tapPanelButton(NowPlayingPanel.Lyrics)
    }

    private companion object {
        /** Queue positions whose covers seed clearly different schemes: Blue Hours, Cassette Summer and Undertow. */
        val ArtworkCovers = listOf(6, 4, 14)

        /** Night Bus Frequencies: a near-black cover, whose seed the player lifts to a usable tone (#409). */
        const val DarkCover = 1

        /** Smoke Rings: a muted, earthy cover, where a loud ground would outshine the art. */
        const val MutedCover = 7

        val shotsDir: File by lazy {
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .first { File(it, "gradlew").exists() && File(it, "docs/design").isDirectory }
                .resolve("docs/design/player-extras")
        }
    }
}
