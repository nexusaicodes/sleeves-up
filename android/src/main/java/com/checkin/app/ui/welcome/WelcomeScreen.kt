package com.checkin.app.ui.welcome

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.DOT_SIZE
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.theme.CheckInAppTheme
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The first-run tour: two pages, shown once, ahead of the naming step and the `POST_NOTIFICATIONS`
 * request rather than beside them. It names nothing itself: naming the first habit, with its
 * reminder time, is the step [onFinished] leads to.
 *
 * The first page is a message with Next. The second is typed ([TypedLines]): its lines type out
 * under a bar at the top that fills over exactly the page's length, and the tour finishes by itself
 * when they have played, with Skip the one control. With animations off or TalkBack on, the lines
 * stand still, stacked, over Get started, and the tour waits.
 *
 * [onSkipped] retires the tour for good as finishing does, but does not release the notification
 * request — see [FirstRun.asksNotificationsAfter].
 */
@Composable
fun WelcomeScreen(onFinished: () -> Unit, onSkipped: () -> Unit) {
    val pages = WelcomePages.all
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val animated = animationsEnabled()
    val typing = animated && !touchExplorationEnabled()

    // `settledPage`, never `currentPage`: the latter flips as soon as a scroll passes halfway, so the
    // button would relabel to "Get started" under a still-descending finger and the second tap of an
    // ordinary double-tap would finish the tour. It also keeps the label and the Skip button from
    // flickering through a swipe, and starts the typed page only once it has landed.
    val onLastPage = pagerState.settledPage == pages.lastIndex

    val typedIndex = pages.indexOfFirst { it is TypedLines }
    val typed = (pages.getOrNull(typedIndex) as? TypedLines)?.lines.orEmpty()
    val typedLines = typed.map { stringResource(it.textRes) }
    val typedElements = typed.map { it.element }
    val playback = rememberTypingPlayback(
        lines = typedLines,
        playing = typing && pagerState.settledPage == typedIndex,
        onDone = onFinished,
    )
    // On the typed page, when it plays, the tour's own Next and dots give way to the bar: hidden,
    // unreachable and silent, while still holding their height so the pager never resizes mid-swipe.
    val chromeHidden = typing && pagerState.settledPage == typedIndex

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
            // Held on every page, so nothing shifts as it fades in with the swipe to the typed page.
            TypedProgressBar(
                progress = { playback.progress },
                // Fading out with the last line too, so the tour ends on bare paper rather than a cut.
                visibility = { if (typing) pagerState.towards(typedIndex) * (1f - playback.ending) else 0f },
            )

            // The row keeps a touch target's height where the button is gone: collapsing it would
            // shift the whole tour up by a button's height on the final swipe. A minimum rather than
            // a fixed height, so the label still fits at the largest font scales.
            Box(
                modifier = Modifier
                    .padding(horizontal = MESSAGE_PADDING)
                    .fillMaxWidth()
                    .heightIn(min = MIN_TOUCH_TARGET),
                contentAlignment = Alignment.CenterEnd,
            ) {
                // The still last page ends at Get started, a button away, so Skip there would only
                // be a way to lose the notification ask; a playing page has no button, so Skip stays.
                if (!onLastPage || typing) {
                    Button.Ghost(
                        onClick = onSkipped,
                        text = stringResource(R.string.welcome_skip),
                        modifier = Modifier.graphicsLayer { alpha = 1f - playback.ending },
                    )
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
                when (val content = pages[page]) {
                    is WelcomePage -> WelcomePageContent(content, inTour = true)
                    is TypedLines -> if (typing) {
                        TypedLinesContent(typedLines, typedElements, playback)
                    } else {
                        StillLinesContent(typedLines, typedElements)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .graphicsLayer { alpha = if (typing) 1f - pagerState.towards(typedIndex) else 1f }
                    .then(if (chromeHidden) Modifier.clearAndSetSemantics { } else Modifier),
            ) {
                PageDots(pageCount = pages.size, current = pagerState.currentPage)

                Spacer(modifier = Modifier.height(Spacing.Xl))

                FullScreenAction(
                    text = stringResource(if (onLastPage) R.string.welcome_start else R.string.welcome_next),
                    onClick = {
                        when {
                            chromeHidden -> Unit
                            onLastPage -> onFinished()
                            else -> scope.launch { pagerState.goTo(pagerState.settledPage + 1, animated) }
                        }
                    },
                )
            }
        }
    }
}

/**
 * The widget page, once, after the first check-out — see [FirstRun.widgetPageOwed]. Its two buttons
 * sit 24 below the body at the in-content size, nothing pinned below: [onAddWidget] asks the launcher to
 * place the widget, with Not now beneath it; where the launcher cannot ([onAddWidget] null), the page
 * says how to place one by hand, over Done. [onDone] ends it whichever way it is left, an added widget
 * included.
 */
@Composable
fun WidgetPageScreen(onAddWidget: (() -> Unit)?, onDone: () -> Unit) {
    ConstrainedContent {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            WelcomePageContent(WelcomePages.widget, inTour = false) {
                Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
                if (onAddWidget != null) {
                    // The page's one Primary, at the in-content size: its main action, with nothing pinned below.
                    Button.Primary(
                        onClick = {
                            onAddWidget()
                            onDone()
                        },
                        text = stringResource(R.string.welcome_widget_add),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.welcome_widget_manual),
                        style = SparkTheme.typography.body2,
                        color = SparkTheme.colors.onBackgroundVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(modifier = Modifier.height(Spacing.S))
                val leave = if (onAddWidget != null) R.string.presence_gate_cancel else R.string.widget_page_done
                Button.Ghost(onClick = onDone, text = stringResource(leave))
            }
        }
    }
}

/**
 * Drawn through the shared full-screen message, so the tour and the gate cannot drift apart. In the
 * tour ([inTour]) every page anchors its icon at the same height, so the icon and title stay still as
 * the pages swipe past, whatever each paragraph's length; the widget page shown alone is centred.
 * [extra] goes below the body: the widget page's how-to where the launcher cannot place one.
 */
@Composable
private fun WelcomePageContent(page: WelcomePage, inTour: Boolean, extra: @Composable ColumnScope.() -> Unit = {}) {
    FullScreenMessage(
        icon = { PageIcon(page.icon) },
        title = stringResource(page.titleRes),
        message = stringResource(page.bodyRes),
        anchorTop = inTour,
        actions = extra,
    )
}

/** An expression, so adding a [WelcomeIcon] fails to compile rather than falling through to a bell. */
@Composable
private fun PageIcon(icon: WelcomeIcon) = when (icon) {
    WelcomeIcon.CHECK_IN_MARK -> MessageIcon(painterResource(R.drawable.ic_stat_check_in))
    WelcomeIcon.WIDGET -> MessageIcon(SparkIcon.Vector(Icons.Outlined.Widgets))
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

/**
 * How far the pager stands towards [page], 0 to 1: 1 settled on it, falling to 0 a page away. Read
 * from a draw or layer lambda, so a swipe redraws without recomposing.
 */
private fun PagerState.towards(page: Int): Float =
    (1f - abs(currentPage + currentPageOffsetFraction - page)).coerceIn(0f, 1f)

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
        )
    }
}
