package com.checkin.app.testing

import com.checkin.app.data.local.NudgeDao
import com.checkin.app.data.local.NudgeEntity
import com.checkin.app.data.local.NudgeEventEntity
import com.checkin.app.record.NudgeEventKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-memory `nudges` and `nudge_events`, each insert ignoring a row whose key is already held, as the SQL does. */
class FakeNudgeDao : NudgeDao {
    private val nudges = MutableStateFlow<List<NudgeEntity>>(emptyList())
    private val events = MutableStateFlow<List<NudgeEventEntity>>(emptyList())

    val heldNudges: List<NudgeEntity> get() = nudges.value
    val heldEvents: List<NudgeEventEntity> get() = events.value.sortedWith(compareBy({ it.occurredAt }, { it.id }))

    override suspend fun insertNudge(nudge: NudgeEntity): Long {
        if (nudges.value.any { it.habitId == nudge.habitId && it.day == nudge.day && it.step == nudge.step }) return -1L
        nudges.value = nudges.value + nudge
        return nudges.value.size.toLong()
    }

    override suspend fun insertEvent(event: NudgeEventEntity): Long {
        if (events.value.any { it.id == event.id }) return -1L
        check(nudges.value.any { it.habitId == event.habitId && it.day == event.day && it.step == event.step }) {
            "FOREIGN KEY constraint failed: nudge_events -> nudges"
        }
        events.value = events.value + event
        return events.value.size.toLong()
    }

    override suspend fun nudgesOn(habitId: String, day: String): List<NudgeEntity> =
        nudges.value.filter { it.habitId == habitId && it.day == day }.sortedBy { it.step }

    override suspend fun eventsOn(habitId: String, day: String): List<NudgeEventEntity> =
        heldEvents.filter { it.habitId == habitId && it.day == day }

    override fun eventsOnFlow(habitId: String, day: String): Flow<List<NudgeEventEntity>> = events.map { list ->
        list.filter { it.habitId == habitId && it.day == day }.sortedWith(compareBy({ it.occurredAt }, { it.id }))
    }

    override suspend fun shownSince(habitId: String, sinceMs: Long): List<NudgeEventEntity> =
        heldEvents.filter { it.habitId == habitId && it.kind == NudgeEventKind.SHOWN && it.occurredAt >= sinceMs }

    override suspend fun nudge(habitId: String, day: String, step: Int): NudgeEntity? =
        nudges.value.firstOrNull { it.habitId == habitId && it.day == day && it.step == step }

    override suspend fun allNudges(): List<NudgeEntity> = nudges.value

    override suspend fun allEvents(): List<NudgeEventEntity> = events.value

    override suspend fun heldEventIds(ids: List<String>): List<String> = events.value.map { it.id }.filter { it in ids }

    override suspend fun pruneEvents(beforeMs: Long): Int {
        val before = events.value.size
        events.value = events.value.filter { it.occurredAt >= beforeMs }
        return before - events.value.size
    }

    override suspend fun pruneNudges(beforeMs: Long): Int {
        val before = nudges.value.size
        nudges.value = nudges.value.filter { nudge ->
            nudge.dueAt >= beforeMs ||
                events.value.any { it.habitId == nudge.habitId && it.day == nudge.day && it.step == nudge.step }
        }
        return before - nudges.value.size
    }

    override suspend fun deleteEventsOf(habitId: String): Int {
        val before = events.value.size
        events.value = events.value.filterNot { it.habitId == habitId }
        return before - events.value.size
    }

    override suspend fun deleteNudgesOf(habitId: String): Int {
        val before = nudges.value.size
        nudges.value = nudges.value.filterNot { it.habitId == habitId }
        return before - nudges.value.size
    }
}
