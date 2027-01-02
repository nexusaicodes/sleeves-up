package com.checkin.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.adevinta.spark.ExperimentalSparkApi
import com.adevinta.spark.components.appbar.TopAppBar
import com.adevinta.spark.components.icons.IconSize
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * A detail screen's bar: the title start-aligned after the back arrow, padded out to the screen gutter,
 * since Spark's bar insets its slots by its own amounts: the arrow's glyph sits [SCREEN_GUTTER] from the
 * edge, as the content does, and the title follows the arrow's target at Spark's own spacing.
 */
// Spark's top bar is experimental, and its colour and scroll parameters are M3's experimental types.
@OptIn(ExperimentalSparkApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DetailTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { TopBarTitle(title) },
        navigationIcon = {
            AppIconButton(
                icon = AppIcons.Back,
                contentDescription = stringResource(R.string.nav_back),
                onClick = onBack,
                modifier = Modifier.padding(start = SCREEN_GUTTER - TOP_BAR_SLOT_INSET - BACK_GLYPH_INSET),
            )
        },
    )
}

/** A top bar's words: one line in `titleLarge`. */
@Composable
fun TopBarTitle(text: String) = Text(
    text,
    style = LocalAppTypography.current.titleLarge,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** Spark's top bar insets its navigation and actions slots this far from the edges. */
val TOP_BAR_SLOT_INSET = Spacing.Xs

/** How far an [AppIconButton]'s 24dp glyph sits inside its 48dp target. */
private val BACK_GLYPH_INSET = (MIN_TOUCH_TARGET - IconSize.Medium.size) / 2
