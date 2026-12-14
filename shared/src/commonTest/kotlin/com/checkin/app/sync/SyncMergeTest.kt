package com.checkin.app.sync

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.sync.SyncMerge.LocalChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncMergeTest {

    // 2026-06-15 09:00 and 2026-06-16 00:00 in UTC.
    private val utcJun15At0900 = 1_781_514_000_000L
    private val utcJun16Midnight = 1_781_568_000_000L

    // 2026-06-15 23:00 and 2026-06-16 00:00 in Asia/Kolkata.
    private val kolkataJun15At2300 = 1_781_544_600_000L
    private val kolkataJun16Midnight = 1_781_548_200_000L
    private val hour = 3_600_000L

    private fun session(
        uuid: String,
        startedAt: Long = utcJun15At0900,
        stoppedAt: Long? = null,
        closedBy: ClosedBy? = null,
        zone: String = "UTC",
        dateKey: String = "2026-06-15",
        closedOn: String? = closedBy?.let { "device-b" },
    ) = SyncSession(uuid, "habit", startedAt, dateKey, zone, "device-a", stoppedAt, closedBy?.storedValue, closedOn)

    private fun habit(name: String, editedAt: Long, editedBy: String = "device-a") =
        SyncHabit("habit", name, false, 0L, 540, 10, editedAt, editedBy)

    private fun SyncRecord.session(uuid: String) = sessions.single { it.uuid == uuid }

    @Test
    fun `merging is the same in either order and merging again changes nothing`() {
        val a = SyncRecord(
            sessions = listOf(session("s1"), session("s2", utcJun15At0900 - hour, utcJun15At0900, ClosedBy.IN_APP)),
            habits = listOf(habit("Gym", 1L)),
        )
        val b = SyncRecord(
            sessions = listOf(session("s1", stoppedAt = utcJun15At0900 + hour, closedBy = ClosedBy.WIDGET)),
            habits = listOf(habit("Run", 2L, "device-b")),
        )

        val merged = SyncMerge.merge(a, b)

        assertEquals(merged, SyncMerge.merge(b, a))
        assertEquals(merged, SyncMerge.merge(merged, b))
        assertEquals(merged, SyncMerge.merge(merged, merged))
    }

    @Test
    fun `a closed copy of a session beats its open copy`() {
        val closed = session("s1", stoppedAt = utcJun15At0900 + hour, closedBy = ClosedBy.IN_APP)

        val merged = SyncMerge.merge(SyncRecord(listOf(session("s1"))), SyncRecord(listOf(closed)))

        assertEquals(listOf(closed), merged.sessions)
    }

    @Test
    fun `a check-out someone made beats a handover even when the handover is earlier`() {
        val handedOver = session("s1", stoppedAt = utcJun15At0900 + hour).copy(closedBy = ClosedBy.HANDOVER.storedValue)
        val checkedOut = session("s1", stoppedAt = utcJun15At0900 + 2 * hour, closedBy = ClosedBy.IN_APP)

        val merged = SyncMerge.merge(SyncRecord(listOf(handedOver)), SyncRecord(listOf(checkedOut)))

        assertEquals(checkedOut, merged.session("s1"))
    }

    @Test
    fun `between two check-outs of one session the earlier stop wins`() {
        val early = session("s1", stoppedAt = utcJun15At0900 + hour, closedBy = ClosedBy.WIDGET)
        val late = session("s1", stoppedAt = utcJun15At0900 + 2 * hour, closedBy = ClosedBy.IN_APP)

        assertEquals(early, SyncMerge.merge(SyncRecord(listOf(late)), SyncRecord(listOf(early))).session("s1"))
    }

    @Test
    fun `the device that checked in holds the veto over a check-out elsewhere`() {
        val elsewhere = session("s1", stoppedAt = utcJun15At0900 + hour, closedBy = ClosedBy.WIDGET)
        val atOrigin =
            session("s1", stoppedAt = utcJun15At0900 + 2 * hour, closedBy = ClosedBy.IN_APP, closedOn = "device-a")

        assertEquals(
            atOrigin,
            SyncMerge.merge(SyncRecord(listOf(elsewhere)), SyncRecord(listOf(atOrigin))).session("s1"),
        )
    }

    @Test
    fun `a check-out someone made beats the day boundary even from the device that checked in`() {
        val boundary =
            session("s1", stoppedAt = utcJun16Midnight, closedBy = ClosedBy.DAY_BOUNDARY, closedOn = "device-a")
        val checkedOut = session("s1", stoppedAt = utcJun16Midnight - hour, closedBy = ClosedBy.IN_APP)

        assertEquals(
            checkedOut,
            SyncMerge.merge(SyncRecord(listOf(boundary)), SyncRecord(listOf(checkedOut))).session("s1"),
        )
    }

    @Test
    fun `the later habit edit wins whole and the device id breaks a tie`() {
        val older = habit("Gym", editedAt = 1L)
        val newer = habit("Run", editedAt = 2L)
        val sameInstantB = habit("Swim", editedAt = 2L, editedBy = "device-b")

        assertEquals(
            listOf(newer),
            SyncMerge.merge(SyncRecord(habits = listOf(newer)), SyncRecord(habits = listOf(older))).habits,
        )
        assertEquals(
            listOf(sameInstantB),
            SyncMerge.merge(SyncRecord(habits = listOf(newer)), SyncRecord(habits = listOf(sameInstantB))).habits,
        )
    }

    @Test
    fun `an earlier open session hands over at the start of the later one`() {
        val earlier = session("s1")
        val later = session("s2", startedAt = utcJun15At0900 + hour)

        val merged = SyncMerge.merge(SyncRecord(listOf(earlier)), SyncRecord(listOf(later)))

        assertEquals(
            earlier.copy(stoppedAt = later.startedAt, closedBy = "handover", closedOn = null),
            merged.session("s1"),
        )
        assertEquals(later, merged.session("s2"))
    }

    @Test
    fun `three open sessions hand over in a chain and only the latest stays open`() {
        val merged = SyncMerge.merge(
            SyncRecord(listOf(session("s1"), session("s3", startedAt = utcJun15At0900 + 2 * hour))),
            SyncRecord(listOf(session("s2", startedAt = utcJun15At0900 + hour))),
        )

        assertEquals(utcJun15At0900 + hour, merged.session("s1").stoppedAt)
        assertEquals(utcJun15At0900 + 2 * hour, merged.session("s2").stoppedAt)
        assertEquals(listOf("s3"), merged.sessions.filter { it.isOpen }.map { it.uuid })
    }

    @Test
    fun `an open session past its own midnight closes there as the day boundary in its own zone`() {
        val forgotten = session("s1", startedAt = kolkataJun15At2300, zone = "Asia/Kolkata")
        val nextDay = session("s2", startedAt = utcJun16Midnight, dateKey = "2026-06-16")

        val merged = SyncMerge.merge(SyncRecord(listOf(forgotten)), SyncRecord(listOf(nextDay)))

        assertEquals(kolkataJun16Midnight, merged.session("s1").stoppedAt)
        assertEquals("day_boundary", merged.session("s1").closedBy)
    }

    @Test
    fun `closed sessions that overlap are kept as written`() {
        val a = session("s1", stoppedAt = utcJun15At0900 + 2 * hour, closedBy = ClosedBy.IN_APP)
        val b =
            session(
                "s2",
                startedAt = utcJun15At0900 + hour,
                stoppedAt = utcJun15At0900 + 3 * hour,
                closedBy = ClosedBy.WIDGET,
            )

        val merged = SyncMerge.merge(SyncRecord(listOf(a)), SyncRecord(listOf(b)))

        assertEquals(listOf(a, b), merged.sessions)
    }

    @Test
    fun `a zone id nobody should have written is read as UTC`() {
        val earlier = session("s1", zone = "Not/AZone")
        val muchLater = session("s2", startedAt = utcJun16Midnight + hour, dateKey = "2026-06-16")

        val merged = SyncMerge.merge(SyncRecord(listOf(earlier)), SyncRecord(listOf(muchLater)))

        assertEquals(utcJun16Midnight, merged.session("s1").stoppedAt)
    }

    @Test
    fun `changes insert what is new and close what was open here`() {
        val local = SyncRecord(listOf(session("s1")), listOf(habit("Gym", 1L)))
        val incoming = SyncRecord(
            listOf(session("s2", startedAt = utcJun15At0900 + hour)),
            listOf(habit("Run", 2L)),
        )

        val changes = SyncMerge.changesFor(local, SyncMerge.merge(local, incoming))

        assertEquals(
            listOf(
                LocalChange.PutHabit(habit("Run", 2L)),
                LocalChange.CloseSession("s1", utcJun15At0900 + hour, "handover", null),
                LocalChange.InsertSession(session("s2", startedAt = utcJun15At0900 + hour)),
            ),
            changes,
        )
    }

    @Test
    fun `a session closed here one way and elsewhere another is restamped`() {
        val local = SyncRecord(listOf(session("s1", stoppedAt = utcJun15At0900 + 2 * hour, closedBy = ClosedBy.IN_APP)))
        val incoming = SyncRecord(listOf(session("s1", stoppedAt = utcJun15At0900 + hour, closedBy = ClosedBy.WIDGET)))

        val changes = SyncMerge.changesFor(local, SyncMerge.merge(local, incoming))

        assertEquals(listOf(LocalChange.RestampClose("s1", utcJun15At0900 + hour, "widget", "device-b")), changes)
    }

    @Test
    fun `a record already merged needs no change`() {
        val local =
            SyncRecord(
                listOf(session("s1", stoppedAt = utcJun15At0900 + hour, closedBy = ClosedBy.IN_APP)),
                listOf(habit("Gym", 1L)),
            )

        assertTrue(SyncMerge.changesFor(local, SyncMerge.merge(local, local)).isEmpty())
    }
}
