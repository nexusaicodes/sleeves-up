package com.checkin.app.ui.habits

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.checkin.app.data.HabitDraft
import com.checkin.app.data.HabitRules
import com.checkin.app.data.NameProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitFormTest {

    private var refusal: HabitSaveProblem? = null
    private val saved = mutableListOf<String>()

    /** The minutes a save made now would first ring tomorrow for. */
    private val pastUntil = 900

    private val form = form(stored = null)

    private fun form(stored: HabitDraft?) = HabitForm(
        nameState = mutableStateOf(stored?.name.orEmpty()),
        minuteState = mutableIntStateOf(600),
        snoozeState = mutableIntStateOf(10),
        saveAttemptedState = mutableStateOf(false),
        refusedState = mutableStateOf(null),
        stored = stored,
        actions = mutableStateOf(
            HabitFormActions(
                nameProblem = { HabitRules.nameProblem(it, emptyList()) },
                timeClash = { null },
                startsTomorrow = { it <= pastUntil },
                onSave = { draft, onResult ->
                    saved += draft.name
                    onResult(refusal)
                },
            ),
        ),
    )

    @Test
    fun `an emptied name shows no problem`() {
        form.editName("Gym")
        form.editName("")
        assertNull(form.shownProblem)
    }

    @Test
    fun `saving an empty name shows it until the next edit`() {
        form.save()
        assertEquals(NameProblem.BLANK, form.shownProblem)
        assertEquals(emptyList<String>(), saved)
        form.editName("G")
        assertNull(form.shownProblem)
        form.editName("")
        assertNull(form.shownProblem)
    }

    @Test
    fun `a name past the limit shows as it is typed`() {
        form.editName("n".repeat(HabitRules.MAX_NAME_LENGTH + 1))
        assertEquals(NameProblem.TOO_LONG, form.shownProblem)
    }

    @Test
    fun `a refusal from the write shows until the next edit`() {
        refusal = HabitSaveProblem.Name(NameProblem.DUPLICATE)
        form.editName("Gym")
        form.save()
        assertEquals(NameProblem.DUPLICATE, form.shownProblem)
        form.editName("Gyms")
        assertNull(form.shownProblem)
    }

    @Test
    fun `a new habit starts tomorrow while its minute is past`() {
        assertTrue(form.startsTomorrow)
        form.minute = pastUntil + 1
        assertFalse(form.startsTomorrow)
    }

    @Test
    fun `an untouched habit says nothing and any change to it does`() {
        val gym = HabitDraft("Gym", 600, 10)
        assertFalse(form(gym).startsTomorrow)
        assertTrue(form(gym).apply { editName("Gym club") }.startsTomorrow)
        assertTrue(form(gym).apply { snoozeMinutes = 20 }.startsTomorrow)
        assertTrue(form(gym).apply { minute = 660 }.startsTomorrow)
        assertFalse(form(gym).apply { minute = pastUntil + 1 }.startsTomorrow)
        assertFalse(
            form(gym).apply {
                minute = 660
                minute = 600
            }.startsTomorrow,
        )
    }
}
