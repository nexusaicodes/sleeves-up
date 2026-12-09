package com.checkin.app.ui.theme

import android.app.Activity
import android.text.format.DateFormat
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.adevinta.spark.SparkFeatureFlag
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.tokens.SparkColors
import com.adevinta.spark.tokens.SparkFontFamily
import com.checkin.app.R
import com.checkin.app.util.TimePatterns
import com.checkin.app.util.displayLocale

/**
 * Spark's feature flags for the whole app: the rebranded `Button.*` family, and an edge-to-edge
 * activity (`MainActivity` calls `enableEdgeToEdge`), which Spark's `ModalScaffold` reads to lay its
 * window out under the system bars.
 */
private val AppSparkFlags = SparkFeatureFlag(useRebrandedButtons = true, isContainingActivityEdgeToEdge = true)

/** Luminance above which a background takes dark system-bar icons. */
internal const val LIGHT_BACKGROUND_LUMINANCE = 0.5f

/**
 * The app's one `SparkTheme`, and the writer of the system bars' appearance.
 *
 * [splashRemoved] only keys a rewrite: the splash's removal writes the theme's bar appearance back
 * over the window (the platform restores what it saved, then androidx applies the XML theme's
 * `windowLight*` values), which would undo a hold already taken by a screen composed under the
 * splash, such as the presence check reached cold from a notification. Its change recomposes this,
 * and the side effect writes again.
 */
@Composable
fun CheckInAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    splashRemoved: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) SparkDark else SparkLight
    val lightBackground = colors.background.luminance() > LIGHT_BACKGROUND_LUMINANCE
    val view = LocalView.current
    val statusBarOverride = remember { StatusBarOverride() }
    // Read here, in composition, so a screen taking or releasing the override recomposes this and
    // the side effect below writes the new appearance.
    val lightStatusIcons = statusBarOverride.lightIconsHeld

    // Skip the window side effect under @Preview (there is no host Activity to cast to).
    if (!view.isInEditMode) {
        // Keyed so the splash's removal runs the write again even when nothing else changed.
        key(splashRemoved) {
            SideEffect {
                val window = (view.context as Activity).window
                window.isNavigationBarContrastEnforced = false
                // The platform controller, not androidx's compat one: below 35 the compat setter writes
                // only the legacy systemUiVisibility flags, which the platform ignores once any caller
                // (the splash's removal does) has set the appearance through this controller.
                // "Light" bars carry dark icons, for a light background.
                val darkStatusIcons = lightBackground && !lightStatusIcons
                window.insetsController?.setSystemBarsAppearance(
                    (if (darkStatusIcons) APPEARANCE_LIGHT_STATUS_BARS else 0) or
                        (if (lightBackground) APPEARANCE_LIGHT_NAVIGATION_BARS else 0),
                    APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
            }
        }
    }

    val configuration = LocalConfiguration.current
    val language = stringResource(R.string.language_code)
    val locale = remember(configuration, language) {
        val locales = configuration.locales
        displayLocale((0 until locales.size()).map { locales[it] }, language)
    }
    val hoursMinutes = stringResource(R.string.time_hours_minutes)
    val minutesSeconds = stringResource(R.string.time_minutes_seconds)
    val clock12 = stringResource(R.string.time_clock_pattern)
    val clock24 = stringResource(R.string.time_clock_pattern_24h)
    val dateWithYear = stringResource(R.string.date_with_year_pattern)
    val dateWithWeekday = stringResource(R.string.date_with_weekday_pattern)
    val axisDay = stringResource(R.string.date_axis_day_pattern)
    val axisMonth = stringResource(R.string.date_axis_month_pattern)
    val axisMonthWithYear = stringResource(R.string.date_axis_month_year_pattern)
    val monthYear = stringResource(R.string.date_month_year_pattern)
    // The device's 24-hour setting changes without a configuration change, so it is read again on
    // every resume; a change rebuilds the patterns and recomposes everything that prints a clock.
    val context = LocalContext.current
    var use24HourClock by remember { mutableStateOf(DateFormat.is24HourFormat(context)) }
    LifecycleResumeEffect(context) {
        use24HourClock = DateFormat.is24HourFormat(context)
        onPauseOrDispose {}
    }
    // Keyed on the locale and the clock setting: the patterns are resources of that same
    // configuration, so a language change recreates the activity and rebuilds both together.
    val patterns = remember(locale, use24HourClock) {
        TimePatterns(
            locale = locale,
            hoursMinutes = hoursMinutes,
            minutesSeconds = minutesSeconds,
            clock12 = clock12,
            clock24 = clock24,
            use24HourClock = use24HourClock,
            dateWithYear = dateWithYear,
            dateWithWeekday = dateWithWeekday,
            axisDay = axisDay,
            axisMonth = axisMonth,
            axisMonthWithYear = axisMonthWithYear,
            monthYear = monthYear,
        )
    }
    val typography = remember(locale) { sparkTypographyFor(locale) }
    val appTypography = remember(locale) { appTypographyFor(locale) }
    // Built once per locale: SparkFontFamily has no equality, so a fresh one on every recomposition
    // (as Spark's composable sparkFontFamily() builder returns) would change LocalAppSparkFontFamily
    // and recompose everything under the theme. No token highlighter, as the builder's default.
    val fontFamily = remember(locale) {
        SparkFontFamily(useSparkTokensHighlighter = false, fontFamily = sparkFamilyFor(locale))
    }

    SparkTheme(
        colors = colors,
        typography = typography,
        fontFamily = fontFamily,
        sparkFeatureFlag = AppSparkFlags,
    ) {
        CompositionLocalProvider(
            LocalTimePatterns provides patterns,
            LocalAppTypography provides appTypography,
            LocalAppSparkFontFamily provides fontFamily,
            LocalDarkPalette provides darkTheme,
            LocalStatusBarOverride provides statusBarOverride,
            content = content,
        )
    }
}

