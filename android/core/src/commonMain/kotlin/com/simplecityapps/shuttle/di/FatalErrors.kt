package com.simplecityapps.shuttle.di

/** Ends the process on a throwable the app can't recover from, so the crash reporter sees it and a restart follows. */
fun interface FatalErrors {
    fun raise(t: Throwable)
}
