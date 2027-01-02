package com.checkin.app.testing

import com.checkin.app.data.HabitDraft
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.HabitDao
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.CheckInResult
import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.data.repository.RecordWriter
import com.checkin.app.data.repository.Transactions
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.notify.nudge.ReminderSlot
import com.checkin.app.platform.SettingsStore
import com.checkin.app.time.TimeSource

/** The seed habit's id in every fake record: what `AppDatabase.seedIfEmpty` mints on a real install. */
const val SEED_HABIT_ID = "seed"

/** This test device's id, as `DeviceStore.deviceId` gives the real one. */
const val TEST_DEVICE_ID = "device-test"

/** Runs each write straight through: the fakes hold no transaction to roll back. */
object DirectTransactions : Transactions {
    override suspend fun <T> run(block: suspend () -> T): T = block()
}

/** Ids in mint order, readable in a failure message: `id-1`, `id-2`, … */
class TestIds(private val prefix: String = "id") {
    private var next = 1

    fun next(): String = "$prefix-${next++}"
}

/** A writer over [outbox], queuing an entry only once [FakeOutboxDao.syncOn] is set, as the real one does. */
fun testWriter(outbox: FakeOutboxDao = FakeOutboxDao(), ids: TestIds = TestIds("outbox")) =
    RecordWriter(DirectTransactions, outbox, ids::next)

fun testCheckInRepository(
    dao: CheckInSessionDao,
    timeSource: TimeSource,
    writer: RecordWriter = testWriter(),
    newId: () -> String = TestIds("session")::next,
) = CheckInRepository(dao, writer, { TEST_DEVICE_ID }, newId, timeSource)

fun testHabitRepository(
    habitDao: HabitDao,
    sessionDao: CheckInSessionDao,
    timeSource: TimeSource,
    settings: SettingsStore = testSettings(),
    writer: RecordWriter = testWriter(),
    newId: () -> String = TestIds("habit")::next,
) = HabitRepository(habitDao, sessionDao, settings, writer, newId, timeSource)

/** The `settings` store selecting the seed habit, as a fresh install's first read does. */
fun testSettings(selected: String? = SEED_HABIT_ID) =
    SettingsStore(MemoryKeyValues()).apply { setSelectedHabitId(selected) }

/** A check-in that must open a session; fails the test outright when it does not. */
internal suspend fun CheckInRepository.open(habitId: String = SEED_HABIT_ID): CheckInSession =
    (checkIn(habitId) as CheckInResult.Opened).session

/** A habit named [name] on the first free minute from the default, as the editor opens a new one. */
internal suspend fun HabitRepository.create(name: String): HabitEdit {
    val slots = activeHabits().map { ReminderSlot(it.id, it.reminderMinute) }
    return create(HabitDraft(name, NudgeSchedule.freeMinute(NudgeSchedule.DEFAULT_MINUTE, slots)))
}
