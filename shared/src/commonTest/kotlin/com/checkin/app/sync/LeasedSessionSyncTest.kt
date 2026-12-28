package com.checkin.app.sync

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import com.checkin.app.record.RecordDays
import com.checkin.app.record.SessionWithMeta
import com.checkin.app.sync.TestTime.Companion.HOUR
import com.checkin.app.sync.TestTime.Companion.MINUTE
import com.checkin.app.testing.FakeSyncServer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The lease at check-in and the push-first check-out on a device that did not check in. */
class LeasedSessionSyncTest {
    private val time = TestTime()
    private val server = FakeSyncServer(time.now).apply { entitled = true }

    private class Said : SyncRefusals {
        /** What the user still reads, or null once cleared. */
        var refusal: SyncRefusal? = null

        var message: ServerMessage? = null

        override fun show(refusal: SyncRefusal, message: ServerMessage?) {
            this.refusal = refusal
            this.message = message
        }

        override fun clear() {
            refusal = null
            message = null
        }
    }

    private inner class Gated(scope: TestScope) {
        val device = SyncInstall(server, time, scope.backgroundScope)
        val said = Said()
        val sync = LeasedSessionSync(
            device.api, device.store, device.record, device.runner, said, device.effects, scope.backgroundScope,
            device.newId, { time.now }, { device.zone }, LeasedSessionSync.SERVER_WAIT_MS,
        )
        val open: SessionWithMeta get() = device.record.sessions.single { it.session.isOpen }

        /** A gated check-in as each app writes it: the lease first, then the row by that id. */
        suspend fun checkIn(): String? = sync.beforeCheckIn(device.newId())?.also { device.checkIn(device.habitId, it) }
    }

    /** The habit in use: the account's, once the seed has taken its id. */
    private val SyncInstall.habitId get() = record.habits.first().id

    private suspend fun TestScope.pair(): Pair<Gated, Gated> {
        val phone = Gated(this).apply { device.setUpFirst() }
        val tablet = Gated(this).apply { device.join() }
        return phone to tablet
    }

    /** The phone's open session, held by both. */
    private suspend fun Pair<Gated, Gated>.openOnPhone(): String {
        val id = assertNotNull(first.checkIn())
        first.device.runner.sync()
        second.device.runner.sync()
        assertEquals(id, second.open.id)
        return id
    }

    // The check-in --------------------------------------------------------------------------------------

