package com.checkin.app.record

import com.checkin.app.notify.nudge.NudgeFacts
import com.checkin.app.notify.nudge.NudgeVoice
import com.checkin.app.notify.nudge.RingWording

/**
 * How a habit's reminder day reads from the record's `nudges` and `nudge_events`, every device's
 * alike (docs/app-data.md §4). Nothing stores a nudge's state: it is the latest of its events, and the
 * ladder ([com.checkin.app.notify.nudge.NudgeDay]) reads the day's events.
 *
 * A ring posted on several devices holds one `nudges` row (its key) and one `shown` event per device.
 * The ladder counts rings by key, at the earliest time any device recorded it, so two devices showing
 * one ring do not double its back-off.
 *
 * A refused ring reached nobody, so it counts only on the device that refused it: what the ladder reads
 * is [heardOn] that device.
 */
object NudgeRecord {

    /** [events] as [deviceId]'s ladder reads them: every device's, less the refusals of the others. */
    fun heardOn(deviceId: String, events: List<NudgeEventRow>): List<NudgeEventRow> =
        events.filter { it.kind != NudgeEventKind.REFUSED || it.deviceId == deviceId }

    /** The step the next ring of a day takes: one past the highest in [todaysEvents], 0 for its first. */
    fun nextStep(todaysEvents: List<NudgeEventRow>): Int = (todaysEvents.maxOfOrNull { it.step } ?: -1) + 1

    /** A nudge's state: its latest event from any device, by `occurred_at`, then `id`. */
    fun stateOf(events: List<NudgeEventRow>): NudgeEventKind? =
        events.maxWithOrNull(compareBy({ it.occurredAt }, { it.id }))?.kind

    /**
     * The ladder's facts for one habit's day. [todaysEvents] are the events of the habit's nudges
     * whose `day` is today, as [heardOn] this device; the session facts come from the record as before.
     */
    @Suppress("LongParameterList") // One argument per fact NudgeFacts holds; a holder would only rename them.
    fun facts(
        nowMs: Long,
        reminderMinute: Int,
        snoozeMinutes: Int,
        habitSavedAtMs: Long,
        todaysEvents: List<NudgeEventRow>,
        hasCheckedInToday: Boolean,
        heldByOtherSession: Boolean,
        lastCheckOutTodayMs: Long?,
    ): NudgeFacts {
        val rings = todaysEvents
            .filter { it.kind == NudgeEventKind.SHOWN || it.kind == NudgeEventKind.REFUSED }
            .groupBy { it.nudgeKey }
            .values
            .map { events -> events.minOf { it.occurredAt } }
            .sorted()
        return NudgeFacts(
            nowMillis = nowMs,
            reminderMinute = reminderMinute,
            snoozeMinutes = snoozeMinutes,
            habitSavedAtMs = habitSavedAtMs,
            hasCheckedInToday = hasCheckedInToday,
            skippedToday = todaysEvents.any { it.kind == NudgeEventKind.SKIPPED },
            refusedToday = todaysEvents.any { it.kind == NudgeEventKind.REFUSED },
            ringsTodayMs = rings,
            lastSnoozeAtMs = todaysEvents
                .filter { it.kind == NudgeEventKind.SNOOZED || it.kind == NudgeEventKind.TAPPED }
                .maxOfOrNull { it.occurredAt },
            heldByOtherSession = heldByOtherSession,
            lastCheckOutTodayMs = lastCheckOutTodayMs,
        )
    }

    /**
     * The wording history the rotation reads: each title and body key shown for a habit, from every
     * device's `shown` events, and when it was last shown.
     */
    fun wordingHistory(shownEvents: List<NudgeEventRow>): Map<String, Long> = buildMap {
        shownEvents.filter { it.kind == NudgeEventKind.SHOWN }.forEach { e ->
            listOfNotNull(e.titleKey, e.bodyKey).forEach { key ->
                put(key, maxOf(get(key) ?: Long.MIN_VALUE, e.occurredAt))
            }
        }
    }

    /** The wording today's first shown ring carried, which every later ring that day repeats. */
    fun todaysWording(todaysEvents: List<NudgeEventRow>): RingWording? = todaysEvents
        .filter { it.kind == NudgeEventKind.SHOWN }
        .sortedWith(compareBy({ it.occurredAt }, { it.id }))
        .firstNotNullOfOrNull { e ->
            val title = e.titleKey
            val body = e.bodyKey
            if (title != null && body != null) RingWording(title, body) else null
        }

    /** The instant before which nudges and their events are pruned, and dropped when pulled. */
    fun retentionCutoff(nowMs: Long): Long = nowMs - NudgeVoice.HISTORY_MS
}
