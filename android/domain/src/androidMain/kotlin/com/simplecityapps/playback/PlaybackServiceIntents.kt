package com.simplecityapps.playback

import android.content.Intent

/** For UI that hands the system a start to run later, such as a widget's tap, rather than using [PlaybackServiceStarter]. */
interface PlaybackServiceIntents {
    /** Asks the playback service to run [action]; it must be started as a foreground service. */
    fun intent(action: PlaybackServiceAction): Intent
}
