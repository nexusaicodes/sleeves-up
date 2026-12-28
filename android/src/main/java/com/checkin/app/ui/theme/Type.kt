package com.checkin.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.adevinta.spark.tokens.SparkTypography
import com.adevinta.spark.tokens.sparkTypography
import com.checkin.app.R
import java.util.Locale

/*
 * Two Latin families, split by the size they are read at (Arabic and Hindi each replace both —
 * see `Arabic` and `Devanagari`).
 *
 * Outfit's x-height is 0.460 em against Manrope's 0.540 — a difference that decides the split rather
 * than following from it. Outfit reads as elegant on the 45sp gauge and would be thin in a 12sp
 * settings row; Manrope's larger x-height is what makes it hold up there. Using them the other way
 * round is the mistake this arrangement exists to avoid.
 *
 * Each weight is a **static instance** cut from the upstream variable font, not the variable file
 * itself. A variable font would be 331 KB smaller across the two families, but selecting a weight
 * from one needs `FontVariation.Settings`, which is `@ExperimentalTextApi`; without pinning the axis
 * the file loads at its default instance and the platform fakes the heavier weights by smearing the
 * glyphs. Four real cuts per family buys a stable API and genuine weights for that 331 KB.
 *
 * The four are the ones the app actually asks for: Normal, Medium, SemiBold and Bold. Instancing
 * preserves `tnum` and the embedded copyright notice, both of which are load-bearing here.
 */

/** Display, headline and title sizes — the app's voice. */
private val Display = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_medium, FontWeight.Medium),
    Font(R.font.outfit_semibold, FontWeight.SemiBold),
    Font(R.font.outfit_bold, FontWeight.Bold),
)

/** Body and label sizes — everything read at length or at 14sp and below. */
private val Text = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
)

/**
 * Arabic, at every size. Neither Latin family has an Arabic glyph, and a Compose `FontFamily` picks
 * one file per weight rather than falling back glyph by glyph, so Arabic cannot be added *to* the
 * families above — it replaces both. Plex Arabic carries its own Latin and digits (tabular by
 * default, all ten at 600 units), so a habit named in English and the Latin-digit clock still render
 * in one face beside the Arabic copy rather than in a system fallback.
 */
private val Arabic = FontFamily(
    Font(R.font.plex_arabic_regular, FontWeight.Normal),
    Font(R.font.plex_arabic_medium, FontWeight.Medium),
    Font(R.font.plex_arabic_semibold, FontWeight.SemiBold),
    Font(R.font.plex_arabic_bold, FontWeight.Bold),
)

/**
 * Hindi, at every size, for the reason `Arabic` gives: Plex Devanagari is its sibling, with the same
 * Latin and the same tabular digits.
 */
private val Devanagari = FontFamily(
    Font(R.font.plex_devanagari_regular, FontWeight.Normal),
    Font(R.font.plex_devanagari_medium, FontWeight.Medium),
    Font(R.font.plex_devanagari_semibold, FontWeight.SemiBold),
    Font(R.font.plex_devanagari_bold, FontWeight.Bold),
)

/**
 * The families one language is set in: [display] for Outfit's sizes, [text] for Manrope's.
 *
 * [spaced] is whether letters may stand apart. Devanagari's hang from one headline, which Material 3's
 * letter spacing would cut between every two of them.
 */
private class Faces(val display: FontFamily, val text: FontFamily, val spaced: Boolean)

private fun facesFor(locale: Locale): Faces = when (locale.language) {
    "ar" -> Faces(display = Arabic, text = Arabic, spaced = true)
    "hi" -> Faces(display = Devanagari, text = Devanagari, spaced = false)
    else -> Faces(display = Display, text = Text, spaced = true)
}

// Only the family is swapped: every size and line height stays as Material 3 tuned it, and so does the
// letter spacing where the script allows any. Styles the app doesn't use yet are mapped too, so a
// future call site inherits the right family rather than silently falling back to the system font.
private val Default = Typography()

/**
 * The app's full Material 3 type for [locale]: the Outfit/Manrope split, or one Plex throughout under
 * Arabic and Hindi.
 *
 * Not the theme's typography: Spark's bridge builds that from [sparkTypographyFor]. This is the
 * fallback for what Spark cannot reach — the M3 time picker's local theme, and the language picker
 * naming each language in its own face — and the source [AppTypography] is cut from.
 */
fun typographyFor(locale: Locale): Typography {
    val faces = facesFor(locale)
    val display = faces.display
    val text = faces.text
    fun TextStyle.inFamily(family: FontFamily) =
        copy(fontFamily = family, letterSpacing = if (faces.spaced) letterSpacing else 0.sp)
    return Typography(
        displayLarge = Default.displayLarge.inFamily(display),
        displayMedium = Default.displayMedium.inFamily(display),
        displaySmall = Default.displaySmall.inFamily(display),
        headlineLarge = Default.headlineLarge.inFamily(display),
        headlineMedium = Default.headlineMedium.inFamily(display),
        headlineSmall = Default.headlineSmall.inFamily(display),
        titleLarge = Default.titleLarge.inFamily(display),
        titleMedium = Default.titleMedium.inFamily(display),
        titleSmall = Default.titleSmall.inFamily(display),
        bodyLarge = Default.bodyLarge.inFamily(text),
        bodyMedium = Default.bodyMedium.inFamily(text),
        bodySmall = Default.bodySmall.inFamily(text),
        labelLarge = Default.labelLarge.inFamily(text),
        labelMedium = Default.labelMedium.inFamily(text),
        labelSmall = Default.labelSmall.inFamily(text),
    )
}

