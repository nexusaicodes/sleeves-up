package com.checkin.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The reading width [ConstrainedContent] caps its content to. */
internal val CONTENT_MAX_WIDTH = 600.dp

/** Centers content and caps it to a comfortable reading width on large screens/landscape. */
@Composable
fun ConstrainedContent(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxSize()) {
            content()
        }
    }
}
