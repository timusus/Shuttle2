package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.analytics.ActivationAnalytics
import com.simplecityapps.shuttle.analytics.Analytics
import com.simplecityapps.shuttle.analytics.InstallMilestones
import com.simplecityapps.shuttle.logging.Logger
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class MediaImporterLegacyUpgradeTest : MediaImporterTestBase() {
    private val events = mutableListOf<String>()
    private val errors = mutableListOf<Throwable?>()

    private val activation =
        ActivationAnalytics(
            analytics =
                object : Analytics {
                    override fun capture(event: String, properties: Map<String, Any>) {
                        events += "$event:${properties["outcome"]}"
                    }

                    override fun register(name: String, value: Any) = Unit
                },
            milestones =
                object : InstallMilestones {
                    private val reported = mutableSetOf<String>()

                    override fun isReported(name: String) = name in reported

                    override fun markReported(name: String) {
                        reported += name
                    }
                },
            today = { "2026-10-04" }
        )

    // The platform logger is internal to :android:core, so the test leaves a silent one installed
    @AfterTest
    fun silenceLogger() {
        Logger.install { SilentLogger }
    }

    private object SilentLogger : Logger {
        override fun debug(throwable: Throwable?, message: () -> String) = Unit

        override fun info(throwable: Throwable?, message: () -> String) = Unit

        override fun warn(throwable: Throwable?, message: () -> String) = Unit

        override fun error(throwable: Throwable?, message: () -> String) = Unit
    }

    @Test
    fun `songs held after the upgrade are reported once however many imports see them`() = runTest {
        Logger.install {
            object : Logger by SilentLogger {
                override fun error(throwable: Throwable?, message: () -> String) {
                    errors += throwable
                }
            }
        }
        val legacy = song(id = 1, path = "content://legacy/1")
        server.legacyPaths = setOf(legacy.path)
        server.found = listOf(song(id = 2, path = "/added"))
        server.held = listOf("/added")
        songRepository.stored = listOf(legacy)
        val upgraded =
            MediaImporter(
                strings = FakeMediaImportStrings,
                songRepository = songRepository,
                playlistStore = playlistStore,
                sourceState = preferences,
                afterImport = {},
                clock = clock,
                activation = activation
            ).apply { mediaProviders += server }

        upgraded.import()
        upgraded.import()

        events shouldBe listOf("upgrade_outcome:held_legacy")
        errors.map { it?.message } shouldBe listOf("1 legacy songs held")
    }
}
