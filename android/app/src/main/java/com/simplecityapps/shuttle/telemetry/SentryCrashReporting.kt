package com.simplecityapps.shuttle.telemetry

import android.app.Application
import android.os.Build
import android.util.Log
import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import com.simplecityapps.shuttle.BuildConfig
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.core.SentryAndroidOptions
import timber.log.Timber

/**
 * Sentry crash, ANR and logged-error reporting. Not started until the user allows crash reporting
 * ([TelemetryConsentGate]), and closed again if they turn it off, which uninstalls its crash handler. Without a DSN
 * (local builds, tests) it never starts at all, nor in a debug build or on a test device, whose crashes and ANRs would
 * outrank real users'. To test the integration there: `adb shell setprop log.tag.ShuttleSentry DEBUG`.
 */
@SingleIn(AppScope::class)
class SentryCrashReporting @Inject constructor(
    private val application: Application
) : CrashReportingSdk {
    @Volatile
    private var enabled = false

    private val errorFilter = SentryErrorFilter()

    // Decided before Sentry starts, not in `beforeSend`, which sessions and native crashes don't go through
    private val reportsFromHere by lazy {
        shouldReport(
            debug = BuildConfig.DEBUG,
            testDevice = isTestDevice(Build.FINGERPRINT, Build.HARDWARE, Build.MODEL, Build.PRODUCT, Build.SUPPORTED_ABIS.toList()),
            override = Log.isLoggable(OVERRIDE_TAG, Log.DEBUG)
        )
    }

    @Volatile
    private var queueSize: String? = null

    /** Tags every later event with the queue's size [bucket]; kept so a Sentry started later (consent) gets it too. */
    fun setQueueSize(bucket: String) {
        queueSize = bucket
        Sentry.configureScope { scope -> scope.setTag(QUEUE_SIZE_TAG, bucket) }
    }

    @Synchronized
    override fun setEnabled(enabled: Boolean) {
        if (BuildConfig.SENTRY_DSN.isBlank() || !reportsFromHere || enabled == this.enabled) return
        this.enabled = enabled
        if (enabled) {
            try {
                SentryAndroid.init(application, ::configure)
                queueSize?.let(::setQueueSize)
                Breadcrumbs.sink = { category, message ->
                    Sentry.addBreadcrumb(
                        Breadcrumb().apply {
                            this.category = category
                            this.message = message
                        }
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to initialise Sentry")
            }
        } else {
            Breadcrumbs.sink = null
            Sentry.close()
        }
    }

    private fun configure(options: SentryAndroidOptions) {
        options.dsn = BuildConfig.SENTRY_DSN
        options.environment = if (BuildConfig.DEBUG) "development" else "production"
        options.release = "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
        options.isDebug = BuildConfig.DEBUG
        options.setDiagnosticLevel(if (BuildConfig.DEBUG) SentryLevel.DEBUG else SentryLevel.ERROR)
        options.isAnrEnabled = true
        options.isEnableAutoSessionTracking = true
        // Errors only: no tracing or profiling, and no user identity
        options.isSendDefaultPii = false
        options.setTag("build_channel", buildChannel(installerPackage(), BuildConfig.DEBUG))
        // Belt and braces: an event raised while the SDK closes after an opt-out is dropped
        options.beforeSend = SentryOptions.BeforeSendCallback { event, _ ->
            event.takeIf { enabled && errorFilter.allows(it) }?.let(::scrub)
        }
        options.beforeBreadcrumb = SentryOptions.BeforeBreadcrumbCallback { breadcrumb, _ -> scrub(breadcrumb) }
    }

    private fun installerPackage(): String? = try {
        if (Build.VERSION.SDK_INT >= 30) {
            application.packageManager.getInstallSourceInfo(application.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            application.packageManager.getInstallerPackageName(application.packageName)
        }
    } catch (e: Exception) {
        null
    }

    internal companion object {
        private const val PLAY_STORE = "com.android.vending"
        private const val QUEUE_SIZE_TAG = "queue_size"
        private const val OVERRIDE_TAG = "ShuttleSentry"

        fun shouldReport(
            debug: Boolean,
            testDevice: Boolean,
            override: Boolean
        ): Boolean = override || (!debug && !testDevice)

        /** An emulator, or a robot posing as a phone. Takes the `Build` values as arguments so it can be tested on the JVM. */
        fun isTestDevice(
            fingerprint: String,
            hardware: String,
            model: String,
            product: String,
            abis: List<String>
        ): Boolean {
            val emulator = fingerprint.startsWith("generic") ||
                listOf("sdk_gphone", "emulator").any(fingerprint::contains) ||
                hardware in setOf("goldfish", "ranchu") ||
                listOf("sdk_gphone", "Emulator", "Android SDK built for", "ATD built for").any(model::contains) ||
                product.startsWith("sdk_")
            // Every real Pixel phone is ARM only. Chromebooks are x86 too, but name themselves "Google Pixelbook"
            val robotPosingAsPixel = model.startsWith("Pixel ") && "x86_64" in abis
            return emulator || robotPosingAsPixel
        }

        /** Where this build came from: the Play Store (any track, closed testing included), a debug build, or a sideload. */
        fun buildChannel(
            installer: String?,
            debug: Boolean
        ): String = when {
            debug -> "debug"
            installer == PLAY_STORE -> "play"
            else -> "sideload"
        }

        private fun scrubText(text: String?) = text?.let(TelemetryScrubber::scrub)

        // Strings, and strings inside maps and lists, which is all a tag, extra, context or request field holds
        private fun scrubValue(value: Any?): Any? = when (value) {
            is String -> TelemetryScrubber.scrub(value)
            is Map<*, *> -> value.mapValues { scrubValue(it.value) }
            is List<*> -> value.map(::scrubValue)
            else -> value
        }

        /**
         * Takes addresses, hosts, paths and credentials out of everything the event carries as text
         * ([TelemetryScrubber]), as iOS's `beforeSend` does: an exception message can carry a server's URL, and a
         * request, tag, context or breadcrumb can too.
         */
        fun scrub(event: SentryEvent): SentryEvent {
            event.message?.let { message ->
                message.formatted = scrubText(message.formatted)
                message.message = scrubText(message.message)
                message.params = message.params?.map(TelemetryScrubber::scrub)
            }
            event.exceptions?.forEach { exception -> exception.value = scrubText(exception.value) }
            event.request?.let { request ->
                request.url = scrubText(request.url)
                // The scrubber matches Subsonic's single-letter params only after a `?` or `&`, which a bare query lacks
                request.queryString = request.queryString?.let { TelemetryScrubber.scrub("?$it").removePrefix("?") }
                request.fragment = scrubText(request.fragment)
                request.cookies = scrubText(request.cookies)
                request.data = scrubValue(request.data)
                request.headers = request.headers?.mapValues { scrubText(it.value).orEmpty() }?.toMutableMap()
            }
            event.tags = event.tags?.mapValues { scrubText(it.value).orEmpty() }?.toMutableMap()
            event.extras = event.extras?.mapValues { scrubValue(it.value) }?.toMutableMap()
            // Typed contexts (device, os, app) hold no user text; only free-form ones can
            event.contexts.entrySet().toList().forEach { (key, value) ->
                if (value is String || value is Map<*, *> || value is List<*>) event.contexts.put(key, scrubValue(value))
            }
            event.breadcrumbs?.forEach(::scrub)
            return event
        }

        fun scrub(breadcrumb: Breadcrumb): Breadcrumb {
            breadcrumb.message = scrubText(breadcrumb.message)
            breadcrumb.data.entries.toList().forEach { (key, value) -> breadcrumb.setData(key, scrubValue(value)) }
            return breadcrumb
        }
    }
}

/**
 * Sends each logged error to Sentry as a handled event, and lower-priority logs that carry a throwable as breadcrumbs.
 * Text is scrubbed in [SentryCrashReporting.scrub], connectivity noise and repeats are dropped by [SentryErrorFilter].
 * A no-op while Sentry isn't running.
 */
class SentryBreadcrumbTree : Timber.Tree() {
    override fun log(
        priority: Int,
        tag: String?,
        message: String,
        t: Throwable?
    ) {
        if (t == null) return
        if (priority >= Log.ERROR) {
            Sentry.captureException(t) { scope ->
                scope.setExtra("log_message", message)
                (t as? RemoteServiceHttpError)?.tags()?.forEach(scope::setTag)
            }
        } else {
            Sentry.addBreadcrumb(
                Breadcrumb.error(TelemetryScrubber.scrub("tag: $tag, message: $message, throwable: ${t.message}"))
            )
        }
    }
}

/** The status and route of a failed server request, as tags: the scrubber takes a path in the text for a file's. */
internal fun RemoteServiceHttpError.tags(): Map<String, String> = buildMap {
    put("http_status", httpStatusCode.value.toString())
    path?.let { put("http_route", route(it)) }
}

// Only known words are kept, since a server's base path is the user's own naming. No slashes, or it would be scrubbed.
private fun route(path: String): String = path.split('/').filter { it.isNotEmpty() }
    .joinToString(" ") { segment -> segment.takeIf { it.lowercase() in ROUTE_WORDS } ?: "*" }

private val ROUTE_WORDS = setOf(
    "all", "audio", "authenticatebyname", "authenticatewithquickconnect", "download", "emby", "favoriteitems", "identity",
    "images", "info", "instantmix", "items", "library", "metadata", "move", "music", "playbackinfo", "playeditems", "playing",
    "playlists", "progress", "public", "quickconnect", "sections", "sessions", "stopped", "stream", "system", "timeline",
    "transcode", "universal", "userplayeditems", "users", "views",
)
