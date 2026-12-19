package com.checkin.app.sync

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.Habit
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.CheckInResult
import com.checkin.app.notify.StringResolver
import com.checkin.app.session.SessionLifecycle
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeNotifier
import com.checkin.app.testing.FakeReminderSettings
import com.checkin.app.testing.FakeSessionAlarms
import com.checkin.app.testing.FakeSessionZones
import com.checkin.app.testing.FakeSyncDao
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.PlainSecretBox
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Two devices on one account, through one fake server: what each ends up holding. */
class SyncDevicesTest {

    private val server = FakeSyncServer()

    // 2026-06-15 09:00 UTC, and an hour.
    private val nine = 1_781_514_000_000L
    private val hour = 3_600_000L

    private inner class Device(
        val id: String,
        now: Long,
        zone: ZoneId = ZoneId.of("UTC"),
        seedUuid: String = FakeHabitDao.SEED_UUID,
    ) {
        val time = FakeTimeSource(now, LocalDate.of(2026, 6, 15), zone)
        val sessionDao = FakeCheckInSessionDao()
        val habitDao = FakeHabitDao(seedUuid = seedUuid)
        val repo = CheckInRepository(sessionDao, time)
        val zones = FakeSessionZones()
        val alarms = FakeSessionAlarms()
        val reminders = FakeReminderSettings()
        val lifecycle = SessionLifecycle(repo, FakeNotifier(), StringResolver { "" }, alarms, zones, time) { zone }
        val syncDao = FakeSyncDao().apply { meta[SyncMeta.DEVICE_ID] = id }
        val store = SyncStore(syncDao, PlainSecretBox())
        val applied = mutableListOf<LocalRecord.Applied>()
        val runner = SyncRunner(
            server,
            store,
            LocalRecord(
                repo,
                habitDao,
                reminders,
                zones,
                object : LocalRecord.SessionWrites {
                    override suspend fun adopt(session: CheckInSession, zone: ZoneId) =
                        lifecycle.adoptSynced(session, zone)

                    override suspend fun close(uuid: String, atMillis: Long, closedBy: ClosedBy) =
                        lifecycle.closeSynced(uuid, atMillis, closedBy)
                },
                { zone },
                time::nowMillis,
            ),
            nowMs = time::nowMillis,
        ) { applied += it }

        suspend fun turnOn() {
            store.setToken(FakeSyncServer.TOKEN)
            store.saveProgress(SetupProgress(SetupStep.DONE, "a@b.c"))
        }

        suspend fun checkIn(): CheckInSession =
            (repo.checkIn(habitDao.habits.first().id) as CheckInResult.Opened).session

        fun session(uuid: String) = sessionDao.sessions.single { it.uuid == uuid }
    }

