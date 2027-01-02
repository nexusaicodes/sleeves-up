package com.checkin.app.sync

import com.checkin.app.record.EndReason
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.sync.TestTime.Companion.HOUR
import com.checkin.app.sync.TestTime.Companion.MINUTE
import com.checkin.app.testing.FakeSyncServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Setup, rounds, the lease and leaving, each between installs on one [FakeSyncServer] through the
 * real HAL client: every path is found through links, so a wrong relation or template shows here as a
 * failure.
 */
class SyncRoundTest {
    private val time = TestTime()
    private val server = FakeSyncServer(time.now).apply { entitled = true }

    private fun TestScope.device(seedName: String? = "Reading") = SyncInstall(server, time, backgroundScope, seedName)

    /** Two installs of one account, the first holding its seed habit. */
    private suspend fun TestScope.pair(): Pair<SyncInstall, SyncInstall> {
        val phone = device().apply { setUpFirst() }
        val tablet = device().apply { join() }
        tablet.effects.applied.clear()
        return phone to tablet
    }

    private suspend fun assertSynced(device: SyncInstall) = assertEquals(RoundOutcome.Synced, device.runner.sync())

    // Setup --------------------------------------------------------------------------------------------

    @Test
    fun `the first device uploads its record as the account's snapshot`() = runTest {
        val phone = device()
        phone.useOnce()

        phone.setUpFirst()

        val snapshot = assertNotNull(server.snapshot)
        assertEquals(0L, snapshot.throughSeq)
        assertEquals(phone.store.deviceId, snapshot.deviceId)
        assertEquals(snapshot.id, phone.record.position()?.anchor?.id)
        assertEquals(SetupStage.DONE, phone.account.stage())
        assertTrue(server.log.isEmpty())
        assertTrue(phone.record.outbox.isEmpty())
    }

    @Test
    fun `a second device joins and takes the first's sessions`() = runTest {
        val phone = device().apply { setUpFirst() }
        val opened = phone.useOnce()
        assertSynced(phone)

        val tablet = device()
        val plan = tablet.signInToJoin()
        // The tablet holds no session, so the preview is skipped.
        assertTrue(plan.skipsPreview)
        assertEquals(RoundOutcome.Synced, tablet.account.join(plan))

        assertEquals(phone.record.sessions, tablet.record.sessions)
        assertEquals(opened, tablet.record.sessions.single().id)
        // Its unused seed of the same name became the account's habit, and the app was told.
        assertEquals(listOf(phone.seedId), tablet.record.habits.map { it.id })
        assertEquals(listOf(tablet.seedId to phone.seedId), tablet.effects.moved)
    }

    @Test
    fun `a joining device merges its own sessions`() = runTest {
        val phone = device("Gym")
        phone.useOnce()
        phone.setUpFirst()
        val tablet = device("Reading")
        tablet.useOnce()

        val plan = tablet.signInToJoin()
        assertFalse(plan.skipsPreview)
        assertEquals(JoinPreview(newSessions = 1, newHabits = 1), plan.preview)
        assertEquals(1, tablet.record.sessions.size, "nothing is applied before Merge")
        assertEquals(RoundOutcome.Synced, tablet.account.join(plan))
        assertSynced(phone)

        for (device in listOf(phone, tablet)) {
            assertEquals(setOf<String?>("Gym", "Reading"), device.habitNames.toSet())
            assertEquals(2, device.record.sessions.size)
        }
        assertEquals(2, tablet.record.habits.map { it.reminderMinute }.toSet().size, "no two ring at one minute")
        assertTrue(tablet.effects.moved.isEmpty(), "a habit with sessions keeps its id")
    }

    @Test
    fun `a second upload to an account with a record joins instead`() = runTest {
        device().setUpFirst()
        val tablet = device()
        tablet.signIn()

        // As if the tablet read the account before the phone set it up.
        assertEquals(UploadResult.AccountHasRecord, tablet.account.upload())
        assertFalse(tablet.record.isOn())
    }

