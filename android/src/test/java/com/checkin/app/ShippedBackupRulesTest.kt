package com.checkin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pins what Android's backup carries, read from the shipped rule files: an exclusion added or dropped
 * there changes what a restored install holds, and nothing else would notice.
 *
 * The record and `settings` travel (docs/app-data.md §8); `onboarding` and `device` never do, in a cloud
 * backup or a device transfer, and nor does the live session's render mirror. Gradle runs unit tests
 * from the module directory, so the paths are relative to `android/`.
 */
class ShippedBackupRulesTest {

    private val extraction = parse("data_extraction_rules.xml")
    private val legacy = parse("backup_rules.xml")

    private val cloudExcluded = excludes(extraction.single("cloud-backup"))
    private val transferExcluded = excludes(extraction.single("device-transfer"))

    private val neverTravels = setOf(
        "sharedpref:device.xml",
        "sharedpref:onboarding.xml",
        "sharedpref:prompt_prefs.xml",
        "sharedpref:checkin_timer_prefs.xml",
    )

    @Test
    fun `the record and its write-ahead log travel, under either name`() {
        // A single <include> turns the section into an allowlist and drops everything it omits.
        assertEquals(0, extraction.single("cloud-backup").getElementsByTagName("include").length)
        listOf("record.sqlite", "record.sqlite-wal", "record.sqlite-shm", "_app", "_app-wal", "_app-shm").forEach {
            assertTrue("$it is excluded", "database:$it" !in cloudExcluded)
            assertTrue("$it is excluded from transfer", "database:$it" !in transferExcluded)
        }
    }

    /** A backup taken before the update restores `_app` with these, and the migration reads them. */
    @Test
    fun `the settings store and the stores the migration reads travel with the record`() {
        listOf("settings.xml", "reminder_prefs.xml", "session_zone_prefs.xml").forEach {
            assertTrue("$it is excluded", "sharedpref:$it" !in cloudExcluded)
        }
    }

    @Test
    fun `this install's identity, its prompt flags and the live session mirror stay off a cloud backup`() {
        assertEquals(neverTravels, cloudExcluded)
    }

    @Test
    fun `device transfer leaves the same files behind`() {
        val transfer = extraction.single("device-transfer")
        assertEquals(neverTravels, transferExcluded)
        assertEquals(0, transfer.getElementsByTagName("include").length)
    }

    @Test
    fun `the pre-31 rules state the same exclusions`() {
        assertEquals(cloudExcluded, excludes(legacy))
        assertEquals(0, legacy.getElementsByTagName("include").length)
    }

    private fun parse(name: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/xml/$name")).documentElement

    private fun Element.single(tag: String): Element {
        val nodes = getElementsByTagName(tag)
        assertEquals("one <$tag>", 1, nodes.length)
        return nodes.item(0) as Element
    }

    /** Every `<exclude>` under [this] as `domain:path`. */
    private fun excludes(parent: Element): Set<String> {
        val nodes = parent.getElementsByTagName("exclude")
        return (0 until nodes.length).mapTo(mutableSetOf()) { i ->
            val node = nodes.item(i) as Element
            "${node.getAttribute("domain")}:${node.getAttribute("path")}"
        }
    }
}
