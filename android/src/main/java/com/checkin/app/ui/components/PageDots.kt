package com.checkin.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.adevinta.spark.SparkTheme
import com.checkin.app.R

/**
 * A pager's position: a [DOT_SIZE] dot a page, [Spacing.Xs] apart, the current one in `main` and the
 * rest in `outline`. The welcome tour's pages and sync's introduction.
 *
 * The row speaks the position and its dots say nothing, because `HorizontalPager` publishes a scroll
 * range and no page count — TalkBack never announces "page 2 of 3" on its own, and three unlabelled
 * nodes are worse than one that states where the reader is.
 */
@Composable
fun PageDots(pageCount: Int, current: Int) {
    val position = stringResource(R.string.welcome_page_position, current + 1, pageCount)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = position },
        horizontalArrangement = Arrangement.spacedBy(Spacing.Xs, Alignment.CenterHorizontally),
    ) {
        repeat(pageCount) { page ->
            Box(
                modifier = Modifier
                    .size(DOT_SIZE)
                    .background(
                        // `outline`, the lightest line that still clears 3:1 on the page in both
                        // themes, so the companions of the active dot are there to be counted.
                        color = if (page == current) {
                            SparkTheme.colors.main
                        } else {
                            SparkTheme.colors.outline
                        },
                        shape = SparkTheme.shapes.full,
                    ),
            )
        }
    }
}
