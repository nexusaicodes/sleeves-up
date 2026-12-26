package com.checkin.app.ui.habits

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.ui.components.CROSSFADE_MS
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.HAIRLINE
import com.checkin.app.ui.components.HabitExampleIcon
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.components.cyclingHabitExample
import com.checkin.app.ui.components.dismissKeyboardOnTap

/**
 * The first-run habit setup page. With an [entry], a habit with no name — the record an install
 * carried onto habits, or the one every fresh install seeds — is named here, with its reminder time,
 * before the app opens. With none, every habit has been archived (`FirstRun.Setup.START_OVER`): under
 * the same heading the line asks for a new habit, and the page creates one. The icon's top sits at the
 * full-screen anchor, as on the tour's pages, so the page holds still whatever its line and other way
 * in hold.
 *
 * **No way out but setting a habit up**, and no `BackHandler`: back leaves the app and the step is
 * owed again, exactly as with the welcome tour. The Check In button names the habit, so the app has
 * nothing to put on it until this is answered; and the record is kept whatever happens here, so the
 * only thing the step can cost is the few seconds it takes. Above Continue there is at most one other
 * door, as the gate's Not now sits above its action, a ghost with its label underlined so it reads as
 * one: [offerSignIn]'s on a fresh install with sync, where signing in to an account brings its habits
 * instead (`JoinAccountScreen`) and the habit here takes an account habit's identity; or [onRestore]'s
 * when starting over with habits archived, which opens the archived list, where restoring one opens
 * the app. The door steps aside while the keyboard is up, so it never rises into the fields.
 *
 * The time is held to the same rule as the editor's — a minute another active habit holds is refused,
 * naming it — though on a fresh install the habit being named is the only one. The snooze length is not
 * offered here, to keep the step's fit budget: the habit's stored length (the default, on a fresh
 * install) passes through unchanged, and the Habits screen's editor changes it.
 *
 * It enters by rising [ENTRANCE_RISE] into place as it fades in, the typed tour's rising lines carried
 * on into the step that follows them; once per showing, kept across rotation, and not at all with
 * animations off.
 *
 * [entry] is keyed by the caller so a second unnamed habit — which nothing creates today — would get
 * fresh fields rather than inherit the first one's typing.
 */
@Composable
fun NameHabitScreen(
    entry: HabitEntry?,
    viewModel: HabitsViewModel,
    offerSignIn: Boolean,
    onSignIn: () -> Unit,
    onRestore: (() -> Unit)?,
) {
    // With nothing active every minute is free, so the default is the free one.
    val form = rememberHabitForm(
        initialName = "",
        initialMinute = entry?.reminderMinute ?: NudgeSchedule.DEFAULT_MINUTE,
        initialSnoozeMinutes = entry?.snoozeMinutes ?: NudgeConfig.DEFAULT_SNOOZE_MINUTES,
        nameProblem = { viewModel.nameProblem(it, entry?.habit?.id) },
        timeClash = { viewModel.timeClash(it, entry?.habit?.uuid) },
        onSave = { name, minute, snooze, onResult ->
            viewModel.save(entry?.habit?.id, name, minute, snooze) { onResult(it.problem) }
        },
    )

    val bodyRes = if (entry == null) R.string.name_habit_start_over_body else R.string.name_habit_body

    // The examples cycle on the icon alone; the name field below stays empty until typed into.
    val example = cyclingHabitExample()

    val animated = animationsEnabled()
    var entered by rememberSaveable { mutableStateOf(false) }
    val entrance = remember { Animatable(if (entered || !animated) 1f else 0f) }
    LaunchedEffect(animated) {
        if (animated && !entered) {
            entrance.animateTo(1f, tween(CROSSFADE_MS, easing = FastOutSlowInEasing))
        } else {
            entrance.snapTo(1f)
        }
        entered = true
    }
    val rise = with(LocalDensity.current) { ENTRANCE_RISE.toPx() }

    ConstrainedContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .dismissKeyboardOnTap()
                .safeDrawingPadding()
                .imePadding()
                .graphicsLayer {
                    alpha = entrance.value
                    translationY = rise * (1f - entrance.value)
                },
        ) {
            // The other way in, if any, floats over the message's foot rather than taking height from
            // it, so the anchor measures the same area whichever form the page takes; the message ends
            // in room to scroll its fields clear of it. It fades out while the keyboard is up, and the
            // room keeps its last measured height, so the fields hold still as it goes and comes back.
            var otherWayInHeight by remember { mutableStateOf(0.dp) }
            val keyboardUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            Box(modifier = Modifier.weight(1f)) {
                FullScreenMessage(
                    icon = { HabitExampleIcon(example) },
                    title = stringResource(R.string.name_habit_title),
                    message = stringResource(bodyRes),
                    anchorTop = true,
                    actions = {
                        Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
                        HabitFields(
                            form = form,
                            style = HabitFieldsStyle.Title,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(modifier = Modifier.height(otherWayInHeight))
                    },
                )
                val density = LocalDensity.current
                val otherWayIn = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = Spacing.Xl)
                    .onSizeChanged { size ->
                        // Hidden, the door measures 0; the room keeps the height it had.
                        if (size.height > 0) otherWayInHeight = with(density) { size.height.toDp() } + Spacing.Xl
                    }
                val door: Pair<Int, () -> Unit>? = when {
                    offerSignIn -> R.string.first_run_sign_in to onSignIn
                    onRestore != null -> R.string.name_habit_restore to onRestore
                    else -> null
                }
                if (door != null) {
                    val fade = if (animated) tween<Float>(CROSSFADE_MS) else snap()
                    // Named in full: inside the Column, the bare name resolves to ColumnScope's variant.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !keyboardUp,
                        modifier = otherWayIn,
                        enter = fadeIn(fade),
                        exit = fadeOut(fade),
                    ) {
                        Button.Ghost(onClick = door.second) { UnderlinedLabel(stringResource(door.first)) }
                    }
                }
            }
            // Pinned below the scrolling message, where the tour's button was a moment ago, and carried
            // above the keyboard by the column's imePadding: the other way in, if any, 24 above it, as
            // the gate's Not now.
            FullScreenAction(text = stringResource(R.string.name_habit_continue), onClick = form::save)
        }
    }
}

/**
 * The other way in's label, underlined [UNDERLINE_GAP] below each line's baseline in a [HAIRLINE] of
 * the label's own colour, clear of descenders, where a text decoration's underline would touch them.
 */
@Composable
private fun UnderlinedLabel(text: String) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        onTextLayout = { layout = it },
        modifier = Modifier
            .padding(bottom = UNDERLINE_GAP)
            .drawBehind {
                val drawn = layout ?: return@drawBehind
                val color = drawn.layoutInput.style.color
                if (!color.isSpecified) return@drawBehind
                val stroke = HAIRLINE.toPx()
                for (line in 0 until drawn.lineCount) {
                    val y = drawn.getLineBaseline(line) + UNDERLINE_GAP.toPx() - stroke / 2
                    drawLine(color, Offset(drawn.getLineLeft(line), y), Offset(drawn.getLineRight(line), y), stroke)
                }
            },
    )
}

/** The underline's distance below the baseline: `Spacing.S`, clear of the label's descenders. */
private val UNDERLINE_GAP = Spacing.S

/** How far the step rises into place as it enters: `Spacing.Xxl`, the distance the tour's lines rise out. */
private val ENTRANCE_RISE = Spacing.Xxl
