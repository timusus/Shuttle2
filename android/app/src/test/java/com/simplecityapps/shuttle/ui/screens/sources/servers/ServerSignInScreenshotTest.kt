package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyTaskType
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.server.ServerOrigin
import com.simplecityapps.shuttle.settings.ThemeMode
import com.simplecityapps.shuttle.ui.DocsDesignRoborazziOptions
import com.simplecityapps.shuttle.ui.screens.sources.OnboardingScreenshotTest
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
 * Records the sign-in's failed state, the Plex PIN wait and the unreachable-server step into
 * `docs/design/onboarding/`. A no-op under plain `testDebugUnitTest`; record with
 * `./gradlew :android:app:recordRoborazziDebug --tests '*ServerSignInScreenshotTest*'`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ServerSignInScreenshotTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun skipUnlessRoborazziActive() = assumeTrue(roborazziSystemPropertyTaskType().isEnabled())

    private fun shot(name: String, uiState: ServerSignInUiState) {
        composeTestRule.setContent {
            S2AppTheme(AppThemeState(theme = ThemeMode.Light)) {
                Surface(Modifier.fillMaxSize()) {
                    ServerSignInForm(
                        uiState,
                        ServerSignInActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _, _ -> }, {}, {}, {}, {}, {}, {}, {}),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onRoot().captureRoboImage(
            filePath = File(OnboardingScreenshotTest.shotsDir, "$name.png").path,
            roborazziOptions = DocsDesignRoborazziOptions,
        )
    }

    @Test
    fun signInFailed() = shot("server-sign-in-failed", serverSignInFailed("An error occurred. (401)"))

    @Test
    fun unencryptedAddress() = shot(
        "server-sign-in-unencrypted",
        ServerSignInUiState(MediaProviderType.Jellyfin, step = ServerSignInStep.UnencryptedAddress(ServerOrigin.of("music.example.com", 8096))),
    )

    @Test
    fun otherServerType() = shot("server-sign-in-other-type", serverSignInOtherType(MediaProviderType.Emby))

    @Test
    fun quickConnectNoAnswer() = shot("server-sign-in-quick-connect-no-answer", quickConnectLine(QuickConnectAvailability.NoAnswer))

    @Test
    fun quickConnectTurnedOff() = shot("server-sign-in-quick-connect-turned-off", quickConnectLine(QuickConnectAvailability.TurnedOff))

    private fun quickConnectLine(availability: QuickConnectAvailability) = serverSignInForm(form = ServerSignInForm(address = "http://music.example.com:8096"), quickConnect = availability)

    @Test
    fun plexPinWait() = shot("plex-pin-wait", serverSignInAwaitingPin())

    @Test
    fun plexServerUnreachable() = shot("plex-server-unreachable", serverSignInServerUnreachable(canChooseAnother = true))

    @Test
    fun plexServerUnreachableAddressError() = shot("plex-server-unreachable-address-error", serverSignInServerUnreachable(address = "http://203.0.113.9", addressError = PlexAddressError.Unencrypted))
}
