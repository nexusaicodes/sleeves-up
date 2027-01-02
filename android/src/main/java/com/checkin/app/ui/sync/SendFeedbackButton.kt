package com.checkin.app.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Secondary
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.ui.about.ExternalLinks
import com.checkin.app.ui.about.Feedback
import com.checkin.app.ui.about.feedbackDraft
import com.checkin.app.ui.components.Spacing

/**
 * **Send feedback**, opening the draft in a mail app; with none, it copies the address and says so under
 * the button, since first run has no snackbar host.
 */
@Composable
internal fun SendFeedbackButton(centred: Boolean) {
    val context = LocalContext.current
    val label = stringResource(R.string.about_feedback)
    var noEmailApp by rememberSaveable { mutableStateOf(false) }
    Column(
        horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(Spacing.S),
    ) {
        Button.Secondary(
            onClick = {
                if (!ExternalLinks.sendFeedback(context, feedbackDraft())) {
                    ExternalLinks.copyToClipboard(context, label = label, text = Feedback.ADDRESS)
                    noEmailApp = true
                }
            },
            text = label,
        )
        if (noEmailApp) {
            Text(
                stringResource(R.string.about_no_email_app, Feedback.ADDRESS),
                style = SparkTheme.typography.body2,
                textAlign = if (centred) TextAlign.Center else TextAlign.Start,
            )
        }
    }
}
