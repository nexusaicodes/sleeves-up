package com.checkin.app.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedAttemptTest {
    private val started = mutableListOf<(Boolean) -> Unit>()
    private val attempt = SharedAttempt { finish -> started += finish }

    @Test
    fun `callers that ask together share one attempt and its answer`() = runTest {
        val first = async { attempt.await() }
        val second = async { attempt.await() }
        runCurrent()

        assertEquals(1, started.size)
        started.single()(true)

        assertTrue(first.await())
        assertTrue(second.await())
    }

    @Test
    fun `a caller that gives up leaves the attempt to the others`() = runTest {
        val first = async { attempt.await() }
        runCurrent()
        first.cancel()
        val second = async { attempt.await() }
        runCurrent()

        assertEquals(1, started.size)
        started.single()(true)

        assertTrue(second.await())
    }

    @Test
    fun `a finished attempt is made again for the next caller`() = runTest {
        val first = async { attempt.await() }
        runCurrent()
        started.single()(false)
        assertFalse(first.await())

        val second = async { attempt.await() }
        runCurrent()
        // The store says twice that the first connection is gone; that answers nothing newer.
        started.first()(false)
        runCurrent()
        assertFalse(second.isCompleted)
        started.last()(true)

        assertTrue(second.await())
    }
}
