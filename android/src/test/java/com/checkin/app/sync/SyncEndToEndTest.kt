package com.checkin.app.sync

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInResult
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SyncDevice
import com.checkin.app.testing.SyncDevice.Companion.DAY
import com.checkin.app.testing.SyncDevice.Companion.NOON
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two installs and one account through the app's own repositories and `device` store. The round's own
 * cases are `:shared`'s `SyncRoundTest`; this holds what this app brings to them.
 */
class SyncEndToEndTest {
    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON).apply { entitled = true }

    private fun device() = SyncDevice(server, time, "Reading")

    @Test
    fun `a session reaches the other device and what is kept by a matched habit's id follows it`() = runTest {
        val phone = device()
        phone.signIn()
        assertEquals(UploadResult.Done, phone.account.upload())
        val opened = (phone.checkIns.checkIn(phone.seedId) as CheckInResult.Opened).session.id
        time.now += 3_600_000L
        phone.checkIns.checkOutAt(opened, time.now, ClosedBy.IN_APP)
        assertEquals(RoundOutcome.Synced, phone.runner.sync())
        assertTrue(phone.outbox.queued.isEmpty())

        val tablet = device()
        tablet.signIn()
        val plan = (tablet.account.prepareJoin() as SyncAccount.Prepared.Ready).plan
        assertEquals(RoundOutcome.Synced, tablet.account.join(plan))

        assertEquals(phone.sessions.sessions.map { it.row }, tablet.sessions.sessions.map { it.row })
        assertEquals(listOf(phone.seedId), tablet.habits.habits.map { it.id })
        assertEquals(phone.seedId, tablet.settings.selectedHabitId())
        assertEquals(listOf(tablet.seedId), tablet.posted.retired)
    }
}