    @Test
    fun `an unpaid account stops at the purchase and a purchase opens the log`() = runTest {
        server.entitled = false
        val phone = device()
        phone.signIn()
        assertEquals(SetupStage.PURCHASE, phone.account.stage())

        val bought = phone.account.registerPurchase("sync_lifetime", "proof")

        assertTrue(bought.isOk)
        assertEquals(SetupStage.UPLOAD, phone.account.stage())
        assertNotNull(phone.store.links[SyncRelations.LOG])
    }

    @Test
    fun `a purchase settled outside setup waits for a sign-in and is read by the flow that waits on it`() = runTest {
        server.entitled = false
        val phone = device()
        assertFalse(phone.account.settlePurchase("sync_lifetime", "proof"))
        assertTrue(server.requests.isEmpty())
        phone.signIn()

        assertTrue(phone.account.settlePurchase("sync_lifetime", "proof"))

        assertEquals(SetupStage.PURCHASE, phone.account.stage())
        phone.account.refresh()
        assertEquals(SetupStage.UPLOAD, phone.account.stage())
    }

    @Test
    fun `cancel before setup completes revokes the token and keeps the record`() = runTest {
        val phone = device()
        phone.signIn()
        phone.checkIn()

        phone.account.cancel()

        assertNull(phone.store.token)
        assertNull(phone.store.lastSyncProblem)
        assertEquals(SetupStage.EMAIL, phone.account.stage())
        assertEquals(1, phone.record.sessions.size)
        assertTrue(server.requests.any { it.method == "DELETE" && it.url.endsWith("/tokens/current") })
    }

    @Test
    fun `cancel once setup is done changes nothing`() = runTest {
        val phone = device().apply { setUpFirst() }

        phone.account.cancel()

        assertNotNull(phone.store.token)
        assertEquals(SetupStage.DONE, phone.account.stage())
    }

    @Test
    fun `calls under way can be walked away from by a caller that cannot cancel them`() = runTest {
        val phone = device()
        phone.signIn()
        server.intercept = { awaitCancellation() }
        supervisorScope {
            val upload = async { phone.account.upload() }
            val devices = async { phone.account.devices() }
            delay(1)

            phone.account.interrupt()

            assertFailsWith<CancellationException> { upload.await() }
            assertFailsWith<CancellationException> { devices.await() }
        }
        assertNull(phone.record.position())
        assertTrue(phone.effects.failures.isEmpty(), "walking away is no failure")
    }

    @Test
    fun `a database that fails while a join is prepared fails the download and is recorded`() = runTest {
        device().setUpFirst()
        val tablet = device()
        tablet.signIn()
        server.intercept = {
            tablet.record.failure = IllegalStateException("disk")
            null
        }

        assertEquals(SyncAccount.Prepared.Failed(RoundOutcome.Failed), tablet.account.prepareJoin())
        assertEquals(listOf("SyncAccount.prepareJoin"), tablet.effects.failures.map { it.first })
    }

    @Test
    fun `a join whose transaction fails throws and can be made again`() = runTest {
        device().setUpFirst()
        val tablet = device()
        val plan = tablet.signInToJoin()
        tablet.record.failure = IllegalStateException("disk")

        assertFailsWith<IllegalStateException> { tablet.account.join(plan) }

        assertFalse(tablet.record.isOn())
        assertEquals(RoundOutcome.Synced, tablet.account.join(plan))
    }

    // Writes made while the first upload is on its way ---------------------------------------------------

