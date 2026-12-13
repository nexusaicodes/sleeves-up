package com.checkin.app.ui.habits

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Secondary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.components.textfields.TextField
import com.adevinta.spark.components.textfields.TextFieldCharacterCounter
import com.adevinta.spark.components.textfields.TextFieldState
import com.adevinta.spark.icons.ClockArrow
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.data.HabitRules
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.SettingRow
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.LocalAppTypography

/** What a form hands its save: the typed name and the chosen reminder settings, and where the result goes. */
typealias HabitSave = (name: String, minute: Int, snoozeMinutes: Int, onResult: (HabitSaveProblem?) -> Unit) -> Unit

/** What a [HabitForm] asks of its caller, read afresh at each use: the name rule, the time rule and the write. */
internal class HabitFormActions(
    val nameProblem: (String) -> NameProblem?,
    val timeClash: (Int) -> Habit?,
    val onSave: HabitSave,
)

/**
 * The state behind [HabitFields]: the typed name, the chosen minute and snooze length, whether a
 * problem is shown yet, a refusal from the write, and whether a save is outstanding. Built by
 * [rememberHabitForm], so the editor sheet and the naming step share one save rule rather than two copies
 * of it — including the refusal of a minute another active habit holds.
 */
@Stable
class HabitForm internal constructor(
    private val nameState: MutableState<String>,
    private val minuteState: MutableIntState,
    private val snoozeState: MutableIntState,
    private val showProblemState: MutableState<Boolean>,
    private val refusedState: MutableState<NameProblem?>,
    private val actions: State<HabitFormActions>,
) {
    // Held for the form's own life rather than saved: after a configuration change the list is read
    // afresh, so the clash it shows is current, and no write outlives the composition that started it.
    private val refusedTimeState = mutableStateOf<Habit?>(null)
    private val savingState = mutableStateOf(false)

    val name: String get() = nameState.value

    /** The chosen reminder minute; a new choice clears the write's refusal of the old one. */
    var minute: Int
        get() = minuteState.intValue
        set(value) {
            minuteState.intValue = value
            refusedTimeState.value = null
        }

    var snoozeMinutes: Int
        get() = snoozeState.intValue
        set(value) {
            snoozeState.intValue = value
        }

    /** False until a save is attempted or the name is edited, so an empty field opens without an error. */
    val showProblem: Boolean get() = showProblemState.value

    /** A refusal from the write, shown until the name is edited, else the rule asked of the name as typed. */
    val problem: NameProblem? get() = refusedState.value ?: actions.value.nameProblem(nameState.value)

    /**
     * The active habit already holding [minute] — the write's refusal until the minute changes, else
     * the habits as last listed — or null when the minute is free. Shown at once, since a taken time is
     * a fact about the list, not a mistake in what was typed.
     */
    val clash: Habit? get() = refusedTimeState.value ?: actions.value.timeClash(minuteState.intValue)

    /** The active habit holding [minute] as last listed, for the picker to refuse it before it is chosen. */
    fun holderOf(minute: Int): Habit? = actions.value.timeClash(minute)

    fun editName(value: String) {
        nameState.value = value
        refusedState.value = null
        showProblemState.value = true
    }

    /**
     * Saves when the name has no problem, the minute is free and no save is outstanding, so a double
     * tap cannot create the habit twice. The result comes back through `onSave`'s callback: null once
     * the write has landed, or why it stored nothing — a name problem, shown until the name is edited,
     * or the habit holding the minute, shown until the minute changes.
     */
    fun save() {
        showProblemState.value = true
        if (problem != null || clash != null || savingState.value) return
        savingState.value = true
        actions.value.onSave(nameState.value, minuteState.intValue, snoozeState.intValue) { result ->
            savingState.value = false
            when (result) {
                is HabitSaveProblem.Name -> refusedState.value = result.problem
                is HabitSaveProblem.TimeTaken -> refusedTimeState.value = result.by
                null -> Unit
            }
        }
    }
}

/**
 * A [HabitForm] whose fields survive a configuration change. [nameProblem] is asked on every read of
 * [HabitForm.problem], [timeClash] on every read of [HabitForm.clash], and [onSave] performs the
 * write; each is read at the moment it is used.
 */
@Composable
fun rememberHabitForm(
    initialName: String,
    initialMinute: Int,
    initialSnoozeMinutes: Int,
    nameProblem: (String) -> NameProblem?,
    timeClash: (Int) -> Habit?,
    onSave: HabitSave,
): HabitForm {
    val name = rememberSaveable { mutableStateOf(initialName) }
    val minute = rememberSaveable { mutableIntStateOf(initialMinute) }
    val snooze = rememberSaveable { mutableIntStateOf(initialSnoozeMinutes) }
    val showProblem = rememberSaveable { mutableStateOf(false) }
    val refused = rememberSaveable { mutableStateOf<NameProblem?>(null) }
    val actions = rememberUpdatedState(HabitFormActions(nameProblem, timeClash, onSave))
    return remember { HabitForm(name, minute, snooze, showProblem, refused, actions) }
}

