package com.checkin.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon

/**
 * A tappable row, usually a [RowGroup] tile: an optional [leadingIcon] saying what the row is about, a
 * label, an optional [value] beneath it stating the current setting, and a trailing icon for where it
 * leads. Inside a tile its content keeps [LocalRowInset] from the edges, inside its own click area. A row that is not [enabled] dims and ignores taps.
 * A row that opens a dialog in place leads nowhere, so it passes no [icon] — a chevron promises a new
 * screen — and names its action through [onClickLabel] instead.
 *
 * Shared across Settings, Habits and About because the [MIN_TOUCH_TARGET] floor below is the kind of rule a
 * screen needing a row like this would otherwise reinvent without.
 */
@Composable
fun ActionRow(
    label: String,
    icon: SparkIcon?,
    contentDescription: String?,
    value: String? = null,
    leadingIcon: SparkIcon? = null,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClickLabel = onClickLabel, onClick = onClick)
            // Disabled reads as dimmed, at Spark's disabled emphasis.
            .alpha(if (enabled) 1f else SparkTheme.colors.dim3)
            // A floor, not a fixed height, so the row still grows with a large font scale; the
            // padding is the row's visual spacing inside it.
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(horizontal = LocalRowInset.current, vertical = ROW_VERTICAL_PADDING),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(sparkIcon = leadingIcon, contentDescription = null, tint = SparkTheme.colors.onSurface)
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = SparkTheme.typography.body2)
            if (value != null) {
                Text(
                    text = value,
                    style = SparkTheme.typography.caption,
                    color = SparkTheme.colors.onBackgroundVariant,
                )
            }
        }
        if (icon != null) {
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                sparkIcon = icon,
                contentDescription = contentDescription,
                tint = SparkTheme.colors.onBackgroundVariant,
            )
        }
    }
}
