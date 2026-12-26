package com.checkin.app.ui.welcome

import android.app.Activity
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.PageDots
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.presence.OVERLAY_DIM_ALPHA
import com.checkin.app.ui.theme.CheckInAppTheme
import com.checkin.app.ui.theme.HoldLightStatusBarIcons
import com.checkin.app.ui.theme.SparkColorScope
import com.checkin.app.ui.theme.SparkDark
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The first-run tour: two pages, shown once, ahead of the naming step and the `POST_NOTIFICATIONS`
 * request rather than beside them. It names nothing itself: naming the first habit, with its
 * reminder time, is the step [onFinished] leads to.
 *
 * The first page is a clip ([VideoPage]) played once, edge to edge behind the bar and Skip, then the
 * typed page ([TypedLines]) slides in by itself: its lines type out, and the tour finishes when they
 * have played. A bar at the top holds a segment a page, each filling over exactly that page's
 * length. Neither page is swiped; it is tapped, as a status reel is ([TourTaps]): the reading-start
 * third steps back (the clip from its start, from either page), the rest steps forward (to the
 * typed page, then finishing the tour), each step a cut, and a press holds the page where it is
 * until it lifts. Skip is the one way out that is not a finish, and Back from the typed page plays
 * the clip again from its start.
 * The status bar is hidden over the clip, as a full-screen video hides it, and as on iOS. With
 * animations off or TalkBack on, the clip is left out and the tour is the
 * typed lines standing still, stacked, over Get started.
 *
 * [onSkipped] retires the tour for good as finishing does, but does not release the notification
 * request — see [FirstRun.asksNotificationsAfter].
 */
