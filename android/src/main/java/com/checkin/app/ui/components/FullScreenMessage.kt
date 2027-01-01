package com.checkin.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.ButtonSize
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * The app's one full-screen message: an icon, a title, a paragraph, and whatever the caller puts
 * below them. A null [icon] or [message] is not drawn and leaves no gap.
 *
 * The presence gate's stops, the welcome tour's pages and the naming step are this arrangement with
 * different words, drawn from here so that a change to the spacing, the insets or the behaviour at a
 * large font scale cannot land on one and miss the others. The scroll wrapper is such a behaviour: at
 * the largest accessibility font sizes this content is taller than a phone, and centred text with no
 * scroll puts the actions off screen.
 *
 * The content is centred in the viewport, unless [anchorTop]: then the top of the icon, or of the title
 * without one, sits at [ANCHOR_TOP_FRACTION] of the viewport's height, so a run of pages with paragraphs
 * of different lengths keeps its icon and title still from page to page.
 */
@Composable
fun FullScreenMessage(
    icon: (@Composable () -> Unit)?,
    title: String,
    message: String?,
    modifier: Modifier = Modifier,
    anchorTop: Boolean = false,
    titleModifier: Modifier = Modifier,
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val anchor = (maxHeight * ANCHOR_TOP_FRACTION - MESSAGE_PADDING).coerceAtLeast(0.dp)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(MESSAGE_PADDING),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (anchorTop) Arrangement.Top else Arrangement.Center,
        ) {
            if (anchorTop) Spacer(modifier = Modifier.height(anchor))
            if (icon != null) {
                icon()
                Spacer(modifier = Modifier.height(Spacing.Xl))
            }
            Text(
                text = title,
                style = LocalAppTypography.current.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = titleModifier.semantics { heading() },
            )
            if (message != null) {
                Spacer(modifier = Modifier.height(Spacing.L))
                Text(
                    text = message,
                    style = SparkTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    color = SparkTheme.colors.onBackgroundVariant,
                )
            }
            actions()
        }
    }
}

/** The mark above a [FullScreenMessage], sized and tinted once for every caller. */
@Composable
fun MessageIcon(icon: SparkIcon, tint: Color = SparkTheme.colors.main) {
    Icon(
        sparkIcon = icon,
        contentDescription = null,
        modifier = Modifier.size(HERO_ICON_SIZE),
        tint = tint,
    )
}

/** The drawable form of [MessageIcon], for a mark the app ships as a drawable of its own. */
@Composable
fun MessageIcon(painter: Painter) {
    Icon(
        painter = painter,
        contentDescription = null,
        modifier = Modifier.size(HERO_ICON_SIZE),
        tint = SparkTheme.colors.main,
    )
}

/**
 * The one button pinned below a full-screen surface — the tour's Next / Get started, the naming
 * step's Continue, sync's introduction and its email and code pages — so stepping from one surface
 * to the next leaves the action where the thumb is.
 */
@Composable
fun FullScreenAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    // Large is Spark's 56dp height with its own `callout` label, the label every button carries: a
    // comfortable full-width action, independent of the Check-In screen's 64dp button, which is
    // sized by that screen's fit budget.
    Button.Primary(
        onClick = onClick,
        text = text,
        modifier = modifier
            .padding(start = MESSAGE_PADDING, end = MESSAGE_PADDING, bottom = ACTION_BOTTOM_GAP)
            .fillMaxWidth(),
        size = ButtonSize.Large,
        enabled = enabled,
    )
}

/** Wide enough to keep a centred paragraph off the screen edges at any font scale. */
val MESSAGE_PADDING = Spacing.Xxl

/**
 * The space between the paragraph, or the title with none, and whatever a caller puts in `actions`.
 * The slot adds none of its own, so each caller spaces from this one value rather than choosing a gap
 * of its own.
 */
val MESSAGE_BODY_TO_ACTION_GAP = Spacing.Xl

/** Lifts the action clear of the gesture bar, above the inset `safeDrawingPadding` already applied. */
private val ACTION_BOTTOM_GAP = Spacing.L

/** Where an [FullScreenMessage] with `anchorTop` puts its icon's top, as a fraction of the viewport. */
private const val ANCHOR_TOP_FRACTION = 0.22f
