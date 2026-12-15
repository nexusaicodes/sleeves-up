package com.checkin.app.testing

import com.checkin.app.notify.nudge.Nudge
import com.checkin.app.notify.nudge.NudgeResponse
import com.checkin.app.notify.nudge.ledger.NudgeResponding
import com.checkin.app.notify.nudge.ledger.NudgeSendLog
import com.checkin.app.notify.nudge.ledger.NudgeSending

class FakeNudgeSendLog : NudgeSendLog {
    val sends = mutableListOf<NudgeSending>()
    val responses = mutableListOf<NudgeResponding>()

    /** Habits whose rings fail to record, as a locked or failing database would. */
    val failingRecords = mutableSetOf<String>()

    override suspend fun record(
        habitUuid: String,
        nudge: Nudge,
        atMillis: Long,
        posted: Boolean,
        titleKey: String?,
        bodyKey: String?,
    ) {
        check(habitUuid !in failingRecords) { "record failed" }
        sends += NudgeSending(habitUuid, nudge.name, atMillis, posted, titleKey, bodyKey)
    }

    override suspend fun shownSince(habitUuid: String, since: Long): List<NudgeSending> =
        sends.filter { it.habitUuid == habitUuid && it.atMillis >= since && it.posted }

    override suspend fun attemptsSince(since: Long): List<NudgeSending> =
        sends.filter { it.atMillis >= since }.sortedBy { it.atMillis }

    override suspend fun recordResponse(habitUuid: String, response: NudgeResponse, atMillis: Long) {
        responses += NudgeResponding(habitUuid, response.key, atMillis)
    }

    override suspend fun responsesSince(since: Long): List<NudgeResponding> =
        responses.filter { it.atMillis >= since }.sortedBy { it.atMillis }

    override suspend fun prune(sendsBefore: Long, responsesBefore: Long) {
        sends.removeAll { it.atMillis < sendsBefore }
        responses.removeAll { it.atMillis < responsesBefore }
    }
}
