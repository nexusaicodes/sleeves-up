package com.checkin.app.sync

import com.checkin.app.sync.SessionLeases.CheckInRoute
import com.checkin.app.sync.SessionLeases.CheckOutRoute
import com.checkin.app.sync.SessionLeases.LeaseAnswer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionLeaseTest {
    // 2026-06-15 09:00 and 2026-06-16 00:00 in UTC; 2026-06-16 00:00 in Asia/Kolkata.
    private val utcJun15At0900 = 1_781_514_000_000L
    private val utcJun16Midnight = 1_781_568_000_000L
    private val kolkataJun16Midnight = 1_781_548_200_000L

    private fun session(zone: String = "UTC", startedOn: String = "device-a") =
        SyncSession("s1", "habit", utcJun15At0900, "2026-06-15", zone, startedOn)

    private val lease = SessionLease("s1", "device-a", utcJun16Midnight)

    @Test
    fun `a lease ends at its session's own midnight`() {
        assertEquals(lease, SessionLeases.leaseFor(session()))
        assertEquals(kolkataJun16Midnight, SessionLeases.leaseFor(session(zone = "Asia/Kolkata")).expiresAt)
    }

    @Test
    fun `a lease is live until its expiry and not at it`() {
        assertTrue(lease.isLive(utcJun16Midnight - 1))
        assertFalse(lease.isLive(utcJun16Midnight))
    }

    @Test
    fun `a free lease checks in online and an unreachable server checks in offline`() {
        assertEquals(CheckInRoute.Online, SessionLeases.checkInRoute(LeaseAnswer.Free, "device-b", utcJun15At0900))
        assertEquals(
            CheckInRoute.Offline,
            SessionLeases.checkInRoute(LeaseAnswer.Unreachable, "device-b", utcJun15At0900),
        )
    }

    @Test
    fun `a live lease held by another device refuses the check-in`() {
        assertEquals(
            CheckInRoute.OpenElsewhere(lease),
            SessionLeases.checkInRoute(LeaseAnswer.Held(lease), "device-b", utcJun15At0900),
        )
    }

    @Test
    fun `an expired lease or one this device holds never refuses`() {
        val held = LeaseAnswer.Held(lease)
        assertEquals(CheckInRoute.Online, SessionLeases.checkInRoute(held, "device-b", utcJun16Midnight))
        assertEquals(CheckInRoute.Online, SessionLeases.checkInRoute(held, "device-a", utcJun15At0900))
    }

    @Test
    fun `the device that checked in closes locally even offline`() {
        assertEquals(CheckOutRoute.LOCAL, SessionLeases.checkOutRoute(session(), "device-a", serverReachable = false))
    }

    @Test
    fun `another device closes through the server or not at all`() {
        assertEquals(
            CheckOutRoute.THROUGH_SERVER,
            SessionLeases.checkOutRoute(session(), "device-b", serverReachable = true),
        )
        assertEquals(CheckOutRoute.REFUSED, SessionLeases.checkOutRoute(session(), "device-b", serverReachable = false))
    }
}
