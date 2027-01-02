package com.checkin.app.ui.habits

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFromBaseline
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Secondary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.components.textfields.TextField
import com.adevinta.spark.components.textfields.TextFieldState
import com.adevinta.spark.icons.ClockArrow
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.data.HabitDraft
import com.checkin.app.data.HabitRules
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.components.EMPHASIS
import com.checkin.app.ui.components.HAIRLINE
import com.checkin.app.ui.components.QUICK_MS
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.SettingRow
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.theme.LocalAppTypography

/** What a form hands its save: the habit as filled in, and where the result goes. */
typealias HabitSave = (draft: HabitDraft, onResult: (HabitSaveProblem?) -> Unit) -> Unit

/** What a [HabitForm] asks of its caller, read afresh at each use: the name rule, the two time rules and the write. */
internal class HabitFormActions(
    val nameProblem: (String) -> NameProblem?,
    val timeClash: (Int) -> Habit?,
    val startsTomorrow: (Int) -> Boolean,
    val onSave: HabitSave,
)

/**
 * The state behind [HabitFields]: the typed name, the chosen minute and snooze length, whether a
 * save has been attempted since the last edit, a refusal from the write, and whether a save is
 * outstanding. Built by
 * [rememberHabitForm], so the editor sheet and the naming step share one save rule rather than two copies
 * of it — including the refusal of a minute another active habit holds.
 */
