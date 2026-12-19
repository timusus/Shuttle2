package com.simplecityapps.shuttle.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides

@ContributesTo(AppScope::class)
@BindingContainer
class FatalErrorsModule {
    @Provides
    fun provideFatalErrors(): FatalErrors = UncaughtHandlerFatalErrors
}

/** Hands the throwable to the uncaught-exception handler, as if it had escaped the thread: Sentry records it, then the process dies. */
object UncaughtHandlerFatalErrors : FatalErrors {
    override fun raise(t: Throwable) {
        val thread = Thread.currentThread()
        val handler = Thread.getDefaultUncaughtExceptionHandler() ?: thread.uncaughtExceptionHandler
        handler.uncaughtException(thread, t)
    }
}
