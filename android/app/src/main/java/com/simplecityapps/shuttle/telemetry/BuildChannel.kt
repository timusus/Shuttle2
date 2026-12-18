package com.simplecityapps.shuttle.telemetry

/** Values of the `build_channel` property, which growth queries use to drop test installs. */
enum class BuildChannel(
    val value: String
) {
    Play("play"),
    Sideload("sideload"),
    Debug("debug");

    companion object {
        private const val PLAY_STORE = "com.android.vending"

        /** [installer] is the installing package's name, null for an APK installed by hand or by adb. */
        fun of(
            debug: Boolean,
            installer: String?
        ): BuildChannel = when {
            debug -> Debug
            installer == PLAY_STORE -> Play
            else -> Sideload
        }
    }
}
