package com.simplecityapps.shuttle.ui.screens.sources.servers

import io.kotest.matchers.shouldBe
import org.junit.Test

class LocalNetworkPermissionTest {
    @Test
    fun `the permission is enforced only on Android 17 when targeting it`() {
        LocalNetworkPermission.isEnforced(deviceSdk = 37, targetSdk = 37) shouldBe true
        LocalNetworkPermission.isEnforced(deviceSdk = 37, targetSdk = 36) shouldBe false
        LocalNetworkPermission.isEnforced(deviceSdk = 36, targetSdk = 37) shouldBe false
    }
}
