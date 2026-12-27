package com.checkin.app.ui.presence

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.Cross
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.LockOutline
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.ui.components.AppIconButton
import com.checkin.app.ui.components.CONTENT_MAX_WIDTH
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.CheckInAppTheme
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.theme.SparkColorScope
import com.checkin.app.ui.theme.SparkDark

/**
 * The check as drawn: [camera] full-bleed, the viewfinder following [face] over it, the status scrim,
 * the dismiss control, and a card saying how the check stands. [cameraUsable] is null until asked.
 */
@Composable
internal fun PresenceCheckContent(
    title: String,
    stage: GateStage,
    cameraUsable: Boolean?,
    face: FaceBox?,
    searchTimedOut: Boolean,
    errorMessage: String?,
    fallback: DeviceUnlockFallback,
    onDismiss: () -> Unit,
    camera: @Composable (Modifier) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SparkTheme.colors.background),
    ) {
        camera(Modifier.fillMaxSize())

        // Not over a camera that cannot look, where a breathing viewfinder would promise a search
        // that is not happening; a device-unlock pass there still shows its confirmation.
        if (cameraUsable != false || stage != GateStage.LOOKING) {
            SparkColorScope(transform = { SparkDark }, darkPalette = true) {
                PresenceViewfinder(stage = stage, face = face, modifier = Modifier.fillMaxSize())
            }
        }

        // The status scrim: night paper at `overlayDim` behind the status bar, so its light icons
        // read over a preview that may be a white wall.
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(SparkDark.background.copy(alpha = OVERLAY_DIM_ALPHA)),
        )

        OverPreview(
            shape = SparkTheme.shapes.full,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = SCREEN_GUTTER, top = Spacing.L),
        ) {
            AppIconButton(
                icon = LeboncoinIcons.Cross,
                contentDescription = stringResource(R.string.presence_dismiss),
                onClick = onDismiss,
            )
        }

        OverPreview(
            shape = SparkTheme.shapes.large,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .widthIn(max = CONTENT_MAX_WIDTH)
                .fillMaxWidth()
                .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = Spacing.L),
        ) {
            GateCard(
                title = title,
                passed = stage != GateStage.LOOKING,
                cameraUsable = cameraUsable,
                searchTimedOut = searchTimedOut,
                errorMessage = errorMessage,
                fallback = fallback,
            )
        }
    }
}

/** What the check is for and how it stands, each line announced as it changes, over the fallback's button. */
@Composable
private fun GateCard(
    title: String,
    passed: Boolean,
    cameraUsable: Boolean?,
    searchTimedOut: Boolean,
    errorMessage: String?,
    fallback: DeviceUnlockFallback,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.L),
        verticalArrangement = Arrangement.spacedBy(Spacing.M),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            color = SparkTheme.colors.onBackground,
            style = LocalAppTypography.current.titleMedium,
            textAlign = TextAlign.Center,
        )

        if (passed) StatusLine(stringResource(R.string.presence_face_detected), SparkTheme.colors.main)

        errorMessage?.let { StatusLine(it, SparkTheme.colors.error) }

        // Neither line outlives the pass: device unlock passes on a camera that cannot look.
        if (cameraUsable == false && !passed) {
            StatusLine(
                stringResource(
                    if (fallback.usable) R.string.presence_unsupported else R.string.presence_unsupported_no_unlock,
                ),
                SparkTheme.colors.onBackgroundVariant,
            )
        } else if (!passed) {
            // What the screen says while it looks. Shown from the moment the gate opens rather
            // than from the first capture result, because a camera still being opened is a camera
            // that has not found anyone either — and the alternative is a bare preview that
            // states nothing at all for as long as the bind takes. It changes with the wait
            // running out, so the button that appears then is explained rather than simply there, and
            // names the screen lock when that button is the route to set one up.
            StatusLine(
                stringResource(
                    when {
                        !searchTimedOut -> R.string.presence_looking
                        fallback.usable -> R.string.presence_looking_slow
                        else -> R.string.presence_looking_slow_no_unlock
                    },
                ),
                SparkTheme.colors.onBackgroundVariant,
            )
        }

        if (fallback.offered) FallbackButton(fallback)
    }
}

/** One line of the card in `body2`, announced to TalkBack as it changes. */
@Composable
private fun StatusLine(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        style = SparkTheme.typography.body2,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun FallbackButton(fallback: DeviceUnlockFallback) {
    if (fallback.usable) {
        // Spark draws a button's icon with no description: the label conveys the action.
        Button.Tertiary(
            onClick = fallback.onUnlock,
            text = stringResource(R.string.biometric_use_device_unlock),
            icon = SparkIcon.Vector(Icons.Outlined.Fingerprint),
        )
    } else {
        // The fallback the message names does not exist yet. Handing the user the screen
        // that creates it keeps the check gated without leaving only Dismiss — and since
        // check-out is as gated as check-in, a dead end here would leave the session open
        // until the day boundary wrote a full day onto a row nothing can edit.
        Button.Tertiary(
            onClick = fallback.onSetUp,
            text = stringResource(R.string.presence_set_up_screen_lock),
            icon = LeboncoinIcons.LockOutline,
        )
    }
}

/**
 * A pocket of the dark scheme on a night-paper panel, for anything drawn over the camera preview.
 *
 * The preview is whatever the front camera sees, so it can be a white wall in either theme, and text
 * in the page's colours has nothing fixed to stand on. Inside, every colour is the dark scheme's, so
 * the hint, the error, the outlined fallback button and the dismiss mark stay light on dark whatever
 * the theme, and the panel is that scheme's own `background` (night paper). [OVERLAY_PANEL_ALPHA] is
 * sized for the worst case, the panel over pure white, and the vermilion error text is what sets it.
 */
@Composable
private fun OverPreview(shape: Shape, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    SparkColorScope(transform = { SparkDark }, darkPalette = true) {
        Box(modifier = modifier.background(SparkTheme.colors.background.copy(alpha = OVERLAY_PANEL_ALPHA), shape)) {
            content()
        }
    }
}

/**
 * The `overlayPanel` opacity. Night paper at this alpha over pure white is #151F36. On it the dark
 * scheme reads at 4.52:1 for the error's vermilion, 12.98:1 for the cream text and the dismiss mark,
 * 7.52:1 for the muted hint and 7.08:1 for brass, against 4.5:1 for text, and the fallback button's
 * outline still clears 3:1. Over anything darker than white, every figure only rises.
 */
private const val OVERLAY_PANEL_ALPHA = 0.97f

@Preview(name = "English")
@Preview(name = "Arabic", locale = "ar")
@Preview(name = "2x font", fontScale = 2f)
@Composable
private fun PresenceCheckContentPreview() {
    CheckInAppTheme {
        PresenceCheckContent(
            title = stringResource(R.string.check_in),
            stage = GateStage.LOOKING,
            cameraUsable = true,
            face = null,
            searchTimedOut = true,
            errorMessage = null,
            fallback = DeviceUnlockFallback(offered = true, usable = true, onUnlock = {}, onSetUp = {}),
            onDismiss = {},
            camera = {},
        )
    }
}
