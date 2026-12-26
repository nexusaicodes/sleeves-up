package com.checkin.app.testing

import com.checkin.app.notify.nudge.NudgeLog
import com.checkin.app.notify.nudge.NudgeResponse
import com.checkin.app.notify.nudge.eventKind
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.record.NudgeEventRow
import java.time.Instant
import java.time.ZoneOffset

/**
 * The record's reminder rows in memory: each ring a nudge plus its `shown` or `refused` event, each
 * answer an event on a ring already held. Days are read in UTC, the zone every fake clock runs in.
 */
class FakeNudgeLog : NudgeLog {
    /** A ring as the dispatcher recorded it; [day] and [step] stay out of equality, as tests seldom name them. */
    data class Ring(
        val habitId: String,
        val atMillis: Long,
        val posted: Boolean,
        val titleKey: String? = null,
        val bodyKey: String? = null,
    ) {
        var day: String = ""
        var step: Int = 0
    }

    /** An answer to a ring: its event kind's key, and when. */
    data class Answer(val habitId: String, val kind: String, val atMillis: Long) {
        var day: String = ""
        var step: Int = 0
    }

    val sends = mutableListOf<Ring>()
    val responses = mutableListOf<Answer>()

    /** Habits whose rings fail to record, as a locked or failing database would. */
    val failingRecords = mutableSetOf<String>()

    override suspend fun ring(
        habitId: String,
        day: String,
        step: Int,
        atMillis: Long,
        posted: Boolean,
        titleKey: String?,
        bodyKey: String?,
    ) {
        check(habitId !in failingRecords) { "record failed" }
        sends += Ring(habitId, atMillis, posted, titleKey, bodyKey).also {
            it.day = day
            it.step = step
        }
    }

    override suspend fun answer(habitId: String, day: String, step: Int?, kind: NudgeEventKind, atMillis: Long) {
        val rung = sends.filter { it.habitId == habitId && it.day == day }
        val target =
            (if (step == null) rung.maxByOrNull { it.step } else rung.firstOrNull { it.step == step }) ?: return
        responses += Answer(habitId, kind.key, atMillis).also {
            it.day = day
            it.step = target.step
        }
    }

    override suspend fun eventsOn(habitId: String, day: String): List<NudgeEventRow> = (
        sends.filter { it.habitId == habitId && it.day == day }.map(::row) +
            responses.filter { it.habitId == habitId && it.day == day }.map(::row)
        )
        .sortedWith(compareBy({ it.occurredAt }, { it.id }))

    override suspend fun shownSince(habitId: String, sinceMs: Long): List<NudgeEventRow> =
        sends.filter { it.habitId == habitId && it.posted && it.atMillis >= sinceMs }.map(::row)

    override suspend fun prune(beforeMs: Long) {
        sends.removeAll { it.atMillis < beforeMs }
        responses.removeAll { it.atMillis < beforeMs }
    }

    /** Every ring at or after [since], in time order. */
    fun attemptsSince(since: Long): List<Ring> = sends.filter { it.atMillis >= since }.sortedBy { it.atMillis }

    /** A ring at [atMillis], the day's next step, as a test's history. */
    suspend fun record(habitId: String, atMillis: Long, posted: Boolean, titleKey: String?, bodyKey: String?) {
        val day = dayOf(atMillis)
        ring(
            habitId,
            day,
            sends.count {
                it.habitId == habitId && it.day == day
            } + 1,
            atMillis,
            posted,
            titleKey,
            bodyKey,
        )
    }

    /** An answer to [habitId]'s latest ring on [atMillis]'s day, as a test's history. */
    suspend fun recordResponse(habitId: String, response: NudgeResponse, atMillis: Long) =
        answer(habitId, dayOf(atMillis), null, response.eventKind, atMillis)

    private fun row(ring: Ring) = NudgeEventRow(
        id = "ring-${ring.habitId}-${ring.day}-${ring.step}-${ring.atMillis}",
        habitId = ring.habitId,
        day = ring.day,
        step = ring.step,
        kind = if (ring.posted) NudgeEventKind.SHOWN else NudgeEventKind.REFUSED,
        deviceId = TEST_DEVICE_ID,
        titleKey = ring.titleKey.takeIf { ring.posted },
        bodyKey = ring.bodyKey.takeIf { ring.posted },
        occurredAt = ring.atMillis,
    )

    private fun row(answer: Answer) = NudgeEventRow(
        id = "answer-${answer.habitId}-${answer.day}-${answer.atMillis}",
        habitId = answer.habitId,
        day = answer.day,
        step = answer.step,
        kind = NudgeEventKind.entries.first { it.key == answer.kind },
        deviceId = TEST_DEVICE_ID,
        titleKey = null,
        bodyKey = null,
        occurredAt = answer.atMillis,
    )

    private fun dayOf(atMillis: Long) = Instant.ofEpochMilli(atMillis).atZone(ZoneOffset.UTC).toLocalDate().toString()
}
