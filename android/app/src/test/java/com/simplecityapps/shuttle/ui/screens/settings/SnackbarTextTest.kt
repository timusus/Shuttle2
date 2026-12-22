package com.simplecityapps.shuttle.ui.screens.settings

import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SnackbarTextTest {
    private val resources = RuntimeEnvironment.getApplication().resources

    @Test
    fun `a successful debug log share shows no snackbar`() {
        snackbarText(resources, SettingsUiEvent.DebugLogsShared(ShareDebugLogsResult.Shared)) shouldBe null
    }

    @Test
    fun `sharing with no logs explains why`() {
        snackbarText(resources, SettingsUiEvent.DebugLogsShared(ShareDebugLogsResult.Empty)) shouldBe
            resources.getString(com.simplecityapps.shuttle.R.string.settings_logging_logs_empty)
    }
}
