import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("com.mikepenz.aboutlibraries.plugin.android")
    id("dev.zacsweers.metro")
    alias(libs.plugins.sentry)
    alias(libs.plugins.play.publisher)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
}

// Local development keys (see [secret]); declared before `android`, which reads them while the script runs
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {

    compileSdk = 37

    defaultConfig {
        applicationId = "com.simplecityapps.shuttle"
        // 24: Compose 1.13, which material3 1.5.0-alpha29 brings in, no longer supports API 23.
        minSdk = 24
        targetSdk = 36
        versionName = versionName()
        versionCode = versionCode()
        vectorDrawables.useSupportLibrary = true
        ndk {
            debugSymbolLevel = "FULL"
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }

        // Crash reporting (Sentry) and product analytics (PostHog). Never committed: each comes from local.properties
        // or a Gradle property (local builds), else an environment variable (CI secrets). Blank, the SDK is never
        // started, so local builds and tests send nothing.
        // A release build (CONFIGURATION=Release) fails when one is blank rather than shipping with telemetry off.
        buildConfigField("String", "SENTRY_DSN", "\"${telemetrySecret("sentry.dsn", "SENTRY_DSN").orEmpty()}\"")
        buildConfigField("String", "POSTHOG_API_KEY", "\"${telemetrySecret("posthog.api.key", "POSTHOG_API_KEY").orEmpty()}\"")
        buildConfigField("String", "POSTHOG_HOST", "\"${telemetrySecret("posthog.host", "POSTHOG_HOST") ?: "https://eu.i.posthog.com"}\"")

        // Last.fm scrobbling (#503): the key and secret ship in the APK (owner decision, 2026-09-27).
        buildConfigField("String", "LASTFM_API_KEY", "\"${secret("LASTFM_API_KEY", "LASTFM_API_KEY").orEmpty()}\"")
        buildConfigField("String", "LASTFM_SHARED_SECRET", "\"${secret("LASTFM_SHARED_SECRET", "LASTFM_SHARED_SECRET").orEmpty()}\"")
    }

    signingConfigs {
        create("release") {
            if (isCiBuild() && isReleaseBuild()) {
                val keystore = file(System.getenv("KEYSTORE_PATH") ?: "./keystore.ks")
                if (!keystore.exists()) {
                    throw Exception("Missing keystore.jks")
                }
                storeFile = keystore
                storePassword = getEnv("KEYSTORE_PASSWORD")
                keyAlias = getEnv("KEYSTORE_ALIAS")
                keyPassword = getEnv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".dev"
            if (isCiBuild()) {
                // We want proguard enabled on CI, so our instrumented tests run on obfuscated code
                isMinifyEnabled = true
                proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro"
                )
            }
        }
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    packaging {
        resources {
            resources.excludes += setOf("META-INF/*.kotlin_module")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    namespace = "com.simplecityapps.shuttle"

    dependencies {
        implementation(fileTree("dir" to "libs", "include" to listOf("*.jar")))

        val composeBom = platform(libs.androidx.compose.bom)
        implementation(composeBom)
        implementation(libs.androidx.activity.ktx)
        implementation(libs.androidx.activity.compose)
        testImplementation(libs.roborazzi)
        testImplementation(libs.roborazzi.compose)
        implementation(libs.kotlinx.collections.immutable)
        implementation(libs.kotlinx.datetime)
        implementation(libs.androidx.material3)
        implementation(libs.androidx.glance.appwidget)
        implementation(libs.androidx.glance.material3)
        implementation("androidx.compose.material:material-icons-extended")

        // Android Studio Preview support
        implementation(libs.androidx.ui.tooling.preview)
        debugImplementation(libs.androidx.ui.tooling)

        implementation(libs.androidx.lifecycle.viewmodel.compose)

        // Navigation 3 and adaptive layouts for the Compose shell (docs/architecture/app-shell.md)
        implementation(libs.androidx.navigation3.runtime)
        implementation(libs.androidx.navigation3.ui)
        implementation(libs.androidx.lifecycle.viewmodel.navigation3)
        implementation(libs.androidx.material3.adaptive)
        implementation(libs.androidx.material3.adaptive.layout)
        implementation(libs.androidx.material3.adaptive.navigation3)
        implementation(libs.metrox.viewmodel.compose)
        implementation(libs.kotlinx.serialization.core)

        // Shuttle Core
        implementation(project(":android:core"))

        // Design system (S2Theme, components, and the debug-only catalogue screen)
        implementation(project(":android:designsystem"))

        // Shuttle Networking
        implementation(project(":android:networking"))

        // TagLib
        implementation(libs.timusus.ktaglib)

        // Shuttle
        implementation(project(":android:domain"))
        // The shared ViewModels, their UI state and strings (iOS port phase 4, #586)
        implementation(project(":android:presentation"))
        implementation(project(":android:downloads"))
        implementation(project(":android:mediaprovider:core"))
        implementation(project(":android:mediaprovider:local"))
        implementation(project(":android:mediaprovider:emby"))
        implementation(project(":android:mediaprovider:jellyfin"))
        implementation(project(":android:mediaprovider:plex"))
        implementation(project(":android:mediaprovider:subsonic"))
        implementation(project(":android:mediaprovider:server"))
        implementation(project(":android:scrobbling"))

        // Shuttle Image Loader
        implementation(project(":android:imageloader"))

        // Shuttle Playback
        implementation(project(":android:playback"))

        // Storage Access Framework Helper
        implementation(project(":android:saf"))

        // Trial
        implementation(project(":android:trial"))

        // AppCompat
        implementation(libs.androidx.appcompat)

        // Material
        implementation(libs.google.material)

        // Leak Canary
        debugImplementation(libs.leakcanary.android)

        // AndroidX Preference: SettingsRepositoriesTest checks the settings still open its file
        testImplementation(libs.androidx.preference.ktx)

        // ChromeCast
        implementation(libs.google.play.services.cast.framework)

        // AndroidX Lifecycle
        implementation(libs.androidx.lifecycle.common.java8)

        // AndroidX Lifecycle
        implementation(libs.androidx.lifecycle.runtime.ktx)
        implementation(libs.androidx.lifecycle.process)

        // Media3 ExoPlayer
        implementation(libs.media3.exoplayer)
        implementation(libs.media3.exoplayerHls)
        // Media3 doesn't publish its FLAC and Opus decoders; support/scripts/build-media3-decoders.sh
        // builds these (16 KB page-aligned) from androidx/media at the catalog's media3 version.
        implementation(files("libs/media3-decoder-flac-1.11.1.aar"))
        implementation(files("libs/media3-decoder-opus-1.11.1.aar"))

        // New fragment manager
        implementation(libs.androidx.fragment.ktx)

        // Coil
        implementation(libs.coil.compose)

        // Drag to reorder in lazy lists (playlist detail)
        implementation(libs.reorderable)

        // Play Core (review api)
        implementation(libs.google.review)
        implementation(libs.google.review.ktx)

        // KotlinX DateTime
        implementation(libs.kotlinx.datetime)
        // Core Library Desugaring - Required for KotlinX DateTime on API < 27
        coreLibraryDesugaring(libs.tools.desugar.jdk.libs)

        // Crash reporting and product analytics, both off until the user opts in (TelemetryConsentGate)
        implementation(libs.sentry.android)
        implementation(libs.posthog.android)

        // Testing
        testImplementation(libs.kotest)
        testImplementation(libs.mockk)
        testImplementation(libs.kotlinx.coroutinesTest)
        testImplementation(libs.robolectric)
        // The sample library: invented names and generated covers for screenshot tests and @Previews
        // (ui/preview). Release compiles against it, for the previews in main source, but never
        // packages it, and R8 does not catch live code that reaches it: keep fixture use inside
        // @Preview functions.
        testImplementation(project(":android:fixtures"))
        // The shared fakes and model builders (createSong, TestMediaActions, ...)
        testImplementation(project(":android:presentation-testing"))
        debugImplementation(project(":android:fixtures"))
        releaseCompileOnly(project(":android:fixtures"))
        testImplementation(libs.androidx.glance.appwidget.testing)
        testImplementation("androidx.compose.ui:ui-test-junit4")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
        debugImplementation(libs.androidx.ui.test.manifest)

        testImplementation(libs.junit)

        // WorkManager
        implementation(libs.androidx.work.runtime.ktx)

        // Reports the Baseline Profile to the benchmarks (ProfileInstallReceiver); Play installs it itself. Sideloads get
        // none while the manifest removes androidx.startup's provider (#913)
        implementation(libs.androidx.profileinstaller)
        baselineProfile(project(":android:baselineprofile"))

        lintChecks(libs.compose.lint.checks)
    }

    buildFeatures.buildConfig = true
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-Xopt-in=kotlin.RequiresOptIn",
            "-Xopt-in=kotlin.time.ExperimentalTime"
        )
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

// The Baseline Profile :android:baselineprofile generates on its managed device (docs/performance/android-startup.md),
// kept in src/release/generated/baselineProfiles and packaged into release builds. Regenerate before each release.
baselineProfile {
    saveInSrc = true
    automaticGenerationDuringBuild = false
}

// The plugin's benchmarkRelease and nonMinifiedRelease build types compile main source, whose previews reach the
// fixtures, as release does; like release, they never package them.
configurations.matching { it.name == "benchmarkReleaseCompileOnly" || it.name == "nonMinifiedReleaseCompileOnly" }.configureEach {
    dependencies.add(project.dependencies.project(":android:fixtures"))
}

// The plugin's build types copy release's signing, whose keystore only release-android has; they're never shipped, so debug signs them
androidComponents {
    onVariants(selector().withBuildType("benchmarkRelease")) { it.signingConfig.setConfig(android.signingConfigs.getByName("debug")) }
    onVariants(selector().withBuildType("nonMinifiedRelease")) { it.signingConfig.setConfig(android.signingConfigs.getByName("debug")) }
}

// Third-party assets no dependency declares, such as the Google Sans Flex font, listed on the licences screen
aboutLibraries {
    collect {
        configPath.set(file("aboutlibraries"))
    }
}

// Uploads the R8 mapping so release stack traces read, but only when CI provides the auth token
sentry {
    val token = System.getenv("SENTRY_AUTH_TOKEN")
    // release-android passes this on a real run, so a blank token cannot silently skip the mapping upload.
    if (providers.gradleProperty("s2.requireSentryUpload").orNull.toBoolean() && token.isNullOrBlank()) {
        throw GradleException("SENTRY_AUTH_TOKEN is blank but s2.requireSentryUpload is set; the R8 mapping would not upload")
    }
    includeProguardMapping = !token.isNullOrEmpty()
    autoUploadProguardMapping = !token.isNullOrEmpty()
    org = "shuttle2"
    projectName = "s2-android"
    authToken = token
    // The app ships native libraries (TagLib, decoders); symbols and sources make their crashes readable
    uploadNativeSymbols = !token.isNullOrEmpty()
    includeNativeSources = !token.isNullOrEmpty()
    // The SDK is declared above, and nothing uses tracing, so no bytecode instrumentation either
    autoInstallation.enabled = false
    tracingInstrumentation.enabled = false
    telemetry = false
}

// Used only by support/scripts/release-android, which passes the service-account file as -PplayCredentials
play {
    providers.gradleProperty("playCredentials").orNull?.let { serviceAccountCredentials.set(file(it)) }
    defaultToAppBundles.set(true)
    track.set("internal")
    releaseStatus.set(com.github.triplet.gradle.androidpublisher.ReleaseStatus.COMPLETED)
    // The version code comes from the tag (-PversionCode), so skip fetching available codes from Play
    resolutionStrategy.set(com.github.triplet.gradle.androidpublisher.ResolutionStrategy.IGNORE)
}

/**
 * A key from local.properties or a Gradle property, else the [envName] environment variable; null when none is set.
 * Release and CI builds read only the environment, so a release never ships a developer's local values.
 */
fun secret(name: String, envName: String): String? {
    val release = System.getenv("CONFIGURATION") == "Release" || System.getenv("CI").toBoolean()
    val value = if (release) {
        System.getenv(envName)
    } else {
        localProperties.getProperty(name) ?: providers.gradleProperty(name).orNull ?: System.getenv(envName)
    }
    return value?.takeIf { it.isNotBlank() }
}

/** [secret], but a Release build (CONFIGURATION=Release, not merely CI, which tests also set) must have a value. */
fun telemetrySecret(name: String, envName: String): String? {
    val value = secret(name, envName)
    if (value == null && System.getenv("CONFIGURATION") == "Release") {
        throw GradleException("$envName is blank or unset; a release build would ship with it missing")
    }
    return value
}

/**
 * Retrieves an Environment Variable, or throws [MissingEnvVarException]
 */
fun getEnv(name: String): String = System.getenv(name) ?: throw MissingEnvVarException(name)

fun isCiBuild(): Boolean = try {
    getEnv("CI").toBoolean()
} catch (e: MissingEnvVarException) {
    println("'CI' Environment Variable not found. This build is presumed to be a non-CI build.")
    false
}

fun isReleaseBuild(): Boolean = try {
    getEnv("CONFIGURATION") == "Release"
} catch (e: MissingEnvVarException) {
    println("'CONFIGURATION' Environment Variable not found. This build is presumed to be a Debug build.")
    false
}

// Tag format: vYYMMDDNN (e.g., v26032801 -> versionCode 26032801, versionName 2026.03.28)
fun getVersionFromGitTag(): Pair<Int, String> {
    // providers.exec (rather than ProcessBuilder) keeps the configuration cache valid: Gradle
    // re-runs the command on each build and invalidates the cache when the tag changes.
    val tag = try {
        providers.exec {
            commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*")
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim().removePrefix("v")
    } catch (_: Exception) {
        null
    } ?: return 1 to "1.0.0"

    val code = tag.toIntOrNull() ?: return 1 to "1.0.0"
    val name = if (tag.length >= 6) {
        val year = "20${tag.substring(0, 2)}"
        val month = tag.substring(2, 4)
        val day = tag.substring(4, 6)
        "$year.$month.$day"
    } else {
        "1.0.0"
    }
    return code to name
}

fun versionName(): String = findProperty("versionName")?.toString() ?: getVersionFromGitTag().second

fun versionCode(): Int = findProperty("versionCode")?.toString()?.toIntOrNull() ?: getVersionFromGitTag().first

roborazzi {
    outputDir.set(layout.projectDirectory.dir("src/test/snapshots/images"))
}

class MissingEnvVarException(private val name: String) : Exception() {
    override val message: String
        get() = "Missing Environment Variable: $name"
}
