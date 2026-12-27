package com.checkin.app.ui.about

import com.checkin.app.diagnostics.Failure
import com.checkin.app.diagnostics.FailureLog
import com.checkin.app.ui.about.AppBuild
import com.checkin.app.ui.about.DeviceBuild
import com.checkin.app.ui.about.Feedback
import com.checkin.app.ui.about.FeedbackDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class FeedbackTest {

    private fun draft(
        manufacturer: String = "Google",
        model: String = "Pixel 8",
        problems: List<Failure> = emptyList(),
    ) = Feedback.draft(
        app = AppBuild(versionName = "1.2", versionCode = 20260726),
        device = DeviceBuild(
            manufacturer = manufacturer,
            model = model,
            androidRelease = "16",
            sdkInt = 36,
        ),
        problems = problems,
    )

    @Test
    fun `subject names the app and the version`() {
        assertEquals("Sleeves Up feedback (1.2)", draft().subject)
    }

    @Test
    fun `body carries the diagnostics needed to reproduce a report`() {
        val body = draft().body
        assertTrue(body, body.contains("App: Sleeves Up 1.2 (20260726)"))
        assertTrue(body, body.contains("Device: Google Pixel 8"))
        assertTrue(body, body.contains("Android: 16 (API 36)"))
    }

    @Test
    fun `body opens with blank lines so the user writes above the footer`() {
        assertTrue(draft().body.startsWith("\n\n"))
    }

    @Test
    fun `footer tells the user the diagnostics are optional`() {
        assertTrue(draft().body.contains("Delete them if you'd rather not share"))
    }

    @Test
    fun `recent problems close the footer one to a line`() {
        val log = FailureLog.EMPTY
            .record(1_766_310_000_000, "NudgeDispatcher.readDay", "java.io.IOException", null)
            .record(1_766_310_060_000, "WidgetUpdater.draw", "android.database.sqlite.SQLiteException", "SQLite:11")
        val body = draft(problems = log.recent()).body
        assertTrue(
            body,
            body.endsWith(
                "(API 36)\nRecent problems:\n" +
                    "2025-12-21T09:41:00Z WidgetUpdater.draw android.database.sqlite.SQLiteException SQLite:11\n" +
                    "2025-12-21T09:40:00Z NudgeDispatcher.readDay java.io.IOException\n",
            ),
        )
    }

    @Test
    fun `no problems leave no heading behind`() {
        assertTrue(draft().body.endsWith("(API 36)\n"))
    }

    @Test
    fun `manufacturer is not repeated when the model already leads with it`() {
        assertTrue(
            draft(manufacturer = "motorola", model = "motorola edge 50").body
                .contains("Device: motorola edge 50"),
        )
        assertTrue(
            draft(manufacturer = "Samsung", model = "SM-S911B").body
                .contains("Device: Samsung SM-S911B"),
        )
    }

    @Test
    fun `a blank manufacturer or model never leaves a dangling space`() {
        assertTrue(draft(manufacturer = "", model = "Pixel 8").body.contains("Device: Pixel 8\n"))
        assertTrue(draft(manufacturer = "Google", model = "").body.contains("Device: Google\n"))
    }

    @Test
    fun `mailto link carries the whole draft`() {
        val draft = FeedbackDraft(subject = "Sleeves Up (5.0)", body = "\n\nA+B & C?\nعادة 100%")
        val (address, query) = draft.mailto.removePrefix("mailto:").split("?")
        assertEquals(Feedback.ADDRESS, address)
        // A space is %20, never the + a mail app would show, and nothing in the text ends its field early.
        assertTrue(query.startsWith("subject=Sleeves%20Up%20%285.0%29&body=%0D%0A%0D%0AA%2BB%20%26%20C%3F%0D%0A"))
        val body = query.substringAfter("&body=")
        assertEquals(draft.body, URLDecoder.decode(body, "UTF-8").replace("\r\n", "\n"))
    }

    @Test
    fun `address matches the contact on the play listing`() {
        assertEquals("saksham@nexusai.world", Feedback.ADDRESS)
    }
}