@Composable
fun WelcomeScreen(onFinished: () -> Unit, onSkipped: () -> Unit) {
    val scope = rememberCoroutineScope()
    val animated = animationsEnabled()
    val typing = animated && !touchExplorationEnabled()
    val pages = WelcomePages.tour(playing = typing)
    val pagerState = rememberPagerState(pageCount = { pages.size })

    // A finger resting on the playing tour, which holds whichever page it is on until it lifts.
    var held by remember { mutableStateOf(false) }

    // `settledPage`, never `currentPage`: the latter flips as soon as a scroll passes halfway, so the
    // button would relabel to "Get started" under a still-descending finger and the second tap of an
    // ordinary double-tap would finish the tour. It also keeps the label and the Skip button from
    // flickering through a swipe, and starts each playing page only once it has landed.
    val onLastPage = pagerState.settledPage == pages.lastIndex

    val typedIndex = pages.indexOfFirst { it is TypedLines }
    val typed = (pages.getOrNull(typedIndex) as? TypedLines)?.lines.orEmpty()
    val typedLines = typed.map { stringResource(it.textRes) }
    val typedElements = typed.map { it.element }
    val playback = rememberTypingPlayback(
        lines = typedLines,
        playing = typing && pagerState.settledPage == typedIndex,
        // Held under a slide too: Back's slide off the page leaves it settled until it lands, and the
        // page must not finish the tour beneath it.
        held = held || pagerState.isScrollInProgress,
        onDone = onFinished,
    )

    val videoIndex = pages.indexOfFirst { it is VideoPage }
    val video = (pages.getOrNull(videoIndex) as? VideoPage)?.let { page ->
        rememberVideoPlayback(
            videoRes = page.videoRes,
            playing = pagerState.settledPage == videoIndex,
            held = held,
            onEnded = { scope.launch { pagerState.goTo(typedIndex, animated) } },
        )
    }
    val overVideo = { if (video != null) pagerState.towards(videoIndex) else 0f }
    val chromeOverVideo by remember(video) { derivedStateOf(overVideo) }
    if (video != null && pagerState.currentPage == videoIndex) {
        HideStatusBar()
        HoldLightStatusBarIcons()
    }

    // When the tour plays, its own Next and dots give way to the bar: hidden, unreachable and
    // silent, while still holding their height so the typed page sits where it does when still.
    val chromeHidden = typing

    // Owned here rather than by the caller, unlike the app's other full-screen surfaces: theirs map
    // to dismiss, which the caller owns, and this maps to page position, which only this knows.
    // Disabled on the first page, so back there leaves the app rather than entering it, and on the
    // page after a clip that cannot play, which is then the first page that shows anything.
    val backOntoFailedClip = video?.failed == true && pagerState.currentPage - 1 == videoIndex
    BackHandler(enabled = pagerState.currentPage > 0 && !backOntoFailedClip) {
        if (pagerState.currentPage - 1 == videoIndex) video?.restart()
        scope.launch { pagerState.goTo(pagerState.currentPage - 1, animated) }
    }

    // Read on each tap rather than captured when the gesture starts, so it sees the page as it is. A
    // tap cuts to its page, as a status reel's does; only the clip's own end slides.
    val onTap by rememberUpdatedState { tap: TourTap ->
        val page = pagerState.settledPage
        // Nothing while a slide is under way or about to be, the clip having ended.
        val leavingClip = page == videoIndex && video?.ended == true
        if (!pagerState.isScrollInProgress && !playback.finished && !leavingClip) {
            when (tap) {
                TourTap.HOLD -> Unit
                TourTap.FORWARD -> when (page) {
                    videoIndex -> scope.launch { pagerState.scrollToPage(typedIndex) }
                    typedIndex -> {
                        playback.finishNow()
                        onFinished()
                    }
                }
                TourTap.BACK -> when {
                    video == null -> Unit
                    page == videoIndex -> video.restart()
                    page == typedIndex && !video.failed -> {
                        video.restart()
                        scope.launch { pagerState.scrollToPage(videoIndex) }
                    }
                }
            }
        }
    }

    // Where the bar and Skip end, in the root's pixels, for the scrim under them on the clip.
    var chromeBottom by remember { mutableIntStateOf(0) }

    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // Where the tour's surface sits in the root, so a press can be placed against the chrome's bottom.
    var surfaceTop by remember { mutableFloatStateOf(0f) }

    // The whole screen below the bar and Skip takes the playing tour's taps, the clip's margins and
    // the invisible Next row included, and the zones are thirds of the screen; the bar and Skip keep
    // their own.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { surfaceTop = it.positionInRoot().y }
            .tourTaps(
                enabled = typing,
                rtl = rtl,
                below = { chromeBottom - surfaceTop },
                onHeld = { held = it },
                onTap = { onTap(it) },
            ),
    ) {
        if (video != null) {
            // The clip leaves with its page: drawn full-bleed behind the tour rather than inside the
            // pager, whose pages sit within the safe area, and moved as far as the pager has moved.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val moved = pagerState.currentPage + pagerState.currentPageOffsetFraction - videoIndex
                        val direction = if (rtl) 1f else -1f
                        translationX = direction * moved * size.width
                    },
            ) {
                IntroVideo(playback = video, modifier = Modifier.fillMaxSize())
                ClipScrim(bottomPx = { chromeBottom })
            }
        }

        ConstrainedContent {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(tourInsets()),
            ) {
                Column(
                    modifier = Modifier.onGloballyPositioned {
                        chromeBottom = it.boundsInRoot().bottom.roundToInt()
                    },
                ) {
                    // Held whenever the tour plays, a segment a page; hidden when it stands still.
                    TourProgressBar(
                        segments = pages.size,
                        progress = { segment ->
                            val current = pagerState.currentPage
                            when {
                                segment < current -> 1f
                                segment > current -> 0f
                                segment == videoIndex -> video?.progress ?: 0f
                                else -> playback.progress
                            }
                        },
                        // Fading out with the last line, so the tour ends on bare paper rather than a cut.
                        visibility = { if (typing) 1f - playback.ending else 0f },
                        overVideo = overVideo,
                    )

                    // The row keeps a touch target's height where the button is gone: collapsing it
                    // would shift the whole tour up by a button's height. A minimum rather than a
                    // fixed height, so the label still fits at the largest font scales.
                    Box(
                        modifier = Modifier
                            .padding(horizontal = MESSAGE_PADDING)
                            .fillMaxWidth()
                            .heightIn(min = MIN_TOUCH_TARGET),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        // The still last page ends at Get started, a button away, so Skip there would
                        // only be a way to lose the notification ask; a playing page has no button, so
                        // Skip stays. Over the clip it takes the dark scheme's paper, crossing back to
                        // ink as the typed page slides in.
                        if (!onLastPage || typing) {
                            SparkColorScope(
                                transform = {
                                    copy(
                                        main = lerp(main, SparkDark.main, chromeOverVideo),
                                        onMain = lerp(onMain, SparkDark.onMain, chromeOverVideo),
                                    )
                                },
                            ) {
                                Button.Ghost(
                                    onClick = onSkipped,
                                    text = stringResource(R.string.welcome_skip),
                                    modifier = Modifier.graphicsLayer { alpha = 1f - playback.ending },
                                )
                            }
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f),
                        // A playing tour moves by itself and is never swiped; a still one is.
                        userScrollEnabled = !typing,
                        // The swipe is the still tour's main interaction, so "remove animations" has to
                        // reach it too. Branched rather than always passing a spec, so the animated case
                        // keeps the platform's own snap spring rather than a tween chosen here.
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
                            // The clip is drawn behind the pager, full-bleed; its page only holds the place.
                            is VideoPage -> Box(modifier = Modifier.fillMaxSize())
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
                            .graphicsLayer { alpha = if (chromeHidden) 0f else 1f }
                            .then(if (chromeHidden) Modifier.clearAndSetSemantics { } else Modifier),
                    ) {
                        // One page has no position to give.
                        if (pages.size > 1) PageDots(pageCount = pages.size, current = pagerState.currentPage)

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
    }
}

/**
 * The playing tour's taps on this surface ([TourTaps]), for a press landing [below] the given height
 * in it: [onHeld] true from the moment a finger lands until it lifts or the press is lost, and [onTap]
 * with what the press asked for once it lifts. Read on the initial pass and consumed on lift, so
 * nothing under it also takes the tap; a press above is left to what is there. Nothing when not
 * [enabled]: the still tour is swiped and buttoned, never tapped.
 */
private fun Modifier.tourTaps(
    enabled: Boolean,
    rtl: Boolean,
    below: () -> Float,
    onHeld: (Boolean) -> Unit,
    onTap: (TourTap) -> Unit,
): Modifier = if (!enabled) {
    this
} else {
    pointerInput(rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.y < below()) return@awaitEachGesture
            onHeld(true)
            val up = try {
                waitForUpOrCancellation(pass = PointerEventPass.Initial)
            } finally {
                onHeld(false)
            }
            if (up != null) {
                up.consume()
                onTap(TourTaps.at(down.position.x, size.width.toFloat(), rtl, up.uptimeMillis - down.uptimeMillis))
            }
        }
    }
}

