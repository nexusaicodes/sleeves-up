package com.checkin.app.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.platform.LanguageSettings
import com.checkin.app.platform.choose
import com.checkin.app.ui.components.ChoiceDialog
import com.checkin.app.ui.components.SettingRow
import com.checkin.app.ui.theme.typographyFor
import com.checkin.app.util.AppLanguage
import java.util.Locale

/**
 * The App language row and its picker: System default, then each language the app ships, named in itself.
 *
 * Android's own App language screen lists every locale the device's languages, keyboards and SIM
 * suggest in a supported language, region variants and duplicates included. This offers the
 * choices that actually differ, but writes the same per-app setting through
 * [com.checkin.app.platform.LanguageSettings], so the system screen and this one always agree.
 * Choosing applies at once: the platform recreates the activity and
 * `CheckInApplication.onConfigurationChanged` rewrites the notification text.
 */
@Composable
internal fun LanguageRow(settings: LanguageSettings) {
    // Null until the first resume reads it: one binder call per visit, not one per composition too.
    var stored by remember(settings) { mutableStateOf<List<Locale>?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }

    // A choice that leaves the configuration unchanged (English, on an English device) recreates
    // nothing, and the system screen can change the choice while this one is paused.
    LifecycleResumeEffect(settings) {
        stored = settings.stored()
        onPauseOrDispose { }
    }

    val current = stored?.let(AppLanguage::of)
    // The habit editor's value row: the language trails the label, and a tap opens the picker in place.
    SettingRow(
        icon = SparkIcon.Vector(Icons.Outlined.Language),
        label = stringResource(R.string.language_app),
        value = when {
            stored == null -> null
            current != null -> current.label()
            // A locale stored some other way, in a language the app does not ship, named in itself.
            else -> stored?.firstOrNull()?.let { it.getDisplayName(it).replaceFirstChar { c -> c.titlecase(it) } }
        },
        onClickLabel = stringResource(R.string.language_change),
        onClick = { choosing = true },
    )

    if (choosing) {
        LanguageDialog(
            current = current,
            onChoose = { choice ->
                choosing = false
                settings.choose(choice)
                stored = listOfNotNull(choice.locale)
            },
            onDismiss = { choosing = false },
        )
    }
}

/** [current] is null when the stored locale is none of the choices, so no option is selected. */
@Composable
private fun LanguageDialog(current: AppLanguage?, onChoose: (AppLanguage) -> Unit, onDismiss: () -> Unit) {
    ChoiceDialog(
        title = stringResource(R.string.language_dialog_title),
        choices = AppLanguage.entries,
        selected = current,
        label = { it.label() },
        onChoose = onChoose,
        onDismiss = onDismiss,
        labelStyle = { it.labelStyle() },
    )
}

@Composable
private fun AppLanguage.label(): String = stringResource(
    when (this) {
        AppLanguage.SYSTEM -> R.string.language_system_default
        AppLanguage.ENGLISH -> R.string.language_english
        AppLanguage.ARABIC -> R.string.language_arabic
        AppLanguage.SPANISH -> R.string.language_spanish
        AppLanguage.HINDI -> R.string.language_hindi
    },
)

/**
 * Each language's name in that language's own face: Compose does no per-glyph fallback, so العربية
 * or हिन्दी set in the English type would fall to a system face instead of its bundled Plex. System
 * default is read in the screen's language, so it keeps the screen's type.
 */
@Composable
private fun AppLanguage.labelStyle(): TextStyle {
    val own = remember(locale) { locale?.let { typographyFor(it).bodyMedium } }
    return own ?: SparkTheme.typography.body2
}
