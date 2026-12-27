package com.checkin.app.ui.presence

import android.hardware.camera2.CaptureResult
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.checkin.app.platform.Diagnostics
import com.checkin.app.ui.theme.SparkDark
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "FaceCamera"

/**
 * The front camera's preview, bound for as long as this is composed, each capture result told to
 * [readings] along with what the camera could not do. The frames never leave the camera pipeline.
 */
@Composable
internal fun FaceCamera(readings: CameraReadings, modifier: Modifier = Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val binding = remember(readings) { FaceCameraBinding(readings) }

    DisposableEffect(lifecycleOwner) {
        // See CameraReadings.onStop: a face from before the stop must not pass the check after it.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) readings.onStop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            binding.release()
        }
    }

    AndroidView(
        factory = { context ->
            PreviewView(context).also {
                // Its own default is black, which would flash before the first frame.
                it.setBackgroundColor(SparkDark.background.toArgb())
                binding.open(it, lifecycleOwner)
            }
        },
        modifier = modifier.onSizeChanged { binding.viewSize.set(it) },
    )
}

/** One preview's hold on the camera, from asking for the provider to letting it go. Main thread, but for the capture callback. */
private class FaceCameraBinding(private val readings: CameraReadings) {

    /** The preview's size, read by the capture callback off the main thread to map faces onto it. */
    val viewSize = AtomicReference(IntSize.Zero)

    private var provider: ProcessCameraProvider? = null

    // The provider resolves asynchronously, so it can arrive after [release], which had none to unbind.
    private var released = false

    fun release() {
        released = true
        provider?.unbindAll()
    }

    // The provider fails as whatever the vendor implementation throws, and there is one recovery for
    // all of it: log it and offer device unlock.
    @Suppress("TooGenericExceptionCaught")
    fun open(previewView: PreviewView, lifecycleOwner: LifecycleOwner) {
        val resolving = ProcessCameraProvider.getInstance(previewView.context)
        resolving.addListener({
            val resolved = try {
                resolving.get()
            } catch (e: Exception) {
                Log.e(TAG, "Camera provider unavailable", e)
                Diagnostics.record("FaceCamera.provider", e)
                readings.onUnusable()
                return@addListener
            }
            if (released) {
                // Nothing remains to unbind a camera bound here.
                resolved.unbindAll()
                return@addListener
            }
            provider = resolved
            bind(resolved, previewView, lifecycleOwner)
        }, ContextCompat.getMainExecutor(previewView.context))
    }

    // A bind fails as whatever the vendor implementation throws too: an unavailable front camera, a
    // lifecycle race, a device-specific fault.
    @Suppress("TooGenericExceptionCaught")
    private fun bind(provider: ProcessCameraProvider, previewView: PreviewView, lifecycleOwner: LifecycleOwner) {
        // Asked before binding, because the mode has to be set on the request the
        // session is created with.
        val mode = frontCameraDetectMode(provider)
        if (mode == null) {
            readings.onUnusable()
            return
        }

        val activeArray = frontCameraActiveArray(provider)
        val bound = AtomicReference<Preview?>(null)
        val preview = faceDetectingPreview(mode) { result ->
            val faces = result.get(CaptureResult.STATISTICS_FACES).orEmpty()
            val geometry = previewGeometry(result, bound.get(), activeArray, viewSize.get())
            readings.onResult(
                appliedMode = result.get(CaptureResult.STATISTICS_FACE_DETECT_MODE),
                facesReported = faces.size,
                wholeFace = geometry?.wholestFace(faces.map { it.bounds.toFaceBox() }),
                mapped = geometry != null,
            )
        }.also {
            bound.set(it)
            it.surfaceProvider = previewView.surfaceProvider
        }
        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, preview)
            readings.onBound()
        } catch (e: Exception) {
            // A camera that failed to bind will never report a face, so the fallback
            // is offered now rather than after the wait.
            Log.e(TAG, "Camera bind failed", e)
            Diagnostics.record("FaceCamera.bind", e)
            readings.onUnusable()
        }
    }
}