/**
 * Hides the status bar while composed, as a full-screen video does, a swipe showing it for a moment;
 * gives it back after. Its icons, if swiped in, are held light over the clip by the caller.
 */
@Composable
private fun HideStatusBar() {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(view) {
        val controller = WindowCompat.getInsetsController((view.context as Activity).window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.statusBars())
        onDispose { controller.show(WindowInsetsCompat.Type.statusBars()) }
    }
}

/**
 * The safe-drawing insets with the status bar's height kept while [HideStatusBar] hides it, so the
 * tour's bar and Skip stay where they are as the clip gives way to the typed page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun tourInsets(): WindowInsets = WindowInsets.safeDrawing.union(WindowInsets.statusBarsIgnoringVisibility)

/**
 * The scrim at the top of the clip: night paper at `overlayDim` from the screen's top edge to
 * [bottomPx], under the status bar, the bar and Skip, so their paper reads over any frame, then
 * fading to nothing over `Spacing.Xxl`. Read at draw time.
 */
@Composable
private fun ClipScrim(bottomPx: () -> Int) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val solid = bottomPx().toFloat()
                if (solid <= 0f) return@drawBehind
                val end = solid + SCRIM_FADE.toPx()
                val dim = SparkDark.background.copy(alpha = OVERLAY_DIM_ALPHA)
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(0f to dim, solid / end to dim, 1f to dim.copy(alpha = 0f)),
                        startY = 0f,
                        endY = end,
                    ),
                    size = Size(size.width, end),
                )
            },
    )
}

/** How far the clip's scrim fades below Skip: `Spacing.Xxl`. */
private val SCRIM_FADE = Spacing.Xxl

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
    WelcomeIcon.WIDGET -> MessageIcon(SparkIcon.Vector(Icons.Outlined.Widgets))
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
