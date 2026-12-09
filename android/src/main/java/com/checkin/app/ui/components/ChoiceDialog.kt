package com.checkin.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import com.adevinta.spark.ExperimentalSparkApi
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.dialog.AlertDialog
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.components.toggles.RadioButton
import com.checkin.app.R
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * A single-choice dialog: [title], an optional [caption] above the choices, one [ChoiceRow] per
 * choice, and Cancel. Spark's dialog in the app's dialog treatment: `surface`, `large` corners, the
 * title start-aligned, the choices in ink and the caption muted. Choosing a row is the confirmation, so
 * the one button only dismisses it. [selected] is null when the current value is none of [choices], so
 * no row is marked. [labelStyle] lets a choice carry its own face (each language's name in that
 * language's type).
 *
 * The language picker and the snooze-length picker both draw it, so neither copies the row below.
 */
@OptIn(ExperimentalSparkApi::class)
@Composable
fun <T> ChoiceDialog(
    title: String,
    choices: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
    onDismiss: () -> Unit,
    labelStyle: @Composable (T) -> TextStyle = { SparkTheme.typography.body2 },
    caption: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SparkTheme.shapes.large,
        containerColor = SparkTheme.colors.surface,
        textContentColor = SparkTheme.colors.onSurface,
        title = { Text(title, style = LocalAppTypography.current.headlineSmall) },
        text = {
            Column {
                if (caption != null) {
                    Text(
                        text = caption,
                        style = SparkTheme.typography.body2,
                        color = SparkTheme.colors.onBackgroundVariant,
                        modifier = Modifier.padding(bottom = Spacing.S),
                    )
                }
                Column(modifier = Modifier.selectableGroup()) {
                    choices.forEach { choice ->
                        ChoiceRow(
                            selected = choice == selected,
                            text = label(choice),
                            style = labelStyle(choice),
                            onClick = { onChoose(choice) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { Button.Ghost(onClick = onDismiss, text = stringResource(R.string.action_cancel)) },
    )
}

/**
 * One choice of a [ChoiceDialog]: Spark's bare radio and its label, [Spacing.M] apart, the whole row
 * the target, at the app's 48dp minimum.
 *
 * Spark's `RadioButtonLabelled` spaces its row with `Arrangement.Absolute`, which never mirrors, so
 * under Arabic it would put the radio on the left. This row is built around the bare radio with a
 * relative arrangement, which puts it on the right.
 */
@Composable
fun ChoiceRow(selected: Boolean, text: String, style: TextStyle, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.M),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text = text, style = style)
    }
}