    /** Runs [write] once, while the first request [during] matches is on its way. */
    private fun whileSending(during: (SyncRequest) -> Boolean, write: () -> Unit) {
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
    private fun SyncInstall.useTheApp() {
        time.now += MINUTE
        useOnce()
        rename(seedId, "Guitar")
    }

    private suspend fun TestScope.assertASecondDeviceMatches(phone: SyncInstall) {
        assertTrue(phone.record.outbox.isEmpty())
        val tablet = device(seedName = null).apply { join() }
        assertEquals(1, phone.record.sessions.size)
        assertEquals(phone.record.sessions, tablet.record.sessions)
        assertEquals(listOf(phone.seedId to "Guitar"), tablet.record.habits.map { it.id to it.name })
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
        phone.useOnce()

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
                SyncReply.Unanswered(NoAnswer.TIMEOUT)
            } else {
                null
            }
        }
        whileSending({ "/snapshot-parts/" in it.url }) { phone.useTheApp() }
        phone.signIn()
        assertIs<UploadResult.Failed>(phone.account.upload())
        assertNotNull(server.snapshot)
        server.comeBack()

        phone.account.refresh()
        assertEquals(SetupStage.JOIN, phone.account.stage())
        phone.account.join(assertIs<SyncAccount.Prepared.Ready>(phone.account.prepareJoin()).plan)

