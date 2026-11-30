package com.checkin.app.ui.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewGeometryTest {

    private fun assertBox(expected: FaceBox, actual: FaceBox) {
        assertEquals(expected.left, actual.left, 0.5f)
        assertEquals(expected.top, actual.top, 0.5f)
        assertEquals(expected.right, actual.right, 0.5f)
        assertEquals(expected.bottom, actual.bottom, 0.5f)
    }

    /** A typical front camera held upright: a 4:3 sensor turned 270°, mirrored, filling a tall phone. */
    private val portraitFront = PreviewGeometry(
        cropRegion = FaceBox(0f, 0f, 4000f, 3000f),
        bufferWidth = 1440,
        bufferHeight = 1080,
        rotationDegrees = 270,
        mirrored = true,
        viewWidth = 1080f,
        viewHeight = 2400f,
    )

    @Test
    fun `with nothing to turn mirror or crop the face keeps its place scaled to the view`() {
        val plain = PreviewGeometry(FaceBox(0f, 0f, 4000f, 3000f), 1440, 1080, 0, false, 400f, 300f)
        assertBox(FaceBox(100f, 75f, 200f, 150f), plain.map(FaceBox(1000f, 750f, 2000f, 1500f)))
    }

    @Test
    fun `a face in the middle of the sensor is in the middle of the screen`() {
        val mapped = portraitFront.map(FaceBox(1800f, 1350f, 2200f, 1650f))
        assertEquals(540f, (mapped.left + mapped.right) / 2, 0.5f)
        assertEquals(1200f, (mapped.top + mapped.bottom) / 2, 0.5f)
    }

    @Test
    fun `turning 270 then mirroring sends the sensor's top left corner to the screen's bottom right`() {
        // Upright 1080x1440 fills 1080x2400 at 5/3: 1800 wide, 360 cropped off either side.
        val corner = portraitFront.map(FaceBox(0f, 0f, 1f, 1f))
        assertEquals(1440f, corner.right, 1f)
        assertEquals(2400f, corner.bottom, 1f)
    }

    @Test
    fun `a sensor region wider than the stream is centre cropped to the stream's aspect`() {
        // A 16:9 crop region feeding a 4:3 stream: 4000x2250 → 3000x2250, starting at x 500.
        val wide = PreviewGeometry(FaceBox(0f, 0f, 4000f, 2250f), 400, 300, 0, false, 400f, 300f)
        assertBox(FaceBox(0f, 0f, 400f, 300f), wide.map(FaceBox(500f, 0f, 3500f, 2250f)))
    }

    @Test
    fun `only a face wholly on screen is chosen and the larger of two wins`() {
        val middle = FaceBox(1800f, 1350f, 2200f, 1650f)
        val bigger = FaceBox(1600f, 1200f, 2400f, 1800f)
        // Near the sensor's top edge, which lands past the screen's cropped side.
        val offScreen = FaceBox(1800f, 0f, 2200f, 300f)
        assertNull(portraitFront.wholestFace(listOf(offScreen)))
        val chosen = portraitFront.wholestFace(listOf(middle, offScreen, bigger))
        assertNotNull(chosen)
        assertBox(portraitFront.map(bigger), chosen!!)
    }
}
