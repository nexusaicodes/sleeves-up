package com.checkin.app.ui.sync

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.Refresh
import com.adevinta.spark.icons.SparkIcon
import com.adevinta.spark.icons.TagOutline
import com.checkin.app.R
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.UnderlinedLabel

/**
 * What sync is, ahead of its sign-in: one page saying what it does, how the record is treated and that
 * it is paid for once, then its two ways on. **Pay** opens the store's sheet, priced in the store's own
 * words for the reader's region; the email step follows, for the account that takes the purchase.
 * **Already paid? Sign in** goes straight to that step, so that someone who paid on another device or
 * store is not charged again. While a payment is pending there is nothing to pay, and the page says so.
 *
 * Shown each time the Sync screen opens on the email step, so it stands until an email is set up or the
 * store holds a purchase; never on first run's sign-in, whose naming page already said what this is.
 * iOS: `SyncIntroView`.
 */
@Composable
internal fun SyncIntro(
    state: SyncViewModel.UiState,
    onBuy: (Activity) -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current
    // The foot floats over the message rather than taking height from it, so the anchor measures the
    // same area as on the email page; the message ends in room to scroll clear of it.
    var footHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    Column(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            FullScreenMessage(
                icon = { MessageIcon(SparkIcon.Vector(Icons.Outlined.Devices)) },
                title = stringResource(R.string.sync_intro_title),
                message = null,
                anchorTop = true,
                actions = {
                    Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
                    IntroRows()
                    Spacer(modifier = Modifier.height(footHeight))
                },
            )
            IntroFoot(
                state = state,
                onSignIn = onSignIn,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { footHeight = with(density) { it.height.toDp() } },
            )
        }
        if (!state.pending) {
            FullScreenAction(
                text = when {
                    state.working == SyncViewModel.Action.BUY -> stringResource(R.string.sync_buying)
                    state.price != null -> stringResource(R.string.sync_intro_pay, state.price)
                    else -> stringResource(R.string.sync_intro_pay_unpriced)
                },
                onClick = { activity?.let(onBuy) },
                enabled = !state.busy && activity != null,
            )
        }
    }
}

@Composable
private fun IntroRows() {
    RowGroup {
        row {
            InfoRow(
                text = stringResource(R.string.sync_intro_devices),
                icon = LeboncoinIcons.Refresh,
                detail = stringResource(R.string.sync_intro_devices_detail),
            )
        }
        row {
            InfoRow(
                text = stringResource(R.string.sync_intro_private),
                icon = SparkIcon.Vector(Icons.Outlined.Shield),
                detail = stringResource(R.string.sync_intro_private_detail),
            )
        }
        row {
            InfoRow(
                text = stringResource(R.string.sync_intro_cost),
                icon = LeboncoinIcons.TagOutline,
                detail = stringResource(R.string.sync_intro_cost_detail),
            )
        }
    }
}

/** Above the action, on the page's paper: the store's problem or the pending payment, then the sign-in. */
@Composable
private fun IntroFoot(state: SyncViewModel.UiState, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SparkTheme.colors.background)
            .padding(start = MESSAGE_PADDING, end = MESSAGE_PADDING, top = Spacing.M, bottom = Spacing.Xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.M),
    ) {
        // Said alone, without the Send feedback it carries elsewhere: Pay, just below, is the way on.
        state.problem?.let {
            Text(
                text = stringResource(it.text),
                style = SparkTheme.typography.body2,
                color = SparkTheme.colors.error,
                textAlign = TextAlign.Center,
            )
        }
        if (state.pending) {
            Text(
                text = stringResource(R.string.sync_pending),
                style = SparkTheme.typography.body2,
                color = SparkTheme.colors.onBackgroundVariant,
                textAlign = TextAlign.Center,
            )
        }
        Button.Ghost(onClick = onSignIn, enabled = !state.busy) {
            UnderlinedLabel(stringResource(R.string.sync_intro_sign_in))
        }
    }
}
