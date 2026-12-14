package com.checkin.app.session

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import java.util.UUID

/**
 * What [SessionActions] asks the sync layer around each gated check-in and check-out. With sync
 * off ([Off]) every answer is yes, at once, and nothing reaches the network.
 */
interface SessionSync {

    /** The uuid a check-in about to be written takes, or null when another device's session is open. */
    suspend fun beforeCheckIn(): String?

    /** Called once the check-in [uuid] settled: [opened] false releases the lease taken for it. */
    fun afterCheckIn(uuid: String, opened: Boolean)

    /** Whether, and when, the open [session] may close. */
    suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit

    fun afterCheckOut(closed: CheckInSession)

    sealed interface CheckOutPermit {
        /** Close now, on this device. */
        data object Now : CheckOutPermit

        /** Close at [atMillis], the instant the server already holds for this close. */
        data class At(val atMillis: Long) : CheckOutPermit

        /** Refused: the session is another device's, and the server cannot be reached. */
        data object Refused : CheckOutPermit
    }

    object Off : SessionSync {
        override suspend fun beforeCheckIn(): String = UUID.randomUUID().toString()

        override fun afterCheckIn(uuid: String, opened: Boolean) = Unit

        override suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy) = CheckOutPermit.Now

        override fun afterCheckOut(closed: CheckInSession) = Unit
    }
}
