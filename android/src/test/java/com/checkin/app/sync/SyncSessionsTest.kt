package com.checkin.app.sync

import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.notify.NotificationChannels
import com.checkin.app.notify.NotificationIds
import com.checkin.app.notify.StringResolver
import com.checkin.app.session.SessionSync.CheckOutPermit
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeNotifier
import com.checkin.app.testing.FakeReminderSettings
import com.checkin.app.testing.FakeSessionZones
import com.checkin.app.testing.FakeSyncDao
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.PlainSecretBox
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class SyncSessionsTest {

    // 2026-06-15 09:00 UTC.
    private val nine = 1_781_514_000_000L
    private val server = FakeSyncServer().apply { now = nine }

    private class Rig(scope: TestScope, server: FakeSyncServer, now: Long, on: Boolean = true) {
        val time = FakeTimeSource(now, LocalDate.of(2026, 6, 15))
        val dao = FakeCheckInSessionDao()
        val repo = CheckInRepository(dao, time)
        val syncDao = FakeSyncDao().apply { meta[SyncMeta.DEVICE_ID] = "b" }
        val store = SyncStore(syncDao, PlainSecretBox())
        val runner = SyncRunner(
            server,
            store,
            LocalRecord(
                repo,
                FakeHabitDao(),
                FakeReminderSettings(),
                FakeSessionZones(),
                object : LocalRecord.SessionWrites {
                    override suspend fun adopt(session: CheckInSession, zone: ZoneId) = repo.insertSynced(session)

                    override suspend fun close(uuid: String, atMillis: Long, closedBy: ClosedBy) =
                        repo.closeSynced(uuid, atMillis, closedBy)
                },
                { ZoneId.of("UTC") },
                time::nowMillis,
            ),
        ) { }
        val notifier = FakeNotifier()
        val sessions =
            SyncSessions(
                server,
                store,
                runner,
                repo,
                time,
                SyncRefusals(notifier, StringResolver { "copy-$it" }),
                scope.backgroundScope,
            )

        init {
            if (on) {
                scope.launch {
                    store.setToken(FakeSyncServer.TOKEN)
                    store.saveProgress(SetupProgress(SetupStep.DONE))
                }
            }
        }
    }

    @Test
    fun `with sync off a check-in asks nothing`() = runTest(UnconfinedTestDispatcher()) {
        server.reachable = false
        val rig = Rig(this, server, nine, on = false)
        assertNotNull(rig.sessions.beforeCheckIn())
        assertNull(server.lease)
    }

    @Test
    fun `a check-in takes the lease until its session's midnight`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        val uuid = rig.sessions.beforeCheckIn()
        assertEquals(SessionLease(checkNotNull(uuid), "b", 1_781_568_000_000L), server.lease)
    }

    @Test
    fun `another device's live lease refuses the check-in and says why`() = runTest(UnconfinedTestDispatcher()) {
        server.lease = SessionLease("s-a", "a", nine + 1)
        val rig = Rig(this, server, nine)

        assertNull(rig.sessions.beforeCheckIn())
        val shown = rig.notifier.shown.single()
        assertEquals(NotificationIds.SYNC_REFUSAL to NotificationChannels.SYNC, shown.id to shown.channelId)
        assertEquals("copy-${R.string.sync_notice_open_elsewhere}", shown.body)
    }

    @Test
    fun `a lease whose session is closed here is replaced`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        val closed =
            CheckInSession(
                startedAt = nine - 10,
                stoppedAt = nine - 5,
                duration = 5,
                dateKey = "2026-06-15",
                habitId = 1,
                uuid = "s-a",
                closedBy = ClosedBy.IN_APP,
            )
        rig.repo.insertSynced(closed)
        server.lease = SessionLease("s-a", "a", nine + 1)

        assertNotNull(rig.sessions.beforeCheckIn())
    }

    @Test
    fun `an unreachable server lets the check-in through`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        server.reachable = false
        assertNotNull(rig.sessions.beforeCheckIn())
    }

    @Test
    fun `a check-in that did not open gives its lease back`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        val uuid = checkNotNull(rig.sessions.beforeCheckIn())
        rig.sessions.afterCheckIn(uuid, opened = false)
        assertEquals(listOf(uuid), server.released)
        assertNull(server.lease)
    }

    @Test
    fun `this device's own session closes here, online or not`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        server.reachable = false
        val open = CheckInSession(startedAt = nine - 10, dateKey = "2026-06-15", habitId = 1, uuid = "mine")
        assertEquals(CheckOutPermit.Now, rig.sessions.beforeCheckOut(open, ClosedBy.IN_APP))
    }

    @Test
    fun `another device's session closes through the server or not at all`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        val theirs = SyncSession("theirs", "habit", nine - 10, "2026-06-15", "UTC", startedOn = "a")
        rig.syncDao.putSessions(listOf(SyncedSession.of(theirs)))
        val open = CheckInSession(startedAt = nine - 10, dateKey = "2026-06-15", habitId = 1, uuid = "theirs")

        assertEquals(CheckOutPermit.At(nine), rig.sessions.beforeCheckOut(open, ClosedBy.IN_APP))
        assertEquals(1, server.batches.size)

        server.reachable = false
        assertEquals(CheckOutPermit.Refused, rig.sessions.beforeCheckOut(open, ClosedBy.IN_APP))
        assertEquals("copy-${R.string.sync_notice_check_out_elsewhere}", rig.notifier.shown.single().body)

        rig.sessions.afterCheckOut(open.copy(stoppedAt = nine))
        assertEquals(listOf(NotificationIds.SYNC_REFUSAL), rig.notifier.cancelled)
    }

    @Test
    fun `until setup finishes a check-in takes no lease`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine, on = false)
        rig.store.setToken(FakeSyncServer.TOKEN)
        rig.store.saveProgress(SetupProgress(SetupStep.MERGE_PREVIEW))

        assertNotNull(rig.sessions.beforeCheckIn())
        assertNull(server.lease)
        assertEquals(0, server.leaseRequests)
    }

    @Test
    fun `a revoked token signs out here and lets another device's session close here`() =
        runTest(UnconfinedTestDispatcher()) {
            val rig = Rig(this, server, nine)
            val theirs = SyncSession("theirs", "habit", nine - 10, "2026-06-15", "UTC", startedOn = "a")
            rig.syncDao.putSessions(listOf(SyncedSession.of(theirs)))
            val open = CheckInSession(startedAt = nine - 10, dateKey = "2026-06-15", habitId = 1, uuid = "theirs")
            server.revoked = true

            assertEquals(CheckOutPermit.Now, rig.sessions.beforeCheckOut(open, ClosedBy.IN_APP))
            assertEquals(false, rig.store.isOn())
            assertNull(rig.store.token())
        }

    @Test
    fun `a granted check-in is remembered as leased`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        val uuid = rig.sessions.beforeCheckIn()
        assertEquals(uuid, rig.store.leasedSession())
    }

    @Test
    fun `a close that reached the server unanswered is not refused`() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, server, nine)
        val theirs = SyncSession("theirs", "habit", nine - 10, "2026-06-15", "UTC", startedOn = "a")
        rig.syncDao.putSessions(listOf(SyncedSession.of(theirs)))
        val open = CheckInSession(startedAt = nine - 10, dateKey = "2026-06-15", habitId = 1, uuid = "theirs")
        server.pushAnswersLost = true

        assertEquals(CheckOutPermit.At(nine), rig.sessions.beforeCheckOut(open, ClosedBy.IN_APP))
    }
}
