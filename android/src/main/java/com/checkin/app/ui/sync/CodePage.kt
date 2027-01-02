package com.checkin.app.ui.sync

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.sync.SignInCode
import com.checkin.app.ui.components.CODE_BOX_HEIGHT
import com.checkin.app.ui.components.CODE_BOX_MAX_WIDTH
import com.checkin.app.ui.components.CodeShakeMotion
import com.checkin.app.ui.components.EMPHASIS
import com.checkin.app.ui.components.HAIRLINE
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.sync.SyncViewModel.Action
import com.checkin.app.ui.sync.SyncViewModel.Problem
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.theme.tabularFigures
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

/**
 * The code step, a full-screen page as the email's: six boxes, and the code signs in by itself once its
 * sixth digit is in, pasted or typed. A wrong code stays to be edited, and an expired one is cleared.
 * **Try again** is at the foot only while a whole code stands unsent for a reason that is not the code's.
 * **Use another email**, under the address, goes back a step; **Send a new code** counts down its wait.
 */
@Composable
internal fun CodePage(
    state: SyncViewModel.UiState,
    onSubmit: (String) -> Unit,
    onEdited: () -> Unit,
    onResend: () -> Unit,
    onChangeEmail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val code = rememberTextFieldState()
    // What the server said against these digits. It outlasts the state's own problem, which goes each time
    // the app is come back to, and the way to a right code is through the mail.
    var refusal by rememberSaveable { mutableStateOf<Problem?>(null) }
    var retrying by remember { mutableStateOf(false) }
    val signingIn = state.working == Action.SIGN_IN
    val problem = state.problem ?: refusal
    val refused = problem == Problem.BAD_CODE || problem == Problem.CODE_EXPIRED
    val canRetry = SignInCode.canRetry(
        code = code.text.toString(),
        isRefused = refused,
        isBusy = state.busy,
        needsUpdate = problem == Problem.UPDATE_NEEDED,
    )

    WatchCode(
        code = code,
        onEdited = {
            retrying = false
            refusal = null
            onEdited()
        },
        onComplete = onSubmit,
    )
    LaunchedEffect(state.problem) {
        if (refused) refusal = problem
        if (state.problem == Problem.CODE_EXPIRED) code.clearText()
    }
    FullScreenStep(
        icon = null,
        title = stringResource(R.string.sync_code_title),
        body = stringResource(R.string.sync_code_body, state.progress.email.orEmpty()),
        action = stringResource(if (signingIn) R.string.sync_signing_in else R.string.action_retry),
        actionEnabled = canRetry,
        onAction = {
            retrying = true
            onSubmit(code.text.toString())
        },
        modifier = modifier,
        actionShown = canRetry || (signingIn && retrying),
        fieldsGap = 0.dp,
    ) {
        Button.Ghost(
            onClick = {
                code.clearText()
                onChangeEmail()
            },
            text = stringResource(R.string.sync_change_email),
            enabled = !state.busy,
        )
        Spacer(modifier = Modifier.height(Spacing.S))
        Column(
            modifier = Modifier.keptInView(code, problem),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CodeBoxes(
                code = code,
                signingIn = signingIn,
                refused = refused,
                problem = problem?.textWith(state.message),
                modifier = Modifier.shakes(state.problem == Problem.BAD_CODE),
            )
            FieldNote(
                problem = problem,
                message = state.message,
                modifier = if (signingIn) {
                    Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                } else {
                    Modifier
                },
                hint = if (signingIn && !retrying) stringResource(R.string.sync_signing_in) else null,
            )
        }
        Spacer(modifier = Modifier.height(Spacing.S))
        ResendButton(
            state = state,
            onResend = {
                // The new code replaces the one these digits are from.
                code.clearText()
                refusal = null
                onResend()
            },
        )
    }
}

@Composable
private fun ResendButton(state: SyncViewModel.UiState, onResend: () -> Unit) {
    val wait = state.codeWaitFor(state.progress.email.orEmpty())
    Button.Ghost(
        onClick = onResend,
        text = when {
            state.working == Action.RESEND_CODE -> stringResource(R.string.sync_sending_code)
            wait > 0 -> codeWaitText(wait)
            else -> stringResource(R.string.sync_resend)
        },
        enabled = !state.busy && wait == 0,
    )
}

/**
 * Tells each change of [code] that leaves digits in it, then the sixth digit's arrival. A wrong code is so
 * sent again only once it is edited, and a page recreated with a code in it sends nothing. The cursor is
 * kept at the end, since the boxes show none.
 */
