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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.adevinta.spark.SparkTheme
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.LocalAppTypography
import java.util.Locale

/** The gap between a line's element and the line: `Spacing.Xl`. */
private val ELEMENT_GAP = Spacing.Xl

/** How far a line rises as it leaves: `Spacing.Xxl`. */
private val TYPED_RISE_DISTANCE = Spacing.Xxl

/**
 * The typed page's clock: [elapsedMs] the page has played, read through [timeline]. Per-frame reads
 * happen in draw or layer lambdas, or behind a `derivedStateOf` that changes once a letter, so a frame
 * redraws the bar and the line without recomposing the tour around them.
 */
@Stable
internal class TypingPlayback(lines: List<String>, locale: Locale) {

    /** Each line's grapheme boundaries as string offsets, so `letters` maps to an end offset. */
    private val boundaries: List<IntArray> = lines.map { graphemeBoundaries(it, locale) }

    /** The element above the lines, whose leads the page's timeline carries. */
    val stage = GlimpseStage(boundaries.map { it.size - 1 })

    val timeline = stage.timeline

    var elapsedMs by mutableLongStateOf(0L)

    /** Whether this play of the page has been reported done, so a later resume never reports it again. */
    var finished = false

    /** Marks this play done without reporting it, for a tour that leaves the page by a tap. */
    fun finishNow() {
        finished = true
    }

    val frame: TypingTimeline.Frame get() = timeline.frameAt(elapsedMs)

    val progress: Float get() = timeline.progressAt(elapsedMs)

    /** How far the last line has risen out, 0 to 1 and 0 before it: the tour's chrome leaves with it. */
    val ending: Float get() = frame.let { if (it.line == timeline.lastLine) it.rise else 0f }

    /** The string offset after [letters] graphemes of [line]. */
    fun endOffset(line: Int, letters: Int): Int = boundaries[line][letters]
}

/**
 * Plays the typed page while [playing] — the page settled, animated, no screen reader — and the app is
 * resumed, and calls [onDone] once it has played through, unless [TypingPlayback.finishNow] got there
 * first. While the app is away, or the page is [held] under a finger, it holds where it is and continues
 * from there, so that time never counts towards the page; leaving the page resets it, so returning
 * replays from the start.
 */
@Composable
internal fun rememberTypingPlayback(
    lines: List<String>,
    playing: Boolean,
    held: Boolean,
    onDone: () -> Unit,
): TypingPlayback {
    val locale = LocalConfiguration.current.locales[0]
    // Its place is kept through a recreated activity, a rotation, so the page is not played again;
    // kept only for the same lines in the same language, since a language change recreates it too and
    // a place in other lines' timeline means nothing.
    val pageKey = "${locale.toLanguageTag()}\u0000${lines.joinToString("\u0000")}".hashCode()
    val playback = rememberSaveable(
        lines,
        locale,
        saver = Saver<TypingPlayback, List<Long>>(
            save = { listOf(it.elapsedMs, pageKey.toLong()) },
            restore = { (elapsed, of) ->
                TypingPlayback(lines, locale).apply { if (of == pageKey.toLong()) elapsedMs = elapsed }
            },
        ),
    ) { TypingPlayback(lines, locale) }
    val latestOnDone by rememberUpdatedState(onDone)
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)

    LaunchedEffect(playback, playing, resumed, held) {
        if (!playing) {
            playback.elapsedMs = 0L
            playback.finished = false
            return@LaunchedEffect
        }
        if (!resumed || held || playback.finished) return@LaunchedEffect
        val base = playback.elapsedMs
        val start = withFrameMillis { it }
        while (!playback.timeline.isDone(playback.elapsedMs)) {
            withFrameMillis { playback.elapsedMs = base + (it - start) }
            if (playback.finished) return@LaunchedEffect
        }
        playback.finishNow()
        latestOnDone()
    }
    return playback
}

/**
 * The typed page's frame: the stage above, its one element playing through the page
 * ([GlimpseStage]), and below it one line at a time, start-aligned, the two centred down the page.
 * The stage always holds all three glimpses, the ones not playing drawn clear, so it stands as tall
 * as the tallest at any font scale, each standing on its floor so every line sits the same gap below
 * its glimpse; the line's slot holds all three lines, the untyped ones clear, so
 * it stands as tall as the longest. Neither moves between lines, so the line types on one spot. Its
 * breaks are balanced ([LineBreak.Heading]), so a two-line phrase splits near even rather than
 * filling the first line and leaving a word or two to the second.
 *
 * Each line is laid out whole with its untyped letters drawn transparent ([TypedText]), so the text
 * never reflows as it grows, Arabic stays joined while it types right to left, every glyph draws in
 * full however far it reaches past its line box, and the paragraph's height is fixed before a letter
 * shows. The line rises out alone; the stage moves on its own, and leaves only with the last line.
 */
