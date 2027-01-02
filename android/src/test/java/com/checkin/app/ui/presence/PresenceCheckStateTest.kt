package com.checkin.app.ui.presence

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One presence check on the test clock: what passes it, what the wait offers, and what a rotation keeps. */
@OptIn(ExperimentalCoroutinesApi::class)
class PresenceCheckStateTest {

    private val face = mutableStateOf<FaceBox?>(null)
    private var confirmed = 0
    private var passed = false

    private fun TestScope.start(state: PresenceCheckState) = backgroundScope.launch {
        state.awaitPass(facePresent = { face.value != null }, faceBox = { face.value }) { confirmed++ }
        passed = true
    }.also { runCurrent() }

    /** Lets the state written since reach `snapshotFlow`, as a frame does in the app. */
    private fun TestScope.settle() {
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    private fun TestScope.elapse(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    /** The state as a rotation leaves it. */
    private fun PresenceCheckState.recreated(now: () -> Long): PresenceCheckState {
        val saver = PresenceCheckState.saver(now)
        val saved = with(saver) { SaverScope { true }.save(this@recreated) }
        return checkNotNull(saver.restore(checkNotNull(saved)))
    }

    @Test
    fun `a face found at once is shown after the looking minimum and plays the whole confirmation`() = runTest {
        val state = PresenceCheckState({ currentTime })
        start(state)
        face.value = FACE
        settle()

        elapse(PresenceCheckRules.MIN_LOOKING_MS - 1)
        assertEquals(GateStage.LOOKING, state.stage)
        elapse(1)
        assertEquals(GateStage.LOCKED, state.stage)
        assertEquals(FACE, state.lockedFace)
        elapse(PresenceCheckRules.LOCK_MS)
        assertEquals(GateStage.CONFIRMED, state.stage)
        assertEquals(1, confirmed)
        assertFalse(passed)
        elapse(PresenceCheckRules.CONFIRMATION_MS - PresenceCheckRules.LOCK_MS)
        assertTrue(passed)
    }

    @Test
    fun `a face leaving the frame during the confirmation does not take the pass back`() = runTest {
        val state = PresenceCheckState({ currentTime })
        start(state)
        face.value = FACE
        settle()
        elapse(PresenceCheckRules.MIN_LOOKING_MS)

        face.value = null
        settle()
        elapse(PresenceCheckRules.CONFIRMATION_MS)

        assertTrue(passed)
        assertEquals(FACE, state.lockedFace)
    }

    @Test
    fun `a face behind the prompt passes only once the prompt is gone`() = runTest {
        val state = PresenceCheckState({ currentTime })
        state.usingDeviceUnlock = true
        start(state)
        face.value = FACE
        settle()
        elapse(DEVICE_UNLOCK_OFFERED_AFTER_MS)
        assertEquals(GateStage.LOOKING, state.stage)

        state.usingDeviceUnlock = false
        settle()
        assertEquals(GateStage.LOCKED, state.stage)
    }

    @Test
    fun `a device unlock is shown at once and answers the error before it`() = runTest {
        val state = PresenceCheckState({ currentTime })
        state.errorMessage = "Too many attempts"
        start(state)

        state.deviceUnlocked = true
        settle()

        assertEquals(GateStage.LOCKED, state.stage)
        assertNull(state.errorMessage)
    }

    @Test
    fun `the fallback is offered when the wait runs out, and hidden behind the prompt and a pass`() = runTest {
        val state = PresenceCheckState({ currentTime })
        backgroundScope.launch { state.awaitTimeout() }
        elapse(DEVICE_UNLOCK_OFFERED_AFTER_MS - 1)
        assertFalse(state.offersFallback)
        elapse(1)
        assertTrue(state.offersFallback)

        state.usingDeviceUnlock = true
        assertFalse(state.offersFallback)
        state.usingDeviceUnlock = false
        state.deviceUnlocked = true
        assertFalse(state.offersFallback)
    }

    @Test
    fun `a camera written off offers the fallback at once`() = runTest {
        val state = PresenceCheckState({ currentTime })
        state.giveUpOnCamera()
        assertTrue(state.offersFallback)
    }

    @Test
    fun `a rotation keeps the time already waited rather than starting it again`() = runTest {
        val before = PresenceCheckState({ currentTime })
        elapse(DEVICE_UNLOCK_OFFERED_AFTER_MS - 2_000)

        val after = before.recreated { currentTime }
        backgroundScope.launch { after.awaitTimeout() }
        elapse(1_999)
        assertFalse(after.searchTimedOut)
        elapse(1)
        assertTrue(after.searchTimedOut)
    }

    @Test
    fun `a rotation keeps the prompt, the offer and the message, and holds a face back behind the prompt`() = runTest {
        val before = PresenceCheckState({ currentTime })
        before.giveUpOnCamera()
        before.usingDeviceUnlock = true
        before.errorMessage = "Not recognised"

        val after = before.recreated { currentTime }
        assertTrue(after.searchTimedOut)
        assertTrue(after.usingDeviceUnlock)
        assertEquals("Not recognised", after.errorMessage)
        assertFalse(after.deviceUnlocked)

        start(after)
        face.value = FACE
        settle()
        assertEquals(GateStage.LOOKING, after.stage)
    }

    @Test
    fun `a prompt answered into a recreated screen passes there`() = runTest {
        val before = PresenceCheckState({ currentTime })
        before.deviceUnlocked = true

        val after = before.recreated { currentTime }
        start(after)
        elapse(PresenceCheckRules.CONFIRMATION_MS)
        assertTrue(passed)
    }

    private companion object {
        val FACE = FaceBox(left = 10f, top = 10f, right = 60f, bottom = 60f)
    }
}
