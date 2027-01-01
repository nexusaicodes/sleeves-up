package com.checkin.app.sync

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicReference

/**
 * One attempt at a time at something answered by a callback: a caller that asks while one is under way
 * waits for its answer. A caller that is cancelled leaves the attempt running for the others.
 */
internal class SharedAttempt(private val start: (finish: (Boolean) -> Unit) -> Unit) {
    private val underWay = AtomicReference<CompletableDeferred<Boolean>?>(null)

    suspend fun await(): Boolean {
        val mine = CompletableDeferred<Boolean>()
        val attempt = checkNotNull(underWay.updateAndGet { it ?: mine })
        if (attempt === mine) {
            start { succeeded ->
                underWay.compareAndSet(mine, null)
                mine.complete(succeeded)
            }
        }
        return attempt.await()
    }
}
