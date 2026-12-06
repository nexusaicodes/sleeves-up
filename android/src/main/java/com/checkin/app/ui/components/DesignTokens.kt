package com.checkin.app.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp

// The spacing, size and motion tokens of `docs/design-system.md` that more than one screen reads.
// A value that is not here or in that file is asked for before it is built. Every animation timed by
// one of these also honours `animationsEnabled()`, drawing its end state when animations are off.

/** The start and end gutter of every scrolling screen, and nothing else. */
val SCREEN_GUTTER = 20.dp

/**
 * Every tappable thing's minimum height (and an icon button's width), reached with
 * `heightIn(min = …)` and applied outside any visual inset, so the inset never shrinks the target.
 */
val MIN_TOUCH_TARGET = 48.dp

/**
 * A tappable row's vertical padding: with one line of body text it makes the row exactly
 * [MIN_TOUCH_TARGET] tall, and a second line grows the row rather than squeezing it.
 */
val ROW_VERTICAL_PADDING = 14.dp

/** The bare icon heading a full-screen message, an empty state or a welcome page. */
val HERO_ICON_SIZE = 56.dp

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

private val SCREEN_TOP_INSET = 16.dp
private val SCREEN_BOTTOM_INSET = 8.dp

/** `quick`: the navigation fade, linear. */
const val QUICK_MS = 200

/** `expand`: a list or section opening and closing, FastOutSlowIn (Compose's `tween` default). */
const val EXPAND_MS = 200

/** `crossfade`: a placeholder's or an example's crossfade, FastOutSlowIn (Compose's `tween` default). */
const val CROSSFADE_MS = 400
