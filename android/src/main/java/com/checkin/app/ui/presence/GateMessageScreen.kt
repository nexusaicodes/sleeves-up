package com.checkin.app.ui.presence

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.Spacing

/**
 * Every full-screen stop the presence gate can make: the shared message, plus one primary action and
 * a way out.
 *
 * Laid out as the welcome tour's widget page is: the message scrolls above, the way out stands over
 * the primary action, and the action is pinned where the tour's and the naming step's are, so a gate
 * reached from first run keeps its button under the same thumb.
 *
 * The disclosure and the camera-recovery screen are the same words apart, and both are drawn from
 * here so a change to either lands on both.
 *
 * Every gate stop drawn here carries a **Not now** exit ([onDismiss]), so the gate is never a dead
 * end.
 */
@Composable
fun GateMessageScreen(
    icon: SparkIcon,
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConstrainedContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            FullScreenMessage(
                icon = { MessageIcon(icon) },
                title = title,
                message = message,
                modifier = Modifier.weight(1f),
            )
            Button.Ghost(
                onClick = onDismiss,
                text = stringResource(R.string.presence_gate_cancel),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(modifier = Modifier.height(Spacing.Xl))
            FullScreenAction(text = actionLabel, onClick = onAction)
        }
    }
}
