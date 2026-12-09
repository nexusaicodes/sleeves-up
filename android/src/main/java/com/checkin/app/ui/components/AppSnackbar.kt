package com.checkin.app.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarData
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.surface.Surface
import com.adevinta.spark.components.text.Text
import com.checkin.app.ui.theme.SparkColorScope

/**
 * The app's one snackbar, drawn for every message the scaffold's `SnackbarHost` shows: the page's
 * inverse (`surfaceInverse` filled, `onSurfaceInverse` text: ink and paper swapped), `large` corners,
 * no border, no icon and no elevation, inside the [SCREEN_GUTTER] at the sides and [Spacing.S] above
 * whatever the scaffold puts below it.
 *
 * The message is `body2`, [Spacing.L] in from the start and [Spacing.M] from the top and bottom, in a
 * row at least [MIN_TOUCH_TARGET] tall, so a one-line snackbar is 48dp with or without an action. An
 * action (the update's Restart) is a [Button.Ghost] at the end, its own 48dp target, under a
 * [SparkColorScope] that hands it the inverse colours (a ghost button's label takes the content colour
 * the scope's nested theme provides, and a Spark button takes no colours of its own); a tap performs it.
 */
@Composable
fun AppSnackbar(data: SnackbarData, modifier: Modifier = Modifier) {
    val container = SparkTheme.colors.surfaceInverse
    val content = SparkTheme.colors.onSurfaceInverse
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = Spacing.S),
        shape = SparkTheme.shapes.large,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = MIN_TOUCH_TARGET)
                .padding(horizontal = Spacing.L),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = data.visuals.message,
                style = SparkTheme.typography.body2,
                color = content,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = Spacing.M),
            )
            val action = data.visuals.actionLabel
            if (action != null) {
                SparkColorScope(transform = { copy(onSurface = content, surface = container) }) {
                    Button.Ghost(onClick = data::performAction, text = action)
                }
            }
        }
    }
}
