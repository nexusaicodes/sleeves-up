package com.checkin.app.ui.welcome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.LayoutDirection
import com.adevinta.spark.SparkTheme
import com.checkin.app.ui.components.DIVIDER_ALPHA
import com.checkin.app.ui.components.EMPHASIS
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.SparkDark

/** The bar's thickness: the `emphasis` stroke. */
private val TOUR_BAR_HEIGHT = EMPHASIS

/** The gap between two segments: `Spacing.Xs`. */
private val SEGMENT_GAP = Spacing.Xs

/**
 * The bar at the top of the playing tour, one segment a page, each filling over exactly that page's
 * length: ink over `outline` at the `divider` strength on paper, and the dark scheme's paper over its
 * `outline` above the clip, crossing between them as far as [overVideo] says (0 on paper, 1 over the
 * clip). [progress] gives a segment's fill, 0 to 1; [visibility] fades the whole bar. Every read
 * happens at draw time, so playback and a swipe redraw it without recomposing.
 */
@Composable
internal fun TourProgressBar(
    segments: Int,
    progress: (segment: Int) -> Float,
    visibility: () -> Float,
    overVideo: () -> Float,
    modifier: Modifier = Modifier,
) {
    val paperTrack = SparkTheme.colors.outline
    val paperFill = SparkTheme.colors.main
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(TOUR_BAR_HEIGHT)
            .drawBehind {
                val shown = visibility()
                if (shown <= 0f || segments <= 0) return@drawBehind
                val dark = overVideo()
                val track = lerp(paperTrack, SparkDark.outline, dark)
                val fill = lerp(paperFill, SparkDark.main, dark)
                val gap = SEGMENT_GAP.toPx()
                val width = (size.width - gap * (segments - 1)) / segments
                val rtl = layoutDirection == LayoutDirection.Rtl
                for (segment in 0 until segments) {
                    // Under right-to-left the segments run, and each fills, from the right, as the page reads.
                    val start = segment * (width + gap)
                    val left = if (rtl) size.width - start - width else start
                    drawRect(
                        color = track,
                        alpha = DIVIDER_ALPHA * shown,
                        topLeft = Offset(left, 0f),
                        size = Size(width, size.height),
                    )
                    val filled = width * progress(segment).coerceIn(0f, 1f)
                    drawRect(
                        color = fill,
                        alpha = shown,
                        topLeft = Offset(if (rtl) left + width - filled else left, 0f),
                        size = Size(filled, size.height),
                    )
                }
            },
    )
}
