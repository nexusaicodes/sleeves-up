package com.checkin.app.notify.nudge

import com.checkin.app.data.local.NudgeEntity
import com.checkin.app.data.local.NudgeEventEntity
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.record.NudgeEventRow
import com.checkin.app.testing.FakeNudgeDao
import com.checkin.app.testing.TestIds
import com.checkin.app.testing.testWriter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordNudgeLogTest {
    private val dao = FakeNudgeDao()
    private val log = RecordNudgeLog(dao, testWriter(), { HERE }, TestIds()::next)

    @Test
    fun `a refusal is read only on the device it happened on`() = runTest {
        dao.insertNudge(NudgeEntity(HABIT, DAY, 0, 1))
        dao.insertEvent(
            NudgeEventEntity.of(
                NudgeEventRow("other", HABIT, DAY, 0, NudgeEventKind.REFUSED, "elsewhere", null, null, 1),
            ),
        )
        assertEquals(emptyList<NudgeEventRow>(), log.eventsOn(HABIT, DAY))

        // This device's own first ring takes the same step, whose row the other device already wrote.
        log.ring(HABIT, DAY, 0, 2, posted = false, titleKey = null, bodyKey = null)
        assertEquals(listOf(HERE), log.eventsOn(HABIT, DAY).map { it.deviceId })
    }

    private companion object {
        const val HERE = "here"
        const val HABIT = "habit"
        const val DAY = "2026-12-28"
    }
}
