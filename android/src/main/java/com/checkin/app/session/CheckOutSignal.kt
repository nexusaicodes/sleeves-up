package com.checkin.app.session

import com.checkin.app.util.MILLIS_PER_MINUTE
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bridges a completed check-out to the celebration shown at the UI root.
 *
 * Held by the app container rather than a ViewModel because **two paths write a check-out** — the
 * Check-In screen's button and the notification's Check Out action, which resolves in
 * [MainActivity][com.checkin.app.MainActivity] through the root presence gate. A celebration owned
 * by `CheckInViewModel` would simply not appear for the notification path, and the user cannot tell
 * which writer closed their session. This is the same shape, and the same reason, as
 * [PresenceCheckSignal][com.checkin.app.launch.PresenceCheckSignal].
 *
 * **The day-boundary close deliberately does not raise this.** It runs through
 * `SessionLifecycle.onDayBoundaryFired` and never reaches either writer, which is exactly
 * right: it closes a session the user forgot about, usually at midnight with the app dead.
 * Congratulating someone for a session the app ended on their behalf would be praise for the one
 * check-out they did not make.
 */
class CheckOutSignal {

    /**
     * What a finished session is worth saying, gathered by the writer at the moment it closed.
     *
     * The figures are carried rather than re-queried because the celebration renders above the nav
     * host, where there is no ViewModel to read them from — and re-reading would race the very
     * write that triggered this.
     */
    data class Completed(
        /** The closed session's recorded duration, read off the stored row, never recomputed. */
        val sessionMs: Long,
        /** Every completed session of the habit's on the closed session's own day, this one included. */
        val dayTotalMs: Long,
        val daySessionCount: Int,
        /** The habit the session belonged to, or null for one still owed a name. */
        val habitName: String?,
    )

    /** The session to celebrate, or null when there is nothing to show. */
    private val mutableCompleted = MutableStateFlow<Completed?>(null)

    /** The live celebration; [raise] is the only writer, so each carries its stamp. */
    val completed: StateFlow<Completed?> = mutableCompleted.asStateFlow()

    // Written under this signal's lock with the celebration: writers span two threads.
    private var raisedAtMillis = 0L

    /** Raises the celebration, stamping when so [expireIfStale] can retire an unseen one. */
    @Synchronized
    fun raise(sessionMs: Long, dayTotalMs: Long, daySessionCount: Int, habitName: String?, nowMillis: Long) {
        raisedAtMillis = nowMillis
        mutableCompleted.value = Completed(sessionMs, dayTotalMs, daySessionCount, habitName)
    }

    /** Retires the celebration once it has been dismissed. */
    @Synchronized
    fun clear() {
        mutableCompleted.value = null
        raisedAtMillis = 0L
    }

    /**
     * Drops a celebration that was raised but never seen, and reports whether one is still live.
     *
     * Nothing closes this overlay on a timer — a tap and the back gesture are the only ways out — so
     * a raise that lands as the app is being backgrounded has no one to dismiss it. The write and the
     * raise both complete on a scope that outlives the composition, so pressing Home in the instant
     * after a check-out leaves the flow set on a signal that nothing else clears, and
     * the next launch would open on a full-screen celebration for a session closed long ago.
     */
    @Synchronized
    fun expireIfStale(nowMillis: Long): Boolean {
        if (completed.value != null && nowMillis - raisedAtMillis > EXPIRY_MS) {
            clear()
        }
        return completed.value != null
    }

    companion object {
        /**
         * How long an unshown celebration stays live.
         *
         * Deliberately far shorter than `GateExpiry.REQUEST_EXPIRY_MS`, because the two are waiting for
         * different things. That gate expects a legitimate round trip out of the app — it sends the user
         * to system settings and waits for them to come back. This one is a reaction to something the
         * user *just* did, and nothing about it survives the moment: a congratulation for a session
         * closed hours ago is a non sequitur landing on whatever screen they opened next.
         */
        const val EXPIRY_MS = 2 * MILLIS_PER_MINUTE
    }
}
