package com.checkin.app.ui.welcome

import com.checkin.app.R

/**
 * Which mark a page carries. Named rather than held as an `ImageVector` so this file stays free of
 * Compose and the unit suite can read it — one is a drawable the app ships, one a Material vector,
 * which is a difference only the composable needs to know.
 */
enum class WelcomeIcon { CHECK_IN_MARK, WIDGET }

/** One page of the tour, as the pager holds it. */
sealed interface TourPage

/** A message page — the tour's first, or the widget page: what it says and which mark it carries, not how it looks. */
data class WelcomePage(val titleRes: Int, val bodyRes: Int, val icon: WelcomeIcon) : TourPage

/**
 * The typed page: each line typed out, held and risen out in turn ([TypingTimeline]), under a bar
 * that fills over exactly that time, then the tour ends by itself. With animations off or a screen
 * reader on, the lines stand still, stacked, over Get started.
 */
data class TypedLines(val lines: List<TypedLine>) : TourPage

/** One typed line and the moving element drawn above it, which plays while the line types. */
data class TypedLine(val textRes: Int, val element: TypedLineElement)

/**
 * What moves above a typed line, each a glimpse of something the app really draws: the History
 * calendar's week filling in ([WeekGlimpse]), the habit reminder ringing ([ReminderGlimpse]), and the
 * presence check's brackets locking onto a face ([PresenceGlimpse]).
 */
enum class TypedLineElement { WEEK, REMINDER, PRESENCE }

/**
 * The tour, in order — resource ids and a named icon, which is what makes it the one part of this
 * screen the unit suite can read.
 */
object WelcomePages {

    /**
     * The widget's page, shown alone once after the first check-out (see [FirstRun.widgetPageOwed]),
     * never in the tour: it is worth something once the long way in has been used.
     */
    val widget = WelcomePage(
        titleRes = R.string.welcome_widget_title,
        bodyRes = R.string.welcome_widget_body,
        icon = WelcomeIcon.WIDGET,
    )

    val all: List<TourPage> = listOf(
        // Why repetition, before anything about how.
        WelcomePage(
            titleRes = R.string.welcome_quote_title,
            bodyRes = R.string.welcome_quote_body,
            icon = WelcomeIcon.CHECK_IN_MARK,
        ),
        // What showing up builds, how habits remind, and what the presence check is for, in that
        // order. Informational about the camera and asks for nothing: PresenceGate still raises the
        // prominent disclosure immediately before the permission request, where Play requires it.
        // Last, so it leads straight into the naming step.
        TypedLines(
            listOf(
                TypedLine(R.string.welcome_line_consistency, TypedLineElement.WEEK),
                TypedLine(R.string.welcome_line_nudge, TypedLineElement.REMINDER),
                TypedLine(R.string.welcome_line_presence, TypedLineElement.PRESENCE),
            ),
        ),
    )
}
