package com.checkin.app.ui.components

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import com.checkin.app.record.SessionMetaRow
import com.checkin.app.record.SessionRow
import com.checkin.app.record.SessionWithMeta
import com.checkin.app.record.StartSource
import com.checkin.app.util.MILLIS_PER_HOUR
import com.checkin.app.util.MILLIS_PER_MINUTE

/** The day [sampleSessions] fall on. */
internal const val SAMPLE_DATE_KEY = "2026-06-15"

/** Six in the morning of [SAMPLE_DATE_KEY], UTC. */
private const val SAMPLE_START = 1_781_503_200_000L

/** [count] closed sessions of 45 minutes, an hour apart, for previews and for measuring a list: never the user's record. */
internal fun sampleSessions(count: Int): List<CheckInSession> = List(count) { index ->
    val id = "sample-$index"
    val startedAt = SAMPLE_START + index * MILLIS_PER_HOUR
    CheckInSession(
        SessionWithMeta(
            session = SessionRow(
                id = id,
                habitId = "sample",
                startedAt = startedAt,
                endedAt = startedAt + 45 * MILLIS_PER_MINUTE,
                timeZone = "UTC",
            ),
            meta = SessionMetaRow(
                sessionId = id,
                startSource = StartSource.IN_APP,
                startDeviceId = null,
                endReason = EndReason.CHECKED_OUT,
                endSource = EndSource.IN_APP,
                endDeviceId = null,
            ),
        ),
    )
}
