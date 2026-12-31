package com.checkin.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.text.TextLayoutResult
import com.adevinta.spark.components.text.Text

/**
 * The label of a `Button.Ghost` that is a full-screen page's other way in, underlined so it reads as a
 * link: [UNDERLINE_GAP] below each line's baseline in a [HAIRLINE] of the label's own colour, clear of
 * descenders, where a text decoration's underline would touch them. iOS: the `link` button style.
 */
@Composable
fun UnderlinedLabel(text: String) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        onTextLayout = { layout = it },
        modifier = Modifier
            .padding(bottom = UNDERLINE_GAP)
            .drawBehind {
                val drawn = layout ?: return@drawBehind
                val color = drawn.layoutInput.style.color
                if (!color.isSpecified) return@drawBehind
                val stroke = HAIRLINE.toPx()
                for (line in 0 until drawn.lineCount) {
                    val y = drawn.getLineBaseline(line) + UNDERLINE_GAP.toPx() - stroke / 2
                    drawLine(color, Offset(drawn.getLineLeft(line), y), Offset(drawn.getLineRight(line), y), stroke)
                }
            },
    )
}

/** The underline's distance below the baseline: `Spacing.S`, clear of the label's descenders. */
private val UNDERLINE_GAP = Spacing.S