    @Test
    fun `a session closed on one device arrives on the other, still the first device's`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine + hour)
        a.turnOn()
        b.turnOn()
        val s = a.checkIn()
        a.repo.checkOutAt(s.id, nine + hour, ClosedBy.IN_APP)

        assertEquals(SyncRunner.Outcome.Synced, a.runner.sync())
        assertEquals(SyncRunner.Outcome.Synced, b.runner.sync())

        val arrived = b.session(s.uuid)
        assertEquals(nine, arrived.startedAt)
        assertEquals(hour, arrived.duration)
        assertEquals(ClosedBy.IN_APP, arrived.closedBy)
        assertEquals("a", b.syncDao.sessions.getValue(s.uuid).startedOn)
    }

    @Test
    fun `the server holds the record as the codec wrote it`() = runTest {
        val a = Device("a", nine)
        a.turnOn()
        a.habitDao.putSynced(a.habitDao.habits.first().id, "Morning run", archived = false)
        a.runner.sync()

        val stored = server.batches.map { SyncCodec.decode(it) as SyncCodec.Decoded.Record }
        val habit = stored.flatMap { it.record.habits }.single()
        assertEquals("Morning run", habit.name)
        assertEquals(a.habitDao.habits.first().uuid, habit.uuid)
    }

    @Test
    fun `a first device that finds a record once it has paid merges into it`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine)
        b.store.setToken(FakeSyncServer.TOKEN)
        val signedIn = SyncSetup.next(
            SetupProgress(SetupStep.CODE, "a@b.c"),
            SetupEvent.SignedIn(entitled = false, accountHasRecord = false),
        )
        assertEquals(SetupStep.PURCHASE, signedIn.step)
        assertEquals(false, b.runner.accountHasRecord())
        // While b pays, a sets up and pushes the account's first record.
        a.turnOn()
        a.checkIn()
        a.runner.sync()

        val hasRecord = checkNotNull(b.runner.accountHasRecord())

        assertTrue(hasRecord)
        assertEquals(SetupStep.MERGE_PREVIEW, SyncSetup.next(signedIn, SetupEvent.Entitled(hasRecord)).step)
    }

    @Test
    fun `an open session arrives open, in its own zone, with its timer and alarms to start`() = runTest {
        val a = Device("a", nine, ZoneId.of("Asia/Kolkata"))
        val b = Device("b", nine + hour)
        a.turnOn()
        b.turnOn()
        val s = a.checkIn()
        a.lifecycle.arm(s.startedAt)
        a.runner.sync()

        b.runner.sync()

        val arrived = b.session(s.uuid)
        assertNull(arrived.stoppedAt)
        assertEquals(ZoneId.of("Asia/Kolkata"), b.zones.zoneOf(arrived.id))
        assertTrue(b.applied.last().opened)
    }

    @Test
    fun `two check-ins made apart hand the earlier over to the later on both devices`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine + hour)
        a.turnOn()
        b.turnOn()
        // Each checks in while the server was out of reach of both: A at nine, B an hour later.
        val first = a.checkIn()
        val second = b.checkIn()

        a.runner.sync()
        b.runner.sync()
        a.runner.sync()

        listOf(a, b).forEach { device ->
            val handedOver = device.session(first.uuid)
            assertEquals(ClosedBy.HANDOVER, handedOver.closedBy)
            assertEquals(second.startedAt, handedOver.stoppedAt)
            assertNull(device.session(second.uuid).stoppedAt)
        }
        assertTrue(a.applied.any { it.closed && it.opened })
    }

    @Test
    fun `the device that checked in keeps its close over one made elsewhere`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine)
        a.turnOn()
        b.turnOn()
        val s = a.checkIn()
        a.runner.sync()
        b.runner.sync()
        // B closes through the server; A, offline, closes later on its own.
        b.lifecycle.closeSynced(s.uuid, nine + hour, ClosedBy.IN_APP)
        b.runner.sync()
        a.repo.checkOutAt(s.id, nine + 2 * hour, ClosedBy.WIDGET)

        a.runner.sync()
        b.runner.sync()

        listOf(a, b).forEach { device ->
            val kept = device.session(s.uuid)
            assertEquals(ClosedBy.WIDGET, kept.closedBy)
            assertEquals(nine + 2 * hour, kept.stoppedAt)
            assertEquals(2 * hour, kept.duration)
        }
    }

    @Test
    fun `a habit's name and reminder time follow the latest edit`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine + hour)
        a.turnOn()
        b.turnOn()
        a.runner.sync()
        b.runner.sync()
        val habit = b.habitDao.habits.first()
        b.habitDao.putSynced(habit.id, "Piano", archived = false)
        b.reminders.setReminderMinute(habit.uuid, 7 * 60)
        b.runner.sync()

        a.runner.sync()

        assertEquals("Piano", a.habitDao.habits.first().name)
        assertEquals(7 * 60, a.reminders.reminderMinute(habit.uuid))
        assertTrue(a.applied.last().habitsChanged)
    }

    @Test
    fun `a joining device's unused seed habit becomes the account's habit`() = runTest {
        val a = Device("a", nine, seedUuid = "a-seed")
        val b = Device("b", nine + hour, seedUuid = "b-seed")
        a.turnOn()
        a.habitDao.putSynced(Habit.SEED_ID, "Gym", archived = false)
        a.reminders.setReminderMinute("a-seed", 7 * 60)
        a.checkIn()
        a.repo.checkOut(a.repo.getActiveSession()!!, ClosedBy.IN_APP)
        a.runner.sync()
        b.turnOn()

        assertEquals(SyncRunner.Preview(newSessions = 1, newHabits = 0), b.runner.preview())
        assertEquals(SyncRunner.Outcome.Synced, b.runner.join())
        b.runner.sync()

        val habit = b.habitDao.habits.single()
        assertEquals("a-seed" to "Gym", habit.uuid to habit.name)
        assertEquals(Habit.SEED_ID, habit.id)
        assertEquals(7 * 60, b.reminders.reminderMinute("a-seed"))
        assertEquals(Habit.SEED_ID, b.sessionDao.sessions.single().habitId)
        a.runner.sync()
        assertEquals(listOf("a-seed"), a.habitDao.habits.map { it.uuid })
    }

    @Test
    fun `a joining device's seed habit with a session joins as a habit of its own`() = runTest {
        val a = Device("a", nine, seedUuid = "a-seed")
        val b = Device("b", nine + hour, seedUuid = "b-seed")
        a.turnOn()
        a.runner.sync()
        b.checkIn()
        b.repo.checkOut(b.repo.getActiveSession()!!, ClosedBy.IN_APP)
        b.turnOn()

        assertEquals(SyncRunner.Outcome.Synced, b.runner.join())
        b.runner.sync()

        assertEquals(setOf("a-seed", "b-seed"), b.habitDao.habits.map { it.uuid }.toSet())
    }

    @Test
    fun `syncing again changes nothing and pushes nothing`() = runTest {
        val a = Device("a", nine)
        a.turnOn()
        a.checkIn()
        a.runner.sync()
        val pushed = server.batches.size

        a.runner.sync()

        assertEquals(pushed, server.batches.size)
        assertEquals(LocalRecord.Applied(opened = false, closed = false, habitsChanged = false), a.applied.last())
    }

    @Test
    fun `a record over many pages is pulled whole`() = runTest {
        server.pageSize = 1
        val a = Device("a", nine)
        val b = Device("b", nine)
        a.turnOn()
        b.turnOn()
        repeat(3) { i ->
            val s = a.checkIn()
            a.repo.checkOutAt(s.id, nine + i + 1, ClosedBy.IN_APP)
            a.runner.sync()
        }

        b.runner.sync()

        assertEquals(3, b.sessionDao.sessions.size)
    }

    @Test
    fun `sync is off until setup finishes, and an unreachable server changes nothing here`() = runTest {
        val a = Device("a", nine)
        a.store.setToken(FakeSyncServer.TOKEN)
        assertEquals(SyncRunner.Outcome.Off, a.runner.sync())

        a.turnOn()
        server.reachable = false
        a.checkIn()
        assertEquals(SyncRunner.Outcome.Unreachable(), a.runner.sync())
        assertTrue(server.batches.isEmpty())
    }

    @Test
    fun `an edit made elsewhere survives the next device to sync`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine + hour)
        a.turnOn()
        b.turnOn()
        a.runner.sync()
        b.runner.sync()
        a.runner.sync()

        b.time.now = nine + 2 * hour
        b.habitDao.putSynced(Habit.SEED_ID, "Piano", archived = false)
        b.runner.sync()
        // Later than the rename: a stale copy read as an edit now would win the merge.
        a.time.now = nine + 3 * hour
        a.runner.sync()
        b.runner.sync()

        assertEquals("Piano", a.habitDao.habits.single().name)
        assertEquals("Piano", b.habitDao.habits.single().name)
    }

    @Test
    fun `a batch that is not a record is skipped and the rest still arrives`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine)
        a.turnOn()
        server.batches += "not a record"
        a.checkIn()
        assertEquals(SyncRunner.Outcome.Synced, a.runner.sync())

        b.turnOn()
        assertEquals(SyncRunner.Outcome.Synced, b.runner.sync())
        assertEquals(1, b.sessionDao.sessions.size)
    }

    /** The one habit a merge restores: the open session's, so no session runs on an archived habit. */
    @Test
    fun `the open session's habit archived on another device is restored`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine + hour)
        a.turnOn()
        b.turnOn()
        a.checkIn()
        a.runner.sync()
        b.runner.sync()

        b.habitDao.putSynced(Habit.SEED_ID, "Seed", archived = true)
        b.runner.sync()
        a.runner.sync()

        for (device in listOf(a, b)) {
            assertEquals(
                listOf(FakeHabitDao.SEED_UUID),
                device.habitDao.habits.filterNot {
                    it.archived
                }.map { it.uuid },
            )
        }
    }

    @Test
    fun `two devices archiving every habit between them apart leave none active`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine + hour)
        val second = Habit(uuid = "second", name = "Piano", archived = false, createdAt = nine, channelId = "c")
        a.habitDao.insert(second)
        a.turnOn()
        b.turnOn()
        a.runner.sync()
        b.runner.sync()
        assertEquals(2, b.habitDao.habits.size)

        a.habitDao.putSynced(a.habitDao.habits.single { it.uuid == "second" }.id, "Piano", archived = true)
        b.habitDao.putSynced(Habit.SEED_ID, "Seed", archived = true)
        a.runner.sync()
        b.runner.sync()
        a.runner.sync()

        // Nothing is restored: both devices owe the setup page, as archiving the last habit does locally.
        for (device in listOf(a, b)) {
            assertEquals(emptyList<String>(), device.habitDao.habits.filterNot { it.archived }.map { it.uuid })
        }
    }

    @Test
    fun `a session checked in offline takes the lease once the server answers`() = runTest {
        val a = Device("a", nine)
        a.turnOn()
        server.reachable = false
        val s = a.checkIn()
        assertEquals(SyncRunner.Outcome.Unreachable(), a.runner.sync())

        server.reachable = true
        a.runner.sync()
        assertEquals(s.uuid, server.lease?.sessionUuid)
        assertEquals("a", server.lease?.holder)

        val asked = server.leaseRequests
        a.runner.sync()
        assertEquals(asked, server.leaseRequests)
    }

    @Test
    fun `a revoked token turns sync off here`() = runTest {
        val a = Device("a", nine)
        a.turnOn()
        server.revoked = true
        assertEquals(SyncRunner.Outcome.SignedOut, a.runner.sync())
        assertFalse(a.store.isOn())
    }

    @Test
    fun `a join the server cannot answer adopts nothing`() = runTest {
        val a = Device("a", nine, seedUuid = "a-seed")
        val b = Device("b", nine + hour, seedUuid = "b-seed")
        a.turnOn()
        a.runner.sync()
        b.turnOn()
        server.reachable = false

        assertEquals(SyncRunner.Outcome.Unreachable(), b.runner.join())
        assertEquals(listOf("b-seed"), b.habitDao.habits.map { it.uuid })
    }

    @Test
    fun `a long history pushes in batches the server takes and arrives whole`() = runTest {
        val a = Device("a", nine)
        val b = Device("b", nine)
        repeat(1_500) { i ->
            val s = a.checkIn()
            a.repo.checkOutAt(s.id, nine + i + 1, ClosedBy.IN_APP)
        }
        a.turnOn()
        b.turnOn()
        assertEquals(SyncRunner.Outcome.Synced, a.runner.sync())
        assertTrue(server.batches.size > 1)
        assertTrue(server.batches.all { SyncCodec.escapedSize(it) <= SyncCodec.MAX_BATCH_BYTES })

        b.runner.sync()
        assertEquals(1_500, b.sessionDao.sessions.size)
    }

    @Test
    fun `once sync is on a setup can no longer be abandoned`() = runTest {
        val a = Device("a", nine)
        a.turnOn()
        val s = a.checkIn()
        a.runner.sync()

        assertFalse(a.runner.abandonSetup())

        assertTrue(a.store.isOn())
        assertEquals(s.uuid, server.lease?.sessionUuid)
    }

    @Test
    fun `abandoning an unfinished setup signs out here and on the server`() = runTest {
        val a = Device("a", nine)
        a.store.setToken(FakeSyncServer.TOKEN)

        assertTrue(a.runner.abandonSetup())

        assertNull(a.store.token())
        assertEquals(1, server.signOuts)
    }

    @Test
    fun `a round keeps when it synced, or why it failed until the next one syncs`() = runTest {
        val a = Device("a", nine)
        a.turnOn()
        a.runner.sync()
        val synced = a.runner.status()!!.lastSyncedAt
        assertEquals(nine, synced)

        server.reachable = false
        server.unreachableAs = NoAnswer.SERVER
        a.checkIn()
        a.runner.sync()
        val failed = a.runner.status()!!
        assertEquals(SyncRunner.Outcome.Unreachable(NoAnswer.SERVER), failed.problem)
        assertEquals(synced, failed.lastSyncedAt)
        assertTrue(failed.owesPush)

        server.reachable = true
        a.runner.sync()
        val recovered = a.runner.status()!!
        assertNull(recovered.problem)
        assertFalse(recovered.owesPush)
    }
}
