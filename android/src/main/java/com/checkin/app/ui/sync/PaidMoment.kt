package com.checkin.app.ui.sync

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutBack
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.PremiumFill
import com.adevinta.spark.icons.Refresh
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.components.BrandGridMotion
import com.checkin.app.ui.components.CELEBRATION_MARK_SIZE
import com.checkin.app.ui.components.CROSSFADE_MS
import com.checkin.app.ui.components.MESSAGE_PADDING
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.PaidMomentMotion
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.components.cyclingIndex
import com.checkin.app.ui.components.paidEdge
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.theme.dayColor
import kotlinx.coroutines.delay

/**
 * The moment after paying: a brass-edged card with the crown, on the timeline of [PaidMomentMotion],
 * ahead of the email page. It starts once the store's sheet is off the screen, and a tap ends it. With
 * animations off it stands still for as long as it would have taken to read.
 */
@Composable
internal fun PaidMoment(onDone: () -> Unit, modifier: Modifier = Modifier) {
    val animated = animationsEnabled()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val done by rememberUpdatedState(onDone)
    val cursor = remember(animated) { Animatable(if (animated) 0f else PaidMomentMotion.LEAVES_AT_MS.toFloat()) }
    LaunchedEffect(animated) {
        lifecycle.withResumed { }
        if (animated) {
            cursor.animateTo(
                PaidMomentMotion.TOTAL_MS.toFloat(),
                tween(PaidMomentMotion.TOTAL_MS, easing = LinearEasing),
            )
        } else {
            delay(PaidMomentMotion.LEAVES_AT_MS.toLong())
        }
        done()
    }
    val words = stringResource(R.string.sync_paid_moment)
    BoxWithConstraints(
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDone,
            )
            .clearAndSetSemantics {
                contentDescription = words
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        // A phone turned sideways has no height for the crown above the words.
        val sideBySide = maxHeight < maxWidth
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MESSAGE_PADDING, vertical = if (sideBySide) Spacing.L else MESSAGE_PADDING),
            contentAlignment = Alignment.Center,
        ) {
            PaidCard(words, sideBySide, elapsedMs = { cursor.value })
        }
    }
}

/** The card itself, as it stands [elapsedMs] into [PaidMomentMotion]: the crown over [words], or beside them. */
@Composable
private fun PaidCard(words: String, sideBySide: Boolean, elapsedMs: () -> Float) {
    val card = Modifier
        .graphicsLayer {
            val entering = FastOutSlowInEasing.transform(PaidMomentMotion.card(elapsedMs()))
            val leaving = FastOutSlowInEasing.transform(PaidMomentMotion.leaving(elapsedMs()))
            alpha = entering * (1f - leaving)
            translationY = Spacing.Xxl.toPx() * (1f - entering - leaving)
        }
        .fillMaxWidth()
        .clip(SparkTheme.shapes.large)
        .background(SparkTheme.colors.backgroundVariant)
        .paidEdge(SparkTheme.shapes.large)
        .padding(Spacing.Xxl)
    val content = @Composable {
        Icon(
            sparkIcon = LeboncoinIcons.PremiumFill,
            contentDescription = null,
            tint = dayColor(),
            modifier = Modifier
                .size(CELEBRATION_MARK_SIZE)
                .graphicsLayer {
                    val progress = PaidMomentMotion.crown(elapsedMs())
                    val grown = BrandGridMotion.MIN_SCALE +
                        (1f - BrandGridMotion.MIN_SCALE) * EaseOutBack.transform(progress)
                    alpha = EaseOutCubic.transform(progress)
                    scaleX = grown
                    scaleY = grown
                },
        )
        Text(
            text = words,
            style = LocalAppTypography.current.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.risesIn { PaidMomentMotion.words(elapsedMs()) },
        )
    }
    if (sideBySide) {
        Row(
            modifier = card,
            horizontalArrangement = Arrangement.spacedBy(Spacing.Xl, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    } else {
        Column(
            modifier = card,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.Xl),
        ) { content() }
    }
}

/**
 * The paid email page's arrival: gives each of its [parts] the modifier that raises it into place, a beat
 * after the one above it. It plays once as the page opens; [plays] false, or animations off, draws it at rest.
 */
@Composable
internal fun rememberPaidArrival(parts: Int, plays: Boolean): (index: Int) -> Modifier {
    val animated = animationsEnabled()
    var arrived by rememberSaveable { mutableStateOf(!plays) }
    val end = PaidMomentMotion.arrivedMs(parts)
    val cursor = remember(animated) { Animatable(if (arrived || !animated) end.toFloat() else 0f) }
    LaunchedEffect(animated) {
        cursor.animateTo(end.toFloat(), tween(end, easing = LinearEasing))
        arrived = true
    }
    return { index -> Modifier.risesIn { PaidMomentMotion.partProgress(index, cursor.value) } }
}

/**
 * What was paid for, as the paid email page's mark: the crown, the devices and the sync arrows, each
 * crossfading into the next as the naming page's examples do. The arrows never turn, which would say wait.
 */
@Composable
internal fun PaidSymbols(modifier: Modifier = Modifier) {
    val symbols = listOf(
        LeboncoinIcons.PremiumFill,
        SparkIcon.Vector(Icons.Outlined.Devices),
        LeboncoinIcons.Refresh,
    )
    Crossfade(
        targetState = cyclingIndex(symbols.size),
        modifier = modifier,
        animationSpec = tween(CROSSFADE_MS),
        label = "paidSymbols",
    ) { index ->
        MessageIcon(symbols[index], tint = if (index == 0) dayColor() else SparkTheme.colors.main)
    }
}

/** Rises `Spacing.Xxl` into place while fading in, as the naming step enters. */
private fun Modifier.risesIn(progress: () -> Float): Modifier = graphicsLayer {
    val eased = FastOutSlowInEasing.transform(progress())
    alpha = eased
    translationY = Spacing.Xxl.toPx() * (1f - eased)
}