@Stable
class HabitForm internal constructor(
    private val nameState: MutableState<String>,
    private val minuteState: MutableIntState,
    private val snoozeState: MutableIntState,
    private val saveAttemptedState: MutableState<Boolean>,
    private val refusedState: MutableState<NameProblem?>,
    /** The habit as stored, or null for one not made or named yet, which any save changes. */
    private val stored: HabitDraft?,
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

    /** A refusal from the write, shown until the name is edited, else the rule asked of the name as typed. */
    val problem: NameProblem? get() = refusedState.value ?: actions.value.nameProblem(nameState.value)

    /**
     * The [problem] the field shows (`HabitRules.shownNameProblem`): a blank name only from an attempt
     * to save until the next edit, a name too long or taken as it is typed.
     */
    val shownProblem: NameProblem? get() = HabitRules.shownNameProblem(problem, saveAttemptedState.value)

    /**
     * The active habit already holding [minute] — the write's refusal until the minute changes, else
     * the habits as last listed — or null when the minute is free. Shown at once, since a taken time is
     * a fact about the list, not a mistake in what was typed.
     */
    val clash: Habit? get() = refusedTimeState.value ?: actions.value.timeClash(minuteState.intValue)

    /**
     * Whether saving now would leave the habit silent until tomorrow, its minute being past today. Not
     * for a form that changes nothing, since that save writes nothing and today's reminders go on.
     */
    val startsTomorrow: Boolean
        get() = stored?.let(draft::sameAs) != true && actions.value.startsTomorrow(minute)

    private val draft: HabitDraft get() = HabitDraft(name, minute, snoozeMinutes)

    /** The active habit holding [minute] as last listed, for the picker to refuse it before it is chosen. */
    fun holderOf(minute: Int): Habit? = actions.value.timeClash(minute)

    fun editName(value: String) {
        nameState.value = value
        refusedState.value = null
        saveAttemptedState.value = false
    }

    /**
     * Saves when the name has no problem, the minute is free and no save is outstanding, so a double
     * tap cannot create the habit twice. The result comes back through `onSave`'s callback: null once
     * the write has landed, or why it stored nothing — a name problem, shown until the name is edited,
     * or the habit holding the minute, shown until the minute changes.
     */
    fun save() {
        saveAttemptedState.value = true
        if (problem != null || clash != null || savingState.value) return
        savingState.value = true
        actions.value.onSave(draft) { result ->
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
 * A [HabitForm] opening on [initial], whose fields survive a configuration change. [nameProblem] is
 * asked on every read of [HabitForm.problem], [timeClash] on every read of [HabitForm.clash],
 * [startsTomorrow] on every read of [HabitForm.startsTomorrow], and [onSave] performs the write;
 * each is read at the moment it is used.
 */
@Composable
fun rememberHabitForm(
    initial: HabitDraft,
    nameProblem: (String) -> NameProblem?,
    timeClash: (Int) -> Habit?,
    startsTomorrow: (Int) -> Boolean,
    onSave: HabitSave,
    stored: HabitDraft? = null,
): HabitForm {
    val name = rememberSaveable { mutableStateOf(initial.name) }
    val minute = rememberSaveable { mutableIntStateOf(initial.reminderMinute) }
    val snooze = rememberSaveable { mutableIntStateOf(initial.snoozeMinutes) }
    val saveAttempted = rememberSaveable { mutableStateOf(false) }
    val refused = rememberSaveable { mutableStateOf<NameProblem?>(null) }
    val actions = rememberUpdatedState(HabitFormActions(nameProblem, timeClash, startsTomorrow, onSave))
    return remember { HabitForm(name, minute, snooze, saveAttempted, refused, stored, actions) }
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
 * The name's problem is [HabitForm.shownProblem]: a blank name is flagged only on an attempt to save,
 * so a field opened or emptied does not greet the user with an error for something they have not
 * done yet, while a name too long or taken shows as it is typed. A taken time is shown at once, under
 * the time it is about, naming the habit holding it; where there is none, that line says when a save
 * would leave the habit silent until tomorrow. The
 * keyboard's Done only puts the keyboard away: the screen's own button saves.
 */
@Composable
fun HabitFields(form: HabitForm, style: HabitFieldsStyle, modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf(false) }
    var pickingSnooze by rememberSaveable { mutableStateOf(false) }
    // The name is not capped at the input: one past the limit shows NameProblem.TOO_LONG as it is
    // typed, the same rule the repository applies, rather than being cut short without a word.
    val shownProblem = form.shownProblem?.let { problemText(it) }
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
        val focusManager = LocalFocusManager.current
        val keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
        when (style) {
            is HabitFieldsStyle.Title -> TitleNameField(
                name = form.name,
                onNameChange = form::editName,
                problem = shownProblem,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
            )
            // A labelled field with its count, so the name reads as something to edit. Spark is given
            // the state alone, for its outline: with a message or a counter it adds a line of its own,
            // whose status icon is taller than its text, so the field would grow as a problem came.
            is HabitFieldsStyle.Sheet -> Column(modifier = Modifier.fillMaxWidth()) {
                TextField(
                    value = form.name,
                    onValueChange = form::editName,
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.habit_name_label),
                    placeholder = style.placeholder,
                    state = if (shownProblem != null) TextFieldState.Error else null,
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                )
                SheetSupportingLine(problem = shownProblem, count = form.name.codePointCount(0, form.name.length))
            }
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
 * is a setting with a sensible default — with [clashText] centred beneath in the error colour, or
 * [HabitForm.startsTomorrow]'s line in the muted one.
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
        } else if (form.startsTomorrow) {
            StartsTomorrowLine(Modifier.padding(top = Spacing.Xs), TextAlign.Center)
        }
    }
}

/**
 * The editor sheet's reminder settings, as [SettingRow]s like Settings' App language row: **Reminder**
 * over the time it is due, and **Snooze length** over the snooze length. Each opens its picker in place.
 * [clashText] sits below the group on the page, 16 in from its start, level with the rows' icons, in the error
 * colour, which keeps its contrast on paper where a tile's fill would lower it; the Reminder row
 * carries it as its error, so a screen reader hears it with the row it is about.
 * [HabitForm.startsTomorrow]'s line takes the same place in the muted colour.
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
        } else if (form.startsTomorrow) {
            StartsTomorrowLine(Modifier.padding(start = Spacing.L, end = Spacing.L, top = Spacing.S))
        }
    }
}

/** Under a reminder time already past today: a save rings nothing until tomorrow. */
@Composable
private fun StartsTomorrowLine(modifier: Modifier, textAlign: TextAlign = TextAlign.Start) {
    Text(
        text = stringResource(R.string.reminder_starts_tomorrow),
        style = SparkTheme.typography.caption,
        color = SparkTheme.colors.onBackgroundVariant,
        textAlign = textAlign,
        // Appears in answer to a choice made elsewhere, so TalkBack reads it out.
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * The name drawn as a title being written: large, centred, borderless but for its underline, with
 * "Name your habit" in `onBackgroundVariant` until typed into. The field is as wide as
 * [HabitRules.MAX_NAME_LENGTH] lowercase letters in its own style plus its padding, so its size says
 * a short name is expected; a wider name scrolls inside it. Spark's text field fixes its input to
 * `body1` and aligns it to the start, so this one is the app's own, on [BasicTextField] in Spark's
 * colours: the underline is `outline` at rest, `main` while focused and `error` with a [problem],
 * which shows beneath it in a line whose space is held while there is none.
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
    val lineColor by animateColorAsState(
        targetValue = when {
            problem != null -> SparkTheme.colors.error
            focused -> SparkTheme.colors.main
            else -> SparkTheme.colors.outline
        },
        animationSpec = problemFade(),
        label = "Name rule colour",
    )
    val lineWidth = if (focused || problem != null) EMPHASIS else HAIRLINE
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
        ProblemText(
            problem = problem,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.L, top = Spacing.Xs, end = Spacing.L),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The sheet field's line beneath, in the place and type of Spark's own supporting line: [problem]
 * fading in and out at the start, the count at the end turning to the error colour with it. The count
 * is silent to TalkBack, as on iOS; a name too long is read out as its problem.
 */
@Composable
private fun SheetSupportingLine(problem: String?, count: Int) {
    val countColor by animateColorAsState(
        targetValue = if (problem != null) SparkTheme.colors.error else SparkTheme.colors.onBackgroundVariant,
        animationSpec = problemFade(),
        label = "Name count colour",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Spark's supporting line: at least 16 tall, its first baseline 16 below the field.
            .heightIn(min = Spacing.L)
            .paddingFromBaseline(top = Spacing.L),
    ) {
        ProblemText(problem = problem, modifier = Modifier.weight(1f))
        Text(
            text = "$count/${HabitRules.MAX_NAME_LENGTH}",
            style = SparkTheme.typography.caption,
            color = countColor,
            modifier = Modifier
                .padding(start = Spacing.S)
                .clearAndSetSemantics { },
        )
    }
}

/**
 * A name field's problem in the error colour, fading in and out over `QUICK_MS` (at once with
 * animations off), aligned by [textAlign]: centred under the naming step's centred title, at the start
 * in the sheet. Its line is laid out with or without a problem, holding the last one while it fades
 * out, so nothing beneath the field moves as a problem comes and goes.
 */
@Composable
private fun ProblemText(problem: String?, modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Start) {
    val held = remember { HeldText() }
    if (problem != null) held.text = problem
    val alpha by animateFloatAsState(
        targetValue = if (problem != null) 1f else 0f,
        animationSpec = problemFade(),
        label = "Name problem fade",
    )
    Text(
        text = held.text,
        style = SparkTheme.typography.caption,
        color = SparkTheme.colors.error,
        textAlign = textAlign,
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .then(if (problem == null) Modifier.clearAndSetSemantics { } else Modifier),
    )
}

/** The last problem shown, kept so a fading line still reads it; not state, since it never drives a draw of its own. */
private class HeldText(var text: String = "")

/** The problem's fade: `QUICK_MS`, linear, as the navigation fade; instant with animations off. */
@Composable
private fun <T> problemFade() =
    tween<T>(durationMillis = if (animationsEnabled()) QUICK_MS else 0, easing = LinearEasing)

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

/** What sizes the naming step's field: a full-length name of average lowercase letters. */
private val WIDTH_SAMPLE = "n".repeat(HabitRules.MAX_NAME_LENGTH)
