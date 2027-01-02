package com.checkin.app.util

import com.checkin.app.platform.choose
import com.checkin.app.testing.FakeLanguageSettings
import com.checkin.app.testing.ShippedPatterns
import com.checkin.app.util.AppLanguage
import com.checkin.app.util.displayLocale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class AppLanguageTest {

    private val arabicEmirates = Locale.forLanguageTag("ar-AE")

    /** A choice with no file would show another language, and a file with no choice could not be picked. */
    @Test
    fun `the choices are exactly the shipped strings files`() {
        assertEquals(
            ShippedPatterns.dirs.map { ShippedPatterns.strings(it)["language_code"] }.toSet(),
            AppLanguage.entries.mapNotNull { it.code }.toSet(),
        )
    }

    @Test
    fun `system default stores nothing`() {
        assertNull(AppLanguage.SYSTEM.locale)
    }

    /** A region or regional preference stored with the choice would freeze as it stood that day. */
    @Test
    fun `a language is stored bare`() {
        AppLanguage.entries.filter { it.code != null }.forEach { choice ->
            assertEquals(Locale.forLanguageTag(choice.code!!), choice.locale)
        }
    }

    /** Android lists the system locales after the stored one; the screen takes its region from them. */
    @Test
    fun `a bare stored language reads the live system region and preferences`() {
        val system = Locale.forLanguageTag("en-AE-u-fw-mon")
        AppLanguage.entries.mapNotNull { it.code }.filter { it != system.language }.forEach { code ->
            assertEquals(
                Locale.forLanguageTag("$code-AE-u-fw-mon"),
                displayLocale(listOf(Locale.forLanguageTag(code), system), code),
            )
        }
    }

    @Test
    fun `stored locales read back as their choice`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.of(emptyList()))
        assertEquals(AppLanguage.ARABIC, AppLanguage.of(listOf(arabicEmirates)))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.of(listOf(Locale.UK)))
    }

    /** Set by adb, another settings screen or a restore: not "System default", which it is not. */
    @Test
    fun `a stored locale the app does not ship is none of the choices`() {
        assertNull(AppLanguage.of(listOf(Locale.FRANCE)))
    }

    /** Whatever this screen stores reads back as the same choice. */
    @Test
    fun `a choice round-trips through the locale it stores`() {
        AppLanguage.entries.forEach { choice ->
            assertEquals(choice, AppLanguage.of(listOfNotNull(choice.locale)))
        }
    }

    /** Re-choosing the shown language is how a stale or regioned stored locale is replaced. */
    @Test
    fun `choosing the language already shown still writes`() {
        val settings = FakeLanguageSettings(listOf(Locale.US))
        settings.choose(AppLanguage.ENGLISH)
        assertEquals(1, settings.writes)
        assertEquals(listOf(Locale.forLanguageTag("en")), settings.stored())
    }

    @Test
    fun `system default clears an unshipped stored locale`() {
        val settings = FakeLanguageSettings(listOf(Locale.FRANCE))
        settings.choose(AppLanguage.SYSTEM)
        assertEquals(emptyList<Locale>(), settings.stored())
    }
}
