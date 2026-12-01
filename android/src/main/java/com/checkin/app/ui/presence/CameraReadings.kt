package com.checkin.app.ui.presence

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the camera has said during one presence check, folded from its capture results; pure, so the
 * gate's rules are unit-tested. Thread-safe: the capture callback writes from a camera thread.
 */
class CameraReadings {
    private val usable = MutableStateFlow<Boolean?>(null)
    private val face = MutableStateFlow(false)
    private val box = MutableStateFlow<FaceBox?>(null)

    // Consecutive results showing no detection at all. Counted rather than acted on at the first,
    // because the results either side of session configuration can carry OFF on a camera that then
    // detects perfectly well.
    private val nonDetecting = AtomicInteger(0)

    /** Null until asked. False means no check can run here, so device unlock is offered at once. */
    val cameraUsable: StateFlow<Boolean?> = usable.asStateFlow()

    /** Whether the latest result held a face. The whole check: the first frame setting it passes. */
    val facePresent: StateFlow<Boolean> = face.asStateFlow()

    /** The whole face on screen, in the preview's pixels, for the viewfinder; null while none is. */
    val faceBox: StateFlow<FaceBox?> = box.asStateFlow()

    /** The camera bound and is streaming. */
    fun onBound() {
        usable.value = true
    }

    /** No check can run: no provider, no detection mode on the front camera, or a failed bind. */
    fun onUnusable() {
        usable.value = false
    }

    /**
     * One capture result: the mode the camera actually ran with, and the faces it reported. With the
     * preview's geometry known ([mapped]), only a face wholly on screen counts, and [wholeFace] is it
     * (`PreviewGeometry.wholestFace`); before the view is laid out every reported face counts, so a
     * check never waits on layout.
     */
    fun onResult(appliedMode: Int?, facesReported: Int, wholeFace: FaceBox? = null, mapped: Boolean = false) {
        // What the camera advertised was read before the bind; this is what it actually runs with.
        // A HAL that lists a mode and then reports OFF returns no faces however long the user waits,
        // so it takes the same route as one that never offered detection — but only once it has said
        // so consistently.
        if (!FaceDetectSupport.resultIsDetecting(appliedMode, facesReported)) {
            // A non-detecting result reports nobody by definition, and writing that is load-bearing:
            // without it a `true` from before the user walked away survives a run of empty frames,
            // which the device-unlock prompt holds back long enough to be acted on stale.
            face.value = false
            box.value = null
            if (nonDetecting.incrementAndGet() >= FaceDetectSupport.NON_DETECTING_RESULTS) {
                usable.value = false
            }
            return
        }
        nonDetecting.set(0)
        // Detection is running after all, so a camera written off by an earlier run of OFF results is
        // taken back rather than left on the fallback.
        usable.value = true
        box.value = wholeFace
        face.value = if (mapped) wholeFace != null else FaceDetectSupport.someonePresent(facesReported)
    }

    /**
     * The screen stopped. A face from before the stop would otherwise pass the check after it, once
     * a device-unlock prompt holding the check back is cancelled.
     */
    fun onStop() {
        face.value = false
        box.value = null
        nonDetecting.set(0)
    }
}