/**
 * The one family Spark stamps onto every style it holds: Manrope, or Plex under Arabic and Hindi.
 *
 * Spark's theme applies a single family to all of its typography, so the Outfit/Manrope split
 * cannot live inside it. Spark's own controls draw body and label text (button labels, fields), which
 * is Manrope's size range; Outfit's sizes are the app's, and live in [AppTypography].
 */
fun sparkFamilyFor(locale: Locale): FontFamily = facesFor(locale).text

/**
 * Spark's typography at Material 3's metrics, so every fit budget sized against M3 text holds.
 *
 * Each style is the M3 style the bridge maps onto it: `body1` is `bodyLarge` (16/24), `body2`
 * `bodyMedium` (14/20, and the default for unstyled text), `caption` `bodySmall` (12/16), `small`
 * `labelSmall` (11/16 rather than Spark's 10/14, which the calendar's weekday header is sized for),
 * and `callout`, Spark's button label, `labelLarge` (14/20 medium). The highlight weight is Medium,
 * the weight the app's label styles carry. Display and headline keep Spark's defaults: the app's
 * display text reads [AppTypography], never these.
 *
 * The family here is a placeholder: the theme passes [sparkFamilyFor] and Spark stamps it on.
 */
fun sparkTypographyFor(locale: Locale): SparkTypography {
    val m3 = typographyFor(locale)
    return sparkTypography(
        body1 = m3.bodyLarge,
        body2 = m3.bodyMedium,
        caption = m3.bodySmall,
        small = m3.labelSmall,
        callout = m3.labelLarge,
        highlightWeight = FontWeight.Medium,
    )
}

/**
 * The display, headline and title styles, in Outfit (Plex under Arabic and Hindi), and [todayNumber],
 * the one body style at a weight Spark's typography does not hold; read through [LocalAppTypography].
 *
 * They sit outside Spark's typography because Spark stamps one family on everything it holds, and
 * outside `MaterialTheme.typography` because Spark's bridge maps `titleMedium` to its 32sp bold
 * `display2`. Only the styles the app draws are here, each with its one weight baked in (the roles
 * in `docs/design-system.md`); a call site never passes `fontWeight`, and a new size or weight is a
 * new field.
 */
@Immutable
data class AppTypography(
    val displaySmall: TextStyle,
    val headlineSmall: TextStyle,
    /** The top bar's title and the habit switcher: 22, Regular. */
    val titleLarge: TextStyle,
    /** Every 16-point title (a card's, a section's, an empty state's, the gate card's): SemiBold. */
    val titleMedium: TextStyle,
    /** The month steppers' heading: [titleLarge]'s size at Bold. */
    val monthTitle: TextStyle,
    /** The Check-In button's label: [titleMedium]'s size at Bold. */
    val actionLabel: TextStyle,
    /** The gauge's clock: `displayMedium`'s size at Bold. */
    val readout: TextStyle,
    /** The gauge's clock on a short viewport or a large font scale: `headlineMedium`'s size at Bold. */
    val readoutCompact: TextStyle,
    /** The check-out celebration's figure: [displaySmall]'s size at Bold. */
    val celebrationFigure: TextStyle,
    /** The calendar's today number, in the body face: `bodyMedium`'s size at Bold. */
    val todayNumber: TextStyle,
)

/** The [AppTypography] for [locale], at Material 3's metrics. */
fun appTypographyFor(locale: Locale): AppTypography {
    val m3 = typographyFor(locale)
    return AppTypography(
        displaySmall = m3.displaySmall,
        headlineSmall = m3.headlineSmall,
        titleLarge = m3.titleLarge,
        titleMedium = m3.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        monthTitle = m3.titleLarge.copy(fontWeight = FontWeight.Bold),
        actionLabel = m3.titleMedium.copy(fontWeight = FontWeight.Bold),
        readout = m3.displayMedium.copy(fontWeight = FontWeight.Bold),
        readoutCompact = m3.headlineMedium.copy(fontWeight = FontWeight.Bold),
        celebrationFigure = m3.displaySmall.copy(fontWeight = FontWeight.Bold),
        todayNumber = m3.bodyMedium.copy(fontWeight = FontWeight.Bold),
    )
}

/**
 * The reader's [AppTypography]. There is no default, for the reason `LocalTimePatterns` has none:
 * a composable reached outside `CheckInAppTheme` would otherwise draw in the wrong face with
 * nothing failing.
 */
val LocalAppTypography = staticCompositionLocalOf<AppTypography> {
    error("LocalAppTypography is provided by CheckInAppTheme")
}

/**
 * The same style with tabular figures — every digit set to one width.
 *
 * For a clock that ticks, and load-bearing rather than a nicety: Outfit's default `1` is 321 units
 * against `0` at 659, a 2.05x spread that would make the gauge lurch sideways every time a `1`
 * entered or left the readout. `tnum` is an OpenType feature, independent of which family the style
 * carries, and Outfit and Manrope resolve it to genuinely uniform widths (590 and 1240).
 * A face without the feature ignores it and renders unchanged.
 */
fun TextStyle.tabularFigures(): TextStyle = copy(fontFeatureSettings = "tnum")
