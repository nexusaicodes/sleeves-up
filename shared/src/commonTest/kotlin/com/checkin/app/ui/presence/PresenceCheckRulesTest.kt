package com.checkin.app.ui.presence

import com.checkin.app.ui.presence.DEVICE_UNLOCK_OFFERED_AFTER_MS
import com.checkin.app.ui.presence.PresenceCheckRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresenceCheckRulesTest {

    @Test
    fun `a face never passes the check while the device-unlock prompt is up`() {
        assertTrue(PresenceCheckRules.passes(facePresent = true, usingDeviceUnlock = false))
        assertFalse(PresenceCheckRules.passes(facePresent = true, usingDeviceUnlock = true))
        assertFalse(PresenceCheckRules.passes(facePresent = false, usingDeviceUnlock = false))
    }

    @Test
    fun `the wait resumes from the gate opening and is clamped at both ends`() {
        assertEquals(DEVICE_UNLOCK_OFFERED_AFTER_MS, PresenceCheckRules.remainingWaitMs(1_000L, 1_000L))
        assertEquals(DEVICE_UNLOCK_OFFERED_AFTER_MS - 4_000L, PresenceCheckRules.remainingWaitMs(1_000L, 5_000L))
        assertEquals(0L, PresenceCheckRules.remainingWaitMs(1_000L, 1_000L + DEVICE_UNLOCK_OFFERED_AFTER_MS * 3))
        // A reboot resets the elapsed-time clock below the saved instant.
        assertEquals(DEVICE_UNLOCK_OFFERED_AFTER_MS, PresenceCheckRules.remainingWaitMs(50_000L, 2_000L))
    }

    @Test
    fun `the fallback is withdrawn once passed or while a prompt is up`() {
        assertTrue(PresenceCheckRules.offersFallback(passed = false, usingDeviceUnlock = false, searchTimedOut = true))
        assertFalse(PresenceCheckRules.offersFallback(passed = true, usingDeviceUnlock = false, searchTimedOut = true))
        assertFalse(PresenceCheckRules.offersFallback(passed = false, usingDeviceUnlock = true, searchTimedOut = true))
        assertFalse(
            PresenceCheckRules.offersFallback(passed = false, usingDeviceUnlock = false, searchTimedOut = false),
        )
    }

    @Test
    fun `a pass is shown once the looking state has been up its minimum and at once after that`() {
        val min = PresenceCheckRules.MIN_LOOKING_MS
        assertEquals(min, PresenceCheckRules.confirmationDelayMs(startedAtMs = 1_000, nowMs = 1_000))
        assertEquals(min - 200, PresenceCheckRules.confirmationDelayMs(startedAtMs = 1_000, nowMs = 1_200))
        assertEquals(0, PresenceCheckRules.confirmationDelayMs(startedAtMs = 1_000, nowMs = 1_000 + min))
        assertEquals(0, PresenceCheckRules.confirmationDelayMs(startedAtMs = 1_000, nowMs = 60_000))
        // A clock that went backwards (a reboot) never waits longer than the minimum.
        assertEquals(min, PresenceCheckRules.confirmationDelayMs(startedAtMs = 5_000, nowMs = 1_000))
    }

    @Test
    fun `the confirmation is the lock the settle and the hold`() {
        assertEquals(1_230L, PresenceCheckRules.CONFIRMATION_MS)
    }

    @Test
    fun `a request goes stale only once ten minutes have passed`() {
        val raised = 1_000_000L
        assertFalse(PresenceCheckRules.isStale(raised, raised))
        assertFalse(PresenceCheckRules.isStale(raised, raised + 600_000L))
        assertTrue(PresenceCheckRules.isStale(raised, raised + 600_001L))
    }

    @Test
    fun `only a face wholly inside the frame counts`() {
        // A 400 by 800 frame: the margin is 8.
        assertTrue(PresenceCheckRules.wholeFaceVisible(FaceBox(100f, 200f, 300f, 450f), 400f, 800f))
        assertTrue(PresenceCheckRules.wholeFaceVisible(FaceBox(8f, 8f, 392f, 792f), 400f, 800f))
        // Running off the left edge, the bottom, or within the margin of the right.
        assertFalse(PresenceCheckRules.wholeFaceVisible(FaceBox(-60f, 200f, 140f, 450f), 400f, 800f))
        assertFalse(PresenceCheckRules.wholeFaceVisible(FaceBox(100f, 600f, 300f, 850f), 400f, 800f))
        assertFalse(PresenceCheckRules.wholeFaceVisible(FaceBox(100f, 200f, 395f, 450f), 400f, 800f))
        // A frame not laid out yet, and an empty rectangle.
        assertFalse(PresenceCheckRules.wholeFaceVisible(FaceBox(10f, 10f, 20f, 20f), 0f, 0f))
        assertFalse(PresenceCheckRules.wholeFaceVisible(FaceBox(100f, 200f, 100f, 450f), 400f, 800f))
    }
}
