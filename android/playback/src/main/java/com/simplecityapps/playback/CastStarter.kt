package com.simplecityapps.playback

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import com.simplecityapps.shuttle.persistence.DeviceLocalStore
import com.simplecityapps.shuttle.settings.Setting
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Attaches Cast to [appPlayer] once the app first comes to the foreground ([startInForeground]), or once the playback
 * service starts in a process with no activity ([startForSession]) while the last process was still casting:
 * whichever comes first, on a main-thread message of its own, so it's never part of the application's, the
 * activity's or the service's start. Any other background process (Android Auto, a media button, a library scan)
 * never sets Cast up. A Cast session left running resumes once it's attached.
 */
@SingleIn(AppScope::class)
class CastStarter
@Inject
constructor(
    private val appPlayer: AppPlayer,
    deviceLocalStore: DeviceLocalStore
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wasCasting = deviceLocalStore.preference(WasCasting)

    private var attached = false

    /** Attaches Cast once the first activity starts. */
    fun startInForeground(application: Application) {
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    application.unregisterActivityLifecycleCallbacks(this)
                    attachSoon()
                }

                override fun onActivityCreated(
                    activity: Activity,
                    savedInstanceState: Bundle?
                ) {}

                override fun onActivityResumed(activity: Activity) {}

                override fun onActivityPaused(activity: Activity) {}

                override fun onActivityStopped(activity: Activity) {}

                override fun onActivitySaveInstanceState(
                    activity: Activity,
                    outState: Bundle
                ) {}

                override fun onActivityDestroyed(activity: Activity) {}
            }
        )
    }

    /** Attaches Cast for the playback service's session, if the last process left playback on a Cast receiver. */
    fun startForSession() {
        if (wasCasting.value) attachSoon()
    }

    /** Attaches Cast on a main-thread message of its own. Attaching more than once changes nothing. */
    private fun attachSoon() {
        mainHandler.post(::attach)
    }

    private fun attach() {
        if (attached) return
        attached = true
        appPlayer.attachCast()
        // A session already remote when Cast attaches reports no change, so record it now.
        record(appPlayer.deviceInfo)
        appPlayer.addListener(
            object : Player.Listener {
                override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = record(deviceInfo)
            }
        )
    }

    private fun record(deviceInfo: DeviceInfo) {
        val remote = deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
        if (wasCasting.value != remote) wasCasting.value = remote
    }

    companion object {
        /** Whether playback was last seen on a Cast receiver, so a headless start can resume its session. */
        val WasCasting = Setting.boolean("cast_was_remote", false)
    }
}
