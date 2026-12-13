package com.checkin.app.ui.welcome

import android.content.Context
import android.icu.text.BreakIterator
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.checkin.app.ui.components.DIVIDER_ALPHA
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.LocalAppTypography
import java.util.Locale

/** The bar's thickness: the `emphasis` stroke. */
private val TYPED_BAR_HEIGHT = 2.dp

/** The gap between a line's element and the line: `Spacing.Xl`. */
private val ELEMENT_GAP = Spacing.Xl

/** How far a line rises as it leaves: `Spacing.Xxl`. */
private val TYPED_RISE_DISTANCE = Spacing.Xxl

/**
 * The typed page's clock: [elapsedMs] since the page started playing, read through [timeline].
 * Every per-frame read happens in a draw or layer lambda, so a frame redraws the bar and the line
 * without recomposing the tour around them.
 */
@Stable
internal class TypingPlayback(lines: List<String>, locale: Locale) {

    /** Each line's grapheme boundaries as string offsets, so `letters` maps to an end offset. */
    private val boundaries: List<IntArray> = lines.map { graphemeBoundaries(it, locale) }

    val timeline = TypingTimeline(boundaries.map { it.size - 1 })

    var elapsedMs by mutableLongStateOf(0L)

    val frame: TypingTimeline.Frame get() = timeline.frameAt(elapsedMs)

    val progress: Float get() = timeline.progressAt(elapsedMs)

    /** How far the last line has risen out, 0 to 1 and 0 before it: the tour's chrome leaves with it. */
    val ending: Float get() = frame.let { if (it.line == timeline.lastLine) it.rise else 0f }

    /** The string offset after [letters] graphemes of [line]. */
    fun endOffset(line: Int, letters: Int): Int = boundaries[line][letters]
}

/**
 * Plays the typed page while [playing] — the page settled, animated, no screen reader — and calls
 * [onDone] once it has played through. Leaving the page resets it, so returning replays from the start.
 */
@Composable
internal fun rememberTypingPlayback(lines: List<String>, playing: Boolean, onDone: () -> Unit): TypingPlayback {
    val locale = LocalConfiguration.current.locales[0]
    val playback = remember(lines, locale) { TypingPlayback(lines, locale) }
    val latestOnDone by rememberUpdatedState(onDone)

    LaunchedEffect(playback, playing) {
        playback.elapsedMs = 0L
        if (!playing) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (!playback.timeline.isDone(playback.elapsedMs)) {
            withFrameMillis { playback.elapsedMs = it - start }
        }
        latestOnDone()
    }
    return playback
}

/**
 * One line at a time, start-aligned and centred down the page, under the element that goes with it.
 * The line is laid out whole and its letters revealed by clipping to the typed range
 * ([TextLayoutResult.getPathForRange]), so the text never reflows as it grows, Arabic stays joined
 * while it types right to left, and the paragraph's height is fixed before a letter shows. The element
 * plays on the line's own clock and rises out with it.
 */
@Composable
internal fun TypedLinesContent(lines: List<String>, elements: List<TypedLineElement>, playback: TypingPlayback) {
    val line by remember(playback) { derivedStateOf { playback.frame.line } }
    val riseDistance = with(LocalDensity.current) { TYPED_RISE_DISTANCE.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MESSAGE_PADDING),
        contentAlignment = Alignment.CenterStart,
    ) {
        key(line) {
            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
            val time = remember(playback, line) {
                GlimpseTime(typingMs = playback.timeline.typingMs(line)) {
                    playback.timeline.lineElapsedAt(playback.elapsedMs)
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val risen = FastOutSlowInEasing.transform(playback.frame.rise)
                        translationY = -riseDistance * risen
                        alpha = 1f - risen
                    },
                verticalArrangement = Arrangement.spacedBy(ELEMENT_GAP),
            ) {
                TypedLineGlimpse(elements[line], time)
                BasicText(
                    text = lines[line],
                    style = LocalAppTypography.current.displaySmall.copy(
                        color = SparkTheme.colors.onBackground,
                        textAlign = TextAlign.Start,
                    ),
                    onTextLayout = { layout = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawWithContent {
                            val laidOut = layout ?: return@drawWithContent
                            val frame = playback.frame
                            if (frame.line != line) return@drawWithContent
                            val end = playback.endOffset(line, frame.letters)
                            clipPath(laidOut.getPathForRange(0, end)) { this@drawWithContent.drawContent() }
                        },
                )
            }
        }
    }
}

