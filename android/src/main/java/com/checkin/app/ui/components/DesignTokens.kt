// The file holds the design system's tokens, of which the Spacing scale is the one grouped in an object.
@file:Suppress("MatchingDeclarationName")

package com.checkin.app.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp

// The spacing, size and motion tokens of `docs/design-system.md` that more than one screen reads.
// A value that is not here or in that file is asked for before it is built. Every animation timed by
// one of these also honours `animationsEnabled()`, drawing its end state when animations are off.

/**
 * The spacing scale of `docs/design-system.md`: every gap, padding and inset in `ui/` is one of these
 * steps or a role token below, never a `dp` literal (`SpacingLiteralsTest`). A role constant that a
 * screen names for its own arithmetic (a fit budget) is defined as a step, `= Spacing.L`.
 */
object Spacing {
    /** The calendar's insets and the gap between a [RowGroup]'s tiles. */
    val Xxs = 2.dp

    /** Tight gaps: a label under a figure, between dots. */
    val Xs = 4.dp

    /** A screen's bottom inset; a caption's gap; an icon or dot beside its label. */
    val S = 8.dp

    /** A card's content gap; an icon beside a title; a row's leading icon beside its label. */
    val M = 12.dp

    /** A card's padding; the gap between a screen's sections; a screen's top inset. */
    val L = 16.dp

    /** Full-screen messages and empty states; a donut beside its legend. */
    val Xl = 24.dp

    /** A full-screen message's own padding. */
    val Xxl = 32.dp
}

/** The start and end gutter of every scrolling screen, and nothing else. */
val SCREEN_GUTTER = 20.dp

/**
 * Every tappable thing's minimum height (and an icon button's width), reached with
 * `heightIn(min = …)` and applied outside any visual inset, so the inset never shrinks the target.
 */
val MIN_TOUCH_TARGET = 48.dp

/**
 * A row's vertical padding: with one line of body text it makes the row exactly
 * [MIN_TOUCH_TARGET] tall, and a second line grows the row rather than squeezing it.
 */
val ROW_VERTICAL_PADDING = 14.dp

/** The bare icon heading a full-screen message, an empty state or a welcome page. */
val HERO_ICON_SIZE = 56.dp

/** A box of the sign-in code, at least this tall: it grows with the text. */
val CODE_BOX_HEIGHT = 56.dp

/** The widest a box of the sign-in code gets; on a phone the six share the width. */
val CODE_BOX_MAX_WIDTH = 48.dp

/** The mark of a celebration: the brand mark after a check-out, the crown after paying for sync. */
val CELEBRATION_MARK_SIZE = 72.dp

/** The welcome tour's glimpse dot: the week's cells met in the middle, half a cell across, solid brass. */
val GLIMPSE_DOT = 20.dp

/**
 * The `hairline` stroke, whose uses are under Strokes in `docs/design-system.md`.
 */
val HAIRLINE = 1.dp

/**
 * The `emphasis` stroke: a focused field's line, a field's line while it shows a problem, the calendar's
 * selected-day ring, the line chart's line and the welcome tour's progress bar.
 */
val EMPHASIS = 2.dp

/** The pager's dots and the chart legend's swatches. */
val DOT_SIZE = 8.dp

/** The ongoing row's pulse and the calendar's today marker. */
val DOT_SIZE_SMALL = 5.dp

/**
 * A scrolling screen's content padding: [SCREEN_GUTTER] at the sides, the scaffold's inset plus
 * 16dp at the top and plus 8dp at the bottom. The screen spaces its sections 16dp apart itself.
 */
fun screenContentPadding(innerPadding: PaddingValues): PaddingValues = PaddingValues(
    start = SCREEN_GUTTER,
    end = SCREEN_GUTTER,
    top = innerPadding.calculateTopPadding() + SCREEN_TOP_INSET,
    bottom = innerPadding.calculateBottomPadding() + SCREEN_BOTTOM_INSET,
)

private val SCREEN_TOP_INSET = Spacing.L
private val SCREEN_BOTTOM_INSET = Spacing.S

/** `quick`: the navigation fade, linear. */
const val QUICK_MS = 200

/** `expand`: a list or section opening and closing, FastOutSlowIn (Compose's `tween` default). */
const val EXPAND_MS = 200

/** `crossfade`: a placeholder's or an example's crossfade, FastOutSlowIn (Compose's `tween` default). */
const val CROSSFADE_MS = 400

/** `snackbarHold`: how long a snackbar stays, before the system's accessibility timeout lengthens it. */
const val SNACKBAR_SHORT_MS = 4_000L

/** `snackbarHold` with an action (the update's Restart), which needs time to be reached. */
const val SNACKBAR_LONG_MS = 10_000L
