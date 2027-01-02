package com.checkin.app.ui.welcome

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Face
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.ui.components.BrandGrid
import com.checkin.app.ui.components.CROSSFADE_MS
import com.checkin.app.ui.components.HERO_ICON_SIZE
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.presence.BREATH_MS
import com.checkin.app.ui.presence.BREATH_SCALE
import com.checkin.app.ui.presence.FACE_PADDING
import com.checkin.app.ui.presence.LOOKING_ALPHA
import com.checkin.app.ui.presence.PresenceCheckRules
import com.checkin.app.ui.presence.RELEASED_SCALE
import com.checkin.app.ui.presence.STROKE_WIDTH
import com.checkin.app.ui.presence.brackets
import com.checkin.app.ui.theme.dayColor
import kotlin.math.PI
import kotlin.math.cos

/** The viewfinder panel's height, the reminder card's visual weight. */
private val PANEL_HEIGHT = 128.dp

/** How far in from the start edge the face glides as it arrives. */
private val FACE_GLIDE = 48.dp

/**
 * The presence check passing, in the order the gate plays it, inside a panel of raised paper that
 * fades in the moment the reminder card has gone: the brackets breathe in the middle, looking; a face
 * glides in from the start edge and they follow it, close onto it and keep breathing round it for the
 * gate's shortest look, scanning; then ([GlimpseStage.LOCK_AT_MS]) they turn brass, then widen and fade as the face goes, and the brand mark
 * settles in brass where it was, which is the gate's own confirmation. All of it before the line
 * types; the mark then breathes while it does, and stays until the line rises out. Every timing is the
 * gate's or the tour's; standing [still], the panel holds the settled mark.
 */
@Composable
internal fun PresenceGlimpse(frame: () -> GlimpseStage.PresenceFrame, still: Boolean = false) {
    val time = remember(frame, still) {
        if (still) GlimpseTime.Settled else GlimpseTime(lockAtMs = GlimpseStage.LOCK_AT_MS) { frame().clockMs }
    }
    val looking = SparkTheme.colors.main.copy(alpha = LOOKING_ALPHA)
    val locked = dayColor()
    val glide = with(LocalDensity.current) { FACE_GLIDE.toPx() }
    // The face enters from the start edge, which is the right under right-to-left.
    val from = if (LocalLayoutDirection.current == LayoutDirection.Rtl) glide else -glide
    // The brass beat comes first; the face goes and the mark arrives only once it has shown.
    val releaseAt = time.lockAtMs + PresenceCheckRules.BRASS_MS
    val passed by remember(time) { derivedStateOf { time.elapsedMs() >= releaseAt } }
    val crossfade = CROSSFADE_MS.toLong()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(PANEL_HEIGHT)
            .graphicsLayer {
                val presence = frame()
                alpha = if (presence.shown) FastOutSlowInEasing.transform(presence.panelIn) else 0f
            }
            .background(SparkTheme.colors.backgroundVariant, SparkTheme.shapes.large)
            .drawWithContent {
                drawContent()
                val release = FastOutSlowInEasing.transform(
                    time.progress(releaseAt, PresenceCheckRules.LOCK_MS),
                )
                if (release >= 1f) return@drawWithContent
                val entered = FastOutSlowInEasing.transform(time.progress(0L, crossfade))
                // The brackets find the face halfway through its arrival and close onto it.
                val found = FastOutSlowInEasing.transform(time.progress(crossfade / 2, PresenceCheckRules.LOCK_MS))
                val lock = time.progress(time.lockAtMs, PresenceCheckRules.BRASS_MS)

                val idleSide = size.height - 2 * Spacing.M.toPx()
                val faceSide = HERO_ICON_SIZE.toPx() * (1 + 2 * FACE_PADDING)
                val faceCentre = Offset(center.x + from * (1f - entered), center.y)
                val frame = Rect(
                    center = Offset(lerp(center.x, faceCentre.x, found), center.y),
                    radius = lerp(idleSide, faceSide, found) / 2,
                )
                // The gate's breath, one cycle every two BREATH_MS, kept up round the face they have
                // found, scanning it, until they lock.
                val phase = (time.elapsedMs() % (2L * BREATH_MS)).toFloat() / BREATH_MS
                val breath = 1f + (BREATH_SCALE - 1f) * (1f - cos(phase * PI.toFloat())) / 2f * (1f - lock)
                val colour = lerp(looking, locked, lock)
                scale(breath * lerp(1f, RELEASED_SCALE, release), pivot = frame.center) {
                    brackets(frame, colour.copy(alpha = colour.alpha * (1f - release)), STROKE_WIDTH.toPx())
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            sparkIcon = SparkIcon.Vector(Icons.Outlined.Face),
            contentDescription = null,
            modifier = Modifier
                .size(HERO_ICON_SIZE)
                .graphicsLayer {
                    val entered = FastOutSlowInEasing.transform(time.progress(0L, crossfade))
                    translationX = from * (1f - entered)
                    alpha = entered * (1f - time.progress(releaseAt, PresenceCheckRules.LOCK_MS))
                },
            tint = SparkTheme.colors.onBackgroundVariant,
        )
        if (passed) {
            BrandGrid(
                size = HERO_ICON_SIZE,
                color = locked,
                settle = !still,
                modifier = Modifier.graphicsLayer {
                    val breath = 1f + (BREATH_SCALE - 1f) * frame().idle.wave()
                    scaleX = breath
                    scaleY = breath
                },
            )
        }
    }
}