        assertASecondDeviceMatches(phone)
    }

    // Rounds --------------------------------------------------------------------------------------------

    @Test
    fun `a write made once sync is on is pushed and confirmed`() = runTest {
        val phone = device().apply { setUpFirst() }

        phone.checkIn()
        assertEquals(1, phone.record.outbox.size)
        assertSynced(phone)

        assertTrue(phone.record.outbox.isEmpty())
        val stored = server.log.single()
        assertEquals(Anchor(stored.seq, stored.entryId), phone.record.position()?.anchor)
        assertEquals(time.now, phone.store.lastSyncedAt)
    }

    @Test
    fun `a write made once sync is on reaches the other device whole`() = runTest {
        val phone = device(seedName = null).apply { setUpFirst() }
        phone.rename(phone.seedId, "Gym")
        assertSynced(phone)
        val tablet = device(seedName = null).apply { join() }
        assertEquals(listOf<String?>("Gym"), tablet.habitNames, "the unused seed habit became the account's")
        assertEquals(listOf(phone.seedId), tablet.record.habits.map { it.id })

        phone.useOnce()
        assertSynced(phone)
        assertSynced(tablet)

        assertEquals(phone.record.sessions, tablet.record.sessions, "whole rows, the first device's stamps included")
    }

    @Test
    fun `a round pulls another device's check-in and reports it opened`() = runTest {
        val (phone, tablet) = pair()

        val opened = phone.checkIn()
        assertSynced(phone)
        assertSynced(tablet)

        assertEquals(opened, tablet.record.sessions.single().id)
        assertTrue(tablet.effects.applied.any { it.opened })
    }

    @Test
    fun `an open session arrives open in its own zone`() = runTest {
        val (phone, tablet) = pair()
        phone.zone = "Asia/Kolkata"
        tablet.zone = "America/New_York"

        val opened = phone.checkIn()
        assertSynced(phone)
        assertSynced(tablet)

        val arrived = assertNotNull(tablet.record.openSession())
        assertEquals(opened, arrived.id)
        assertEquals("Asia/Kolkata", arrived.session.timeZone)
    }

    @Test
    fun `two check-ins made apart hand the earlier over to the later`() = runTest {
        val (phone, tablet) = pair()
        phone.checkIn()
        time.now += HOUR
        tablet.checkIn(habitId = phone.seedId)
        assertSynced(phone)
        assertSynced(tablet)
        assertSynced(phone)

        for (device in listOf(phone, tablet)) {
            val (earlier, later) = device.record.sessions
            assertEquals(EndReason.HANDOVER, earlier.meta.endReason)
            assertEquals(later.session.startedAt, earlier.session.endedAt)
            assertTrue(later.session.isOpen)
        }
    }

    @Test
    fun `pulls follow next links across pages`() = runTest {
        val (phone, tablet) = pair()
        repeat(3) { phone.useOnce() }
        assertSynced(phone)
        assertEquals(6, server.log.size)

        assertSynced(tablet)

        assertEquals(3, tablet.record.sessions.size)
        assertEquals(phone.record.sessions, tablet.record.sessions)
        assertEquals(server.log.last().seq, tablet.record.position()?.appliedSeq)
    }

    @Test
    fun `a pull behind the trimmed log catches up from the snapshot`() = runTest {
        val (phone, tablet) = pair()
        server.snapshotEvery = 1
        val opened = phone.checkIn()
        assertSynced(phone)
        // The snapshot the push asked for went up, then the log before it was trimmed.
        assertEquals(server.log.last().seq, server.snapshot?.throughSeq)
        server.trimmedThrough = server.latestSeq

        assertSynced(tablet)

        assertEquals(opened, tablet.record.sessions.single().id)
        assertEquals(phone.record.sessions, tablet.record.sessions)
        assertEquals(server.latestSeq, tablet.record.position()?.appliedSeq)
    }

    @Test
    fun `a reminder answered on one device arrives on the other`() = runTest {
        val (phone, tablet) = pair()
        phone.ringAndSkip(phone.seedId, "2026-12-21")
        assertSynced(phone)
        assertSynced(tablet)

        assertEquals(listOf(NudgeEventKind.SHOWN, NudgeEventKind.SKIPPED), tablet.record.events.map { it.kind })
        assertTrue(tablet.effects.applied.any { it.remindersChanged })
    }

    /** The server lost its newest entries to a restore: the device meets the account again and sends them. */
    @Test
    fun `a log that diverged is rejoined and the record sent again`() = runTest {
        val phone = device().apply { setUpFirst() }
        phone.useOnce()
        assertSynced(phone)
        server.log.clear()

        assertSynced(phone)

        assertTrue(server.log.isNotEmpty())
        assertTrue(phone.record.outbox.isEmpty())
        val tablet = device().apply { join() }
        assertEquals(phone.record.sessions, tablet.record.sessions)
    }

    @Test
    fun `a rejoin keeps an edit newer than the restored server's copy`() = runTest {
        val (phone, tablet) = pair()
        time.now += MINUTE
        tablet.rename(phone.seedId, "Guitar")
        assertSynced(tablet)
        // The restore takes the server back to the phone's snapshot, before the edit.
        server.log.clear()

        assertSynced(tablet)
        assertEquals(listOf<String?>("Guitar"), tablet.habitNames)
        assertSynced(phone)
        assertEquals(listOf<String?>("Guitar"), phone.habitNames)
    }

    @Test
    fun `an unreachable server keeps what waits and says why`() = runTest {
        val phone = device().apply { setUpFirst() }
        phone.useOnce()
        server.goDown()

        assertEquals(RoundOutcome.Stopped(SyncTrouble.NO_NETWORK), phone.runner.sync())
        assertEquals(SyncTrouble.NO_NETWORK, phone.store.lastSyncProblem)
        assertTrue(phone.runner.owesPush())

        server.comeBack()
        assertSynced(phone)
        assertFalse(phone.runner.owesPush())
        assertNull(phone.store.lastSyncProblem)
    }

    // The lease -------------------------------------------------------------------------------------------

    @Test
    fun `an open session this device started takes the lease and a closed one releases it`() = runTest {
        val phone = device().apply { setUpFirst() }

        val opened = phone.checkIn()
        assertSynced(phone)
        assertEquals(opened, server.lease?.sessionId)
        assertEquals(opened, phone.store.leaseSessionId)

        time.now += MINUTE
        phone.checkOut(opened)
        assertSynced(phone)
        assertNull(server.lease)
        assertNull(phone.store.leaseSessionId)
    }

    // The account -----------------------------------------------------------------------------------------

    @Test
    fun `a signed out refusal forgets the account and keeps a note`() = runTest {
        val phone = device().apply { setUpFirst() }
        phone.checkIn()
        server.revokeTokens()

        assertEquals(RoundOutcome.SignedOut, phone.runner.sync())

        assertNull(phone.record.position())
        assertTrue(phone.record.outbox.isEmpty())
        assertNull(phone.store.token)
        assertEquals(SyncTrouble.SIGNED_OUT, phone.store.lastSyncProblem)
        // The record stays.
        assertEquals(1, phone.record.sessions.size)
    }

    @Test
    fun `an account whose deletion came due is noted as deleted`() = runTest {
        val phone = device().apply { setUpFirst() }
        phone.account.requestDeletion()
        time.now = assertNotNull(phone.store.deletionDueAt)
        server.revokeTokens()

        phone.account.readAtLaunch()

        assertEquals(SyncTrouble.ACCOUNT_DELETED, phone.store.lastSyncProblem)
        assertNull(phone.store.token)
    }

    /** A refund pauses rounds; the account read at the next launch lifts the pause once it is paid again. */
    @Test
    fun `a pause is lifted by the read at launch`() = runTest {
        val phone = device().apply { setUpFirst() }
        phone.checkIn()
        val paused = RoundOutcome.Stopped(SyncTrouble.NOT_ENTITLED)
        server.entitled = false
        assertEquals(paused, phone.runner.sync())
        server.entitled = true
        assertEquals(paused, phone.runner.sync(), "a paused round asks nothing")

        phone.account.readAtLaunch()

        assertSynced(phone)
    }

    @Test
    fun `a purchase settled after a refund lifts the pause and syncs`() = runTest {
        val phone = device().apply { setUpFirst() }
        phone.checkIn()
        server.entitled = false
        assertEquals(RoundOutcome.Stopped(SyncTrouble.NOT_ENTITLED), phone.runner.sync())

        assertTrue(phone.account.settlePurchase("sync_lifetime", "proof"))
        testScheduler.runCurrent()

        assertNull(phone.store.lastSyncProblem)
        assertFalse(phone.runner.owesPush())
    }

    @Test
    fun `the read at launch is made once and again only when it failed`() = runTest {
        val phone = device()
        phone.account.readAtLaunch()
        assertTrue(server.requests.isEmpty(), "sync is off")
        phone.setUpFirst()
        phone.record.failure = IllegalStateException("disk")
        phone.account.readAtLaunch()
        assertEquals(listOf("SyncAccount.readAtLaunch"), phone.effects.failures.map { it.first })
        server.goDown()
        phone.account.readAtLaunch()
        server.comeBack()
        phone.account.readAtLaunch()
        val asked = server.requests.size

        phone.account.readAtLaunch()

        assertEquals(asked, server.requests.size)
    }

    @Test
    fun `devices list this one and remove another`() = runTest {
        val phone = device().apply { setUpFirst() }
        val tablet = device()
        tablet.signIn()

        val listed = assertNotNull(phone.account.devices().answer)
        assertEquals(2, listed.size)
        val other = listed.single { !it.current }
        assertEquals(tablet.store.deviceId, other.id)

        assertTrue(phone.account.removeDevice(other).isOk)
        assertEquals(1, phone.account.devices().answer?.size)
    }

    @Test
    fun `a deletion request is kept and can be cancelled`() = runTest {
        val phone = device().apply { setUpFirst() }

        val due = assertNotNull(phone.account.requestDeletion().answer)
        assertEquals(due, phone.store.deletionDueAt)

        assertTrue(phone.account.cancelDeletion().isOk)
        assertNull(phone.store.deletionDueAt)
        assertTrue(phone.account.cancelDeletion().isOk, "one no longer there is cancelled already")
    }

    @Test
    fun `an account's push token is handed over`() = runTest {
        val phone = device().apply { setUpFirst() }

        assertTrue(phone.account.registerPush("0aff01").isOk)

        assertContentEquals(listOf("0aff01"), server.pushTokens)
    }
}
