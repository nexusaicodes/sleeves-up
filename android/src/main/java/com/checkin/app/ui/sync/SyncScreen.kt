package com.checkin.app.ui.sync

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.buttons.Secondary
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.components.textfields.TextField
import com.checkin.app.R
import com.checkin.app.sync.SetupStep
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.screenContentPadding
import com.checkin.app.ui.sync.SyncViewModel.Problem
import com.checkin.app.ui.theme.LocalAppTypography

/** The Sync screen: one step of the setup flow at a time, then sync's own controls. */
@Composable
fun SyncScreen(innerPadding: PaddingValues, viewModel: SyncViewModel = viewModel(factory = SyncViewModel.Factory)) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }
    if (!state.loaded) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(screenContentPadding(innerPadding)),
        verticalArrangement = Arrangement.spacedBy(Spacing.L),
    ) {
        when (state.progress.step) {
            SetupStep.EMAIL -> EmailStep(state.busy, viewModel::submitEmail)
            SetupStep.CODE -> CodeStep(state, viewModel::submitCode, viewModel::changeEmail)
            SetupStep.PURCHASE -> PurchaseStep(state, viewModel::buy, viewModel::restore)
            SetupStep.CREATE_KEY -> CreateKeyStep(state, viewModel::confirmKeySaved)
            SetupStep.ENTER_KEY -> EnterKeyStep(state.busy, viewModel::submitKey)
            SetupStep.MERGE_PREVIEW -> MergeStep(state, viewModel::confirmMerge)
            SetupStep.DONE -> OnStep(state, viewModel::syncNow)
        }
        state.problem?.let { ProblemLine(it) }
        if (state.progress.step != SetupStep.EMAIL) {
            Button.Tertiary(
                onClick = viewModel::turnOff,
                text = stringResource(
                    if (state.progress.step ==
                        SetupStep.DONE
                    ) {
                        R.string.sync_turn_off
                    } else {
                        R.string.action_cancel
                    },
                ),
                enabled = !state.busy,
            )
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = LocalAppTypography.current.headlineSmall)

@Composable
private fun Body(text: String) = Text(text, style = SparkTheme.typography.body1)

@Composable
private fun EmailStep(busy: Boolean, onSubmit: (String) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    Title(stringResource(R.string.sync_email_title))
    Body(stringResource(R.string.sync_email_body))
    TextField(
        value = email,
        onValueChange = { email = it },
        modifier = Modifier.fillMaxWidth(),
        label = stringResource(R.string.sync_email_label),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
    )
    Button.Primary(
        onClick = { onSubmit(email) },
        text = stringResource(R.string.sync_send_code),
        enabled = !busy && '@' in email,
    )
}

@Composable
private fun CodeStep(state: SyncViewModel.UiState, onSubmit: (String) -> Unit, onChangeEmail: () -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    Body(stringResource(R.string.sync_code_body, state.progress.email.orEmpty()))
    TextField(
        value = code,
        onValueChange = { typed -> code = typed.filter(Char::isDigit).take(CODE_LENGTH) },
        modifier = Modifier.fillMaxWidth(),
        label = stringResource(R.string.sync_code_label),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    Button.Primary(
        onClick = { onSubmit(code) },
        text = stringResource(R.string.sync_sign_in),
        enabled = !state.busy && code.length == CODE_LENGTH,
    )
    Button.Secondary(onClick = onChangeEmail, text = stringResource(R.string.sync_change_email), enabled = !state.busy)
}

@Composable
private fun PurchaseStep(state: SyncViewModel.UiState, onBuy: (android.app.Activity) -> Unit, onRestore: () -> Unit) {
    val activity = LocalActivity.current
    Title(stringResource(R.string.sync_purchase_title))
    Body(stringResource(R.string.sync_purchase_body))
    if (state.pending) Body(stringResource(R.string.sync_pending))
    Button.Primary(
        onClick = { activity?.let(onBuy) },
        text = state.price?.let { stringResource(R.string.sync_buy, it) } ?: stringResource(R.string.sync_buy_unpriced),
        enabled = !state.busy && activity != null,
    )
    Button.Secondary(onClick = onRestore, text = stringResource(R.string.sync_restore), enabled = !state.busy)
}

@Composable
private fun CreateKeyStep(state: SyncViewModel.UiState, onSaved: () -> Unit) {
    Title(stringResource(R.string.sync_key_title))
    Body(stringResource(R.string.sync_key_body))
    // Latin and left to right whatever the app's language, so it reads in the order it is typed.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Text(state.recoveryKey.orEmpty(), style = SparkTheme.typography.body1)
    }
    Button.Primary(onClick = onSaved, text = stringResource(R.string.sync_key_saved), enabled = !state.busy)
}

@Composable
private fun EnterKeyStep(busy: Boolean, onSubmit: (String) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    Title(stringResource(R.string.sync_enter_key_title))
    Body(stringResource(R.string.sync_enter_key_body))
    TextField(
        value = typed,
        onValueChange = { typed = it },
        modifier = Modifier.fillMaxWidth(),
        label = stringResource(R.string.sync_enter_key_label),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
    )
    Button.Primary(
        onClick = { onSubmit(typed) },
        text = stringResource(R.string.sync_continue),
        enabled = !busy && typed.isNotBlank(),
    )
}

@Composable
private fun MergeStep(state: SyncViewModel.UiState, onMerge: () -> Unit) {
    Title(stringResource(R.string.sync_preview_title))
    state.preview?.let { preview ->
        Body(
            stringResource(
                R.string.sync_preview_body,
                pluralStringResource(R.plurals.sync_preview_sessions, preview.newSessions, preview.newSessions),
                pluralStringResource(R.plurals.sync_preview_habits, preview.newHabits, preview.newHabits),
            ),
        )
    }
    Button.Primary(onClick = onMerge, text = stringResource(R.string.sync_merge), enabled = !state.busy)
}

@Composable
private fun OnStep(state: SyncViewModel.UiState, onSyncNow: () -> Unit) {
    Title(stringResource(R.string.sync_on_title))
    state.progress.email?.let { Body(stringResource(R.string.sync_on_body, it)) }
    Button.Secondary(onClick = onSyncNow, text = stringResource(R.string.sync_now), enabled = !state.busy)
}

@Composable
private fun ProblemLine(problem: Problem) {
    val text = when (problem) {
        Problem.UNREACHABLE -> R.string.sync_problem_unreachable
        Problem.BAD_CODE -> R.string.sync_problem_bad_code
        Problem.CODE_EXPIRED -> R.string.sync_problem_code_expired
        Problem.BAD_KEY -> R.string.sync_problem_bad_key
        Problem.WRONG_KEY -> R.string.sync_problem_wrong_key
        Problem.NOT_PAID -> R.string.sync_problem_not_paid
        Problem.PURCHASE_FAILED -> R.string.sync_problem_purchase_failed
        Problem.UPDATE_NEEDED -> R.string.sync_problem_update_needed
    }
    Text(stringResource(text), style = SparkTheme.typography.body2, color = SparkTheme.colors.error)
}

private const val CODE_LENGTH = 6
