package com.checkin.app.ui.welcome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import com.checkin.app.di.AppContainer
import com.checkin.app.platform.SeenPrompts
import com.checkin.app.platform.guarded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Whether the widget page is owed, and what it can offer. Built by [rememberWidgetPage]; the root
 * ranks it below the check-out celebration, so it follows the first check-out's celebration.
 */
@Stable
class WidgetPageState internal constructor(
    private val settings: SeenPrompts,
    private val seenState: MutableState<Boolean>,
    private val dueState: MutableState<Boolean>,
    private val canPinState: State<Boolean?>,
    /** Null where the launcher cannot place a widget for the app; the page then says how to by hand. */
    val onAddWidget: (() -> Unit)?,
) {
    val seen: Boolean get() = seenState.value

    /**
     * The page is owed this start and can be drawn: whether the launcher can pin has been answered,
     * so the page never redraws with a different button under the user's thumb.
     */
    val due: Boolean get() = dueState.value && canPinState.value != null

    fun markSeen() {
        settings.markWidgetPageSeen()
        seenState.value = true
        dueState.value = false
    }
}

/**
 * The widget page's state for an install whose first run is [step]. Whether it is owed is decided at
 * each activity start and again whenever [celebration] changes: a check-out raises the celebration
 * after its row is written, so the first one makes the page due while the celebration is up, and the
 * page follows it rather than appearing over the screen the user is on. See [FirstRun.widgetPageOwed]
 * for the rule.
 *
 * Every question to the widget service is a binder call, so each is asked off the main thread.
 */
@Composable
fun rememberWidgetPage(container: AppContainer, step: FirstRun.Step, celebration: Any?): WidgetPageState {
    val settings = container.prompts
    val widgets = container.homeWidgets
    val seen = rememberSaveable { mutableStateOf(settings.hasSeenWidgetPage()) }
    val due = remember { mutableStateOf(false) }
    val canPin = remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(widgets) {
        canPin.value = withContext(Dispatchers.IO) {
            guarded("WidgetPageState.canRequestPin", fallback = false) { widgets.canRequestPin() }
        }
    }
    val onAddWidget: (() -> Unit)? = remember(canPin.value) {
        if (canPin.value == true) {
            { guarded("WidgetPageState.requestPin") { widgets.requestPin() } }
        } else {
            null
        }
    }
    var starts by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(Unit) {
        starts++
        onStopOrDispose { }
    }
    LaunchedEffect(starts, step, celebration) {
        // First run is over at NONE, and also under a celebration at ASK_NOTIFICATIONS: the root's
        // step reads that ask as owed for the rest of the launch that made it, and a check-out can
        // only follow the ask, so the first session's first check-out still makes the page due.
        val firstRunOver = step == FirstRun.Step.NONE ||
            (step == FirstRun.Step.ASK_NOTIFICATIONS && celebration != null)
        if (!firstRunOver || seen.value) return@LaunchedEffect
        val placed = withContext(Dispatchers.IO) {
            guarded("WidgetPageState.placed", fallback = null) { widgets.placed() }
        }
        // Unknown counts as placed for this start: a page about a widget the user may already have
        // is the worse miss.
        if (placed != false) {
            // A widget seen placed settles the page for good, so no later start asks again.
            if (placed == true) {
                settings.markWidgetPageSeen()
                seen.value = true
            }
            return@LaunchedEffect
        }
        // Unreadable: not owed this time; the next start or check-out asks again.
        val checkedOut = guarded("WidgetPageState.hasUserCheckOut", fallback = false) {
            container.checkInRepository.hasUserCheckOut()
        }
        due.value = FirstRun.widgetPageOwed(seen.value, checkedOut, widgetPlaced = false)
    }
    return remember(onAddWidget) { WidgetPageState(settings, seen, due, canPin, onAddWidget) }
}
