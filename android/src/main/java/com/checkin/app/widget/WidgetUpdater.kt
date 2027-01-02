package com.checkin.app.widget

import com.checkin.app.platform.Diagnostics
import com.checkin.app.platform.guarded
import com.checkin.app.util.syncRetryDelayMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps every placed home-screen widget showing the current [WidgetFace], driven off the tables so no
 * check-in, check-out, archive or day-boundary close has to remember the widget.
 *
 * [faces] is the one description of the face, used by both paths: the collector [start] runs for as
 * long as a widget is placed, and the one-off [redraw] (the provider's `onUpdate`, a language change).
 * Every draw goes through one lock and skips a face identical to the last one drawn, so:
 * - a redraw cannot land a face read before a change after the collector has drawn that change — its
 *   read and its draw happen under the lock, and the collector's newer face waits behind it;
 * - an unchanged face costs no `updateAppWidget`, which would restart the names' cycle.
 *
 * Never throws except to cancel: its callers launch on the application scope, which has no exception
 * handler. A failed read is retried by the collector with backoff ([syncRetryDelayMs]); a failed draw
 * leaves the face already shown.
 *
 * Android broadcasts no change to the animation setting, so one made while the process is dead
 * shows at the next process start, and a stale face costs nothing since the tap is routed from the
 * rows. A periodic `updatePeriodMillis` would close that gap by waking the device every 30 minutes
 * for a cosmetic state; don't add one.
 */
class WidgetUpdater(
    private val widgets: HomeWidgets,
    private val faces: () -> Flow<WidgetFace>,
    private val scope: CoroutineScope,
    private val retryDelayMs: (attempt: Long) -> Long = ::syncRetryDelayMs,
) {
    private val lock = Mutex()
    private var drawn: WidgetFace? = null
    private var collector: Job? = null

    /**
     * Starts following the tables, unless already following them. With no widget placed the collector
     * ends at once — most installs never place one, and two Room observers for the life of every
     * process would be paid for nothing. The provider's `onUpdate`, which fires on placement, starts
     * it again.
     */
    fun start() {
        synchronized(this) {
            if (collector?.isActive == true) return
            collector = scope.launch {
                if (!placed()) return@launch
                faces()
                    // A transient read failure must not end the watch for the life of the process: in
                    // one a broadcast created, no activity start would ever redraw the widget.
                    .retryWhen { cause, attempt ->
                        if (cause is CancellationException) return@retryWhen false
                        Diagnostics.record("WidgetUpdater.faces", cause)
                        delay(retryDelayMs(attempt))
                        true
                    }
                    .collect { face -> drawGuarded(face, force = false) }
            }
        }
    }

    /** Stops following the tables: the last widget was removed. */
    fun stop() {
        synchronized(this) {
            collector?.cancel()
            collector = null
        }
    }

    /**
     * Draws once from a fresh read, even a face identical to the last drawn: its callers are the
     * system asking for a widget's views (placement, a launcher restart) and a language change, where
     * the face is the same and the words are not. Does nothing while no widget is placed.
     */
    suspend fun redraw() {
        if (!placed()) return
        drawGuarded(face = null, force = true)
    }

    /**
     * Draws [face], or a freshly read one when null, under [lock]. The read sits inside the lock so a
     * face read before a change cannot land after the collector has drawn that change; a collector face
     * that waited behind a redraw is followed by Room's emission for any write since. A throwing read
     * or draw leaves [drawn] unchanged, so the next attempt is not skipped as a duplicate.
     */
    private suspend fun drawGuarded(face: WidgetFace?, force: Boolean) {
        // When it fails the face already shown stands; the next table change or start draws it again.
        guarded("WidgetUpdater.draw") {
            lock.withLock {
                val next = face ?: faces().first()
                if ((force || next != drawn) && widgets.show(next)) drawn = next
            }
        }
    }

    // Unknown counts as placed: following the tables for nothing is cheaper than a widget left stale.
    private fun placed(): Boolean = guarded("WidgetUpdater.placed", fallback = true) { widgets.placed() }
}
