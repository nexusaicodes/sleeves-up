package com.checkin.app.launch

import com.checkin.app.util.MILLIS_PER_MINUTE

/** When a gate nobody answered is dropped, rather than reopened hours later. */
object GateExpiry {

    /**
     * How long a gate request from a tap outside the app stays live unanswered.
     *
     * Long enough to cover the round trip the gate legitimately makes out of the app — the recovery
     * screen sends the user to system settings and they come back — and far short of the gap that
     * makes a request meaningless: a tap abandoned at 09:00 and answered that evening would write a
     * check-in onto the wrong day, on a row nothing can edit.
     */
    const val REQUEST_EXPIRY_MS: Long = 10 * MILLIS_PER_MINUTE

    /** Whether a request raised at [raisedAtMs] has outlived [REQUEST_EXPIRY_MS] by [nowMs]. */
    fun isStale(raisedAtMs: Long, nowMs: Long): Boolean = nowMs - raisedAtMs > REQUEST_EXPIRY_MS
}
