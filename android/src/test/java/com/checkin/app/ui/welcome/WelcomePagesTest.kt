package com.checkin.app.ui.welcome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pages are the one part of this screen a JVM suite can reach — the pager, the bar and the
 * buttons are all Composables, and nothing here can compose one. The typed page's timing is
 * `TypingTimelineTest`'s, in `:shared`.
 */
class WelcomePagesTest {

    /** The count the bar's segments take and the index the last page is found at. */
    @Test
    fun `the tour is two pages`() {
        assertEquals(2, WelcomePages.all.size)
    }

    /** The clip leads; the typed page is last, so the tour can end by itself as it finishes. */
    @Test
    fun `the tour is the clip then the typed page`() {
        assertTrue(WelcomePages.all.first() is VideoPage)
        assertTrue(WelcomePages.all.last() is TypedLines)
        assertEquals(1, WelcomePages.all.count { it is TypedLines })
    }

    /** A playing tour shows every page. */
    @Test
    fun `a playing tour is the whole tour`() {
        assertEquals(WelcomePages.all, WelcomePages.tour(playing = true))
    }

    /** A clip says nothing in words, so a still tour, for TalkBack or with animations off, is the typed lines alone. */
    @Test
    fun `a still tour leaves the clip out`() {
        val still = WelcomePages.tour(playing = false)

        assertTrue(still.none { it is VideoPage })
        assertEquals(listOf(WelcomePages.all.last()), still)
    }

    /** A line duplicated while adding another reads as a page that has stopped moving: it types the same words twice. */
    @Test
    fun `no two typed lines are the same string`() {
        val lines = WelcomePages.all.filterIsInstance<TypedLines>().single().lines.map { it.textRes }

        assertEquals(3, lines.size)
        assertEquals(lines.size, lines.toSet().size)
    }

    /** Each line has its own glimpse, in the order the lines argue: showing up, reminders, presence. */
    @Test
    fun `each typed line carries its own element in order`() {
        val elements = WelcomePages.all.filterIsInstance<TypedLines>().single().lines.map { it.element }

        assertEquals(listOf(TypedLineElement.WEEK, TypedLineElement.REMINDER, TypedLineElement.PRESENCE), elements)
    }

    /** The widget page stands alone after the first check-out, so the tour never carries it. */
    @Test
    fun `the tour does not carry the widget page`() {
        assertFalse(WelcomePages.widget in WelcomePages.all)
        assertFalse(WelcomePages.all.filterIsInstance<WelcomePage>().any { it.icon == WelcomeIcon.WIDGET })
    }
}
