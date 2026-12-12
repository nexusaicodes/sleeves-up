package com.checkin.app.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.card.Card
import com.adevinta.spark.components.divider.DividerIntent
import com.adevinta.spark.components.divider.HorizontalDivider
import com.adevinta.spark.components.text.Text
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * A titled block of content on a scrolling screen. The heading is a plain [Text] rather than a top
 * app bar title — the nav scaffold owns that — so these stack inside a scrolling list. A list of rows
 * is a [RowGroup] instead.
 *
 * The title is ink (`onSurface`) and the [subtitle] muted `caption`; content not given a colour of its
 * own inherits the card's muted `onBackgroundVariant`, which is the body's colour.
 *
 * [contentSpacing] is the gap under the heading. It is a parameter rather than a constant because a
 * card holding a chart wants more air under its title than a card holding rows does — see
 * [ChartCard], which is this card with that one value fixed.
 *
 * [endsWithTarget] is for a card whose last content is a 48dp text target (a link or a ghost button)
 * whose text sits [ROW_VERTICAL_PADDING] inside it: the card's bottom padding gives up that overhang,
 * so the text ends the same [Spacing.L] from the card's edge as it starts from the top.
 */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    contentSpacing: Dp = Spacing.M,
    endsWithTarget: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Flat, never Highlight: a highlighted card's border is the accent, vermilion, which the app
    // never draws as a verdict.
    Card.Flat(
        modifier = modifier.fillMaxWidth(),
        shape = SparkTheme.shapes.large,
        colors = SparkTheme.colors.backgroundVariant,
        contentPadding = PaddingValues(
            start = Spacing.L,
            top = Spacing.L,
            end = Spacing.L,
            bottom = if (endsWithTarget) Spacing.L - ROW_VERTICAL_PADDING else Spacing.L,
        ),
    ) {
        Text(
            text = title,
            style = LocalAppTypography.current.titleMedium,
            color = SparkTheme.colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = SparkTheme.typography.caption,
                color = SparkTheme.colors.onBackgroundVariant,
            )
        }
        Spacer(modifier = Modifier.height(contentSpacing))
        content()
    }
}

/**
 * A rule between groups of rows inside a [SectionCard], with its own spacing.
 *
 * Spark's divider in its `Outline` intent, at half alpha: a rule rather than a border, close to
 * mudda's hairline. Never `OutlineHigh`, the ink the text is drawn in — the heaviest line in the
 * app, louder than the rows it separates.
 */
@Composable
fun SectionDivider() {
    HorizontalDivider(
        modifier = Modifier
            .padding(vertical = Spacing.S)
            .alpha(DIVIDER_ALPHA),
        intent = DividerIntent.Outline,
    )
}

/** The `divider` opacity: `outline` at half strength, for every rule and hairline, the charts' baselines too. */
const val DIVIDER_ALPHA = 0.5f
