package com.checkin.app.ui.welcome

import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.checkin.app.ui.components.animationsEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Where the welcome tour stands and every way it moves: by itself as its clip and its lines end, by
 * a tap while it plays, by a button while it stands still, and by Back. Its place is saved across a
 * rotation by what it is built from: [pager], [playback] and [video]. [WelcomeScreen] draws it.
 */
@Stable
internal class WelcomeTour(
    val pages: TourPages,
    val motion: TourMotion,
    val pager: PagerState,
    val playback: TypingPlayback,
    /** The clip; null in a still tour, which has none. */
    val video: VideoPlayback?,
    heldState: MutableState<Boolean>,
    private val scope: CoroutineScope,
) {
    /** Whether the tour plays itself; otherwise it stands still and is swiped and buttoned. */
    val playing: Boolean get() = motion == TourMotion.PLAYING

    /** A finger resting on the playing tour, which holds whichever page it is on until it lifts. */
    var held by heldState

    /**
     * `settledPage`, never `currentPage`: the latter flips as soon as a scroll passes halfway, so the
     * button would relabel to "Get started" under a still-descending finger and the second tap of an
     * ordinary double-tap would finish the tour. It also keeps the label and the Skip button from
     * flickering through a swipe.
     */
    val onLastPage: Boolean get() = pager.settledPage == pages.list.lastIndex

    val clipOnScreen: Boolean get() = video != null && pager.currentPage == pages.videoIndex

    /** How many pages the pager stands past the clip's, part-pages included. Read from a layer lambda. */
    val pagesPastClip: Float get() = pager.currentPage + pager.currentPageOffsetFraction - pages.videoIndex

    /**
     * How far the clip is under the chrome, 0 to 1: 1 settled on it, falling to 0 a page away. Read
     * from a draw or layer lambda, so a swipe redraws without recomposing.
     */
    fun overClip(): Float = if (video != null) (1f - abs(pagesPastClip)).coerceIn(0f, 1f) else 0f

    /** How full [page]'s segment of the bar is. */
    fun progressOf(page: Int): Float {
        val current = pager.currentPage
        return when {
            page < current -> 1f
            page > current -> 0f
            page == pages.videoIndex -> video?.progress ?: 0f
            else -> playback.progress
        }
    }

    /**
     * False on the first page, so back there leaves the app rather than entering it, and on the page
     * after a clip that cannot play, which is then the first page that shows anything.
     */
    val canGoBack: Boolean
        get() = pager.currentPage > 0 && !(video?.failed == true && pager.currentPage - 1 == pages.videoIndex)

    fun goBack() {
        if (pager.currentPage - 1 == pages.videoIndex) video?.restart()
        scope.launch { pager.goTo(pager.currentPage - 1, motion) }
    }

    fun goForward() {
        scope.launch { pager.goTo(pager.settledPage + 1, motion) }
    }

    /** A tap cuts to its page, as a status reel's does; only the clip's own end slides. Past the typed page is [onFinished]. */
    fun tapped(tap: TourTap, onFinished: () -> Unit) {
        val page = pager.settledPage
        // Nothing while a slide is under way or about to be, the clip having ended.
        val leavingClip = page == pages.videoIndex && video?.ended == true
        if (pager.isScrollInProgress || playback.finished || leavingClip) return
        when (tap) {
            TourTap.HOLD -> Unit
            TourTap.FORWARD -> when (page) {
                pages.videoIndex -> scope.launch { pager.scrollToPage(pages.typedIndex) }
                pages.typedIndex -> {
                    playback.finishNow()
                    onFinished()
                }
            }
            TourTap.BACK -> when {
                video == null -> Unit
                page == pages.videoIndex -> video.restart()
                page == pages.typedIndex && !video.failed -> {
                    video.restart()
                    scope.launch { pager.scrollToPage(pages.videoIndex) }
                }
            }
        }
    }
}

/** How the tour moves, by the animation setting and whether a screen reader is on. */
internal enum class TourMotion {
    /** It plays itself. */
    PLAYING,

    /** It stands still for a screen reader, its pages sliding when asked for. */
    SLIDING,

    /** It stands still and its pages cut, animations being off. */
    CUTTING,
}

/** The tour's pages as shown, with the typed page's lines in the reader's language ([typedLines]). */
internal data class TourPages(val list: List<TourPage>, val typedLines: List<String>) {
    val typedIndex: Int get() = list.indexOfFirst { it is TypedLines }
    val videoIndex: Int get() = list.indexOfFirst { it is VideoPage }

    /** The element above each of [typedLines]. */
    val typedElements: List<TypedLineElement> get() = typedOn(list).map { it.element }
}

private fun typedOn(pages: List<TourPage>): List<TypedLine> =
    pages.filterIsInstance<TypedLines>().firstOrNull()?.lines.orEmpty()

/** Jumps rather than slides when the user has turned animations off. */
private suspend fun PagerState.goTo(page: Int, motion: TourMotion) {
    if (motion == TourMotion.CUTTING) scrollToPage(page) else animateScrollToPage(page)
}

/**
 * The tour, playing where animations are on and no screen reader is. [onFinished] runs once the typed
 * page has played through.
 */
@Composable
internal fun rememberWelcomeTour(onFinished: () -> Unit): WelcomeTour {
    val scope = rememberCoroutineScope()
    val motion = when {
        !animationsEnabled() -> TourMotion.CUTTING
        touchExplorationEnabled() -> TourMotion.SLIDING
        else -> TourMotion.PLAYING
    }
    val playing = motion == TourMotion.PLAYING
    val list = WelcomePages.tour(playing = playing)
    val pages = TourPages(list, typedLines = typedOn(list).map { stringResource(it.textRes) })
    val pager = rememberPagerState(pageCount = { list.size })
    val held = remember { mutableStateOf(false) }

    // Each page plays only once the pager has settled on it.
    val playback = rememberTypingPlayback(
        lines = pages.typedLines,
        playing = playing && pager.settledPage == pages.typedIndex,
        // Held under a slide too: Back's slide off the page leaves it settled until it lands, and the
        // page must not finish the tour beneath it.
        held = held.value || pager.isScrollInProgress,
        onDone = onFinished,
    )
    val video = list.filterIsInstance<VideoPage>().firstOrNull()?.let { page ->
        rememberVideoPlayback(
            videoRes = page.videoRes,
            playing = pager.settledPage == pages.videoIndex,
            held = held.value,
            onEnded = { scope.launch { pager.goTo(pages.typedIndex, motion) } },
        )
    }
    return remember(pages, motion, pager, playback, video) {
        WelcomeTour(pages, motion, pager, playback, video, held, scope)
    }
}