@Composable
internal fun TypedLinesContent(lines: List<String>, elements: List<TypedLineElement>, playback: TypingPlayback) {
    val riseDistance = with(LocalDensity.current) { TYPED_RISE_DISTANCE.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MESSAGE_PADDING),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ELEMENT_GAP)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics { }
                    .graphicsLayer {
                        val ending = FastOutSlowInEasing.transform(playback.ending)
                        translationY = -riseDistance * ending
                        alpha = 1f - ending
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                val stage = playback.stage
                elements.forEach { element ->
                    when (element) {
                        TypedLineElement.WEEK -> WeekGlimpse { stage.week(playback.elapsedMs) }
                        TypedLineElement.REMINDER -> ReminderGlimpse { stage.card(playback.elapsedMs) }
                        TypedLineElement.PRESENCE -> PresenceGlimpse({ stage.presence(playback.elapsedMs) })
                    }
                }
            }
            Box {
                lines.forEachIndexed { index, text ->
                    TypedText(
                        text = text,
                        typedEnd = {
                            val frame = playback.frame
                            if (frame.line == index) playback.endOffset(index, frame.letters) else 0
                        },
                        modifier = Modifier.graphicsLayer {
                            val frame = playback.frame
                            val risen = if (frame.line == index) FastOutSlowInEasing.transform(frame.rise) else 0f
                            translationY = -riseDistance * risen
                            alpha = 1f - risen
                        },
                    )
                }
            }
        }
    }
}

/**
 * [text] laid out whole, its first [typedEnd] chars in ink and the rest transparent. A colour span
 * affects no metrics, so the layout and the joining of Arabic letters never change as the line types;
 * only this text recomposes, once a letter, rather than once a frame.
 */
@Composable
private fun TypedText(text: String, typedEnd: () -> Int, modifier: Modifier = Modifier) {
    val end by remember { derivedStateOf(typedEnd) }
    val ink = SparkTheme.colors.onBackground
    val shown = remember(text, end, ink) {
        buildAnnotatedString {
            append(text)
            addStyle(SpanStyle(color = ink), 0, end.coerceIn(0, text.length))
        }
    }
    BasicText(
        text = shown,
        style = LocalAppTypography.current.displaySmall.copy(
            color = Color.Transparent,
            textAlign = TextAlign.Start,
            lineBreak = LineBreak.Heading,
        ),
        modifier = modifier.fillMaxWidth(),
    )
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
                SettledGlimpse(elements[index])
                BasicText(
                    text = text,
                    style = LocalAppTypography.current.displaySmall.copy(
                        color = SparkTheme.colors.onBackground,
                        textAlign = TextAlign.Start,
                        lineBreak = LineBreak.Heading,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * The presence glimpse's clock: [elapsedMs] since the check began, read only at draw time, and
 * [lockAtMs], where on it the brackets turn brass. [Settled] is a clock long past every step, which
 * draws the check at its final frame.
 */
@Immutable
internal class GlimpseTime(val lockAtMs: Long, val elapsedMs: () -> Long) {

    /** How far a step starting at [startMs] and lasting [durationMs] has run, 0 to 1, linear. */
    fun progress(startMs: Long, durationMs: Long): Float =
        ((elapsedMs() - startMs).toFloat() / durationMs).coerceIn(0f, 1f)

    companion object {
        val Settled = GlimpseTime(lockAtMs = 0L) { Long.MAX_VALUE / 2 }
    }
}

/** An element at rest above its line on the still page; decoration only, so screen readers pass over it. */
@Composable
private fun SettledGlimpse(element: TypedLineElement) {
    Box(modifier = Modifier.clearAndSetSemantics { }) {
        when (element) {
            TypedLineElement.WEEK -> WeekGlimpse { GlimpseStage.SettledWeek }
            TypedLineElement.REMINDER -> ReminderGlimpse { GlimpseStage.SettledCard }
            TypedLineElement.PRESENCE -> PresenceGlimpse({ GlimpseStage.SettledPresence }, still = true)
        }
    }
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
