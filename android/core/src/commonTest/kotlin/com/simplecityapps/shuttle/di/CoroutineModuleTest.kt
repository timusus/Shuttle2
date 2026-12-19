package com.simplecityapps.shuttle.di

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoroutineModuleTest {
    private val raised = mutableListOf<Throwable>()

    private val handler = CoroutineModule().coroutineExceptionHandler { raised += it }

    @Test
    fun anErrorIsRaisedAsFatal() {
        val error = Error("boom")

        handler.handleException(EmptyCoroutineContext, error)

        assertEquals(listOf<Throwable>(error), raised)
    }

    @Test
    fun anExceptionIsOnlyLogged() {
        handler.handleException(EmptyCoroutineContext, IllegalStateException("boom"))

        assertTrue(raised.isEmpty())
    }
}
