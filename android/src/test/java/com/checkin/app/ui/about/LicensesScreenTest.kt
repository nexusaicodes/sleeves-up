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
    fun `a centred title block keeps a line apiece`() {
        assertEquals(
            "Apache License\nVersion 2.0, January 2004\nhttp://www.apache.org/licenses/",
            reflowParagraph(
                "                                 Apache License\n" +
                    "                           Version 2.0, January 2004\n" +
                    "                        http://www.apache.org/licenses/",
            ),
        )
    }

    @Test
    fun `a paragraph set in capitals reflows like any other`() {
        assertEquals(
            "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT " +
                "NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, SOFTWARE.",
            reflowParagraph(
                "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR\n" +
                    "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,\n" +
                    "SOFTWARE.",
            ),
        )
    }

    @Test
    fun `a heading in capitals keeps its own line above a paragraph in capitals`() {
        assertEquals(
            "DISCLAIMER\nTHE FONT SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED",
            reflowParagraph(
                "DISCLAIMER\nTHE FONT SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND,\nEXPRESS OR IMPLIED",
            ),
        )
    }

    @Test
    fun `latin text is wrapped in a left-to-right isolate`() {
        assertEquals("\u2066androidx.*\u2069", isolatedLtr("androidx.*"))
    }

    @Test
    fun `every shipped word survives the reflow`() {
        listOf("apache_2_0", "mit", "ofl_1_1").forEach { name ->
            val text = File("src/main/res/raw/$name.txt").readText()
            val paragraphs = text.split(PARAGRAPH_BREAK)
            val words = paragraphs.flatMap { it.split(Regex("\\s+")).filter(String::isNotEmpty) }
            val reflowed = paragraphs.flatMap { reflowParagraph(it).split(Regex("\\s+")).filter(String::isNotEmpty) }
            assertEquals(name, words, reflowed)
        }
    }
}
