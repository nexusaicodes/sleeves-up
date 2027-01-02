package com.checkin.app.notify

import com.checkin.app.data.local.Habit
import com.checkin.app.notify.nudge.GuardedNudges
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.testing.FakeHabitChannels
import com.checkin.app.testing.FakeNudgeAlarms
import com.checkin.app.testing.FakeNudgeWork
import com.checkin.app.testing.FakeTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The habits-table collector: what each emission reconciles, in order, and that a failed read is
 * retried after a wait rather than ending the sync.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HabitFollowerTest {

    private val time = FakeTimeSource(0L, LocalDate.of(2026, 6, 15))
    private val channels = FakeHabitChannels()
    private val alarms = FakeNudgeAlarms()
    private val events = mutableListOf<String>()
    private lateinit var sync: HabitFollower

    private fun habit(n: Int, minute: Int = 10 * 60 + n, archived: Boolean = false) =
        Habit(id = "h$n", name = "H$n", archived = archived, createdAt = 0L, reminderMinute = minute)

    private fun coordinator(scope: CoroutineScope) = GuardedNudges(
        work = { FakeNudgeWork(onRearm = { events += "rearm:${sync.earliest}" }) },
        alarms = alarms,
        earliestMinute = { sync.earliest },
        timeSource = time,
        scope = scope,
        firstRunPending = { false },
    )

    @Test
    fun `each emission syncs channels, reads the earliest minute, then re-arms`() =
        runTest(UnconfinedTestDispatcher()) {
            val table = MutableStateFlow(listOf(habit(5), habit(2, archived = true)))

            sync = HabitFollower({ table }, channels, coordinator(backgroundScope), backgroundScope)
            sync.start()

            assertEquals(listOf(listOf(habit(5), habit(2, archived = true))), channels.synced)
            // An archived habit's minute is not a reminder; the re-arm reads what the same emission stored.
            assertEquals(listOf("rearm:${10 * 60 + 5}"), events)

            table.value = listOf(habit(5), habit(2, archived = true), habit(3))
            assertEquals(2, channels.synced.size)
            assertEquals(listOf("rearm:${10 * 60 + 5}", "rearm:${10 * 60 + 3}"), events)
        }

    @Test
    fun `with no habit active the earliest minute is the default`() = runTest(UnconfinedTestDispatcher()) {
        sync =
            HabitFollower({
                MutableStateFlow(listOf(habit(1, archived = true)))
            }, channels, coordinator(backgroundScope), backgroundScope)
        sync.start()

        assertEquals(listOf("rearm:${NudgeSchedule.DEFAULT_MINUTE}"), events)
    }

    @Test
    fun `a failed channel write still re-arms`() = runTest(UnconfinedTestDispatcher()) {
        val failingChannels = object : HabitChannels {
            override fun sync(habits: List<Habit>) = error("channel service gone")

            override fun ensure(habit: Habit) = error("channel service gone")
        }

        sync =
            HabitFollower({
                MutableStateFlow(listOf(habit(1)))
            }, failingChannels, coordinator(backgroundScope), backgroundScope)
        sync.start()

        assertEquals(listOf("rearm:${10 * 60 + 1}"), events)
    }

    @Test
    fun `a failed read arms the fallback, waits, and subscribes again`() = runTest {
        var subscriptions = 0
        val table = flow {
            if (subscriptions++ == 0) error("database will not open")
            emit(listOf(habit(1)))
        }
        val waits = mutableListOf<Long>()

        sync = HabitFollower({ table }, channels, coordinator(backgroundScope), backgroundScope, retryDelayMs = {
            waits += it
            1L
        })
        sync.start()
        runCurrent()
        testScheduler.advanceTimeBy(2L)
        runCurrent()

        assertEquals(1, alarms.armed.size)
        assertEquals(listOf(0L), waits)
        assertEquals(2, subscriptions)
        assertTrue(events.isNotEmpty())
    }
}
