package com.checkin.app.sync

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job

/**
 * Calls the user can walk away from. A coroutine's caller cancels them by cancelling itself; Swift's
 * task cannot reach them, so iOS ends them with [cancelAll], and each throws a cancellation.
 */
internal class AbandonableCalls {
    private val running = MutableStateFlow(emptySet<Job>())

    suspend fun <T> run(call: suspend () -> T): T = coroutineScope {
        val job = coroutineContext.job
        running.update { it + job }
        try {
            call()
        } finally {
            running.update { it - job }
        }
    }

    fun cancelAll() = running.value.forEach { it.cancel() }
}
