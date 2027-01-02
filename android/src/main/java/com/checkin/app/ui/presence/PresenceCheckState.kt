package com.checkin.app.ui.presence

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * One presence check as it stands: what the wait, the prompt and the camera have come to, and the pass
 * they lead to. Pure but for Compose's state, with its clock passed in ([now], `elapsedRealtime`).
 *
 * [Saver] keeps everything a rotation must not cost the user: the escape hatch, the guidance that sent
 * them to it, the prompt they are answering, and the time they have already spent waiting. The
 * instant the search started is kept rather than the remaining delay: a config change or a trip to the
 * notification shade restarts the wait, so a bare countdown would begin again from zero every time,
 * and a phone being turned over in the hand while the camera fails to find a face would reach the
 * fallback late or never. The confirmation is not kept; a saved pass plays it again.
 */
@Stable
internal class PresenceCheckState(private val now: () -> Long, private val searchStartedAt: Long = now()) {

    /** Why the prompt or the way to set a screen lock up failed, until something passes. */
    var errorMessage by mutableStateOf<String?>(null)

    /** Latched once the camera has had its time or cannot look, so an offered fallback is never retracted. */
    var searchTimedOut by mutableStateOf(false)
        private set

    /** Set by the prompt's success; [awaitPass] then plays the confirmation. The prompt can answer into a recreated screen. */
    var deviceUnlocked by mutableStateOf(false)

    /**
     * True for as long as the device-unlock prompt is up. The camera keeps streaming behind it, so
     * without this a face found while the user is answering the prompt would pass the check under the
     * dialog, leaving a live prompt over a screen that has moved on and a second success behind it.
     * Kept, because the prompt outlives the composition that raised it, which is safe only because
     * [rememberDeviceUnlock] rebuilds the prompt for each activity with a live callback.
     */
    var usingDeviceUnlock by mutableStateOf(false)

    var stage by mutableStateOf(GateStage.LOOKING)
        private set

    /** Where the viewfinder fades from once the pass is shown: the face as it was then. */
    var lockedFace by mutableStateOf<FaceBox?>(null)
        private set

    /** Whether the device-unlock button shows; see [PresenceCheckRules.offersFallback]. */
    val offersFallback: Boolean
        get() = PresenceCheckRules.offersFallback(
            passed = stage != GateStage.LOOKING || deviceUnlocked,
            usingDeviceUnlock = usingDeviceUnlock,
            searchTimedOut = searchTimedOut,
        )

    /**
     * The check itself, and the confirmation both ways through it play; returns once that is over.
     * Latched by `first`, so the face leaving frame during the confirmation cannot cancel a check that
     * has already passed. A face found early waits out the looking state's minimum before it is shown;
     * a device unlock has already been waited through, so it does not. [onConfirmed] runs as the mark
     * lands.
     */
    suspend fun awaitPass(facePresent: () -> Boolean, faceBox: () -> FaceBox?, onConfirmed: () -> Unit) {
        snapshotFlow { deviceUnlocked || PresenceCheckRules.passes(facePresent(), usingDeviceUnlock) }.first { it }
        if (!deviceUnlocked) {
            delay(PresenceCheckRules.confirmationDelayMs(searchStartedAt, now()))
        }
        // Whatever the camera or an abandoned prompt said before this frame is now answered.
        errorMessage = null
        lockedFace = faceBox()
        stage = GateStage.LOCKED
        delay(PresenceCheckRules.LOCK_MS)
        stage = GateStage.CONFIRMED
        onConfirmed()
        delay(PresenceCheckRules.CONFIRMATION_MS - PresenceCheckRules.LOCK_MS)
    }

    /**
     * The wait that guarantees the screen always ends in something the user can act on. Measured from
     * the gate opening rather than from the camera streaming: a camera that binds and then never
     * delivers a result would start no clock at all, leaving Dismiss as the only control.
     */
    suspend fun awaitTimeout() {
        if (searchTimedOut) return
        delay(PresenceCheckRules.remainingWaitMs(searchStartedAt, now()))
        searchTimedOut = true
    }

    /**
     * The camera was written off, so the fallback is offered at once, and stays offered: a HAL that
     * reports OFF for its first results and then starts detecting would otherwise take the button back
     * out from under a user already reaching for it.
     */
    fun giveUpOnCamera() {
        searchTimedOut = true
    }

    companion object {
        private const val STARTED_AT = "startedAt"
        private const val TIMED_OUT = "timedOut"
        private const val ERROR = "error"
        private const val UNLOCKED = "unlocked"
        private const val PROMPTING = "prompting"

        fun saver(now: () -> Long): Saver<PresenceCheckState, Any> = mapSaver(
            save = {
                mapOf(
                    STARTED_AT to it.searchStartedAt,
                    TIMED_OUT to it.searchTimedOut,
                    ERROR to it.errorMessage,
                    UNLOCKED to it.deviceUnlocked,
                    PROMPTING to it.usingDeviceUnlock,
                )
            },
            restore = { saved ->
                PresenceCheckState(now, saved[STARTED_AT] as Long).apply {
                    searchTimedOut = saved[TIMED_OUT] as Boolean
                    errorMessage = saved[ERROR] as String?
                    deviceUnlocked = saved[UNLOCKED] as Boolean
                    usingDeviceUnlock = saved[PROMPTING] as Boolean
                }
            },
        )
    }
}

@Composable
internal fun rememberPresenceCheckState(): PresenceCheckState =
    rememberSaveable(saver = PresenceCheckState.saver(SystemClock::elapsedRealtime)) {
        PresenceCheckState(SystemClock::elapsedRealtime)
    }
