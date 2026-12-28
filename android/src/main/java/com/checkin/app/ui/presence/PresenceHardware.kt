package com.checkin.app.ui.presence

import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.ui.unit.IntSize
import com.checkin.app.platform.Diagnostics

/*
 * What the presence check asks the front camera, with no composition involved: what it can detect,
 * and how to build a preview that reports it. The device-unlock fallback's own device queries live
 * with the rest of it, in `DeviceUnlock.kt`.
 *
 * Separate from the screen because none of it is UI: the screen composes, this asks the device.
 */

private const val TAG = "PresenceHardware"

// The Camera2 interop helper is top-level rather than inline in the composable because `@OptIn` does not
// reach into a lambda or an anonymous object body as far as lint's Java-side marker analysis is
// concerned — annotated there, `UnsafeOptInUsageError` still fires.

/**
 * The face-detection mode the front camera advertises, or null when it offers none — which is also
 * the answer when the characteristics cannot be read at all, since the recovery is identical.
 */
@Suppress("TooGenericExceptionCaught")
internal fun frontCameraDetectMode(provider: ProcessCameraProvider): Int? = try {
    val info = provider.getCameraInfo(CameraSelector.DEFAULT_FRONT_CAMERA)
    FaceDetectSupport.preferredMode(
        info.cameraCharacteristics.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES),
    )
} catch (e: Exception) {
    Log.e(TAG, "Could not read face-detect modes", e)
    Diagnostics.record("PresenceHardware.detectMode", e)
    null
}

/** A preview that asks the HAL for [mode] and hands every capture result to [onResult]. */
// The extender's replacement sets a capture option on a whole session, which the gate would have to bind in
// place of the preview. That is a change to try on devices, not to make for a deprecation.
@Suppress("DEPRECATION")
@OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal fun faceDetectingPreview(mode: Int, onResult: (TotalCaptureResult) -> Unit): Preview {
    val builder = Preview.Builder()
    Camera2Interop.Extender(builder)
        .setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, mode)
        .setSessionCaptureCallback(
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) = onResult(result)
            },
        )
    return builder.build()
}

/**
 * The front camera's active pixel array, the space its face rectangles are reported in; the crop
 * region when a result carries none. Null when it cannot be read, and faces are then not mapped.
 */
@Suppress("TooGenericExceptionCaught")
internal fun frontCameraActiveArray(provider: ProcessCameraProvider): Rect? = try {
    provider.getCameraInfo(CameraSelector.DEFAULT_FRONT_CAMERA)
        .cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
} catch (e: Exception) {
    Log.e(TAG, "Could not read the active array", e)
    Diagnostics.record("PresenceHardware.activeArray", e)
    null
}

/**
 * How [result]'s faces land on a front-camera [preview] filling a view of [viewSize], or null until
 * every part is known: the stream's resolution (once bound), a crop region and a laid-out view.
 */
internal fun previewGeometry(
    result: CaptureResult,
    preview: Preview?,
    activeArray: Rect?,
    viewSize: IntSize,
): PreviewGeometry? {
    val info = preview?.resolutionInfo ?: return null
    val crop = result.get(CaptureResult.SCALER_CROP_REGION) ?: activeArray ?: return null
    if (viewSize.width == 0 || viewSize.height == 0 || crop.isEmpty) return null
    return PreviewGeometry(
        cropRegion = crop.toFaceBox(),
        bufferWidth = info.resolution.width,
        bufferHeight = info.resolution.height,
        rotationDegrees = info.rotationDegrees,
        // PreviewView mirrors the front camera, as a selfie view is.
        mirrored = true,
        viewWidth = viewSize.width.toFloat(),
        viewHeight = viewSize.height.toFloat(),
    )
}

internal fun Rect.toFaceBox() = FaceBox(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
