plugins {
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.metro) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.sentry) apply false
    alias(libs.plugins.play.publisher) apply false
    alias(libs.plugins.aboutlibraries) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
}

buildscript {
    dependencies {
    }
}

// #443: fail on project dependencies the layer rules forbid (ModuleLayers in buildSrc, docs/architecture/layering.md),
// ratcheted by the baseline next to the Konsist ones. Every module's `check` and the architecture tests depend on it.
val verifyModuleLayers = tasks.register<VerifyModuleLayers>("verifyModuleLayers") {
    group = "verification"
    description = "Fails on project dependencies that break the module layer rules (#443)."
    modules.set(subprojects.filter { it.buildFile.exists() }.map { it.path })
    baselineFile.set(layout.projectDirectory.file("android/architecture-tests/src/test/baselines/module-layers.txt"))
    updateBaseline.set(providers.gradleProperty("updateArchitectureBaselines").map { it != "false" }.orElse(false))
}

// Modules whose tests run under Robolectric (they declare it as a dependency).
val robolectricModules = setOf(
    ":android:designsystem",
    ":android:mediaprovider:core",
    ":android:mediaprovider:local",
    ":android:scrobbling",
    ":android:downloads",
    ":android:playback",
    ":android:imageloader",
    ":android:networking",
)

subprojects {
    // Collect declared production project dependencies as plain strings while each module configures, so the
    // task never touches another project's model (configuration-cache safe, no afterEvaluate ordering).
    val from = path
    // Inside a Test task's lambda `path` is the task path (:android:app:testDebugUnitTest).
    val projectPath = path
    configurations.configureEach {
        if (ModuleLayers.isProductionBucket(name)) {
            val configuration = name
            dependencies.withType<ProjectDependency>().configureEach {
                val entry = "$from\t$path\t$configuration"
                verifyModuleLayers.configure { declaredDependencies.add(entry) }
            }
        }
    }
    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(verifyModuleLayers)
    }

    tasks.withType<Test>().configureEach {
        // Robolectric's NATIVE graphics/sqlite modes need more than the 512m default heap; pure-JVM
        // modules fit in 512m. :android:app keeps 2g for the Roborazzi boards.
        maxHeapSize = when (projectPath) {
            ":android:app" -> "2g"
            in robolectricModules -> "1536m"
            else -> "512m"
        }

        // Linux renders Compose text and rounded-corner anti-aliasing a little differently than
        // the macOS-recorded docs/design Roborazzi goldens (observed diffs peak at ~0.15% of
        // pixels, #458; the dark catalog artwork/grid-tile scrims peak at ~0.21%, #1084). Tolerate it only on Linux -- the WSL box and ubuntu-latest CI both hit
        // this -- via a system property the affected tests read as s2.roborazzi.changeThreshold;
        // macOS, where the goldens are recorded, gets no override and compares exactly.
        if (System.getProperty("os.name").orEmpty().contains("Linux", ignoreCase = true)) {
            systemProperty("s2.roborazzi.changeThreshold", "0.0025")
        }

        // :android:app's tests are the longest task on the landing critical path (#542). Forks are a
        // wall-time lever, not a CPU one: each extra fork repeats Robolectric's ~6-10s sandbox start
        // and can take up to the 2g test heap. Measured on the Mac (#552, 10 cores, load 8-16):
        // app 57-87s at 1 fork, 50-52s at 2, 48-56s at 3, so both default to 2. On the idle 16-thread, 24 GB
        // WSL box: 114s at 1 fork, 74s at 2. designsystem (one 350-board class dominates) and playback
        // didn't get faster. -Ps2.testForks=N overrides the default.
        if (projectPath == ":android:app") {
            maxParallelForks = providers.gradleProperty("s2.testForks").map(String::toInt).getOrElse(2)
        }

        // *BenchmarkTest classes assert wall-clock budgets that flake on a loaded landing machine
        // (#535, #541); keep them out of the default sweep and opt in with -Ps2.runBenchmarks=true.
        if (name == "testDebugUnitTest" && !providers.gradleProperty("s2.runBenchmarks").isPresent) {
            filter {
                excludeTestsMatching("*BenchmarkTest")
            }
        }
    }

    // #402: :android:fixtures is compileOnly/debug-only; guard every module's release runtime
    // classpath against resolving it, without needing a signed release build. `matching(...).all`
    // reacts whenever AGP creates the variant configuration, regardless of afterEvaluate ordering.
    if (path != ":android:fixtures") {
        configurations.matching { it.name == "releaseRuntimeClasspath" }.all {
            val releaseRuntimeClasspath = this
            val verifyFixturesNotInReleaseClasspath = tasks.register<VerifyFixturesNotInReleaseClasspath>("verifyFixturesNotInReleaseClasspath") {
                group = "verification"
                description = "Fails if this module's release runtime classpath resolves :android:fixtures (#402)."
                modulePath.set(path)
                rootComponent.set(releaseRuntimeClasspath.incoming.resolutionResult.rootComponent)
            }
            tasks.matching { it.name == "check" }.configureEach {
                dependsOn(verifyFixturesNotInReleaseClasspath)
            }
        }
    }
}
