package com.checkin.app.ui.welcome

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.DOT_SIZE
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.HabitExampleIcon
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.components.cyclingHabitExample
import com.checkin.app.ui.theme.CheckInAppTheme
import kotlinx.coroutines.launch

/**
 * The first-run tour: four pages, shown once, ahead of the naming step and the `POST_NOTIFICATIONS`
 * request rather than beside them. It names nothing itself: the one path through is the pager and
 * its button, and naming the first habit, with its reminder time, is the step [onFinished] leads to.
 *
 * [onSkipped] retires the tour for good as finishing does, but does not release the notification
 * request — see [FirstRun.asksNotificationsAfter]. [onAddWidget] asks the launcher to place the
 * widget, null where it cannot, and the widget page says how to place one by hand instead.
 */
@Composable
fun WelcomeScreen(onFinished: () -> Unit, onSkipped: () -> Unit, onAddWidget: (() -> Unit)?) {
    val pages = WelcomePages.all
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val animated = animationsEnabled()

    // `settledPage`, never `currentPage`: the latter flips as soon as a scroll passes halfway, so on
    // page 2 the button would relabel to "Get started" under a still-descending finger and the
    // second tap of an ordinary double-tap would finish the tour — skipping the one page that
    // explains the dialog it releases. It also keeps the label and the Skip button from flickering
    // through a swipe.
    val onLastPage = pagerState.settledPage == pages.lastIndex

    // Owned here rather than by the caller, unlike the app's other full-screen surfaces: theirs map
    // to dismiss, which the caller owns, and this maps to page position, which only this knows.
    // Disabled on the first page, so back there leaves the app rather than entering it.
    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch { pagerState.goTo(pagerState.currentPage - 1, animated) }
    }

    ConstrainedContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            // The row keeps a touch target's height on the last page, where the button is gone: collapsing it
            // would shift the whole tour up by a button's height on the final swipe. A minimum
            // rather than a fixed height, so the label still fits at the largest font scales.
            Box(
                modifier = Modifier
                    .padding(horizontal = MESSAGE_PADDING)
                    .fillMaxWidth()
                    .heightIn(min = MIN_TOUCH_TARGET),
                contentAlignment = Alignment.CenterEnd,
            ) {
                if (!onLastPage) {
                    Button.Ghost(onClick = onSkipped, text = stringResource(R.string.welcome_skip))
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f),
                // The swipe is the tour's main interaction, so "remove animations" has to reach it
                // too — gating only the Next button would leave a tap jumping and a drag sliding.
                // Branched rather than always passing a spec, so the animated case keeps the
                // platform's own snap spring rather than a tween chosen here.
                flingBehavior = if (animated) {
                    PagerDefaults.flingBehavior(state = pagerState)
                } else {
                    PagerDefaults.flingBehavior(
                        state = pagerState,
                        snapAnimationSpec = tween(durationMillis = 0),
                    )
                },
            ) { page ->
                // No horizontal padding above this: each page brings MESSAGE_PADDING of its own, so
                // the shared message layout owns its insets exactly as it does behind the gate.
                WelcomePageContent(pages[page], onAddWidget, inTour = true)
            }

            PageDots(pageCount = pages.size, current = pagerState.currentPage)

            Spacer(modifier = Modifier.height(Spacing.Xl))

            FullScreenAction(
                text = stringResource(if (onLastPage) R.string.welcome_start else R.string.welcome_next),
                onClick = {
                    if (onLastPage) {
                        onFinished()
                    } else {
                        scope.launch { pagerState.goTo(pagerState.settledPage + 1, animated) }
                    }
                },
            )
        }
    }
}

/**
 * The widget page on its own, once, for an install that ended the tour without seeing it — see
 * [FirstRun.widgetPageOwed]. Its own action row stands where the tour's Next button does. [onDone]
 * ends it whichever way it is left, an added widget included.
 */
@Composable
fun WidgetPageScreen(onAddWidget: (() -> Unit)?, onDone: () -> Unit) {
    val canAdd = onAddWidget != null
    val actionText = stringResource(if (canAdd) R.string.welcome_widget_add else R.string.widget_page_done)
    ConstrainedContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                WelcomePageContent(WelcomePages.widget, onAddWidget, inTour = false)
            }
            if (canAdd) {
                Button.Ghost(
                    onClick = onDone,
                    text = stringResource(R.string.presence_gate_cancel),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Spacer(modifier = Modifier.height(Spacing.Xl))
            }
            FullScreenAction(
                text = actionText,
                onClick = {
                    onAddWidget?.invoke()
                    onDone()
                },
            )
        }
    }
}

/**
 * Drawn through the shared full-screen message, so the tour and the gate cannot drift apart. In the
 * tour ([inTour]) every page anchors its icon at the same height, so the icon and title stay still as
 * the pages swipe past, whatever each paragraph's length; the widget page shown alone is centred. A
 * page that [adds the widget][WelcomePage.addsWidget] carries the request as a button in the tour,
 * whose own button is Next, and where the launcher cannot take the request, says how to place one by
 * hand.
 */
@Composable
private fun WelcomePageContent(page: WelcomePage, onAddWidget: (() -> Unit)?, inTour: Boolean) {
    FullScreenMessage(
        icon = { PageIcon(page.icon) },
        title = stringResource(page.titleRes),
        message = stringResource(page.bodyRes),
        anchorTop = inTour,
    ) {
        if (page.addsWidget) {
            Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
            when {
                onAddWidget == null -> Text(
                    text = stringResource(R.string.welcome_widget_manual),
                    style = SparkTheme.typography.body2,
                    color = SparkTheme.colors.onBackgroundVariant,
                    textAlign = TextAlign.Center,
                )
                inTour -> Button.Tertiary(onClick = onAddWidget, text = stringResource(R.string.welcome_widget_add))
            }
        }
    }
}

/** An expression, so adding a [WelcomeIcon] fails to compile rather than falling through to a bell. */
@Composable
private fun PageIcon(icon: WelcomeIcon) = when (icon) {
    WelcomeIcon.CHECK_IN_MARK -> MessageIcon(painterResource(R.drawable.ic_stat_check_in))
    // The camera disclosure's own icon, so the screen met at the first check-in reads as a
    // continuation of this one.
    WelcomeIcon.FACE -> MessageIcon(SparkIcon.Vector(Icons.Outlined.Face))
    WelcomeIcon.WIDGET -> MessageIcon(SparkIcon.Vector(Icons.Outlined.Widgets))
    // The habits being cycled through, the same carousel the naming step that follows opens on.
    WelcomeIcon.HABITS -> HabitExampleIcon(cyclingHabitExample())
}

/**
 * The row speaks the position and its dots say nothing, because `HorizontalPager` publishes a scroll
 * range and no page count — TalkBack never announces "page 2 of 3" on its own, and three unlabelled
 * nodes are worse than one that states where the reader is.
 */
@Composable
private fun PageDots(pageCount: Int, current: Int) {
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

/** Jumps rather than slides when the user has turned animations off. */
private suspend fun PagerState.goTo(page: Int, animated: Boolean) {
    if (animated) animateScrollToPage(page) else scrollToPage(page)
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun WelcomeScreenPreview() {
    CheckInAppTheme {
        WelcomeScreen(
            onFinished = {},
            onSkipped = {},
            onAddWidget = {},
        )
    }
}
