package com.checkin.app.ui.navigation

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.bottomsheet.BottomSheet
import com.adevinta.spark.components.iconbuttons.IconButtonIntent
import com.adevinta.spark.components.iconbuttons.IconButtonSize
import com.adevinta.spark.components.iconbuttons.IconButtonTinted
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.ui.components.HAIRLINE
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.Spacing
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The bottom sheet the switcher and the archived habits share: Spark's modal sheet in its own shape,
 * colours and drag handle, untitled, heard by a screen reader as [name]. [content] is given `closeThen`,
 * which slides the sheet away, reports it closed and then acts, so what follows opens behind a closed
 * sheet, as a drag or a scrim tap leaves it. It acts once however often it is tapped, and not once the
 * sheet has left the screen, its scope cancelled, as a session started from the widget makes it.
 * [onDismiss] runs once the sheet has closed, however it closed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitDrawer(
    name: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(closeThen: (then: () -> Unit) -> Unit) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val closeThen: (then: () -> Unit) -> Unit = { then ->
        if (!closing) {
            closing = true
            scope.launch { sheetState.hide() }.invokeOnCompletion {
                if (scope.isActive) {
                    onDismiss()
                    then()
                }
            }
        }
    }

    BottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .semantics { paneTitle = name }
                .verticalScroll(rememberScrollState())
                .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = Spacing.S),
        ) {
            content(closeThen)
        }
    }
}

/** A [HabitDrawer]'s rows as one card: an outline and no fill, its rows undivided. */
@Composable
internal fun HabitDrawerCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = SparkTheme.shapes.large
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(HAIRLINE, SparkTheme.colors.outline, shape),
    ) {
        CompositionLocalProvider(LocalRowInset provides Spacing.L) { content() }
    }
}

/**
 * A drawer row's own button, beside a name that may have a tap of its own: Spark's small tinted icon
 * button, a 16dp glyph in a 32dp neutral circle inside a [MIN_TOUCH_TARGET] target, so the two read as
 * separate targets.
 */
@Composable
internal fun RowIconButton(icon: SparkIcon, contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.sizeIn(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET),
        contentAlignment = Alignment.Center,
    ) {
        IconButtonTinted(
            icon = icon,
            onClick = onClick,
            intent = IconButtonIntent.Neutral,
            size = IconButtonSize.Small,
            contentDescription = contentDescription,
        )
    }
}
