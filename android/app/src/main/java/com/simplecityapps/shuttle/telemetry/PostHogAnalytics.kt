package com.simplecityapps.shuttle.telemetry

import android.app.Application
import android.content.Context
import android.os.Build
import com.posthog.PersonProfiles
import com.posthog.PostHog
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import com.simplecityapps.shuttle.BuildConfig
import com.simplecityapps.shuttle.analytics.Analytics
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [Analytics] through PostHog. Set up the first time the user opts in ([TelemetryConsentGate]), then opted in and out
 * as they change their mind; [capture] drops every event while they're opted out. Without an API key (local builds,
 * tests) it never sets up at all.
 */
@SingleIn(AppScope::class)
class PostHogAnalytics @Inject constructor(
    private val application: Application
) : Analytics,
    AnalyticsSdk {
    @Volatile
    private var enabled = false

    @Volatile
    private var setUp = false

    private val _capturing = MutableStateFlow(false)

    /** Super properties registered so far; handed to PostHog once it's set up, since opt-in can come later. */
    private val superProperties = mutableMapOf<String, Any>()

    @Synchronized
    override fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (BuildConfig.POSTHOG_API_KEY.isBlank()) return
        if (enabled) {
            if (!setUp) setUp()
            PostHog.optIn()
        } else if (setUp) {
            PostHog.optOut()
        }
        _capturing.value = enabled && setUp
    }

    override val isCapturing: Boolean get() = enabled && setUp

    override val capturing: StateFlow<Boolean> get() = _capturing

    override fun capture(
        event: String,
        properties: Map<String, Any>
    ) {
        if (isCapturing) {
            PostHog.capture(event, properties = properties)
        }
    }

    @Synchronized
    override fun register(
        name: String,
        value: Any
    ) {
        superProperties[name] = value
        if (setUp) PostHog.register(name, value)
    }

    private fun setUp() {
        val config = PostHogAndroidConfig(
            apiKey = BuildConfig.POSTHOG_API_KEY,
            host = BuildConfig.POSTHOG_HOST
        ).apply {
            captureScreenViews = false
            captureDeepLinks = false
            // Installed/Updated once, Opened and Backgrounded once per foreground each: a session-sized cost
            captureApplicationLifecycleEvents = true
            sessionReplay = false
            debug = BuildConfig.DEBUG
            // Profiles need an identify; it carries only a random install id, so users stay anonymous
            personProfiles = PersonProfiles.ALWAYS
            // The flag-called event would fire on every flag read, and nothing here uses flags
            sendFeatureFlagEvent = false
        }
        PostHogAndroid.setup(application, config)
        identifyOncePerInstall()
        PostHog.register("app_version", BuildConfig.VERSION_NAME)
        PostHog.register("app_version_code", BuildConfig.VERSION_CODE)
        PostHog.register("build_type", if (BuildConfig.DEBUG) "debug" else "release")
        PostHog.register("build_channel", BuildChannel.of(BuildConfig.DEBUG, installerPackageName()).value)
        superProperties.forEach { (name, value) -> PostHog.register(name, value) }
        setUp = true
    }

    // PostHog keeps the identified id itself, so identifying again on later launches would only add a request.
    private fun identifyOncePerInstall() {
        val prefs = application.getSharedPreferences(IDENTITY_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_IDENTIFIED, false)) return
        val id = prefs.getString(KEY_INSTALL_ID, null) ?: UUID.randomUUID().toString()
        PostHog.identify(id)
        prefs.edit().putString(KEY_INSTALL_ID, id).putBoolean(KEY_IDENTIFIED, true).apply()
    }

    private fun installerPackageName(): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        application.packageManager.getInstallSourceInfo(application.packageName).installingPackageName
    } else {
        @Suppress("DEPRECATION")
        application.packageManager.getInstallerPackageName(application.packageName)
    }

    private companion object {
        const val IDENTITY_PREFS = "posthog_identity"
        const val KEY_INSTALL_ID = "install_id"
        const val KEY_IDENTIFIED = "identified"
    }
}
