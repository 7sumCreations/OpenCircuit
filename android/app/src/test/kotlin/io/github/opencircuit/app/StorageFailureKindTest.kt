package io.github.opencircuit.app

import io.github.opencircuit.app.details.StorageOutcome
import io.github.opencircuit.app.details.StorageSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A failed count says its kind; an exception with no class name (anonymous) says "unknown error", never its message. */
class StorageFailureKindTest {

    private fun failureOf(error: Exception): String {
        var reason = ""
        runTest {
            val io = StandardTestDispatcher(testScheduler)
            val source = StorageSource({ throw error }, fileBytes = { null }, io = io)
            val outcome = source.outcomes().first()
            reason = (outcome as StorageOutcome.Failed).reason
        }
        return reason
    }

    @Test
    fun aNamedExceptionSaysItsClassName() {
        assertEquals("IllegalStateException", failureOf(IllegalStateException("secret detail")))
    }

    @Test
    fun anAnonymousExceptionSaysUnknownErrorAndNotItsMessage() {
        val anonymous = object : RuntimeException("secret detail") {}
        assertEquals("unknown error", failureOf(anonymous))
    }
}
