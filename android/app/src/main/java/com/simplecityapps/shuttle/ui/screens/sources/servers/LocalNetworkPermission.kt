package com.simplecityapps.shuttle.ui.screens.sources.servers

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Android 17's local-network permission: any connection to a LAN address needs it. The system grants it implicitly only
 * to apps below targetSdk 37 that don't declare it, and ours does, so it is requested at runtime whatever the target.
 */
object LocalNetworkPermission {
    const val NAME = "android.permission.ACCESS_LOCAL_NETWORK"
    const val GATING_SDK = 37

    fun isEnforced(context: Context): Boolean = isEnforced(Build.VERSION.SDK_INT)

    fun isEnforced(deviceSdk: Int): Boolean = deviceSdk >= GATING_SDK

    fun isGranted(context: Context): Boolean = ContextCompat.checkSelfPermission(context, NAME) == PackageManager.PERMISSION_GRANTED
}