/** How [HabitFields] lays out the reminder settings beneath the name. */
sealed interface HabitFieldsStyle {
    /**
     * The naming step's: the reminder time alone, as a brass button centred beneath the name, for a
     * screen that is about nothing else. The name field's placeholder is a fixed "Name your habit":
     * the page's icon cycles the examples, and a word rotating inside a field being typed into reads
     * as input.
     */
    data object Title : HabitFieldsStyle

    /**
     * The editor sheet's: the name in Spark's labelled text field with its character count and
     * [placeholder] standing in for the name while it is empty, then the reminder time and the
     * snooze length as value rows in an untitled card, each opening its picker.
     */
    data class Sheet(val placeholder: String) : HabitFieldsStyle
}

/**
 * A habit's name and reminder settings, as one set of fields. Every place a habit is created or named —
 * the editor sheet and the first-run naming step — draws these, so a name cannot be accepted
 * in one place and refused in another, and the time is always chosen beside the name it belongs to.
 * The naming step leads with the name as a title ([TitleNameField]); the sheet with a labelled field. The snooze length is offered in the sheet
 * only: the naming step keeps its fit budget, and a new install's habit rings at the default interval
 * until it is edited.
 *
 * The form's problem is shown only once [HabitForm.showProblem] is set — after an attempt to save, or
 * an edit — so a field opened empty does not greet the user with an error for something they have not
 * done yet. A taken time is shown at once, under the time it is about, naming the habit holding it. The
 * keyboard's Done saves.
 */
@Composable
fun HabitFields(form: HabitForm, style: HabitFieldsStyle, modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf(false) }
    var pickingSnooze by rememberSaveable { mutableStateOf(false) }
    // The name is not capped at the input: one past the limit shows NameProblem.TOO_LONG as it is
    // typed, the same rule the repository applies, rather than being cut short without a word.
    val shownProblem = form.problem?.takeIf { form.showProblem }?.let { problemText(it) }
    val clashText = form.clash?.let { reminderTimeTaken(it) }
    Column(
        modifier = modifier,
        horizontalAlignment = if (style is HabitFieldsStyle.Sheet) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (style is HabitFieldsStyle.Sheet) Spacing.L else Spacing.M),
    ) {
        val keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Done,
        )
        val keyboardActions = KeyboardActions(onDone = { form.save() })
        when (style) {
            is HabitFieldsStyle.Title -> TitleNameField(
                name = form.name,
                onNameChange = form::editName,
                problem = shownProblem,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
            )
            // A labelled field with its count, so the name reads as something to edit.
            is HabitFieldsStyle.Sheet -> TextField(
                value = form.name,
                onValueChange = form::editName,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.habit_name_label),
                placeholder = style.placeholder,
                counter = TextFieldCharacterCounter(
                    count = form.name.codePointCount(0, form.name.length),
                    maxCharacter = HabitRules.MAX_NAME_LENGTH,
                ),
                state = if (shownProblem != null) TextFieldState.Error else null,
                stateMessage = shownProblem,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
            )
        }
        when (style) {
            is HabitFieldsStyle.Title -> TimeButton(form, clashText, onPick = { picking = true })
            is HabitFieldsStyle.Sheet -> ReminderRows(
                form = form,
                clashText = clashText,
                onPickTime = { picking = true },
                onPickSnooze = { pickingSnooze = true },
            )
        }
    }
    if (picking) {
        ReminderTimePicker(
            selectedMinute = form.minute,
            takenBy = form::holderOf,
            onPicked = {
                picking = false
                form.minute = it
            },
            onDismiss = { picking = false },
        )
    }
    if (pickingSnooze) {
        SnoozeLengthPicker(
            selectedMinutes = form.snoozeMinutes,
            onPicked = {
                pickingSnooze = false
                form.snoozeMinutes = it
            },
            onDismiss = { pickingSnooze = false },
        )
    }
}

/**
 * The naming step's reminder time: a brass button showing the time, sized to its text rather than the
 * field above it — a full-width bar would read as a second primary action beside Continue, where this
 * is a setting with a sensible default — with [clashText] centred beneath in the error colour.
 */
@Composable
private fun TimeButton(form: HabitForm, clashText: String?, onPick: () -> Unit) {
    // The label is only the time it shows, so the action names what a tap does.
    val changeLabel = stringResource(R.string.reminder_time_change)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Button.Secondary(
            onClick = onPick,
            text = reminderTimeSummary(form.minute),
            modifier = Modifier.semantics {
                onClick(label = changeLabel, action = null)
                if (clashText != null) error(clashText)
            },
            icon = ReminderIcon,
        )
        if (clashText != null) {
            Text(
                text = clashText,
                style = SparkTheme.typography.caption,
                color = SparkTheme.colors.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.Xs),
            )
        }
    }
}

/**
 * The editor sheet's reminder settings, as [SettingRow]s like Settings' App language row: **Reminder**
 * over the time it is due, and **Snooze length** over the snooze length. Each opens its picker in place.
 * [clashText] sits below the group on the page, 16 in from its start, level with the rows' icons, in the error
 * colour, which keeps its contrast on paper where a tile's fill would lower it; the Reminder row
 * carries it as its error, so a screen reader hears it with the row it is about.
 */
