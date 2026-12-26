package com.checkin.app.service

import com.checkin.app.service.ServiceReconciler
import com.checkin.app.testing.FakeCheckInSessionDao
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceReconcilerTest {

    @Test
    fun `no active session reconciles to Stop`() {
        assertEquals(ServiceReconciler.Result.Stop, ServiceReconciler.reconcile(null))
    }

    /** The row wins over whatever the advisory timer-prefs mirror had restored. */
    @Test
    fun `an active session is adopted with its DB values`() {
        val active = FakeCheckInSessionDao().seedOpen("2026-06-15", startedAt = 1000L, habitId = "habit-3")

        val result = ServiceReconciler.reconcile(active)

        assertEquals(
            ServiceReconciler.Result.Adopt(sessionId = active.id, startTime = active.startedAt, habitId = "habit-3"),
            result,
        )
    }
}
