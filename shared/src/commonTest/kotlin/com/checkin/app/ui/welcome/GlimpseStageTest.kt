package com.checkin.app.ui.welcome

import com.checkin.app.ui.components.BrandGridMotion
import com.checkin.app.ui.presence.PresenceCheckRules
import com.checkin.app.ui.welcome.GlimpseStage.Companion.CROSSFADE_MS
import com.checkin.app.ui.welcome.GlimpseStage.Companion.PRESENCE
import com.checkin.app.ui.welcome.GlimpseStage.Companion.QUICK_MS
import com.checkin.app.ui.welcome.GlimpseStage.Companion.REMINDER
import com.checkin.app.ui.welcome.GlimpseStage.Companion.WEEK
import com.checkin.app.ui.welcome.TypingTimeline.Companion.GAP_MS
import com.checkin.app.ui.welcome.TypingTimeline.Companion.HOLD_MS
import com.checkin.app.ui.welcome.TypingTimeline.Companion.LETTER_MS
import com.checkin.app.ui.welcome.TypingTimeline.Companion.RISE_MS
import com.checkin.app.ui.welcome.TypingTimeline.Companion.TAP_MS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlimpseStageTest {

    /** The tour's own lines: 37, 31 and 31 letters. */
    private val stage = GlimpseStage(listOf(37, 31, 31))
    private val timeline = stage.timeline

    private val cardAt = timeline.riseStartMs(WEEK)
    private val squashAt = cardAt - GlimpseStage.WEEK_FOLD_MS
    private val cardOutAt = timeline.riseStartMs(REMINDER)
    private val presenceAt = cardOutAt + RISE_MS

    @Test
    fun `the page lasts every lead and line and the tap`() {
        val letters = (37 + 31 + 31) * LETTER_MS
        val cardLead = (GlimpseStage.CARD_LEAD_MS - RISE_MS - GAP_MS).coerceAtLeast(0L)
        val leads = GlimpseStage.WEEK_LEAD_MS + cardLead + GlimpseStage.PRESENCE_PASS_MS - GAP_MS
        val holds = CROSSFADE_MS + GAP_MS + HOLD_MS
        val beats = GlimpseStage.WEEK_FOLD_MS + TAP_MS
        assertEquals(letters + leads + holds + beats + 3 * RISE_MS + 2 * GAP_MS, timeline.totalMs)
    }

    @Test
    fun `the first line types once the week has filled`() {
        assertEquals(GlimpseStage.WEEK_LEAD_MS, timeline.typingStartMs(WEEK))
        assertEquals(1f, stage.week(timeline.typingStartMs(WEEK)).fill.last())
        assertEquals(0, timeline.frameAt(timeline.typingStartMs(WEEK) - 1).letters)
    }

    @Test
    fun `the tiles lay out a stagger apart before any day fills`() {
        val frame = stage.week(BrandGridMotion.STAGGER_MS.toLong())
        assertEquals(BrandGridMotion.STAGGER_MS.toFloat() / QUICK_MS, frame.tiles[0])
        assertEquals(0f, frame.tiles[1])
        assertTrue(stage.week(GlimpseStage.TILES_MS).fill.all { it == 0f })
    }

    @Test
    fun `each day starts filling a fill stagger after the one before`() {
        assertEquals(GlimpseStage.TILES_MS, GlimpseStage.fillStartMs(0))
        assertEquals(GlimpseStage.TILES_MS + 2 * GlimpseStage.FILL_STAGGER_MS, GlimpseStage.fillStartMs(2))
        val frame = stage.week(GlimpseStage.fillStartMs(1))
        assertTrue(frame.fill[0] > 0f)
        assertEquals(0f, frame.fill[1])
    }

    @Test
    fun `there is one fill for each day of the week`() {
        assertEquals(GlimpseStage.DAYS, GlimpseStage.DAY_FILLS.size)
    }

    @Test
    fun `every day ends exactly full however it gets there`() {
        GlimpseStage.DAY_FILLS.forEach { assertEquals(1f, it.levelAt(it.durationMs)) }
        assertTrue(stage.week(timeline.typingStartMs(WEEK)).fill.all { it == 1f })
    }

    @Test
    fun `a day with an overshoot swells past the top before it settles`() {
        val fill = GlimpseStage.DayFill(durationMs = 1_000L, overshoot = 0.2f)
        assertEquals(1.2f, fill.levelAt(700L), 0.0001f)
        assertTrue(fill.levelAt(850L) in 1f..1.2f)
    }

    @Test
    fun `a day with no overshoot never passes the top`() {
        val fill = GlimpseStage.DayFill(durationMs = 1_000L, overshoot = 0f)
        assertTrue((0L..1_000L step 50L).all { fill.levelAt(it) <= 1f })
    }

    @Test
    fun `the week starts folding a crossfade after its line's last letter`() {
        val lastLetter = timeline.typingStartMs(WEEK) + timeline.typingMs(WEEK)
        assertEquals(lastLetter + CROSSFADE_MS, squashAt)
        assertEquals(0f, stage.week(squashAt).squash)
        assertTrue(stage.week(squashAt + 1).squash > 0f)
    }

    @Test
    fun `the week folds into the dot before its line rises`() {
        assertEquals(0f, stage.week(squashAt).squash)
        assertEquals(1f, stage.week(squashAt + RISE_MS).squash)
        assertEquals(0f, stage.week(squashAt + RISE_MS).round)
        assertEquals(1f, stage.week(cardAt).round)
        assertTrue(stage.week(cardAt - 1).shown)
        assertFalse(stage.week(cardAt).shown)
        assertEquals(0f, timeline.frameAt(cardAt - 1).rise)
        assertEquals(WEEK, timeline.frameAt(cardAt - 1).line)
    }

    @Test
    fun `the dot grows into the card as the first line rises`() {
        assertEquals(timeline.riseStartMs(WEEK), cardAt)
        assertFalse(stage.card(cardAt - 1).shown)
        assertTrue(stage.card(cardAt).shown)
        assertEquals(0f, stage.card(cardAt).morph)
        assertEquals(1f, stage.card(cardAt + CROSSFADE_MS).morph)
    }

    @Test
    fun `the second line types once the card has filled and the first line has gone`() {
        val typing = timeline.typingStartMs(REMINDER)
        assertEquals(maxOf(cardAt + GlimpseStage.CARD_LEAD_MS, timeline.slotStartMs(REMINDER)), typing)
        assertEquals(1f, stage.card(typing).rows.last())
    }

    @Test
    fun `check in is pressed an empty beat after its line and released before the card leaves`() {
        val tapAt = cardOutAt - TAP_MS
        assertEquals(timeline.typingStartMs(REMINDER) + 31 * LETTER_MS + GAP_MS, tapAt)
        assertEquals(0f, stage.card(tapAt - 1).press)
        assertEquals(1f, stage.card(tapAt + QUICK_MS).press)
        assertEquals(1f, stage.card(tapAt + 2 * QUICK_MS - 1).press)
        assertEquals(0.5f, stage.card(tapAt + 2 * QUICK_MS + QUICK_MS / 2).press)
        assertEquals(0f, stage.card(cardOutAt).press)
    }

    @Test
    fun `the card slides out as its line rises and the presence check starts at once`() {
        assertEquals(0f, stage.card(cardOutAt).out)
        assertEquals(1f, stage.card(presenceAt - 1).out, 0.01f)
        assertFalse(stage.card(presenceAt).shown)
        assertTrue(stage.presence(presenceAt).shown)
        assertEquals(0L, stage.presence(presenceAt).clockMs)
        assertFalse(stage.presence(presenceAt - 1).shown)
    }

    @Test
    fun `the brackets scan the face for the gate's shortest look before they lock`() {
        assertEquals(
            CROSSFADE_MS / 2 + PresenceCheckRules.LOCK_MS + PresenceCheckRules.MIN_LOOKING_MS,
            GlimpseStage.LOCK_AT_MS,
        )
    }

    @Test
    fun `the presence check has passed and the mark settled before the last line types`() {
        val typing = timeline.typingStartMs(PRESENCE)
        assertEquals(presenceAt + GlimpseStage.PRESENCE_PASS_MS, typing)
        assertTrue(stage.presence(typing).clockMs >= GlimpseStage.LOCK_AT_MS + BrandGridMotion.SETTLED_MS.toLong())
    }

    @Test
    fun `nothing moves gently outside the typing and holding of its line`() {
        assertEquals(0f, stage.week(timeline.typingStartMs(WEEK) - 1).idle.strength)
        assertEquals(1f, stage.week(timeline.typingStartMs(WEEK) + QUICK_MS).idle.strength)
        assertEquals(0f, stage.week(squashAt).idle.strength)
        assertEquals(0f, stage.card(cardOutAt - TAP_MS).idle.strength)
        assertEquals(0f, stage.presence(timeline.riseStartMs(PRESENCE)).idle.strength)
    }

    @Test
    fun `the gentle motion is one breath scaled by its strength`() {
        val idle = GlimpseStage.Idle(phaseMs = GlimpseStage.BREATH_MS, strength = 0.5f)
        assertEquals(0.5f, idle.wave(), 0.0001f)
        assertEquals(0f, idle.wave(offsetMs = GlimpseStage.BREATH_MS), 0.0001f)
        assertEquals(0f, GlimpseStage.Idle(phaseMs = 0L, strength = 1f).wave(), 0.0001f)
    }

    @Test
    fun `the still frames show every element at rest`() {
        assertTrue(GlimpseStage.SettledWeek.fill.all { it == 1f })
        assertEquals(0f, GlimpseStage.SettledWeek.squash)
        assertEquals(1f, GlimpseStage.SettledCard.morph)
        assertEquals(0f, GlimpseStage.SettledCard.out)
        assertTrue(GlimpseStage.SettledPresence.clockMs > GlimpseStage.PRESENCE_PASS_MS)
    }

    @Test
    fun `a stage over anything but three lines is refused`() {
        assertFailsWith<IllegalArgumentException> { GlimpseStage(listOf(3, 3)) }
    }
}
