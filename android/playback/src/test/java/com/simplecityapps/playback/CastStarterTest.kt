package com.simplecityapps.playback

import android.app.Activity
import android.app.Application
import android.os.Looper
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.TestExoPlayerBuilder
import com.simplecityapps.playback.fakes.RecordingFatalErrors
import com.simplecityapps.shuttle.persistence.DeviceLocalStore
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** When Cast is set up: once the app comes to the foreground, or once a headless session starts after casting. */
// Robolectric: real Application via RuntimeEnvironment.getApplication().
@RunWith(RobolectricTestRunner::class)
class CastStarterTest {
    private val application: Application = RuntimeEnvironment.getApplication()

    private val localPlayer: ExoPlayer = TestExoPlayerBuilder(application).build()

    private val deviceLocalStore = DeviceLocalStore(InMemoryKeyValueStore())

    private var castPlayer: FakeCastPlayer? = null

    private var remoteWhenAttached = false

    private val castStarter =
        CastStarter(
            AppPlayer(localPlayer, RecordingFatalErrors()) {
                FakeCastPlayer(localPlayer).also {
                    it.remote = remoteWhenAttached
                    castPlayer = it
                }
            },
            deviceLocalStore
        )

    /** Stands in for the Cast player: plays through the local player, and reports remote while [remote]. */
    private class FakeCastPlayer(player: Player) : ForwardingSimpleBasePlayer(player) {
        var remote = false
            set(value) {
                field = value
                invalidateState()
            }

        override fun getState(): State = super.getState().buildUpon()
            .setDeviceInfo(DeviceInfo.Builder(if (remote) DeviceInfo.PLAYBACK_TYPE_REMOTE else DeviceInfo.PLAYBACK_TYPE_LOCAL).build())
            .build()
    }

    @After
    fun tearDown() {
        localPlayer.release()
    }

    private fun idleMainLooper() = shadowOf(Looper.getMainLooper()).idle()

    private fun leaveLastProcessCasting() {
        deviceLocalStore.preference(CastStarter.WasCasting).value = true
    }

    @Test
    fun `a session started with no activity leaves Cast alone when the last process wasn't casting`() {
        castStarter.startInForeground(application)

        castStarter.startForSession()
        idleMainLooper()

        castPlayer shouldBe null
    }

    @Test
    fun `a session started with no activity after casting sets Cast up, once, on a main thread message of its own`() {
        leaveLastProcessCasting()
        castStarter.startInForeground(application)

        castStarter.startForSession()
        castPlayer shouldBe null

        idleMainLooper()
        val built = castPlayer
        (built != null) shouldBe true

        // The app coming to the foreground later, or the session starting again, doesn't set it up again.
        Robolectric.buildActivity(Activity::class.java).setup()
        castStarter.startForSession()
        idleMainLooper()
        (castPlayer === built) shouldBe true
    }

    @Test
    fun `the app sets Cast up only once an activity starts`() {
        castStarter.startInForeground(application)
        idleMainLooper()
        castPlayer shouldBe null

        Robolectric.buildActivity(Activity::class.java).setup()
        idleMainLooper()
        (castPlayer != null) shouldBe true
    }

    @Test
    fun `playback already on a Cast receiver when Cast attaches is remembered`() {
        remoteWhenAttached = true
        castStarter.startInForeground(application)
        Robolectric.buildActivity(Activity::class.java).setup()
        idleMainLooper()

        deviceLocalStore.preference(CastStarter.WasCasting).value shouldBe true
    }

    @Test
    fun `playback moving to and from a Cast receiver is remembered for the next headless start`() {
        castStarter.startInForeground(application)
        Robolectric.buildActivity(Activity::class.java).setup()
        idleMainLooper()
        val wasCasting = deviceLocalStore.preference(CastStarter.WasCasting)

        castPlayer!!.remote = true
        idleMainLooper()
        wasCasting.value shouldBe true

        castPlayer!!.remote = false
        idleMainLooper()
        wasCasting.value shouldBe false
    }
}
