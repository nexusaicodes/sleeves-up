package com.checkin.app.ui.about

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LicensesScreenTest {

    @Test
    fun `hard wraps inside a paragraph join with a space`() {
        val wrapped = "Permission is hereby granted, free of charge, to any person\n  obtaining a copy of this software"
        assertEquals(
            "Permission is hereby granted, free of charge, to any person obtaining a copy of this software",
            reflowParagraph(wrapped),
        )
    }

    @Test
    fun `a heading keeps its own line above the text it heads`() {
        assertEquals(
            "PREAMBLE\nThe goals of the Open Font License (OFL) are to stimulate worldwide development",
            reflowParagraph(
                "PREAMBLE\nThe goals of the Open Font License (OFL) are to stimulate worldwide\ndevelopment",
            ),
        )
    }

    @Test
    fun `a ruler line stands alone on both sides`() {
        assertEquals(
            "-----\nSIL OPEN FONT LICENSE Version 1.1 - 26 February 2007\n-----",
            reflowParagraph("-----\nSIL OPEN FONT LICENSE Version 1.1 - 26 February 2007\n-----"),
        )
    }

    @Test
    fun `every shipped word survives the reflow`() {
        listOf("apache_2_0", "mit", "ofl_1_1").forEach { name ->
            val text = File("src/main/res/raw/$name.txt").readText()
            val paragraphs = text.split(Regex("\\n\\s*\\n"))
            val words = paragraphs.flatMap { it.split(Regex("\\s+")).filter(String::isNotEmpty) }
            val reflowed = paragraphs.flatMap { reflowParagraph(it).split(Regex("\\s+")).filter(String::isNotEmpty) }
            assertEquals(name, words, reflowed)
        }
    }
}
