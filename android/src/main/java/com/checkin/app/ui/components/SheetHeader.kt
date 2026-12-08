package com.checkin.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * A bottom sheet's title: centred, in `headlineSmall`, between two [MIN_TOUCH_TARGET] slots, so it
 * stays centred whether or not the end slot holds an action: [actionIcon], read to a screen reader as
 * [actionDescription], calling [onAction]. The habit switcher's and the habit editor's sheets both
 * open with one.
 */
@Composable
fun SheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionIcon: SparkIcon? = null,
    actionDescription: String = "",
    onAction: () -> Unit = {},
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(MIN_TOUCH_TARGET))
        Text(
            text = title,
            style = LocalAppTypography.current.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        Box(modifier = Modifier.size(MIN_TOUCH_TARGET), contentAlignment = Alignment.Center) {
            if (actionIcon != null) {
                AppIconButton(icon = actionIcon, contentDescription = actionDescription, onClick = onAction)
            }
        }
    }
}
