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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Setup, rounds, the lease and leaving, each against [FakeSyncServer] through the real HAL client:
 * every path is found through links, so a wrong relation or template shows here as a failure.
 */
class SyncRoundTest {
    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON).apply { entitled = true }

    private fun device(seedName: String? = "Reading") = SyncDevice(server, time, seedName)

    private suspend fun SyncDevice.setUpFirst() {
        signIn()
        assertEquals(SetupStage.UPLOAD, account.stage())
        assertEquals(SyncRunner.SetupResult.Done, account.upload())
    }

    private suspend fun SyncDevice.checkIn(): String = (checkIns.checkIn(seedId) as CheckInResult.Opened).session.id

    @Test
    fun `the first device uploads its record as the account's snapshot`() = runTest {
        val phone = device()

        phone.setUpFirst()

        val snapshot = checkNotNull(server.snapshot)
        assertEquals(0L, snapshot.throughSeq)
        assertEquals(phone.store.deviceId, snapshot.deviceId)
        val position = checkNotNull(phone.local.position())
        assertEquals(snapshot.id, position.anchorId)
        assertEquals(SetupStage.DONE, phone.account.stage())
    }

    @Test
    fun `a write made once sync is on is pushed and confirmed`() = runTest {
        val phone = device()
        phone.setUpFirst()

        phone.checkIn()
        assertEquals(1, phone.outbox.queued.size)
        assertEquals(SyncRunner.Outcome.Synced, phone.runner.sync())

        assertTrue(phone.outbox.queued.isEmpty())
        assertEquals(1, server.log.size)
        val position = phone.local.position()!!
        assertEquals(server.log.last().seq, position.anchorSeq)
        assertEquals(server.log.last().entryId, position.anchorId)
    }

    @Test
    fun `a second device joins and takes the first's sessions`() = runTest {
        val phone = device()
        phone.setUpFirst()
        val opened = phone.checkIn()
        time.now += 3_600_000L
        phone.checkIns.checkOutAt(opened, time.now, ClosedBy.IN_APP)
        phone.runner.sync()

        val tablet = device()
        tablet.signIn()
        assertEquals(SetupStage.JOIN, tablet.account.stage())
        val prepared = tablet.account.prepareJoin() as SyncAccount.Prepared.Ready
        // The tablet holds no session, so the preview is skipped.
        assertTrue(prepared.plan.skipsPreview)
        assertEquals(SyncRunner.Outcome.Synced, tablet.account.join(prepared.plan))

        val joined = tablet.sessions.sessions.single()
        assertEquals(opened, joined.id)
        assertEquals(time.now, joined.stoppedAt)
        // Its unused seed of the same name became the account's habit.
        assertEquals(listOf(phone.seedId), tablet.habits.habits.map { it.id })
        assertEquals(phone.seedId, tablet.settings.selectedHabitId())
        assertEquals(listOf(tablet.seedId), tablet.posted.retired)
    }

    @Test
    fun `a round pulls another device's check-in and reports it opened`() = runTest {
        val phone = device()
        phone.setUpFirst()
        val tablet = device()
        tablet.signIn()
        tablet.account.join((tablet.account.prepareJoin() as SyncAccount.Prepared.Ready).plan)
        tablet.applied.clear()

        val opened = phone.checkIn()
        phone.runner.sync()
        tablet.runner.sync()

        assertEquals(opened, tablet.sessions.sessions.single().id)
        assertTrue(tablet.applied.any { it.opened })
    }

    @Test
    fun `pulls follow next links across pages`() = runTest {
        val phone = device()
        phone.setUpFirst()
        repeat(3) {
            val id = phone.checkIn()
            time.now += 60_000L
            phone.checkIns.checkOutAt(id, time.now, ClosedBy.IN_APP)
        }
        phone.runner.sync()
        assertEquals(6, server.log.size)

        val tablet = device()
        tablet.signIn()
        tablet.account.join((tablet.account.prepareJoin() as SyncAccount.Prepared.Ready).plan)

        assertEquals(3, tablet.sessions.sessions.size)
        assertEquals(server.log.last().seq, tablet.local.position()!!.appliedSeq)
    }

    @Test
    fun `an open session this device started takes the lease and a closed one releases it`() = runTest {
        val phone = device()
        phone.setUpFirst()

        val opened = phone.checkIn()
        phone.runner.sync()
        assertEquals(opened, server.lease?.sessionId)
        assertEquals(opened, phone.store.leaseSessionId)

        phone.checkIns.checkOutAt(opened, time.now + 1_000L, ClosedBy.IN_APP)
        phone.runner.sync()
        assertNull(server.lease)
        assertNull(phone.store.leaseSessionId)
    }

    @Test
    fun `a signed out refusal forgets the account and keeps a note`() = runTest {
        val phone = device()
        phone.setUpFirst()
        phone.checkIn()
        server.intercept = { FakeSyncServer.problem(401, "signed_out") }

        assertEquals(SyncRunner.Outcome.SignedOut, phone.runner.sync())

        assertNull(phone.local.position())
        assertTrue(phone.outbox.queued.isEmpty())
        assertNull(phone.store.token())
        assertEquals(SyncTrouble.SIGNED_OUT, phone.store.lastSyncProblem)
        // The record stays.
        assertEquals(1, phone.sessions.sessions.size)
    }

    @Test
    fun `a pull behind the trimmed log catches up from the snapshot`() = runTest {
        val phone = device()
        phone.setUpFirst()
        val tablet = device()
        tablet.signIn()
        tablet.account.join((tablet.account.prepareJoin() as SyncAccount.Prepared.Ready).plan)

        server.snapshotEvery = 1
        val opened = phone.checkIn()
        phone.runner.sync()
        // The snapshot the push asked for went up, then the log before it was trimmed.
        assertEquals(server.log.last().seq, server.snapshot!!.throughSeq)
        server.trimmedThrough = server.snapshot!!.throughSeq

        assertEquals(SyncRunner.Outcome.Synced, tablet.runner.sync())
        assertEquals(opened, tablet.sessions.sessions.single().id)
        assertEquals(server.snapshot!!.throughSeq, tablet.local.position()!!.appliedSeq)
    }

    @Test
    fun `a second upload to an account with a record joins instead`() = runTest {
        val phone = device()
        phone.setUpFirst()
        val tablet = device()
        tablet.signIn()
        // As if the tablet read the account before the phone set it up.
        assertEquals(SyncRunner.SetupResult.AccountHasRecord, tablet.runner.setupUpload())
        assertFalse(tablet.local.isOn())
    }

    /** Runs [write] once, while the first request [during] matches is on its way. */
    private fun whileSending(during: (SyncRequest) -> Boolean, write: suspend () -> Unit) {
        var written = false
        val before = server.intercept
        server.intercept = { request ->
            if (!written && during(request)) {
                written = true
                write()
            }
            before(request)
        }
    }

    /** A session checked in and out, and the seed habit renamed. */
    private suspend fun SyncDevice.useTheApp() {
        time.now += 60_000L
        val opened = checkIn()
        time.now += 60_000L
        checkIns.checkOutAt(opened, time.now, ClosedBy.IN_APP)
        habitRepository.rename(seedId, "Guitar")
    }

    private suspend fun assertASecondDeviceMatches(phone: SyncDevice) {
        assertTrue(phone.outbox.queued.isEmpty())
        val tablet = device()
        tablet.signIn()
        tablet.account.join((tablet.account.prepareJoin() as SyncAccount.Prepared.Ready).plan)
        assertEquals(1, phone.sessions.sessions.size)
        assertEquals(phone.sessions.sessions.map { it.row }, tablet.sessions.sessions.map { it.row })
        assertEquals("Guitar", tablet.habits.habits.single { it.id == phone.seedId }.name)
    }

    @Test
    fun `what is written while the first snapshot uploads reaches the account`() = runTest {
        val phone = device()
        whileSending({ "/snapshot-parts/" in it.url }) { phone.useTheApp() }

        phone.setUpFirst()

        assertASecondDeviceMatches(phone)
    }

    @Test
    fun `nothing is queued when nothing was written during the upload`() = runTest {
        val phone = device()
        phone.checkIn().let { phone.checkIns.checkOutAt(it, time.now + 1, ClosedBy.IN_APP) }

        phone.setUpFirst()

        assertTrue(server.log.isEmpty())
    }

    @Test
    fun `what is written while a record too large for a snapshot is pushed reaches the account`() = runTest {
        val phone = device()
        server.intercept = { request ->
            if (request.method == "POST" && request.url.endsWith("/snapshots")) {
                FakeSyncServer.problem(413, "too_large")
            } else {
                null
            }
        }
        whileSending({ it.method == "POST" && "/log" in it.url }) { phone.useTheApp() }

        phone.setUpFirst()

        assertASecondDeviceMatches(phone)
    }

    @Test
    fun `what is written during an upload whose answer was lost reaches the account`() = runTest {
        val phone = device()
        server.intercept = { request ->
            if (request.method == "POST" && request.url.endsWith("/snapshots")) {
                server.answer(request)
                SyncReply.NoAnswer(NoAnswer.TIMEOUT)
            } else {
                null
            }
        }
        whileSending({ "/snapshot-parts/" in it.url }) { phone.useTheApp() }
        phone.signIn()
        assertTrue(phone.account.upload() is SyncRunner.SetupResult.Failed)
        server.intercept = { null }

        phone.account.refresh()
        assertEquals(SetupStage.JOIN, phone.account.stage())
        phone.account.join((phone.account.prepareJoin() as SyncAccount.Prepared.Ready).plan)

        assertASecondDeviceMatches(phone)
    }

    @Test
    fun `cancel before setup completes revokes the token and keeps the record`() = runTest {
        val phone = device()
        phone.signIn()
        phone.checkIn()

        phone.account.cancel()

        assertNull(phone.store.token())
        assertNull(phone.store.lastSyncProblem)
        assertEquals(SetupStage.EMAIL, phone.account.stage())
        assertEquals(1, phone.sessions.sessions.size)
        assertTrue(server.requests.any { it.method == "DELETE" && it.url.endsWith("/tokens/current") })
    }

    @Test
    fun `an unpaid account stops at the purchase and a purchase opens the log`() = runTest {
        server.entitled = false
        val phone = device()
        phone.signIn()
        assertEquals(SetupStage.PURCHASE, phone.account.stage())

        val bought = phone.account.registerPurchase("sync_lifetime", "proof")

        assertTrue(bought is ApiResult.Ok)
        assertEquals(SetupStage.UPLOAD, phone.account.stage())
        assertNotNull(phone.store.links[SyncRelations.LOG])
    }

    @Test
    fun `devices list this one and remove another`() = runTest {
        val phone = device()
        phone.setUpFirst()
        val tablet = device()
        tablet.signIn()

        val listed = (phone.account.devices() as ApiResult.Ok).value
        assertEquals(2, listed.size)
        val other = listed.single { !it.current }
        assertEquals(tablet.store.deviceId, other.id)

        assertTrue(phone.account.removeDevice(other) is ApiResult.Ok)
        assertEquals(1, (phone.account.devices() as ApiResult.Ok).value.size)
    }

    @Test
    fun `a deletion request is kept and can be cancelled`() = runTest {
        val phone = device()
        phone.setUpFirst()

        val due = (phone.account.requestDeletion() as ApiResult.Ok).value
        assertNotNull(due)
        assertEquals(due, phone.store.deletionDueAt)

        assertTrue(phone.account.cancelDeletion() is ApiResult.Ok)
        assertNull(phone.store.deletionDueAt)
    }

    /** The server lost its newest entries to a restore: the device meets the account again and sends them. */
    @Test
    fun `a log that diverged is rejoined and the record sent again`() = runTest {
        val phone = device()
        phone.setUpFirst()
        phone.checkIn()
        phone.runner.sync()
        server.log.clear()

        assertEquals(SyncRunner.Outcome.Synced, phone.runner.sync())

        assertTrue(server.log.isNotEmpty())
        assertTrue(phone.outbox.queued.isEmpty())
    }

    /** A refund pauses rounds; the account read at the next launch lifts the pause once it is paid again. */
    @Test
    fun `a rejoin keeps an edit newer than the restored server's copy`() = runTest {
        val phone = device()
        phone.setUpFirst()
        val tablet = device()
        tablet.signIn()
        tablet.account.join((tablet.account.prepareJoin() as SyncAccount.Prepared.Ready).plan)
        time.now += 60_000L
        tablet.habitRepository.rename(phone.seedId, "Guitar")
        tablet.runner.sync()
        // The restore takes the server back to the phone's snapshot, before the edit.
        server.log.clear()

        tablet.runner.sync()

        assertEquals("Guitar", tablet.habits.habits.single().name)
        phone.runner.sync()
        assertEquals("Guitar", phone.habits.habits.single().name)
    }

    @Test
    fun `a pause is lifted by the read at launch`() = runTest {
        val phone = device()
        phone.setUpFirst()
        phone.checkIn()
        val paused = SyncRunner.Outcome.Stopped(SyncTrouble.NOT_ENTITLED)
        server.entitled = false
        assertEquals(paused, phone.runner.sync())
        server.entitled = true
        assertEquals(paused, phone.runner.sync())

        phone.account.readAtLaunch()

        assertEquals(SyncRunner.Outcome.Synced, phone.runner.sync())
    }
}
