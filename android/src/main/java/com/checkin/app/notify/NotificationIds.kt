package com.checkin.app.notify

import com.checkin.app.notify.nudge.Nudge

/**
 * Every notification id the app posts under, including nudges: posting twice under one id replaces
 * rather than adds, so every sender's ids must be visible in one place.
 *
 * A [Nudge]'s id comes from [habitNudge], through [notificationIdFor] — its habit's block plus the
 * nudge's fixed slot, never the enum's ordinal or position — so reordering the enum cannot change any
 * existing id, and two habits can never share one.
 *
 * ### PendingIntent request codes — the whole allocation
 *
 * A separate namespace from the ids above, shared process-wide **and with previously installed
 * versions**, whose notifications, alarms and placed widgets survive an update. `PendingIntent`
 * equality ignores extras, so two senders on one code means one silently rewrites the other's target.
 * Five files allocate out of it, so the bands are listed here — the ids file — rather than being
 * discoverable only by opening all four and hoping:
 *
 * | Band | Owner | Use |
 * |---|---|---|
 * | 1_000+ | `NotificationFactory.CONTENT_REQUEST_BASE` | a notification's tap target |
 * | 10_000+ | `NotificationFactory.ACTION_REQUEST_BASE` | its action buttons, `MAX_ACTIONS` apiece |
 * | 20_000, 20_001 | `session.SessionAlarms` | the session reminder and the day boundary |
 * | 20_010 | `notify.nudge.NudgeAlarms` | the nudge checkpoint |
 * | 30_000 | `NotificationFactory.NUDGE_TAP_REQUEST_CODE` | every habit's nudge tap target and its Check In action |
 * | 30_001 | `NotificationFactory.NUDGE_SNOOZE_REQUEST_CODE` | every habit's Snooze, by identifier |
 * | 30_002 | `NotificationFactory.NUDGE_SKIP_REQUEST_CODE` | every habit's Skip today, by identifier |
 * | 40_000 | `widget.WidgetViews.TAP_REQUEST_CODE` | the home-screen widget's button, every face |
 * | 40_001 | `widget.CheckInTileService.TAP_REQUEST_CODE` | the Quick Settings tile, from API 34 |
 *
 * The nudge tap is one code for every habit, told apart by its intent's data URI
 * (`checkin://nudge/<uuid>`) rather than by a code apiece: `PendingIntent` equality ignores extras
 * but not data, and a code per habit would be a band with no upper bound. Its content code would
 * otherwise come from the 1_000 band off a nudge id in the 100_000s — landing it in no band at all.
 * Its two answers are broadcasts, told apart by intent identifier (`<uuid>/<yyyy-MM-dd>`) instead,
 * since an explicit intent carrying a data URI would not match their receiver's data-less filter.
 * For the same reason no habit reminder action may come from the 10_000+ band: `id × MAX_ACTIONS`
 * off a nudge id leaves it.
 *
 * **The values are frozen**, for the same reason the ids are. A new sender takes a fresh band
 * and adds a row here. The factory's codes live in its private companion, so the
 * numbers are restated above rather than linked — this table is the readable copy.
 *
 * For how the two `notify` packages divide up, see the tree map in [Notifier].
 */
object NotificationIds {

    /**
     * The ongoing check-in timer. A foreground-service notification, swipeable from Android 14
     * despite being posted `ongoing` — see [NotificationSpec.ongoing]. Nothing re-posts it after a
     * dismissal; the session reminder and the day boundary are the coverage.
     */
    const val TIMER = 1

    /** The periodic "still going?" reminder for an open session; each one replaces the last. */
    const val SESSION_REMINDER = 2

    /** Why sync refused the last check-in or check-out; each replaces the last, and a write that goes through clears it. */
    const val SYNC_REFUSAL = 3

    /**
     * Where habit nudge ids start: far above every fixed id, so no habit's block can reach one.
     * Each habit owns [HABIT_NUDGE_SLOTS] ids from `base + block * slots`, one per nudge slot, where
     * the block comes from the habit's id ([habitNudge]).
     */
    const val HABIT_NUDGE_BASE = 100_000

    /**
     * Ids per habit. Slot 0 is used today, and every ring of a habit's day replaces it in place; the
     * rest are room for a second nudge without a re-cut.
     */
    const val HABIT_NUDGE_SLOTS = 4

    /**
     * The id [slot]'s nudge for [habitId] posts under. Habit ids are UUIDv7 strings, so the block is
     * the id's `String.hashCode` (fixed by the Java spec, the same on every run) folded into
     * [HABIT_NUDGE_BLOCKS]. Two habits on one block is possible but needs thousands of habits to be
     * likely; it would make one habit's ring replace the other's in the tray, never lose a record.
     */
    fun habitNudge(habitId: String, slot: Int): Int {
        require(slot in 0 until HABIT_NUDGE_SLOTS) { "slot $slot outside a habit's block" }
        return HABIT_NUDGE_BASE + habitId.hashCode().mod(HABIT_NUDGE_BLOCKS) * HABIT_NUDGE_SLOTS + slot
    }

    /** Blocks the habit ids fold into; keeps every nudge id well inside an `Int`. */
    const val HABIT_NUDGE_BLOCKS = 1_000_000

    /**
     * Ids earlier builds posted nudges under and nothing posts under now: v3.0's three checkpoints,
     * all about the single record such an install had. Never reused, since a new notification on one
     * would replace a stale one still in an updated install's tray rather than sit beside it.
     * Reserved only: nothing posts or cancels under them, since an update empties the app's tray.
     * Append, never replace.
     */
    val RETIRED_NUDGES: List<Int> = listOf(10, 11, 12)
}

/** The id this nudge posts under for [habitId]: its habit's block plus its fixed [Nudge.slot]. */
fun Nudge.notificationIdFor(habitId: String): Int = NotificationIds.habitNudge(habitId, slot)
