package com.checkin.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.adevinta.spark.components.text.Text
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * A bottom sheet's title: centred, in `headlineSmall`, [MIN_TOUCH_TARGET] tall at least and as far in
 * from each side. The habit editor's sheet opens with one.
 */
@Composable
fun SheetHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = LocalAppTypography.current.headlineSmall,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .wrapContentHeight()
            .padding(horizontal = MIN_TOUCH_TARGET)
            .semantics { heading() },
    )
}
