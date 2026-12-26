package com.checkin.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon

/**
 * A value row: one setting on one line, as the Clock app's alarm sheet draws them — its [icon] and
 * [label] at the start, its current [value] at the end in `onBackgroundVariant`, a tap opening its
 * picker in place, so it carries no trailing icon and names its action through [onClickLabel]. The one
 * treatment for a setting with a value: the habit editor's Reminder and Snooze length rows and Settings'
 * App language row.
 *
 * [MIN_TOUCH_TARGET] tall at a single line (a one-line icon row's padding, [rowVerticalPadding]),
 * growing with the font scale; the value wraps rather than pushing the label out. A null [value] draws
 * the label alone. [error], when given, is announced with the row; the caller draws its text outside
 * the tile, on the page, where the error colour keeps its contrast. A row whose [label] is its action
 * (the switcher sheet's New habit) passes no [onClickLabel], and is read as a plain button.
 */
@Composable
fun SettingRow(
    icon: SparkIcon,
    label: String,
    value: String?,
    onClickLabel: String?,
    onClick: () -> Unit,
    error: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = onClickLabel, onClick = onClick)
            .semantics { if (error != null) error(error) }
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(horizontal = LocalRowInset.current, vertical = rowVerticalPadding(leadsWithIcon = true)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(sparkIcon = icon, contentDescription = null, tint = SparkTheme.colors.onSurface)
        Spacer(modifier = Modifier.width(Spacing.M))
        // The label is measured first, at its own width, and the value takes what is left: the value
        // wraps before the label does. With no value the label takes the row.
        if (value == null) {
            Text(text = label, style = SparkTheme.typography.body2, modifier = Modifier.weight(1f))
        } else {
            Text(text = label, style = SparkTheme.typography.body2)
            Spacer(modifier = Modifier.width(Spacing.M))
            Text(
                text = value,
                style = SparkTheme.typography.body2,
                color = SparkTheme.colors.onBackgroundVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