    @Test
    fun `with sync off a check-in asks nothing`() = runTest {
        val phone = Gated(this)

        assertNotNull(phone.checkIn())

        assertTrue(server.requests.isEmpty())
        assertEquals(SessionClose.Now, phone.sync.beforeCheckOut(phone.open, ClosedBy.IN_APP))
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `a check-in takes the lease on its own id until its session's midnight`() = runTest {
        val phone = Gated(this).apply { device.setUpFirst() }

        val opened = assertNotNull(phone.checkIn())

        val lease = assertNotNull(server.lease)
        assertEquals(opened, lease.sessionId)
        assertEquals(phone.device.store.deviceId, lease.deviceId)
        assertEquals(RecordDays.midnightOf(phone.open.session), SyncInstants.parse(lease.expiresAt))
        assertEquals(opened, phone.device.store.leaseSessionId)
    }

    @Test
    fun `a refused check-in passes on the server's own words`() = runTest {
        val phone = Gated(this).apply { device.setUpFirst() }
        val body = """{"code":"lease_held","detail":"Estás en otro dispositivo.",
            "held":{"session_id":"s1","device_id":"d2","expires_at":"2099-12-21T20:00:00.000Z"}}"""
        server.intercept = {
            SyncReply.Answered(409, mapOf("content-language" to "es"), body.encodeToByteArray())
        }

        assertNull(phone.checkIn())
        assertEquals(ServerMessage("Estás en otro dispositivo.", "es"), phone.said.message)
        phone.sync.afterCheckIn(opened = true)
        assertNull(phone.said.message, "the next check-in that opens clears the words too")
    }

    @Test
    fun `another device's live lease refuses the check-in and says so`() = runTest {
        val (phone, tablet) = pair()
        phone.checkIn()

        assertNull(tablet.checkIn())

        assertTrue(tablet.device.record.sessions.isEmpty())
        assertEquals(SyncRefusal.OPEN_ELSEWHERE, tablet.said.refusal)
        tablet.sync.afterCheckIn(opened = false)
        assertNotNull(tablet.said.refusal, "a check-in that did not open leaves the refusal to be read")
        tablet.sync.afterCheckIn(opened = true)
        assertNull(tablet.said.refusal)
    }

    @Test
    fun `a lease whose session closed here is taken over`() = runTest {
        val devices = pair()
        val first = devices.openOnPhone()
        val tablet = devices.second
        // The tablet closes it before the phone hears and releases its lease.
        time.now += MINUTE
        tablet.device.checkOut(first)
        assertEquals(first, server.lease?.sessionId, "the phone still holds it")

        val second = assertNotNull(tablet.checkIn())

        assertEquals(second, server.lease?.sessionId)
        assertEquals(tablet.device.store.deviceId, server.lease?.deviceId)
    }

    @Test
    fun `an unreachable server never refuses a check-in`() = runTest {
        val phone = Gated(this).apply { device.setUpFirst() }
        server.goDown()

        assertNotNull(phone.checkIn())

        assertNull(phone.device.store.leaseSessionId)
        assertNull(phone.said.refusal)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a slow server costs a check-in the wait and no more`() = runTest {
        val phone = Gated(this).apply { device.setUpFirst() }
        server.intercept = { awaitCancellation() }
        val before = currentTime

        assertNotNull(phone.checkIn())

        assertEquals(LeasedSessionSync.SERVER_WAIT_MS, currentTime - before)
    }

    @Test
    fun `a revoked token signs out here and lets the check-in through`() = runTest {
        val phone = Gated(this).apply { device.setUpFirst() }
        server.revokeTokens()

        assertNotNull(phone.checkIn())

        assertNull(phone.device.store.token)
        assertEquals(SyncTrouble.SIGNED_OUT, phone.device.store.lastSyncProblem)
    }

    @Test
    fun `a failure of this device's own lets the write go ahead and is recorded`() = runTest {
        val devices = pair()
        devices.openOnPhone()
        val tablet = devices.second
        val there = tablet.open
        tablet.device.record.failure = IllegalStateException("disk")
        assertEquals(SessionClose.Now, tablet.sync.beforeCheckOut(there, ClosedBy.IN_APP))
        tablet.device.record.failure = IllegalStateException("disk")
        assertEquals("new", tablet.sync.beforeCheckIn("new"))

        assertEquals(
            listOf("LeasedSessionSync.beforeCheckOut", "LeasedSessionSync.beforeCheckIn"),
            tablet.device.effects.failures.map { it.first },
        )
        assertNull(tablet.said.refusal)
    }

    // The check-out -------------------------------------------------------------------------------------

    @Test
    fun `the device that checked in closes at once`() = runTest {
        val phone = Gated(this).apply { device.setUpFirst() }
        phone.checkIn()
        val asked = server.requests.size

        assertEquals(SessionClose.Now, phone.sync.beforeCheckOut(phone.open, ClosedBy.IN_APP))

        assertEquals(asked, server.requests.size)
    }

    @Test
    fun `another device pushes its close first and closes at that instant`() = runTest {
        val devices = pair()
        val opened = devices.openOnPhone()
        val (phone, tablet) = devices
        time.now += HOUR

        val close = tablet.sync.beforeCheckOut(tablet.open, ClosedBy.WIDGET)

        assertEquals(SessionClose.At(time.now), close)
        assertEquals(tablet.device.store.deviceId, server.log.last().deviceId)
        phone.device.runner.sync()
        val closed = phone.device.record.sessions.single { it.id == opened }
        assertEquals(time.now, closed.session.endedAt)
        assertEquals(EndReason.CHECKED_OUT, closed.meta.endReason)
        assertEquals(EndSource.WIDGET, closed.meta.endSource)
        assertEquals(tablet.device.store.deviceId, closed.meta.endDeviceId)
    }

    @Test
    fun `another device out of reach is refused the close`() = runTest {
        val devices = pair()
        devices.openOnPhone()
        val tablet = devices.second
        server.goDown()

        assertEquals(SessionClose.Refused, tablet.sync.beforeCheckOut(tablet.open, ClosedBy.IN_APP))
        assertEquals(SyncRefusal.CHECK_OUT_ON_OTHER_DEVICE, tablet.said.refusal)

        server.comeBack()
        assertEquals(SessionClose.At(time.now), tablet.sync.beforeCheckOut(tablet.open, ClosedBy.IN_APP))
        tablet.sync.afterCheckOut()
        assertNull(tablet.said.refusal)
    }

    /** The push stored the close but its answer was lost: the second try, under the same entry id, says so. */
    @Test
    fun `a close that reached the server unanswered is not refused`() = runTest {
        val devices = pair()
        devices.openOnPhone()
        val tablet = devices.second
        var lost = false
        server.intercept = { request ->
            if (!lost && request.method == "POST" && "/log" in request.url) {
                lost = true
                server.answer(request)
                awaitCancellation()
            } else {
                null
            }
        }
        val stored = server.log.size

        assertEquals(SessionClose.At(time.now), tablet.sync.beforeCheckOut(tablet.open, ClosedBy.IN_APP))

        assertTrue(lost)
        assertEquals(stored + 1, server.log.size)
    }

    @Test
    fun `a revoked token signs out here and lets the session close`() = runTest {
        val devices = pair()
        devices.openOnPhone()
        val tablet = devices.second
        server.revokeTokens()

        assertEquals(SessionClose.Now, tablet.sync.beforeCheckOut(tablet.open, ClosedBy.IN_APP))

        assertNull(tablet.device.store.token)
        assertNull(tablet.said.refusal)
    }
}
