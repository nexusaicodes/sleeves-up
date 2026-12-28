package com.checkin.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class TypeTest {

    private fun letterSpacings(typography: Typography) = with(typography) {
        listOf<TextStyle>(
            displayLarge, displayMedium, displaySmall, headlineLarge, headlineMedium, headlineSmall,
            titleLarge, titleMedium, titleSmall, bodyLarge, bodyMedium, bodySmall,
            labelLarge, labelMedium, labelSmall,
        ).map { it.letterSpacing }
    }

    @Test
    fun `Hindi has no letter spacing in any style, so its headline is never cut`() {
        val spacings = letterSpacings(typographyFor(Locale.forLanguageTag("hi")))
        assertEquals(List(spacings.size) { 0.sp }, spacings)
    }

    @Test
    fun `every other language keeps Material's letter spacing`() {
        for (tag in listOf("en", "es", "ar")) {
            assertEquals(tag, letterSpacings(Typography()), letterSpacings(typographyFor(Locale.forLanguageTag(tag))))
        }
    }
}
