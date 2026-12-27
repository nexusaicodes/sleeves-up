package com.checkin.app.session

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.time.TimeSource

/** Told of each session a person closed, never of one the day boundary closed for them. */
fun interface CheckOutListener {
    suspend fun onCheckedOut(closed: CheckInSession)
}

/**
 * Gathers what a closed session is worth saying and raises it on [signal], for both check-out
 * writers, so the two cannot drift into showing different things for the same event.
 *
 * The day figures are read against the **closed session's own** `date_key` and **its own habit**,
 * not against today and the selection: a session belongs wholly to the day it began on and to the
 * habit it was checked in to, so one closed after midnight reports the day it belongs to rather
 * than the empty one it ended in, and a day's figures never fold in another habit's sessions.
 */
class CheckOutCelebrator(
    private val repository: CheckInRepository,
    private val habits: HabitRepository,
    private val signal: CheckOutSignal,
    private val timeSource: TimeSource,
) : CheckOutListener {

    override suspend fun onCheckedOut(closed: CheckInSession) {
        val nowMillis = timeSource.nowMillis()
        val day = repository.getDailySummaries(closed.habitId, closed.dateKey, closed.dateKey)[closed.dateKey]
        signal.raise(
            sessionMs = closed.duration ?: 0L,
            dayTotalMs = day?.totalDurationMs ?: 0L,
            daySessionCount = day?.sessionCount ?: 0,
            habitName = habits.byId(closed.habitId)?.name,
            nowMillis = nowMillis,
        )
    }
}
