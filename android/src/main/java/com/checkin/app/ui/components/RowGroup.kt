package com.checkin.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text

/**
 * How far a row inside a [RowGroup] tile keeps its content from the tile's edges. Rows apply it
 * inside their own click area, so a tap and its ripple reach the tile's edges; outside a group it is
 * zero.
 */
val LocalRowInset = compositionLocalOf { 0.dp }

/** The shape of the [RowGroup] tile a row is drawn in, for a row that outlines itself. */
internal val LocalRowShape = compositionLocalOf<Shape> { RectangleShape }

/** The rows of one [RowGroup], each drawn as its own tile. */
class RowGroupScope internal constructor() {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    /** Adds one tile holding [content]. */
    fun row(content: @Composable () -> Unit) {
        rows += content
    }
}

/**
 * A grouped list: every row its own tile on `backgroundVariant`, the tiles [Spacing.Xxs] apart, the
 * group's outer corners `large` and its inner ones `extraSmall`, so the rows read as one group and
 * each as a distinct item. [label], when given, names the group above it, outside the tiles, in
 * `body2` and `onBackgroundVariant`. The widget's habit picker, the habit editor's
 * sheet, Settings, Sync and the Check-In session ledger draw their rows in one.
 */
@Composable
fun RowGroup(modifier: Modifier = Modifier, label: String? = null, rows: RowGroupScope.() -> Unit) {
    val scope = RowGroupScope().apply(rows)
    val outer = SparkTheme.shapes.large
    val inner = SparkTheme.shapes.extraSmall
    Column(modifier = modifier.fillMaxWidth()) {
        if (label != null) {
            Text(
                text = label,
                style = SparkTheme.typography.body2,
                color = SparkTheme.colors.onBackgroundVariant,
                modifier = Modifier
                    .padding(start = Spacing.L, bottom = Spacing.S)
                    .semantics { heading() },
            )
        }
        val last = scope.rows.lastIndex
        scope.rows.forEachIndexed { index, row ->
            if (index > 0) Spacer(modifier = Modifier.height(Spacing.Xxs))
            val first = index == 0
            val lastRow = index == last
            val shape = RoundedCornerShape(
                topStart = if (first) outer.topStart else inner.topStart,
                topEnd = if (first) outer.topEnd else inner.topEnd,
                bottomEnd = if (lastRow) outer.bottomEnd else inner.bottomEnd,
                bottomStart = if (lastRow) outer.bottomStart else inner.bottomStart,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(SparkTheme.colors.backgroundVariant),
            ) {
                CompositionLocalProvider(LocalRowInset provides Spacing.L, LocalRowShape provides shape) { row() }
            }
        }
    }
}
