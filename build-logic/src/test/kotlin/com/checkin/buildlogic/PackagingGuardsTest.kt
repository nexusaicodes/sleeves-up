package com.checkin.buildlogic

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackagingGuardsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val complete = "storeFile=/k.jks\nstorePassword=p\nkeyAlias=a\nkeyPassword=q\n"

    @Test
    fun `an https URL passes`() = checkSyncBaseUrl("https://sync.example")

    @Test
    fun `an http URL and no URL fail`() {
        listOf("http://sync.example", "").forEach { url ->
            assertFailsNaming("SYNC_BASE_URL") { checkSyncBaseUrl(url) }
        }
    }

    @Test
    fun `a complete keystore file passes`() = checkReleaseSigning(keystore(complete))

    @Test
    fun `no keystore file fails`() = assertFailsNaming("keystore.properties is missing") {
        checkReleaseSigning(File(folder.root, "keystore.properties"))
    }

    @Test
    fun `an absent key and a blank one fail by name`() = assertFailsNaming("gives no keyAlias, keyPassword") {
        checkReleaseSigning(keystore("storeFile=/k.jks\nstorePassword=p\nkeyPassword=\n"))
    }

    private fun keystore(text: String) = folder.newFile("keystore.properties").apply { writeText(text) }
}
