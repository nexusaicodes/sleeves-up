package com.checkin.app.ui.navigation

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.LockOutline
import com.adevinta.spark.icons.SparkIcon
import com.adevinta.spark.tokens.dim1
import com.checkin.app.R
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.habits.HabitsUiState
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * The habit switcher in the top bar: the habit every tab is showing, in the title's own type so the
 * bar reads as one line, and a swap mark saying a tap leads to the others. A tap calls [onOpen], which
 * raises the [HabitSwitcherSheet]: the habits to switch to, and a way on to managing them. It names
 * the selected habit and nothing else, since a figure beside it would invite comparing.
 *
 * **Locked while a session runs**, on every tab. There is one open session across all habits, so
 * the app is about the running habit until it is checked out of; the swap mark becomes a lock, the
 * name dims, and a tap calls [onLocked] to say why. The lock is the repository's too
 * ([com.checkin.app.data.repository.HabitRepository.select] refuses), so this is the explanation
 * rather than the enforcement.
 */
@Composable
internal fun HabitSwitcher(state: HabitsUiState, onOpen: () -> Unit, onLocked: () -> Unit) {
    val selected = state.selected ?: return
    val selectedName = selected.name ?: stringResource(R.string.habit_unnamed)
    val description = stringResource(R.string.habit_switcher_cd, selectedName)
    val locked = state.running != null

    // A ghost button draws in the ambient content colour, which in the top bar's actions slot is the
    // muted one, so the name and the mark take theirs explicitly: full ink while the switcher leads
    // somewhere, ink at dim1 while locked (5.2:1 on paper in light, 7.7:1 in dark). The locked
    // button stays enabled, because a tap is how it says why.
    val contentColor = if (locked) SparkTheme.colors.onSurface.dim1 else SparkTheme.colors.onSurface
    Button.Ghost(
        onClick = if (locked) onLocked else onOpen,
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Text(
            text = selectedName,
            style = LocalAppTypography.current.titleLarge,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = SWITCHER_NAME_MAX)
                .align(Alignment.CenterVertically),
        )
        Spacer(modifier = Modifier.width(Spacing.S))
        Icon(
            sparkIcon = if (locked) LeboncoinIcons.LockOutline else SparkIcon.Vector(Icons.Outlined.SwapHoriz),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
    }
}

/** The switcher's name at its widest, leaving room for a tab title beside it; a longer name ellipsizes. */
private val SWITCHER_NAME_MAX = 160.dp
