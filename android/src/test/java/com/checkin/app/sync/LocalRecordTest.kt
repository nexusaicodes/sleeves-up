package com.checkin.app.sync

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInResult
import com.checkin.app.record.EndReason
import com.checkin.app.record.RecordCodec
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SyncDevice
import com.checkin.app.testing.SyncDevice.Companion.DAY
import com.checkin.app.testing.SyncDevice.Companion.NOON
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sync's reads and transactions on the record: one install's record read as another's entries. */
class LocalRecordTest {
    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON)
    private val phone = SyncDevice(server, time, "Gym")

    private suspend fun SyncDevice.checkIn(habitId: String = seedId): String =
        (checkIns.checkIn(habitId) as CheckInResult.Opened).session.id

    private suspend fun SyncDevice.useOnce(): String = checkIn().also {
        time.now += HOUR
        checkIns.checkOutAt(it, time.now, ClosedBy.IN_APP)
    }

    /** The phone's whole record as one entry of the log. */
    private suspend fun phonesRecord(seq: Long = 1) =
        listOf(IncomingEntry(seq, "entry-$seq", phone.store.deviceId, phone.local.snapshot()))

    private suspend fun SyncDevice.join(): AppliedChanges {
        val entries = phonesRecord()
        val matches = AccountJoin.matches(local.habitsForJoin(), entries.single().changeSet.habits)
        return local.join(entries, matches, 1, anchor(1))
    }

    private suspend fun SyncDevice.queuedHabits() = local.outboxEntries()
        .map { (RecordCodec.decode(it.changeSet, it.recordSchemaVersion) as RecordCodec.Decoded.Valid).changeSet }
        .flatMap { it.habits }.map { it.name }

    @Test
    fun `starting queues what the upload left out and forgetting empties the outbox`() = runTest {
        val sent = phone.local.snapshot()
        phone.useOnce()
        assertTrue("sync is off", phone.local.outboxEntries().isEmpty())

        phone.local.start(sent, 4, anchor(4))

        assertEquals(SyncPosition(4, anchor(4)), phone.local.position())
        assertEquals(1, phone.local.outboxEntries().size)

        phone.local.forget()
        assertNull(phone.local.position())
        assertTrue(phone.local.outboxEntries().isEmpty())
        assertEquals("the record stays", 1, phone.local.sessionCount())
    }

    @Test
    fun `confirming takes only what was stored and the anchor never moves back`() = runTest {
        phone.local.start(phone.local.snapshot(), 4, anchor(4))
        phone.useOnce()
        val (first, second) = phone.local.outboxEntries()

        phone.local.confirm(listOf(first.entryId), anchor(9))
        phone.local.confirm(emptyList(), anchor(7))

        assertEquals(listOf(second), phone.local.outboxEntries())
        assertEquals(SyncPosition(4, anchor(9)), phone.local.position())
    }

    @Test
    fun `a joined record holds the account's sessions and its habit's id`() = runTest {
        phone.useOnce()
        val tablet = SyncDevice(server, time, "Gym")

        val applied = tablet.join()

        assertEquals(phone.local.snapshot().sessions, tablet.local.snapshot().sessions)
        assertEquals(listOf(phone.seedId), tablet.habits.habits.map { it.id })
        assertTrue(applied.habitsChanged)
        assertFalse(applied.opened)
        assertTrue(tablet.local.isOn())
    }

    @Test
    fun `a join previews then merges and queues this device's own`() = runTest {
        phone.useOnce()
        val tablet = SyncDevice(server, time, "Reading")
        tablet.useOnce()
        assertEquals(JoinPreview(newSessions = 1, newHabits = 1), tablet.local.preview(phonesRecord()))
        assertEquals(1, tablet.local.sessionCount())

        tablet.join()

        assertEquals(2, tablet.local.sessionCount())
        assertEquals("the account holds Gym", listOf<String?>("Reading"), tablet.queuedHabits())
    }

    @Test
    fun `a page brings another device's open session and queues nothing`() = runTest {
        val tablet = SyncDevice(server, time, "Gym").apply { join() }
        val waiting = tablet.local.outboxEntries()
        val opened = phone.checkIn()

        val applied = tablet.local.applyPage(phonesRecord(seq = 2), 2, anchor(2))

        assertTrue(applied.opened)
        assertEquals(opened, tablet.local.openSession()?.id)
        assertEquals(SyncPosition(2, anchor(2)), tablet.local.position())
        assertEquals(waiting, tablet.local.outboxEntries())
    }

    @Test
    fun `a page hands an earlier open session over to the later`() = runTest {
        val tablet = SyncDevice(server, time, "Gym").apply { join() }
        val earlier = tablet.checkIn(phone.seedId)
        time.now += HOUR
        val later = phone.checkIn()

        val applied = tablet.local.applyPage(phonesRecord(seq = 2), 2, anchor(2))

        assertTrue(applied.closed && applied.opened)
        assertTrue(tablet.local.isClosedHere(earlier))
        assertEquals(later, tablet.local.openSession()?.id)
        val closed = tablet.local.snapshot().sessionMeta.single { it.sessionId == earlier }
        assertEquals(EndReason.HANDOVER, closed.endReason)
    }

    /** The restore took the server back to before the tablet's edit. */
    @Test
    fun `a rejoin keeps and queues an edit newer than the account's`() = runTest {
        val tablet = SyncDevice(server, time, "Gym").apply { join() }
        val restored = phonesRecord()
        time.now += HOUR
        val held = tablet.habitRepository.byId(phone.seedId)!!
        tablet.habitRepository.edit(held.id, held.draft.copy(name = "Guitar"))
        tablet.local.confirm(tablet.local.outboxEntries().map { it.entryId }, anchor(5))

        tablet.local.rejoin(restored, 1, anchor(1))

        assertEquals("Guitar", tablet.habits.habits.single().name)
        assertEquals(listOf<String?>("Guitar"), tablet.queuedHabits())
        assertEquals("the restored log's own position", SyncPosition(1, anchor(1)), tablet.local.position())
    }

    private companion object {
        const val HOUR = 3_600_000L

        fun anchor(seq: Long) = Anchor(seq, "entry-$seq")
    }
}