@Composable
private fun ReminderRows(form: HabitForm, clashText: String?, onPickTime: () -> Unit, onPickSnooze: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        RowGroup {
            row {
                SettingRow(
                    icon = ReminderIcon,
                    label = stringResource(R.string.habit_reminder_label),
                    value = reminderTimeSummary(form.minute),
                    onClickLabel = stringResource(R.string.reminder_time_change),
                    onClick = onPickTime,
                    error = clashText,
                )
            }
            row {
                SettingRow(
                    icon = LeboncoinIcons.ClockArrow,
                    label = stringResource(R.string.habit_snooze_label),
                    value = snoozeLengthSummary(form.snoozeMinutes),
                    onClickLabel = stringResource(R.string.snooze_length_change),
                    onClick = onPickSnooze,
                )
            }
        }
        if (clashText != null) {
            Text(
                text = clashText,
                style = SparkTheme.typography.caption,
                color = SparkTheme.colors.error,
                modifier = Modifier
                    .padding(start = Spacing.L, end = Spacing.L, top = Spacing.S)
                    .clearAndSetSemantics { },
            )
        }
    }
}

/**
 * The name drawn as a title being written: large, centred, borderless but for its underline, with
 * "Name your habit" in `onBackgroundVariant` until typed into. The field is as wide as
 * [HabitRules.MAX_NAME_LENGTH] lowercase letters in its own style plus its padding, so its size says
 * a short name is expected; a wider name scrolls inside it. Spark's text field fixes its input to
 * `body1` and aligns it to the start, so this one is the app's own, on [BasicTextField] in Spark's
 * colours: the underline is `outline` at rest, `main` while focused and `error` with a [problem],
 * which shows beneath it.
 */
@Composable
private fun TitleNameField(
    name: String,
    onNameChange: (String) -> Unit,
    problem: String?,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
) {
    val label = stringResource(R.string.habit_name_label)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val titleStyle = LocalAppTypography.current.headlineSmall.copy(
        textAlign = TextAlign.Center,
        color = SparkTheme.colors.onSurface,
    )
    val lineColor = when {
        problem != null -> SparkTheme.colors.error
        focused -> SparkTheme.colors.main
        else -> SparkTheme.colors.outline
    }
    val lineWidth = if (focused || problem != null) FOCUSED_LINE else REST_LINE
    val placeholder = stringResource(R.string.name_habit_placeholder)
    val placeholderColor = SparkTheme.colors.onBackgroundVariant
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val fieldWidth = remember(titleStyle, density) {
        with(density) { measurer.measure(WIDTH_SAMPLE, titleStyle).size.width.toDp() } + Spacing.L * 2
    }
    Column(modifier = Modifier.widthIn(max = fieldWidth).fillMaxWidth()) {
        BasicTextField(
            value = name,
            onValueChange = onNameChange,
            textStyle = titleStyle,
            singleLine = true,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            interactionSource = interactionSource,
            cursorBrush = SolidColor(SparkTheme.colors.main),
            // Named by what it holds, since the field shows no label and its placeholder goes once typed into.
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = label
                    if (problem != null) error(problem)
                },
            decorationBox = { input ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val y = size.height - lineWidth.toPx() / 2
                            drawLine(lineColor, Offset(0f, y), Offset(size.width, y), lineWidth.toPx())
                        }
                        .padding(horizontal = Spacing.L, vertical = Spacing.L),
                    contentAlignment = Alignment.Center,
                ) {
                    if (name.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = titleStyle.copy(color = placeholderColor),
                            maxLines = 1,
                            modifier = Modifier.clearAndSetSemantics { },
                        )
                    }
                    input()
                }
            },
        )
        if (problem != null) {
            Text(
                text = problem,
                style = SparkTheme.typography.caption,
                color = SparkTheme.colors.error,
                modifier = Modifier.padding(start = Spacing.L, top = Spacing.Xs, end = Spacing.L),
            )
        }
    }
}

@Composable
private fun problemText(problem: NameProblem): String = when (problem) {
    NameProblem.BLANK -> stringResource(R.string.habit_name_blank)
    NameProblem.TOO_LONG ->
        pluralStringResource(R.plurals.habit_name_too_long, HabitRules.MAX_NAME_LENGTH, HabitRules.MAX_NAME_LENGTH)
    NameProblem.DUPLICATE -> stringResource(R.string.habit_name_duplicate)
}

/**
 * The reminder time's mark, on the naming step's time button and the editor's Reminder row: an alarm
 * clock, since the reminder rings like one. Spark has no alarm glyph, so it is Material's, Outlined.
 */
private val ReminderIcon = SparkIcon.Vector(Icons.Outlined.Alarm)

private val REST_LINE = 1.dp
private val FOCUSED_LINE = 2.dp

/** What sizes the naming step's field: a full-length name of average lowercase letters. */
private val WIDTH_SAMPLE = "n".repeat(HabitRules.MAX_NAME_LENGTH)
