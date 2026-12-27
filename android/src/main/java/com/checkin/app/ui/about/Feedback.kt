package com.checkin.app.ui.about

import com.checkin.app.diagnostics.Failure
import java.net.URLEncoder

/** The subject and body handed to the user's mail app. */
data class FeedbackDraft(val subject: String, val body: String) {

    /** The `mailto:` link (RFC 6068) opening the whole draft: its address, subject and body. */
    val mailto: String
        get() = "mailto:${Feedback.ADDRESS}?subject=${encoded(subject)}&body=${encoded(body)}"

    /**
     * Percent-encoded. Java's `URLEncoder` writes a space as `+`, which a `mailto:` link means
     * literally, so it becomes `%20`; a line break is `%0D%0A`, as the link's standard asks.
     */
    private fun encoded(text: String) = URLEncoder.encode(text.replace("\n", "\r\n"), "UTF-8").replace("+", "%20")
}

/** The build the report came from, as the user would read it in the store listing. */
data class AppBuild(val versionName: String, val versionCode: Int)

/** The handset the report came from — enough to reproduce a problem, and nothing more. */
data class DeviceBuild(val manufacturer: String, val model: String, val androidRelease: String, val sdkInt: Int)

/**
 * Builds the feedback email.
 *
 * The app makes no network calls of its own (see [ExternalLinks]), so feedback leaves through the
 * user's own mail app and nothing is transmitted until they press send. The diagnostics sit in the
 * body as plain text rather than an attachment or a hidden header for the same reason: the user
 * reads exactly what they are about to send, and the footer invites them to delete it.
 */
object Feedback {

    /** The contact address on the Play listing, so users see one address in both places. */
    const val ADDRESS = "saksham@nexusai.world"

    /** [problems] are the failures this device recorded lately; with none, the footer says nothing of them. */
    fun draft(app: AppBuild, device: DeviceBuild, problems: List<Failure>): FeedbackDraft = FeedbackDraft(
        subject = "Sleeves Up feedback (${app.versionName})",
        // Leading blank lines put the cursor above the footer in every mail app worth the name.
        body = buildString {
            append("\n\n")
            append("---\n")
            append("These lines help me reproduce problems. Delete them if you'd rather not share.\n")
            append("App: Sleeves Up ${app.versionName} (${app.versionCode})\n")
            append("Device: ${deviceName(device.manufacturer, device.model)}\n")
            append("Android: ${device.androidRelease} (API ${device.sdkInt})\n")
            if (problems.isNotEmpty()) append("Recent problems:\n")
            problems.forEach { append("${it.line}\n") }
        },
    )

    /**
     * Phone `model` values often already lead with the manufacturer ("Pixel 8" does not, "moto g84"
     * does), so repeating it would read as "Motorola moto g84".
     */
    private fun deviceName(manufacturer: String, model: String): String {
        val make = manufacturer.trim()
        val name = model.trim()
        if (make.isEmpty()) return name
        if (name.isEmpty()) return make
        return if (name.startsWith(make, ignoreCase = true)) name else "$make $name"
    }
}
