package com.simplecityapps.shuttle.ui.screens.sources.servers

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Android 17's local-network permission: at targetSdk 37 any connection to a LAN address needs it at runtime.
 * Below that target the system grants it implicitly with INTERNET, and the docs say not to request it, so every
 * check here is a no-op until targetSdk reaches [GATING_SDK].
 */
object LocalNetworkPermission {
    const val NAME = "android.permission.ACCESS_LOCAL_NETWORK"
    const val GATING_SDK = 37

    /** Whether the permission is enforced for this app: running on Android 17+ and targeting it. */
    fun isEnforced(context: Context): Boolean = isEnforced(Build.VERSION.SDK_INT, context.applicationInfo.targetSdkVersion)

    fun isEnforced(deviceSdk: Int, targetSdk: Int): Boolean = deviceSdk >= GATING_SDK && targetSdk >= GATING_SDK

    fun isGranted(context: Context): Boolean = ContextCompat.checkSelfPermission(context, NAME) == PackageManager.PERMISSION_GRANTED
}
