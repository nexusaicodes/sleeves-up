package com.checkin.app.ui.welcome

import com.checkin.app.ui.components.CROSSFADE_MS
import com.checkin.app.ui.components.QUICK_MS
import com.checkin.app.ui.presence.BREATH_MS
import org.junit.Assert.assertEquals
import org.junit.Test

/** The shared stage restates three of the app's motion tokens; each must stay equal to its token. */
class GlimpseStageTokensTest {

    @Test
    fun `the stage's quick is the app's quick`() {
        assertEquals(QUICK_MS.toLong(), GlimpseStage.QUICK_MS)
    }

    @Test
    fun `the stage's crossfade is the app's crossfade`() {
        assertEquals(CROSSFADE_MS.toLong(), GlimpseStage.CROSSFADE_MS)
    }

    @Test
    fun `the stage's breath is the viewfinder's breath`() {
        assertEquals(BREATH_MS.toLong(), GlimpseStage.BREATH_MS)
    }
}
