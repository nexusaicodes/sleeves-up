package com.checkin.app.ui.sync

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.components.DOT_SIZE
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.PageDots
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import kotlinx.coroutines.launch

/**
 * What sync is, ahead of its sign-in: three pages drawn as the welcome tour's message pages, swiped
 * or stepped with Next, then Get started opens the email step. Shown each time the Sync screen opens
 * on the email step, so it stands until an email is set up; never on first run's sign-in, whose
 * naming page already said what this is. The cost page states the Play price when the store answers,
 * and the one-time purchase alone when it does not. iOS: `SyncIntroView`.
 */
@Composable
internal fun SyncIntro(price: String?, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val cost = price?.let { stringResource(R.string.sync_intro_cost_priced, it) }
        ?: stringResource(R.string.sync_intro_cost_unpriced)
    val pages = listOf(
        IntroPage(
            Icons.Outlined.Devices,
            stringResource(R.string.sync_intro_devices_title),
            stringResource(R.string.sync_intro_devices_body),
        ),
        IntroPage(
            Icons.Outlined.Shield,
            stringResource(R.string.sync_intro_private_title),
            stringResource(R.string.sync_intro_private_body),
        ),
        IntroPage(
            Icons.Outlined.Sell,
            stringResource(R.string.sync_intro_cost_title),
            cost + " " + stringResource(R.string.sync_intro_covers),
        ),
    )
    val pagerState = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val animated = animationsEnabled()
    // The settled page, never `currentPage`, which flips mid-scroll: a double tap on Next would
    // otherwise skip the price page.
    val onLastPage = pagerState.settledPage == pages.lastIndex
    Column(modifier = modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f),
            // With animations off the swipe snaps, as the welcome tour's still pages do.
            flingBehavior = if (animated) {
                PagerDefaults.flingBehavior(state = pagerState)
            } else {
                PagerDefaults.flingBehavior(state = pagerState, snapAnimationSpec = tween(durationMillis = 0))
            },
        ) { index ->
            val page = pages[index]
            FullScreenMessage(
                icon = { MessageIcon(SparkIcon.Vector(page.icon)) },
                title = page.title,
                message = page.body,
                anchorTop = true,
                // What the dots take from the pages' height, which the email page after them keeps.
                anchorAllowance = DOT_SIZE + Spacing.Xl,
            )
        }
        PageDots(pageCount = pages.size, current = pagerState.currentPage)
        Spacer(modifier = Modifier.height(Spacing.Xl))
        FullScreenAction(
            text = stringResource(if (onLastPage) R.string.welcome_start else R.string.welcome_next),
            onClick = {
                if (onLastPage) {
                    onFinished()
                } else {
                    val next = pagerState.settledPage + 1
                    scope.launch {
                        if (animated) pagerState.animateScrollToPage(next) else pagerState.scrollToPage(next)
                    }
                }
            },
        )
    }
}

private class IntroPage(val icon: ImageVector, val title: String, val body: String)
