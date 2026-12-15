package com.checkin.app.ui.presence

import com.checkin.app.ui.components.BrandGridMotion
import com.checkin.app.util.MILLIS_PER_MINUTE

/**
 * How long the gate looks without finding a face before device unlock is offered.
 *
 * The presence check completes itself the moment the camera reports a face, so there is no attempt
 * for the user to spend and nothing to count. Elapsed time is what unlocks the fallback instead, and
 * something has to: a camera detecting perfectly well but never resolving *this* user — an unlit
 * room, an obscured lens, a face it simply will not find — would otherwise leave the gate with no
 * exit but Dismiss, and every check-in and check-out in the app comes through here.
 *
 * Long enough that a user raising the phone into position never sees the escape hatch at all, and
 * short enough that one the camera cannot resolve is not left waiting on it. Where the wait is
 * measured **from** is the call site's decision and a load-bearing one — see the effect that spends
 * this budget in `PresenceCheckScreen`.
 */
const val DEVICE_UNLOCK_OFFERED_AFTER_MS = 10_000L

/** The decisions `PresenceCheckScreen` makes over the readings, the clock and the prompt. */
object PresenceCheckRules {

    /**
     * Whether the check passes now. Never while the device-unlock prompt is up: the camera streams
     * behind it, and a face found mid-prompt would pass under a dialog the user is still answering.
     */
    fun passes(facePresent: Boolean, usingDeviceUnlock: Boolean): Boolean = facePresent && !usingDeviceUnlock

    /**
     * What is left of the wait before device unlock is offered, from the gate opening ([startedAtMs],
     * saved across rotation). Clamped at both ends: a reboot resets the clock [nowMs] reads.
     */
    fun remainingWaitMs(startedAtMs: Long, nowMs: Long): Long =
        (DEVICE_UNLOCK_OFFERED_AFTER_MS - (nowMs - startedAtMs)).coerceIn(0L, DEVICE_UNLOCK_OFFERED_AFTER_MS)

    /**
     * Whether the fallback button shows: once [searchTimedOut] (latched by the screen), and not after
     * the check passed or while a prompt is up, so no second authentication is raised.
     */
    fun offersFallback(passed: Boolean, usingDeviceUnlock: Boolean, searchTimedOut: Boolean): Boolean =
        !passed && !usingDeviceUnlock && searchTimedOut

    /**
     * The margin, as a fraction of the frame's shorter side, that a face's rectangle must clear on
     * every edge to count. A face running off the edge of the preview is half a face, and the
     * detector reports one happily; requiring the whole rectangle on screen asks for the face the
     * user can see is being looked at. A geometric test of the rectangle, never a confidence score.
     */
    const val FACE_EDGE_MARGIN_FRAC = 0.02

    /**
     * Whether [face] lies wholly inside the visible frame of [width] by [height], in the same
     * coordinates, clear of every edge by [FACE_EDGE_MARGIN_FRAC]. False for an empty frame, which
     * has not been laid out yet, and for an empty rectangle.
     */
    fun wholeFaceVisible(face: FaceBox, width: Float, height: Float): Boolean {
        if (width <= 0f || height <= 0f) return false
        if (face.width <= 0f || face.height <= 0f) return false
        val margin = minOf(width, height) * FACE_EDGE_MARGIN_FRAC.toFloat()
        val acrossFits = face.left >= margin && face.right <= width - margin
        val downFits = face.top >= margin && face.bottom <= height - margin
        return acrossFits && downFits
    }

    /**
     * The shortest time the looking state is on screen before a pass is shown, from the gate opening.
     * A face in frame on the camera's first result passes at once, but showing it at once reads as
     * the gate flashing past; the pass is decided at the first face either way, and only its showing
     * waits. Never a condition on the face: nothing is held or repeated.
     */
    const val MIN_LOOKING_MS = 600L

    /** The viewfinder turning brass once a pass is shown, before it starts to fade. */
    const val BRASS_MS = 100L

    /**
     * The preview dimming once a pass is shown, before the mark lands. The viewfinder fades over the
     * same length, starting [BRASS_MS] in, so it is gone early in the mark's settle.
     */
    const val LOCK_MS = 250L

    /** The landed mark and "You're here!" staying up before the gate hands back. */
    const val HOLD_MS = 300L

    /**
     * The whole confirmation, from the viewfinder letting go to the gate handing back: the release, the
     * brand mark's settle and the hold. About 1.2 seconds, the same on both apps.
     */
    val CONFIRMATION_MS: Long = LOCK_MS + BrandGridMotion.SETTLED_MS.toLong() + HOLD_MS

    /**
     * How long a pass found at [nowMs] waits before it is shown, so the looking state has been up
     * for [MIN_LOOKING_MS] since the gate opened at [startedAtMs]. Clamped like [remainingWaitMs].
     */
    fun confirmationDelayMs(startedAtMs: Long, nowMs: Long): Long =
        (MIN_LOOKING_MS - (nowMs - startedAtMs)).coerceIn(0L, MIN_LOOKING_MS)

    /**
     * How long a gate request from a tap outside the app stays live unanswered.
     *
     * Long enough to cover the round trip the gate legitimately makes out of the app — the recovery
     * screen sends the user to system settings and they come back — and far short of the gap that
     * makes a request meaningless: a tap abandoned at 09:00 and answered that evening would write a
     * check-in onto the wrong day, on a row nothing can edit.
     */
    const val REQUEST_EXPIRY_MS: Long = 10 * MILLIS_PER_MINUTE

    /** Whether a request raised at [raisedAtMs] has outlived [REQUEST_EXPIRY_MS] by [nowMs]. */
    fun isStale(raisedAtMs: Long, nowMs: Long): Boolean = nowMs - raisedAtMs > REQUEST_EXPIRY_MS
}
