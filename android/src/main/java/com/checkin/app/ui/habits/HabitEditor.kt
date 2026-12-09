package com.checkin.app.ui.habits

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Secondary
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.components.textfields.TextField
import com.adevinta.spark.components.textfields.TextFieldCharacterCounter
import com.adevinta.spark.components.textfields.TextFieldState
import com.adevinta.spark.icons.ClockArrow
import com.adevinta.spark.icons.ClockOutline
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.data.HabitRules
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.components.CROSSFADE_MS
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.rowVerticalPadding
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
    /** Stands in for the name while the field is empty. */
    val placeholder: String

    /**
     * The naming step's: the reminder time alone, as a brass button centred beneath the name, for a
     * screen that is about nothing else.
     */
    data class Title(override val placeholder: String) : HabitFieldsStyle

    /**
     * The editor sheet's: the name in Spark's labelled text field with its character count, then the
     * reminder time and the snooze length as value rows in an untitled card, each opening its picker.
     */
    data class Sheet(override val placeholder: String) : HabitFieldsStyle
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
                placeholder = style.placeholder,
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
            icon = LeboncoinIcons.ClockOutline,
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
 * The editor sheet's reminder settings, as value rows like Settings' App language row: **Reminder**
 * over the time it is due, and **Rings again** over the snooze length. Each opens its picker in place,
 * so neither carries a trailing icon. [clashText] sits under the Reminder row in the error colour.
 */
@Composable
private fun ReminderRows(form: HabitForm, clashText: String?, onPickTime: () -> Unit, onPickSnooze: () -> Unit) {
    RowGroup {
        row {
            Column {
                SettingRow(
                    icon = LeboncoinIcons.ClockOutline,
                    label = stringResource(R.string.habit_reminder_label),
                    value = reminderTimeSummary(form.minute),
                    onClickLabel = stringResource(R.string.reminder_time_change),
                    onClick = onPickTime,
                )
                if (clashText != null) {
                    Text(
                        text = clashText,
                        style = SparkTheme.typography.caption,
                        color = SparkTheme.colors.error,
                        modifier = Modifier.padding(
                            start = LocalRowInset.current,
                            end = LocalRowInset.current,
                            bottom = Spacing.S,
                        ),
                    )
                }
            }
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
}

/**
 * One setting on one line, as the Clock app's alarm sheet draws them: its icon and label at the start, its
 * current value at the end in `onBackgroundVariant`, a tap opening its picker. [MIN_TOUCH_TARGET] tall
 * at a single line (a one-line icon row's padding, [rowVerticalPadding]), growing with the font scale; the
 * value wraps rather than pushing the label out.
 */
@Composable
private fun SettingRow(icon: SparkIcon, label: String, value: String, onClickLabel: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = onClickLabel, onClick = onClick)
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(horizontal = LocalRowInset.current, vertical = rowVerticalPadding(leadsWithIcon = true)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(sparkIcon = icon, contentDescription = null, tint = SparkTheme.colors.onSurface)
        Spacer(modifier = Modifier.width(Spacing.M))
        Text(text = label, style = SparkTheme.typography.body2, modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.width(Spacing.M))
        Text(
            text = value,
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.onBackgroundVariant,
            textAlign = TextAlign.End,
        )
    }
}

/**
 * The name drawn as a title being written: large, centred, borderless but for its underline, with
 * the placeholder standing in for the label. Spark's text field fixes its input to `body1` and
 * aligns it to the start, so this one is the app's own, on [BasicTextField] in Spark's colours: the
 * underline is `outline` at rest, `main` while focused and `error` with a [problem], which shows
 * beneath it.
 */
@Composable
private fun TitleNameField(
    name: String,
    onNameChange: (String) -> Unit,
    placeholder: String,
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
    Column(modifier = Modifier.fillMaxWidth()) {
        BasicTextField(
            value = name,
            onValueChange = onNameChange,
            textStyle = titleStyle,
            singleLine = true,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            interactionSource = interactionSource,
            cursorBrush = SolidColor(SparkTheme.colors.main),
            // The placeholder changes as examples cycle, so the field is named by what it holds.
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
                    // Quiet text (ink-muted at full strength) and crossfading, so a cycling example
                    // never reads as a name already typed.
                    if (name.isEmpty()) {
                        Crossfade(
                            targetState = placeholder,
                            animationSpec = tween(CROSSFADE_MS),
                            label = "placeholder",
                        ) {
                            Text(
                                text = it,
                                style = titleStyle,
                                color = SparkTheme.colors.onBackgroundVariant,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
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

private val REST_LINE = 1.dp
private val FOCUSED_LINE = 2.dp