/**
 * The typed page standing still, for animations off or a screen reader: every line at once, stacked
 * and readable in one pass, each under its element's settled frame, scrolling where a large font
 * scale overflows the page.
 */
@Composable
internal fun StillLinesContent(lines: List<String>, elements: List<TypedLineElement>) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MESSAGE_PADDING),
        verticalArrangement = Arrangement.spacedBy(Spacing.Xl, Alignment.CenterVertically),
    ) {
        lines.forEachIndexed { index, text ->
            Column(verticalArrangement = Arrangement.spacedBy(ELEMENT_GAP)) {
                TypedLineGlimpse(elements[index], GlimpseTime.Settled)
                BasicText(
                    text = text,
                    style = LocalAppTypography.current.displaySmall.copy(
                        color = SparkTheme.colors.onBackground,
                        textAlign = TextAlign.Start,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * A line element's clock: [elapsedMs] since its line began, read only at draw time, and how
 * long the line takes to type. [Settled] is a clock long past every element's motion, which draws each
 * at its final frame.
 */
@Immutable
internal class GlimpseTime(val typingMs: Long, val elapsedMs: () -> Long) {

    /** How far a step starting at [startMs] and lasting [durationMs] has run, 0 to 1, linear. */
    fun progress(startMs: Long, durationMs: Long): Float =
        ((elapsedMs() - startMs).toFloat() / durationMs).coerceIn(0f, 1f)

    companion object {
        val Settled = GlimpseTime(typingMs = 0L) { Long.MAX_VALUE / 2 }
    }
}

/** The element drawn above a typed line; decoration only, so screen readers pass over it. */
@Composable
private fun TypedLineGlimpse(element: TypedLineElement, time: GlimpseTime) {
    Box(modifier = Modifier.clearAndSetSemantics { }) {
        when (element) {
            TypedLineElement.WEEK -> WeekGlimpse(time)
            TypedLineElement.REMINDER -> ReminderGlimpse(time)
            TypedLineElement.PRESENCE -> PresenceGlimpse(time)
        }
    }
}

/**
 * The bar at the top of the tour: ink filling over `outline` at the `divider` strength, as long as
 * the typed page plays. [visibility] fades it in as the pager reaches the typed page and out as it
 * leaves; both reads happen at draw time.
 */
@Composable
internal fun TypedProgressBar(progress: () -> Float, visibility: () -> Float, modifier: Modifier = Modifier) {
    val track = SparkTheme.colors.outline
    val fill = SparkTheme.colors.main
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(TYPED_BAR_HEIGHT)
            .drawBehind {
                val shown = visibility()
                if (shown <= 0f) return@drawBehind
                drawRect(color = track, alpha = DIVIDER_ALPHA * shown)
                val filled = size.width * progress()
                // Under right-to-left the bar fills from the right, as the page reads.
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width - filled else 0f
                drawRect(
                    color = fill,
                    alpha = shown,
                    topLeft = Offset(left, 0f),
                    size = Size(filled, size.height),
                )
            },
    )
}

/**
 * Whether a touch-exploring screen reader (TalkBack) is on, followed live. Typing a letter at a time
 * and moving on by itself would cut a listener off mid-line, so the typed page stands still for one.
 */
@Composable
internal fun touchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }
    var enabled by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        manager.addTouchExplorationStateChangeListener(listener)
        enabled = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}

/** Offsets of every grapheme boundary in [text], starting at 0 and ending at its length. */
private fun graphemeBoundaries(text: String, locale: Locale): IntArray {
    val iterator = BreakIterator.getCharacterInstance(locale)
    iterator.setText(text)
    val offsets = mutableListOf(iterator.first())
    var next = iterator.next()
    while (next != BreakIterator.DONE) {
        offsets += next
        next = iterator.next()
    }
    return offsets.toIntArray()
}
