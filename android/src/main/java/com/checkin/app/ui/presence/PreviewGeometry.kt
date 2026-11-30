package com.checkin.app.ui.presence

/**
 * What it takes to put a Camera2 face rectangle where the face is on screen. The HAL reports faces
 * in active-array coordinates; the preview the user sees is that array's crop region, centre-cropped
 * to the stream's aspect, turned upright, mirrored for the front camera, and scaled to fill the view
 * (`PreviewView`'s default `FILL_CENTER`, which crops the overflow). [map] runs those steps in that
 * order — pure, `PreviewGeometryTest` — so "a whole face" can mean the whole face is on screen, as on iOS.
 *
 * [cropRegion] is `SCALER_CROP_REGION` (or the active array when a result carries none); [bufferWidth]
 * and [bufferHeight] are the preview stream's size in sensor orientation and [rotationDegrees] the
 * clockwise turn that makes it upright, both from CameraX's `ResolutionInfo`.
 */
data class PreviewGeometry(
    val cropRegion: FaceBox,
    val bufferWidth: Int,
    val bufferHeight: Int,
    val rotationDegrees: Int,
    val mirrored: Boolean,
    val viewWidth: Float,
    val viewHeight: Float,
) {
    /** [face], from active-array coordinates into the view's pixels. */
    fun map(face: FaceBox): FaceBox {
        // The stream is the crop region centre-cropped to the buffer's aspect.
        val bufferAspect = bufferWidth.toFloat() / bufferHeight
        val cropAspect = cropRegion.width / cropRegion.height
        val streamWidth = if (cropAspect > bufferAspect) cropRegion.height * bufferAspect else cropRegion.width
        val streamHeight = if (cropAspect > bufferAspect) cropRegion.height else cropRegion.width / bufferAspect
        val streamLeft = cropRegion.left + (cropRegion.width - streamWidth) / 2
        val streamTop = cropRegion.top + (cropRegion.height - streamHeight) / 2

        val turned = rotationDegrees == QUARTER_TURN || rotationDegrees == THREE_QUARTER_TURN
        val uprightWidth = if (turned) bufferHeight.toFloat() else bufferWidth.toFloat()
        val uprightHeight = if (turned) bufferWidth.toFloat() else bufferHeight.toFloat()
        val scale = maxOf(viewWidth / uprightWidth, viewHeight / uprightHeight)
        val offsetX = (viewWidth - uprightWidth * scale) / 2
        val offsetY = (viewHeight - uprightHeight * scale) / 2

        fun point(x: Float, y: Float): Pair<Float, Float> {
            val u = (x - streamLeft) / streamWidth
            val v = (y - streamTop) / streamHeight
            // Turned clockwise by rotationDegrees, in unit coordinates.
            val (ru, rv) = when (rotationDegrees) {
                QUARTER_TURN -> (1 - v) to u
                HALF_TURN -> (1 - u) to (1 - v)
                THREE_QUARTER_TURN -> v to (1 - u)
                else -> u to v
            }
            val mu = if (mirrored) 1 - ru else ru
            return (offsetX + mu * uprightWidth * scale) to (offsetY + rv * uprightHeight * scale)
        }

        val (x1, y1) = point(face.left, face.top)
        val (x2, y2) = point(face.right, face.bottom)
        return FaceBox(minOf(x1, x2), minOf(y1, y2), maxOf(x1, x2), maxOf(y1, y2))
    }

    /** The largest of [faces] (active-array coordinates) wholly on screen, in view pixels, or null. */
    fun wholestFace(faces: List<FaceBox>): FaceBox? = faces
        .map(::map)
        .filter { PresenceCheckRules.wholeFaceVisible(it, viewWidth, viewHeight) }
        .maxByOrNull { it.area }

    private companion object {
        const val QUARTER_TURN = 90
        const val HALF_TURN = 180
        const val THREE_QUARTER_TURN = 270
    }
}
