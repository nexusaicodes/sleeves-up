package com.checkin.app.ui.sync

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Secondary
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.ui.about.ExternalLinks
import com.checkin.app.ui.about.Feedback
import com.checkin.app.ui.about.feedbackDraft
import com.checkin.app.ui.components.AppIconButton
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.HabitExampleIcon
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.cyclingHabitExample

/**
 * First run's sign-in, begun from the naming page: the Sync screen's email, code and purchase steps,
 * then the download of the account's record. The app opens only once that record is here.
 *
 * Until the download begins, Back (the button and the system gesture) returns to naming, signed out,
 * stopping any call under way: it is never held by one. From then on there is no way back and no
 * `BackHandler`: back leaves the app, and the join is owed again at the next launch. **Try again** is always offered; once [FEEDBACK_AFTER] attempts have
 * failed, **Send feedback** joins it.
 */
@Composable
fun JoinAccountScreen(viewModel: SyncViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }
    if (!state.loaded) return
    ConstrainedContent {
        if (state.downloading) {
            DownloadPage(state, onRetry = viewModel::retryDownload)
        } else {
            BackHandler(onBack = viewModel::leaveJoin)
            SignInSteps(state, viewModel)
        }
    }
}

/**
 * The email and code steps as the Sync screen's full-screen pages, and the purchase step as its list,
 * under the back arrow.
 */
@Composable
private fun SignInSteps(state: SyncViewModel.UiState, viewModel: SyncViewModel) {
    Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        AppIconButton(
            icon = AppIcons.Back,
            contentDescription = stringResource(R.string.join_back),
            onClick = viewModel::leaveJoin,
            // The arrow is drawn 12 inside its target, so its glyph stands on the 20 gutter.
            modifier = Modifier.padding(start = Spacing.S),
        )
        val page = Modifier.weight(1f)
        when (state.progress.step) {
            SetupStep.EMAIL -> EmailPage(state, viewModel::submitEmail, page)
            SetupStep.CODE -> CodePage(
                state,
                viewModel::submitCode,
                viewModel::resendCode,
                viewModel::changeEmail,
                page,
            )
            SetupStep.PURCHASE -> Column(
                modifier = page
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = MESSAGE_PADDING, vertical = Spacing.L),
                verticalArrangement = Arrangement.spacedBy(Spacing.L),
            ) {
                PurchaseStep(state, viewModel::buy, viewModel::restore)
                state.problem?.let { Problem(it, state.serverText()) }
            }
            // The download's own steps: drawn by the download page, never here.
            SetupStep.WORKING, SetupStep.MERGE_PREVIEW, SetupStep.DONE -> Unit
        }
    }
}

@Composable
private fun DownloadPage(state: SyncViewModel.UiState, onRetry: () -> Unit) {
    val context = LocalContext.current
    val feedbackLabel = stringResource(R.string.about_feedback)
    // Said on the page itself: there is no snackbar host above first run.
    var noEmailApp by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        FullScreenMessage(
            // The naming page's cycling habits, never a spinner: nothing in the app is a progress mark.
            icon = { HabitExampleIcon(cyclingHabitExample()) },
            title = stringResource(R.string.join_download_title),
            message = stringResource(R.string.join_download_body),
            modifier = Modifier.weight(1f),
            actions = {
                state.problem?.let {
                    Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
                    Problem(it, state.serverText(), centred = true)
                }
                // A failed purchase brings its own Send feedback.
                if (state.downloadFailures >= FEEDBACK_AFTER &&
                    state.problem != SyncViewModel.Problem.PURCHASE_FAILED
                ) {
                    Spacer(modifier = Modifier.height(Spacing.L))
                    Button.Secondary(
                        onClick = {
                            if (!ExternalLinks.sendFeedback(context, feedbackDraft())) {
                                ExternalLinks.copyToClipboard(context, label = feedbackLabel, text = Feedback.ADDRESS)
                                noEmailApp = true
                            }
                        },
                        text = feedbackLabel,
                    )
                    if (noEmailApp) {
                        Spacer(modifier = Modifier.height(Spacing.S))
                        Text(
                            text = stringResource(R.string.about_no_email_app, Feedback.ADDRESS),
                            style = SparkTheme.typography.body2,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            },
        )
        // Pressed while a try is under way, it does nothing: the screen takes one step at a time.
        FullScreenAction(text = stringResource(R.string.join_retry), onClick = onRetry)
    }
}

/** Failed attempts before Send feedback is offered: the first try and three retries. */
private const val FEEDBACK_AFTER = 4
