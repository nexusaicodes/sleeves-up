package com.checkin.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.icons.IconSize
import com.adevinta.spark.icons.SparkIcon
import com.adevinta.spark.tokens.ripple

/**
 * An icon button: a 24dp icon in `onSurface`, centred in the app's 48dp touch target, with an
 * unbounded Spark ripple filling that target. Disabled, the icon draws at Spark's `dim3` and taps are
 * ignored.
 *
 * Built on a plain clickable box rather than Spark's icon buttons, which draw a 16dp glyph at their
 * 44dp size and a 24dp one only at 56dp: here an icon button's glyph is the same 24 as every other
 * inline icon, inside the 48 target. [contentDescription] is required, since an icon alone names
 * nothing to a screen reader.
 */
@Composable
fun AppIconButton(
    icon: SparkIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val tint = SparkTheme.colors.onSurface
    Box(
        modifier = modifier
            .sizeIn(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = null,
                indication = ripple(bounded = false, radius = MIN_TOUCH_TARGET / 2),
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            sparkIcon = icon,
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = SparkTheme.colors.dim3),
            size = IconSize.Medium,
        )
    }
}
