package com.checkin.app.ui.presence

/** The way through the check without the camera. */
internal class DeviceUnlockFallback(
    /** Whether its button shows. */
    val offered: Boolean,
    /** Whether the device can raise the prompt; otherwise the button is the route to set a screen lock up. */
    val usable: Boolean,
    val onUnlock: () -> Unit,
    val onSetUp: () -> Unit,
)
