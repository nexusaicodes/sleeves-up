package com.checkin.app.ui.presence

/**
 * A face's rectangle in whatever space its producer names: the preview's pixels for the whole-face
 * rule ([PresenceCheckRules.wholeFaceVisible]) on both apps, and on Android the camera's active
 * array before it is mapped onto the preview.
 */
data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val area: Float get() = width * height
}