/**
 * The content under a copy of the current Spark colours, changed by [transform] — the one way to
 * give a Spark component colours it takes no parameter for (its button reads `main`/`onMain`).
 * [darkPalette] says which palette the transformed scheme is, for the app tokens; it stays the
 * enclosing one unless [transform] swaps the scheme.
 *
 * Every other value is the app's, read from the enclosing [CheckInAppTheme]: a `SparkTheme` called
 * bare re-defaults its font family to Nunito Sans, which the build discards, so it would crash, and
 * its feature flags to Spark's, which would swap the button family under this one subtree. This and
 * [CheckInAppTheme] are the only `SparkTheme` calls in the app (`SparkThemeCallSitesTest`).
 */
@Composable
fun SparkColorScope(
    transform: SparkColors.() -> SparkColors,
    darkPalette: Boolean = LocalDarkPalette.current,
    content: @Composable () -> Unit,
) {
    SparkTheme(
        colors = SparkTheme.colors.transform(),
        shapes = SparkTheme.shapes,
        typography = SparkTheme.typography,
        sparkFeatureFlag = SparkTheme.featureFlag,
        fontFamily = LocalAppSparkFontFamily.current,
    ) {
        CompositionLocalProvider(LocalDarkPalette provides darkPalette, content = content)
    }
}

/** The family [CheckInAppTheme] passed to Spark, for [SparkColorScope] to pass again. */
private val LocalAppSparkFontFamily = staticCompositionLocalOf<SparkFontFamily> {
    error("LocalAppSparkFontFamily is provided by CheckInAppTheme")
}

/**
 * The reader's [TimePatterns], for every `TimeFormat` call on screen. There is no default: a
 * composable reached outside [CheckInAppTheme] would otherwise format in English under any language
 * with nothing failing, which is exactly the drift resource-held patterns exist to prevent.
 */
val LocalTimePatterns = staticCompositionLocalOf<TimePatterns> {
    error("LocalTimePatterns is provided by CheckInAppTheme")
}

/**
 * Whether a screen holds the status bar's icons light whatever the theme, because it draws something
 * dark under them (the presence check's camera preview and its scrim). `MainActivity`'s
 * `enableEdgeToEdge` and the splash's removal write the window's appearance at launch; after them
 * [CheckInAppTheme] is the only writer, and it reads this before writing, so its own side effect,
 * which runs on every recomposition, cannot undo the hold.
 */
@Stable
class StatusBarOverride internal constructor() {
    internal var lightIconsHeld by mutableStateOf(false)
}

/** The theme's [StatusBarOverride], taken through [HoldLightStatusBarIcons]. */
val LocalStatusBarOverride = staticCompositionLocalOf<StatusBarOverride> {
    error("LocalStatusBarOverride is provided by CheckInAppTheme")
}

/** Holds the status bar's icons light while this is composed, and gives them back to the theme after. */
@Composable
fun HoldLightStatusBarIcons() {
    val override = LocalStatusBarOverride.current
    DisposableEffect(override) {
        override.lightIconsHeld = true
        onDispose { override.lightIconsHeld = false }
    }
}
