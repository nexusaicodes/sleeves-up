package com.checkin.app.launch

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GateExpiryTest {

    @Test
    fun `a request goes stale only once ten minutes have passed`() {
        val raised = 1_000_000L
        assertFalse(GateExpiry.isStale(raised, raised))
        assertFalse(GateExpiry.isStale(raised, raised + 600_000L))
        assertTrue(GateExpiry.isStale(raised, raised + 600_001L))
    }
}
