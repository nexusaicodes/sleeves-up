package com.checkin.app.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.Refresh
import com.adevinta.spark.icons.SparkIcon
import com.adevinta.spark.icons.TagOutline
import com.checkin.app.R
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.Spacing

/**
 * What sync is, ahead of its sign-in: one page saying what it does, how the record is treated and what
 * it costs, all before an email is asked for. Shown each time the Sync screen opens on the email step,
 * so it stands until an email is set up; never on first run's sign-in, whose naming page already said
 * what this is. The cost line states the Play price when the store answers, and the one-time purchase
 * alone when it does not. iOS: `SyncIntroView`.
 *
 * Get started is the one way on, with or without an account: the email step signs in to one or starts
 * one, so a second door would lead to the same place.
 */
@Composable
internal fun SyncIntro(price: String?, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val cost = price?.let { stringResource(R.string.sync_intro_price, it) }
        ?: stringResource(R.string.sync_intro_price_unknown)
    Column(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            FullScreenMessage(
                icon = { MessageIcon(SparkIcon.Vector(Icons.Outlined.Devices)) },
                title = stringResource(R.string.sync_intro_title),
                message = null,
                anchorTop = true,
                actions = {
                    Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.L)) {
                        IntroLine(LeboncoinIcons.Refresh, stringResource(R.string.sync_intro_devices))
                        IntroLine(SparkIcon.Vector(Icons.Outlined.Shield), stringResource(R.string.sync_intro_private))
                        IntroLine(LeboncoinIcons.TagOutline, cost)
                    }
                },
            )
        }
        FullScreenAction(text = stringResource(R.string.welcome_start), onClick = onFinished)
    }
}

/** One of the page's lines: its icon beside the first line of its text, which wraps clear of it. */
@Composable
private fun IntroLine(icon: SparkIcon, text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.M)) {
        Icon(sparkIcon = icon, contentDescription = null, tint = SparkTheme.colors.main)
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.onBackgroundVariant,
        )
    }
}
