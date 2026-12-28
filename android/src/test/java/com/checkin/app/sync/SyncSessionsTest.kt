package com.checkin.app.sync

import com.checkin.app.R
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What this app writes and says of sync's answers around a check-in and a check-out. The lease's own
 * cases are `:shared`'s `LeasedSessionSyncTest`.
 */
class SyncSessionsTest {
    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON).apply { entitled = true }

    private class Gated(val device: SyncDevice, val sessions: SyncSessions, val notifier: FakeNotifier)

    private fun TestScope.gated(device: SyncDevice): Gated {
        val notifier = FakeNotifier()
        val leased = LeasedSessionSync(
            device.api,
            device.store,
            device.local,
            device.runner,
            RefusalNotices(notifier, StringResolver { "copy-$it" }),
            device.effects,
            backgroundScope,
            device.newId,
            time::nowMillis,
            { time.zone().id },
            LeasedSessionSync.SERVER_WAIT_MS,
        )
        val sessions = SyncSessions(leased, device.runner, backgroundScope, device.newId)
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
    fun `another device's live lease refuses the check-in and says so`() = runTest {
        val (phone, tablet) = twoDevices(this)
        phone.checkIn()

        assertNull(tablet.checkIn())

        assertTrue(tablet.device.sessions.sessions.isEmpty())
        assertEquals(NotificationIds.SYNC_REFUSAL, tablet.notifier.shown.single().id)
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
        server.intercept = { SyncReply.Unanswered(NoAnswer.OFFLINE) }

        assertEquals(CheckOutPermit.Refused, tablet.sessions.beforeCheckOut(there, ClosedBy.IN_APP))
        assertEquals(NotificationIds.SYNC_REFUSAL, tablet.notifier.shown.single().id)
    }

    @Test
    fun `a refusal is said in the server's words when they are in the app's language`() {
        val notifier = FakeNotifier()
        val notices = RefusalNotices(notifier) { if (it == R.string.language_code) "es" else "own" }

        notices.show(SyncRefusal.OPEN_ELSEWHERE, ServerMessage("Del servidor", "es"))
        notices.show(SyncRefusal.OPEN_ELSEWHERE, ServerMessage("From the server", "en"))
        notices.show(SyncRefusal.OPEN_ELSEWHERE, null)

        assertEquals(listOf("Del servidor", "own", "own"), notifier.shown.map { it.body })
    }
}
