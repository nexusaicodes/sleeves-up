package com.checkin.app.ui.presence

import android.view.HapticFeedbackConstants
import androidx.biometric.BiometricManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.checkin.app.R
import com.checkin.app.ui.theme.HoldLightStatusBarIcons

/**
 * The check stage of [PresenceGate]: the front camera confirms someone is there, reached once the
 * disclosure and the permission request are behind it.
 *
 * **No image is captured, written or read.** Face detection is done by the camera hardware and
 * arrives as capture-result metadata on the preview stream, so the frames stay in the camera
 * pipeline and the app only ever sees each face's rectangle. There is no file to delete, nothing to strand if the
 * gate is dismissed mid-check, and nothing to sweep at startup.
 *
 * **There is nothing to press.** The check completes itself the moment the camera reports a face;
 * a confirm button would only ask the user to restate the hardware's answer, at the cost of a reach
 * to the bottom of the screen just when their face is least likely to still be in frame.
 * [onAuthSuccess] fires after the confirmation ([PresenceViewfinder] letting go and fading, the
 * brand mark landing where the idle frame sits, a confirm haptic; [PresenceCheckRules.CONFIRMATION_MS]), which a device-unlock pass
 * plays too. That delay is composition-scoped, so a gate dismissed within it never succeeds.
 *
 * Device unlock is offered immediately when the camera cannot run a check at all — no face-detection
 * mode, a mode the HAL then declines to apply, an unavailable provider, or a bind that threw — and
 * otherwise once the camera has looked for [DEVICE_UNLOCK_OFFERED_AFTER_MS] without finding anyone
 * (see that constant for why time is what unlocks it). [onAuthSuccess] fires once either path passes.
 *
 * Device unlock needs a screen lock to exist, and on a device with none the fallback is a route to
 * the settings screen that creates one rather than a button that isn't there: every check-in and
 * check-out comes through here, so this screen must never be left with no control but Dismiss.
 *
 * What happens is [PresenceCheckState]'s, the camera is [FaceCamera]'s and the drawing is
 * [PresenceCheckContent]'s; this is where they meet the platform.
 */
@Composable
fun PresenceCheckScreen(title: String, onAuthSuccess: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val view = LocalView.current

    val state = rememberPresenceCheckState()
    // Fed by the capture callback off the main thread; the rules are in CameraReadings.
    val readings = remember { CameraReadings() }
    val cameraUsable by readings.cameraUsable.collectAsState()
    val facePresent by readings.facePresent.collectAsState()
    val faceBox by readings.faceBox.collectAsState()

    // Read in composition rather than through the context inside each callback, so a locale or
    // configuration change re-resolves them with the rest of the screen.
    val unavailableMessage = stringResource(R.string.biometric_unavailable)
    val promptSubtitle = stringResource(R.string.biometric_subtitle)

    // Both success paths run through this rather than the parameter. The check's effect is keyed on
    // Unit, so it would otherwise capture the caller's lambda exactly once and hold it for the life of
    // the screen — and that lambda carries the check-in itself, so a stale one writes against state
    // the caller has since replaced.
    val currentOnAuthSuccess by rememberUpdatedState(onAuthSuccess)

    // Rebuilt whenever the activity is, so the prompt's callback is always live.
    val launchBiometric = rememberDeviceUnlock(
        activity = activity,
        // The gate's own title, so the system sheet says what the unlock will write.
        promptTitle = title,
        promptSubtitle = promptSubtitle,
        unavailableMessage = unavailableMessage,
        onSucceeded = { state.deviceUnlocked = true },
        onRaised = { state.usingDeviceUnlock = true },
        onEnded = { state.usingDeviceUnlock = false },
        onError = { state.errorMessage = it },
    )

    // Keyed on Unit, since a LaunchedEffect's coroutine dies with its key and a check that has passed
    // must play out. It stays composition-scoped on purpose: a gate dismissed inside the confirmation
    // must not go on to succeed.
    LaunchedEffect(Unit) {
        state.awaitPass(facePresent = { facePresent }, faceBox = { faceBox }) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        }
        currentOnAuthSuccess()
    }
    LaunchedEffect(Unit) { state.awaitTimeout() }
    LaunchedEffect(cameraUsable) {
        if (cameraUsable == false) state.giveUpOnCamera()
    }

    // The preview runs under the status bar in both themes, so its icons stay light over the scrim
    // for as long as the check is on screen.
    HoldLightStatusBarIcons()

    PresenceCheckContent(
        title = title,
        stage = state.stage,
        cameraUsable = cameraUsable,
        face = if (state.stage == GateStage.LOOKING) faceBox else state.lockedFace,
        searchTimedOut = state.searchTimedOut,
        errorMessage = state.errorMessage,
        fallback = DeviceUnlockFallback(
            offered = state.offersFallback,
            usable = rememberDeviceUnlockUsable(activity),
            onUnlock = launchBiometric,
            onSetUp = {
                if (!openScreenLockSettings(context)) state.errorMessage = unavailableMessage
            },
        ),
        onDismiss = onDismiss,
        camera = { modifier -> FaceCamera(readings, modifier) },
    )
}

/**
 * Whether device unlock can be asked for now. Anything short of `BIOMETRIC_SUCCESS` — no screen lock, a
 * sensor the platform won't vouch for, an unexpected status — is offered the settings route instead,
 * because the recovery for all of them is the same screen and the alternative is no control at all. It
 * needs no activity, unlike `BiometricPrompt`, so there is no status left over for which the gate
 * offers nothing.
 *
 * Re-read on every resume, not once per composition: that recovery is a round trip through system
 * settings, which returns with no result and does not recreate the activity, so a value cached at
 * first composition would still say "no device unlock" after they had just set one up.
 */
@Composable
private fun rememberDeviceUnlockUsable(activity: FragmentActivity?): Boolean {
    val context = LocalContext.current
    var status by remember { mutableIntStateOf(deviceUnlockStatus(context)) }
    LifecycleResumeEffect(Unit) {
        status = deviceUnlockStatus(context)
        onPauseOrDispose { }
    }
    return activity != null && status == BiometricManager.BIOMETRIC_SUCCESS
}
