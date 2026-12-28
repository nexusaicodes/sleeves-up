package com.checkin.app.notify.nudge

import com.checkin.app.testing.ShippedPatterns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reminder copy is read every day by someone deciding whether to show up, and it is where a
 * verdict would slip back in: a count of empty days, a streak, "again", a deadline. These read the
 * shipped `strings.xml` files, so an edited line is checked as it ships, in every language.
 */
class NudgeCopyRulesTest {

    private val languages = ShippedPatterns.dirs

    private fun nudgeCopy(dir: String): Map<String, String> =
        ShippedPatterns.strings(dir).filterKeys { it.matches(COPY_NAME) || it in LEGACY_NAMES }

    @Test
    fun `every language ships the same reminder copy and has its banned words`() {
        val en = nudgeCopy("values").keys
        languages.forEach { dir -> assertEquals(dir, en, nudgeCopy(dir).keys) }
        assertEquals(languages.toSet(), BANNED.keys)
        assertEquals(VOICES * (TITLES * 2 + BODIES), en.size)
    }

    /** A title names the habit; its unnamed twin stands in for a habit owed a name, and a body takes no argument. */
    @Test
    fun `titles take the habit's name and nothing else does`() {
        languages.forEach { dir ->
            nudgeCopy(dir).forEach { (name, text) ->
                val named = "unnamed" !in name && "title" in name
                assertEquals("$dir/$name", named, text.startsWith("%1\$s: "))
                assertFalse("$dir/$name", text.replace("%1\$s", "").contains('%'))
            }
        }
    }

    /**
     * No count, no lapse noticed, no target, no hours, no hype, and nothing a camera could be said
     * to take. Digits are banned outright, since any figure in a reminder reads as a measurement.
     */
    @Test
    fun `no line counts, grades, notices a lapse or exclaims`() {
        BANNED.forEach { (dir, banned) ->
            nudgeCopy(dir).forEach { (name, text) ->
                val line = text.replace("%1\$s", "")
                assertFalse("$dir/$name: \"$line\"", banned.containsMatchIn(line))
                assertFalse("$dir/$name has a digit", line.any { it.isDigit() })
                assertTrue("$dir/$name is empty", line.isNotBlank())
            }
        }
    }

    /**
     * The words around the reminder are held to the same rules as its lines: an action label or a
     * channel description that counted, hurried or said "again" would carry the verdict the lines
     * leave out. Skip today is neutral, never destructive, and a description states no cadence,
     * since the snooze length is per habit and delivery is inexact.
     */
    @Test
    fun `the reminder's actions and channel descriptions ship in every language and follow the rules`() {
        BANNED.forEach { (dir, banned) ->
            val strings = ShippedPatterns.strings(dir)
            SURROUNDING_NAMES.forEach { name ->
                val text = strings[name]
                assertTrue("$dir/$name is missing", !text.isNullOrBlank())
                val line = text.orEmpty().replace("%1\$s", "")
                assertFalse("$dir/$name: \"$line\"", banned.containsMatchIn(line))
                assertFalse("$dir/$name has a digit", line.any { it.isDigit() })
            }
            val skip = strings.getValue("nudge_action_skip_today")
            assertFalse("$dir skip reads as destructive: \"$skip\"", DESTRUCTIVE.containsMatchIn(skip))
            listOf("habit_channel_description", "nudge_channel_description").forEach { name ->
                val text = strings.getValue(name)
                assertFalse("$dir/$name states a cadence: \"$text\"", CADENCE.containsMatchIn(text))
            }
        }
    }

    private companion object {
        const val VOICES = 3
        const val TITLES = 4
        const val BODIES = 12

        val COPY_NAME = Regex("nudge_(not_started|steady|returning)_(title|title_unnamed|body)_\\d+")

        /** The steady voice's first variant, which kept the names it shipped under before voices existed. */
        val LEGACY_NAMES = setOf(
            "nudge_not_checked_in_title",
            "nudge_not_checked_in_unnamed_title",
            "nudge_not_checked_in_body",
        )

        val BANNED_EN = Regex(
            "\\b(streak|miss(ed)?|again|back|behind|yesterday|goal|target|hours?|best|photo|selfie|capture|" +
                "hurry|don't break|keep it up)\\b|!",
            RegexOption.IGNORE_CASE,
        )

        val BANNED_AR = Regex("هدف|سلسلة|أمس|البارحة|مرة أخرى|ساعة|ساعات|صورة|أسرع|!")

        val BANNED_ES = Regex(
            "\\b(racha|fallaste|faltaste|otra vez|de nuevo|atrás|ayer|meta|objetivo|horas?|mejor|fotos?|selfi|" +
                "captura|prisa|asistencia)\\b|[!¡]",
            RegexOption.IGNORE_CASE,
        )

        // No \b: a Devanagari vowel sign is no word character to it. कल is only a word by itself.
        val BANNED_HI = Regex(
            "लक्ष्य|लगातार|फिर से|दोबारा|घंट|सबसे अच्छ|फ़ोटो|फोटो|सेल्फ़ी|चूक|छूट|जल्दी|पीछे|हाज़िरी|उपस्थिति|" +
                "(?<![\\p{L}\\p{M}])कल(?![\\p{L}\\p{M}])|!",
        )

        val BANNED = mapOf(
            "values" to BANNED_EN,
            "values-ar" to BANNED_AR,
            "values-es" to BANNED_ES,
            "values-hi" to BANNED_HI,
        )

        /** The words beside the lines: the two background actions and both channel descriptions. */
        val SURROUNDING_NAMES = listOf(
            "nudge_action_snooze",
            "nudge_action_skip_today",
            "habit_channel_description",
            "nudge_channel_description",
        )

        val DESTRUCTIVE = Regex(
            "\\b(delete|remove|clear|dismiss|forever|eliminar|borrar|quitar)\\b|حذف|إزالة|مسح|हटा|मिटा",
            RegexOption.IGNORE_CASE,
        )

        val CADENCE = Regex("\\bonce\\b|مرة واحدة|\\buna vez\\b|एक बार", RegexOption.IGNORE_CASE)
    }
}
