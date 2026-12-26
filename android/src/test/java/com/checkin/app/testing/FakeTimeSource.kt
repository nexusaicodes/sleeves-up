package com.checkin.app.testing

import com.checkin.app.time.TimeSource
import com.checkin.app.util.MILLIS_PER_HOUR
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import java.time.ZoneId

/**
 * A settable clock. [now] below a year is an offset from [date]'s midnight in [zone], so
 * `FakeTimeSource(5 * hour, day)` reads 05:00 on `day`: the record derives a session's day from its
 * instant and zone, so the instant has to fall on the day the test names. A larger [now] is an epoch
 * instant, read as it is.
 */
class FakeTimeSource(var now: Long, date: LocalDate, private val zone: ZoneId = ZoneId.of("UTC")) : TimeSource {
    val day = MutableStateFlow(date)

    /** [date]'s midnight in [zone]: what an offset [now] counts from. */
    val midnight: Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    /** The instant [offsetMs] after [date]'s midnight. */
    fun at(offsetMs: Long): Long = midnight + offsetMs

    /**
     * A date [today] reads in place of [currentDay]'s: ahead of it when the midnight emission stalls
     * in deep sleep, behind it after a westward zone change.
     */
    var wallClockDay: LocalDate? = null
    override fun nowMillis(): Long = if (now in 0 until OFFSET_LIMIT_MS) midnight + now else now
    override fun today(): LocalDate = wallClockDay ?: day.value

    /** UTC by default so a test's start instants read back as the hour it wrote them at. */
    override fun zone(): ZoneId = zone
    override fun currentDay(): Flow<LocalDate> = day

    private companion object {
        const val OFFSET_LIMIT_MS = 366L * 24L * MILLIS_PER_HOUR
    }
}
