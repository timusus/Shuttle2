package com.simplecityapps.shuttle.ui.screens.sources.servers

import io.kotest.matchers.shouldBe
import org.junit.Test

class LocalNetworkPermissionTest {
    @Test
    fun `enforced from Android 17`() {
        LocalNetworkPermission.isEnforced(deviceSdk = 37) shouldBe true
        LocalNetworkPermission.isEnforced(deviceSdk = 36) shouldBe false
    }
}
