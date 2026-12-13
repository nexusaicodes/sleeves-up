package com.checkin.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * A month heading between a back and a forward arrow — History's and Reports' one month control.
 *
 * The label takes the row's remaining width and may wrap to two lines: at a large font scale a
 * single line clips "August 2026" to "Augus…", and a truncated month is not a date anyone can read.
 * The arrows keep their slot when disabled, so the row never reflows around them. [arrowsHidden]
 * keeps the slots too but draws nothing in them, hidden from a screen reader and inert, for a label
 * that names no month to step from (Reports' all time); the row stays 48 tall, so switching to it
 * moves nothing below.
 */
@Composable
fun MonthStepper(
    label: String,
    nextEnabled: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    previousEnabled: Boolean = true,
    arrowsHidden: Boolean = false,
) {
    val arrow = if (arrowsHidden) Modifier.alpha(0f).semantics { hideFromAccessibility() } else Modifier
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconButton(
            icon = AppIcons.ChevronStart,
            contentDescription = stringResource(R.string.previous_month),
            onClick = onPrevious,
            modifier = arrow,
            enabled = previousEnabled && !arrowsHidden,
        )
        Text(
            text = label,
            style = LocalAppTypography.current.monthTitle,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        AppIconButton(
            icon = AppIcons.ChevronEnd,
            contentDescription = stringResource(R.string.next_month),
            onClick = onNext,
            modifier = arrow,
            enabled = nextEnabled && !arrowsHidden,
        )
    }
}
