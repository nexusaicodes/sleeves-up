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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.PremiumFill
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.theme.dayColor

/**
 * A tappable row, usually a [RowGroup] tile: an optional [leadingIcon] saying what the row is about, a
 * label, an optional [value] beneath it stating the current setting, and a trailing icon for where it
 * leads. Inside a tile its content keeps [LocalRowInset] from the edges, inside its own click area. A row
 * that is not [enabled] ignores taps and dims its label and icons to Spark's `dim3`; the [value] keeps
 * its full muted strength, since it is text that must still be read. [stateDescription] is spoken
 * with the row and never drawn: the reason a screen keeps silent (Settings' locked Manage habits row).
 * A [paidFeature] row is outlined by [paidEdge] and ends in a brass crown in its [icon]'s place, so what it
 * opens is known to cost money before it is tapped; a screen reader hears it in words.
 * A row that opens a dialog in place leads nowhere, so it passes no [icon] — a chevron promises a new
 * screen — and names its action through [onClickLabel] instead.
 *
 * Shared across Settings and About because the [MIN_TOUCH_TARGET] floor below is the kind of rule a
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
    stateDescription: String? = null,
    paidFeature: Boolean = false,
    onClick: () -> Unit,
) {
    // Disabled reads as dimmed, at Spark's disabled emphasis, on everything but the value.
    val dimmed = Modifier.alpha(if (enabled) 1f else SparkTheme.colors.dim3)
    // The icon sets the height only on a one-line row; a value beneath the label is taller than it.
    val verticalPadding = rowVerticalPadding(leadsWithIcon = leadingIcon != null && value == null)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (paidFeature) Modifier.paidEdge(LocalRowShape.current) else Modifier)
            .clickable(enabled = enabled, onClickLabel = onClickLabel, onClick = onClick)
            .semantics { stateDescription?.let { this.stateDescription = it } }
            // A floor, not a fixed height, so the row still grows with a large font scale; the
            // padding is the row's visual spacing inside it.
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(horizontal = LocalRowInset.current, vertical = verticalPadding),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                sparkIcon = leadingIcon,
                contentDescription = null,
                tint = SparkTheme.colors.onSurface,
                modifier = dimmed,
            )
            Spacer(modifier = Modifier.width(Spacing.M))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = SparkTheme.typography.body2, modifier = dimmed)
            if (value != null) {
                Text(
                    text = value,
                    style = SparkTheme.typography.caption,
                    color = SparkTheme.colors.onBackgroundVariant,
                )
            }
        }
        if (paidFeature) {
            Spacer(modifier = Modifier.width(Spacing.M))
            Icon(
                sparkIcon = LeboncoinIcons.PremiumFill,
                contentDescription = stringResource(R.string.cd_paid_feature),
                tint = dayColor(),
                modifier = dimmed,
            )
        } else if (icon != null) {
            Spacer(modifier = Modifier.width(Spacing.M))
            Icon(
                sparkIcon = icon,
                contentDescription = contentDescription,
                tint = SparkTheme.colors.onBackgroundVariant,
                modifier = dimmed,
            )
        }
    }
}

/**
 * A row's vertical padding: [ROW_VERTICAL_PADDING] around its text, and [Spacing.M] for a one-line row
 * leading with a 24dp icon, which is taller than the line, so that row is the same [MIN_TOUCH_TARGET] as
 * one without an icon. A row with a value beneath its label is taller than the icon, so it keeps
 * [ROW_VERTICAL_PADDING] and matches a two-line row without one.
 */
internal fun rowVerticalPadding(leadsWithIcon: Boolean) = if (leadsWithIcon) Spacing.M else ROW_VERTICAL_PADDING