@Composable
private fun WatchCode(code: TextFieldState, onEdited: () -> Unit, onComplete: (String) -> Unit) {
    val edited by rememberUpdatedState(onEdited)
    val complete by rememberUpdatedState(onComplete)
    LaunchedEffect(code) {
        snapshotFlow { code.text.toString() }.drop(1).collect {
            if (it.isNotEmpty()) edited()
            if (it.length == SignInCode.LENGTH) complete(it)
        }
    }
    LaunchedEffect(code) {
        snapshotFlow { code.selection }.collect {
            if (it.collapsed && it.end != code.text.length) code.edit { placeCursorAtEnd() }
        }
    }
}

/**
 * The code as six boxes drawn over one text field, so that pasting, the keyboard's suggestion and a screen
 * reader meet a plain field. The field's own text, cursor and selection are never seen. Left to right in
 * every language, as the code is read. It takes focus on arrival.
 */
@Composable
private fun CodeBoxes(
    code: TextFieldState,
    signingIn: Boolean,
    refused: Boolean,
    problem: String?,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val locked by rememberUpdatedState(signingIn)
    val digitsOnly = remember { CodeDigits(locked = { locked }) }
    val label = stringResource(R.string.sync_code_label)
    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalTextSelectionColors provides TextSelectionColors(Color.Transparent, Color.Transparent),
    ) {
        BasicTextField(
            state = code,
            inputTransformation = digitsOnly,
            textStyle = SparkTheme.typography.body1.copy(color = Color.Transparent),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            interactionSource = interactionSource,
            cursorBrush = SolidColor(Color.Transparent),
            modifier = modifier
                .widthIn(max = CODE_BOX_MAX_WIDTH * SignInCode.LENGTH + Spacing.S * (SignInCode.LENGTH - 1))
                .fillMaxWidth()
                .focusRequester(focus)
                .semantics {
                    contentDescription = label
                    contentType = ContentType.SmsOtpCode
                    if (problem != null) error(problem)
                },
            decorator = { input ->
                Box(contentAlignment = Alignment.Center) {
                    Row(
                        modifier = Modifier.clearAndSetSemantics { },
                        horizontalArrangement = Arrangement.spacedBy(Spacing.S),
                    ) {
                        repeat(SignInCode.LENGTH) { index ->
                            CodeBox(
                                digit = code.text.getOrNull(index),
                                next = focused && index == code.text.length,
                                refused = refused,
                                muted = signingIn,
                            )
                        }
                    }
                    input()
                }
            },
        )
    }
}

/**
 * Scrolls the boxes and the line under them into view as the keyboard rises, a digit arrives or a
 * [problem] shows. The field by itself brings only its unseen cursor, which at a large text size leaves
 * the boxes cut off.
 */
@Composable
private fun Modifier.keptInView(code: TextFieldState, problem: Problem?): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(code, problem, density) {
        snapshotFlow { code.text.length to keyboard.getBottom(density) }.collectLatest { requester.bringIntoView() }
    }
    return bringIntoViewRequester(requester)
}

@Composable
private fun RowScope.CodeBox(digit: Char?, next: Boolean, refused: Boolean, muted: Boolean) {
    val edge = when {
        refused -> SparkTheme.colors.error
        next -> SparkTheme.colors.main
        else -> SparkTheme.colors.outline
    }
    Box(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = CODE_BOX_HEIGHT)
            .border(if (refused || next) EMPHASIS else HAIRLINE, edge, SparkTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = digit?.toString().orEmpty(),
            style = LocalAppTypography.current.headlineSmall.tabularFigures(),
            color = if (muted) SparkTheme.colors.onBackgroundVariant else SparkTheme.colors.onSurface,
            maxLines = 1,
        )
    }
}

/** Shakes sideways as [wrong] turns true, on the timeline of [CodeShakeMotion]; still with animations off. */
@Composable
private fun Modifier.shakes(wrong: Boolean): Modifier {
    val animated = animationsEnabled()
    val end = CodeShakeMotion.DURATION_MS
    val cursor = remember { Animatable(end.toFloat()) }
    // A page recreated over a wrong code has already shaken for it.
    var shaken by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(wrong) {
        if (wrong && !shaken && animated) {
            shaken = true
            cursor.snapTo(0f)
            cursor.animateTo(end.toFloat(), tween(end, easing = LinearEasing))
        }
        shaken = wrong
    }
    return graphicsLayer { translationX = Spacing.S.toPx() * CodeShakeMotion.offset(cursor.value) }
}

/**
 * Keeps what [SignInCode] takes as the code's digits, so a pasted "123 456" is the code. While [locked], the
 * code under way is not edited; a read-only field would put the keyboard away.
 */
private class CodeDigits(private val locked: () -> Boolean) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (locked()) return revertAllChanges()
        val digits = SignInCode.digitsOf(asCharSequence().toString())
        if (!asCharSequence().contentEquals(digits)) replace(0, length, digits)
    }
}
