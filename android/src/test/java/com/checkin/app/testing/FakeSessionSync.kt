package com.checkin.app.testing

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.session.SessionSync
import java.util.UUID

/** A [SessionSync] that allows every write at once, as sync does before setup finishes. */
open class FakeSessionSync : SessionSync {
    override suspend fun beforeCheckIn(): String? = UUID.randomUUID().toString()

    override fun afterCheckIn(uuid: String, opened: Boolean) = Unit

    override suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy): SessionSync.CheckOutPermit =
        SessionSync.CheckOutPermit.Now

    override fun afterCheckOut(closed: CheckInSession) = Unit
}
