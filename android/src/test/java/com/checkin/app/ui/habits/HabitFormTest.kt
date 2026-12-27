package com.checkin.app.ui.habits

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.checkin.app.data.HabitRules
import com.checkin.app.data.NameProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HabitFormTest {

    private var refusal: HabitSaveProblem? = null
    private val saved = mutableListOf<String>()

    private val form = HabitForm(
        nameState = mutableStateOf(""),
        minuteState = mutableIntStateOf(600),
        snoozeState = mutableIntStateOf(10),
        saveAttemptedState = mutableStateOf(false),
        refusedState = mutableStateOf(null),
        actions = mutableStateOf(
            HabitFormActions(
                nameProblem = { HabitRules.nameProblem(it, emptyList()) },
                timeClash = { null },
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
}
