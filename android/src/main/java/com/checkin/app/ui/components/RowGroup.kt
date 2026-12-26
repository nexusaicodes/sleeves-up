package com.checkin.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** The rows of one [RowGroup], each drawn as its own tile. */
class RowGroupScope internal constructor() {
    internal class Entry(val content: @Composable () -> Unit, val trailing: (@Composable () -> Unit)?)

    internal val rows = mutableListOf<Entry>()

    /**
     * Adds one tile holding [content], and beside it at its end, when given, a second tile holding
     * [trailing]: a separate target of its own, as tall as the row, its content filling it uninset.
     */
    fun row(trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
        rows += Entry(content, trailing)
    }
}

/**
 * A grouped list: every row its own tile on `backgroundVariant`, the tiles [Spacing.Xxs] apart, the
 * group's outer corners `large` and its inner ones `extraSmall`, so the rows read as one group and
 * each as a distinct item. [label], when given, names the group above it, outside the tiles, in
 * `body2` and `onBackgroundVariant`. Every list of rows on the habit screens, the habit sheets,
 * Settings and the Check-In session ledger is one of these. A row with a trailing tile splits into
 * two columns the same [Spacing.Xxs] apart, the row's tile taking the group's start corners and the
 * trailing tile its end corners, the corners between them inner.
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
            val trailing = row.trailing
            val shape = RoundedCornerShape(
                topStart = if (first) outer.topStart else inner.topStart,
                topEnd = if (first && trailing == null) outer.topEnd else inner.topEnd,
                bottomEnd = if (lastRow && trailing == null) outer.bottomEnd else inner.bottomEnd,
                bottomStart = if (lastRow) outer.bottomStart else inner.bottomStart,
            )
            // Only a row with a trailing tile is measured at its intrinsic height, so the tile matches it:
            // a row's content alone is never asked for intrinsics it may not support.
            val height = if (trailing != null) Modifier.height(IntrinsicSize.Min) else Modifier
            Row(modifier = Modifier.fillMaxWidth().then(height)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(SparkTheme.colors.backgroundVariant),
                ) {
                    CompositionLocalProvider(LocalRowInset provides Spacing.L) { row.content() }
                }
                if (trailing != null) {
                    Spacer(modifier = Modifier.width(Spacing.Xxs))
                    val endShape = RoundedCornerShape(
                        topStart = inner.topStart,
                        topEnd = if (first) outer.topEnd else inner.topEnd,
                        bottomEnd = if (lastRow) outer.bottomEnd else inner.bottomEnd,
                        bottomStart = inner.bottomStart,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clip(endShape)
                            .background(SparkTheme.colors.backgroundVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        CompositionLocalProvider(LocalRowInset provides 0.dp) { trailing() }
                    }
                }
            }
        }
    }
}
