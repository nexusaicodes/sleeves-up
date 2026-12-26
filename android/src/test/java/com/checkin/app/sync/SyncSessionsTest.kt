package com.checkin.app.sync

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInResult
import com.checkin.app.notify.NotificationIds
import com.checkin.app.notify.StringResolver
import com.checkin.app.session.SessionSync.CheckOutPermit
import com.checkin.app.testing.FakeNotifier
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SyncDevice
import com.checkin.app.testing.SyncDevice.Companion.DAY
import com.checkin.app.testing.SyncDevice.Companion.NOON
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lease at check-in and the push-first check-out on a device that did not check in. */
class SyncSessionsTest {
    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON).apply { entitled = true }

    private class Gated(val device: SyncDevice, val sessions: SyncSessions, val notifier: FakeNotifier)

    private fun TestScope.gated(device: SyncDevice): Gated {
        val notifier = FakeNotifier()
        val sessions = SyncSessions(
            device.api,
            device.store,
            device.local,
            device.runner,
            time,
            SyncRefusals(notifier, StringResolver { "copy-$it" }),
            backgroundScope,
            device.newId,
        )
        return Gated(device, sessions, notifier)
    }

    private suspend fun twoDevices(scope: TestScope): Pair<Gated, Gated> {
        val phone = SyncDevice(server, time, "Reading")
        phone.signIn()
        phone.account.upload()
        val tablet = SyncDevice(server, time, "Reading")
        tablet.signIn()
        tablet.account.join((tablet.account.prepareJoin() as SyncAccount.Prepared.Ready).plan)
        return scope.gated(phone) to scope.gated(tablet)
    }

    /** A gated check-in as `SessionActions` writes it: the lease first, then the row by that id. */
    private suspend fun Gated.checkIn(): CheckInSession? {
        val id = sessions.beforeCheckIn() ?: return null
        val result = device.checkIns.checkIn(device.seedId, id = id)
        return (result as? CheckInResult.Opened)?.session
    }

    @Test
    fun `a check-in takes the lease on its own id`() = runTest {
        val (phone, _) = twoDevices(this)

        val opened = checkNotNull(phone.checkIn())

        assertEquals(opened.id, server.lease?.sessionId)
        assertEquals(phone.device.store.deviceId, server.lease?.deviceId)
        assertEquals(opened.id, phone.device.store.leaseSessionId)
    }

    @Test
    fun `another device's live lease refuses the check-in and says so`() = runTest {
        val (phone, tablet) = twoDevices(this)
        phone.checkIn()

        assertNull(tablet.checkIn())

        assertTrue(tablet.device.sessions.sessions.isEmpty())
        assertEquals(NotificationIds.SYNC_REFUSAL, tablet.notifier.shown.single().id)
    }

    @Test
    fun `a lease whose session closed here is taken over`() = runTest {
        val (phone, tablet) = twoDevices(this)
        val first = phone.checkIn()!!
        phone.device.runner.sync()
        tablet.device.runner.sync()
        // The tablet hears of the close before the phone releases its lease.
        time.now += 60_000L
        tablet.device.checkIns.checkOutAt(first.id, time.now, ClosedBy.IN_APP)

        val second = tablet.checkIn()

        assertNotNull(second)
        assertEquals(second!!.id, server.lease?.sessionId)
        assertEquals(tablet.device.store.deviceId, server.lease?.deviceId)
    }

    @Test
    fun `an unreachable server never refuses a check-in`() = runTest {
        val (phone, _) = twoDevices(this)
        server.intercept = { com.checkin.app.sync.SyncReply.NoAnswer(NoAnswer.OFFLINE) }

        assertNotNull(phone.checkIn())
        assertNull(phone.device.store.leaseSessionId)
    }

    @Test
    fun `the device that checked in closes at once`() = runTest {
        val (phone, _) = twoDevices(this)
        val opened = phone.checkIn()!!
        val before = server.requests.size

        assertEquals(CheckOutPermit.Now, phone.sessions.beforeCheckOut(opened, ClosedBy.IN_APP))
        assertEquals(before, server.requests.size)
    }

    @Test
    fun `another device pushes its close first and closes at that instant`() = runTest {
        val (phone, tablet) = twoDevices(this)
        val opened = phone.checkIn()!!
        phone.device.runner.sync()
        tablet.device.runner.sync()
        val there = tablet.device.sessions.sessions.single()
        time.now += 3_600_000L

        val permit = tablet.sessions.beforeCheckOut(there, ClosedBy.IN_APP)

        assertEquals(CheckOutPermit.At(time.now), permit)
        val pushed = server.log.last()
        assertEquals(tablet.device.store.deviceId, pushed.deviceId)
        assertTrue(opened.id in pushed.changeSet)

        // A round pulls that entry back before the check-out writes it: the close is still its own.
        tablet.device.runner.sync()
        val checkIns = tablet.device.checkIns
        assertNull(checkIns.checkOutAt(there.id, time.now, ClosedBy.IN_APP))
        assertEquals(there.id, checkIns.closedHereAt(there.id, time.now)?.id)
        phone.device.runner.sync()
        assertNull(phone.device.checkIns.closedHereAt(there.id, time.now))
    }

    @Test
    fun `another device out of reach is refused the close`() = runTest {
        val (phone, tablet) = twoDevices(this)
        phone.checkIn()
        phone.device.runner.sync()
        tablet.device.runner.sync()
        val there = tablet.device.sessions.sessions.single()
        server.intercept = { com.checkin.app.sync.SyncReply.NoAnswer(NoAnswer.OFFLINE) }

        assertEquals(CheckOutPermit.Refused, tablet.sessions.beforeCheckOut(there, ClosedBy.IN_APP))
        assertEquals(NotificationIds.SYNC_REFUSAL, tablet.notifier.shown.single().id)
    }
}
