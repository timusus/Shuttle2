package com.simplecityapps.shuttle.ui.screens.paywall

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyTaskType
import com.simplecityapps.shuttle.settings.ThemeMode
import com.simplecityapps.shuttle.ui.DocsDesignRoborazziOptions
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
 * Records the S2 Pro paywall at phone size into `docs/design/paywall/` for review (#380). A no-op
 * under plain `testDebugUnitTest`; record with
 * `./gradlew :android:app:recordRoborazziDebug --tests '*PaywallScreenshotTest*'`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PaywallScreenshotTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    // Skip the whole render (#538) unless Roborazzi is recording or verifying;
    // verifyRoborazziDebug still renders every board on every landing.
    @Before
    fun skipUnlessRoborazziActive() = assumeTrue(roborazziSystemPropertyTaskType().isEnabled())

    private fun shot(
        name: String,
        uiState: PaywallUiState
    ) {
        composeTestRule.setContent {
            S2AppTheme(AppThemeState(theme = ThemeMode.Light)) {
                PaywallScreen(
                    uiState = uiState,
                    onClose = {},
                    onPurchase = {},
                    onRestore = {},
                    onRedeemCode = {},
                    onRetry = {},
                    onManageSubscription = {},
                    onStartTrial = {},
                    onOpenPrivacyPolicy = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onRoot().captureRoboImage(
            filePath = File(shotsDir, "$name.png").path,
            roborazziOptions = DocsDesignRoborazziOptions
        )
    }

    @Test
    fun free() = shot("free", PaywallScenarios.free)

    @Test
    fun sale() = shot("sale", PaywallScenarios.sale)

    @Test
    fun trial() = shot("trial", PaywallScenarios.trial)

    @Test
    fun pro() = shot("pro", PaywallScenarios.pro)

    @Test
    fun subscriber() = shot("subscriber", PaywallScenarios.subscriber)

    @Test
    fun pricesUnavailable() = shot("prices-unavailable", PaywallScenarios.pricesUnavailable)

    @Test
    fun pending() = shot("pending", PaywallScenarios.pending)

    private companion object {
        val shotsDir: File by lazy {
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .first { File(it, "gradlew").exists() && File(it, "docs/design").isDirectory }
                .resolve("docs/design/paywall")
        }
    }
}
