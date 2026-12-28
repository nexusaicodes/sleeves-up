package com.checkin.app.sync

import com.checkin.app.util.MILLIS_PER_SECOND

/** How long asking for another sign-in code is held, and how the wait is told. */
object CodeWait {

    /** The wait after a code was sent, and after a refusal that names none. */
    const val DEFAULT_SECONDS = 60

    /** The wait a `rate_limited` refusal asks for in `Retry-After`. */
    fun afterRefusal(retryAfterSeconds: Long?): Int =
        (retryAfterSeconds ?: DEFAULT_SECONDS.toLong()).coerceIn(1L, MAX_SECONDS).toInt()

    /**
     * Whether a wait holds a code for [email]: a refusal holds only [refusedEmail], in any case since the
     * server ignores it, and the wait after a sent code (null) holds every one.
     */
    fun holds(email: String, refusedEmail: String?): Boolean =
        refusedEmail == null || email.trim().equals(refusedEmail, ignoreCase = true)

    /**
     * The seconds to show a tick after [left]. Read from the clock, since ticks stop while the app sleeps;
     * always fewer than [left], so a clock set back cannot stretch the wait.
     */
    fun next(left: Int, untilMs: Long, nowMs: Long): Int {
        val remaining = (untilMs - nowMs + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND
        return remaining.coerceIn(0L, left - 1L).toInt()
    }

    /** [seconds] as whole minutes, rounded up, or null when it is told in seconds. */
    fun minutes(seconds: Int): Int? =
        if (seconds > SECONDS_PER_MINUTE) (seconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE else null

    private const val SECONDS_PER_MINUTE = 60
    private const val MAX_SECONDS = 86_400L
}
