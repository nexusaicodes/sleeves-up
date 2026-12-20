package com.checkin.app.ui.components

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import com.adevinta.spark.components.snackbars.SnackbarHostState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The app-level snackbar host, provided by the top-level scaffold so any screen can post messages. */
val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState> {
    error("LocalSnackbarHostState not provided")
}

/**
 * Posts plain messages to the app's snackbar host from the scaffold's own scope, so a message
 * outlives the screen that posted it: leaving a tab never cuts one short. A message already showing
 * or waiting is not queued again, so a repeated tap reads it once.
 */
@Stable
class AppMessages(private val hostState: SnackbarHostState, private val scope: CoroutineScope) {
    private val pending = mutableSetOf<String>()

    fun show(message: String) {
        if (!pending.add(message)) return
        scope.launch {
            try {
                hostState.showSnackbar(message)
            } finally {
                pending.remove(message)
            }
        }
    }
}

/** The scaffold's [AppMessages], beside [LocalSnackbarHostState]. */
val LocalAppMessages = staticCompositionLocalOf<AppMessages> {
    error("LocalAppMessages not provided")
}
