package com.checkin.app.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager

/**
 * A tap on the screen's blank space puts the keyboard away, as the keyboard's own Done does: every
 * screen holding a text field carries it on its root. A tap a child answers (a field, a button) is
 * the child's alone, and a drag that scrolls is no tap.
 */
fun Modifier.dismissKeyboardOnTap(): Modifier = composed {
    val focusManager = LocalFocusManager.current
    pointerInput(focusManager) { detectTapGestures { focusManager.clearFocus() } }
}
