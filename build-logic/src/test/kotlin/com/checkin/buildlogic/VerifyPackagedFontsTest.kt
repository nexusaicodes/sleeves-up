package com.checkin.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VerifyPackagedFontsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val own = mapOf("outfit_bold.ttf" to "a", "manrope_bold.ttf" to "b")

    @Test
    fun `the app's own fonts under shortened names pass`() {
        val summary = comparePackagedFonts("app.apk", mapOf("res/6d.ttf" to "a", "res/7x.ttf" to "b"), own)
        assertEquals("Packaged fonts: 2 in app.apk, each one of 2 res/font files.", summary)
    }

    @Test
    fun `a library's font fails naming its entry`() = assertFailsNaming("assets/nunito.ttf") {
        comparePackagedFonts("app.apk", mapOf("x" to "a", "y" to "b", "assets/nunito.ttf" to "c"), own)
    }

    @Test
    fun `an app font that does not ship fails naming its file`() = assertFailsNaming("res/font/manrope_bold.ttf") {
        comparePackagedFonts("app.apk", mapOf("x" to "a"), own)
    }

    @Test
    fun `an empty res font directory fails`() = assertFailsNaming("comparing nothing") {
        comparePackagedFonts("app.apk", emptyMap(), emptyMap())
    }

    @Test
    fun `typefaces are found by their header whatever they are called`() {
        val archive = zip(
            "a.bin" to byteArrayOf(0, 1, 0, 0, 9),
            "b" to "OTTO..".toByteArray(),
            "c.woff2" to "wOF2..".toByteArray(),
            "fake.ttf" to "text".toByteArray(),
            "short" to byteArrayOf(0, 1),
        )
        assertEquals(setOf("a.bin", "b", "c.woff2"), typefacesIn(archive).keys)
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): File = folder.newFile("app.apk").also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
            }
        }
    }
}
