package com.checkin.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Test

class VerifyMergedManifestTest {
    private val manifest = """
        <manifest xmlns:android="http://schemas.android.com/apk/res/android">
          <uses-permission android:name="p.CAMERA"/>
          <uses-feature android:name="f.camera" android:required="false"/>
          <uses-feature android:name="f.touch"/>
          <queries>
            <package android:name="q.pkg"/>
            <intent><action android:name="q.VIEW"/></intent>
            <provider android:authorities="q.auth"/>
          </queries>
          <application>
            <activity android:name="a.Main" android:exported="true">
              <intent-filter>
                <action android:name="MAIN"/>
                <category android:name="LAUNCHER"/>
                <data android:scheme="https" android:host="h"/>
              </intent-filter>
            </activity>
            <service android:name="a.Job" android:permission="p.BIND"/>
            <provider android:name="androidx.startup.InitializationProvider" android:authorities="a.startup">
              <meta-data android:name="a.Init"/>
            </provider>
            <meta-data android:name="a.meta"/>
            <property android:name="a.prop"/>
          </application>
        </manifest>
    """.trimIndent()

    private val entries = setOf(
        "uses-permission p.CAMERA",
        "uses-feature f.camera required=false",
        "uses-feature f.touch required=unset",
        "queries package q.pkg",
        "queries intent q.VIEW",
        "queries provider q.auth",
        // A provider under <queries> is read as a component too, one with no name.
        "provider  exported=unset authorities=q.auth",
        "activity a.Main exported=true",
        "filter a.Main action=MAIN category=LAUNCHER data=scheme:https+host:h",
        "service a.Job exported=unset permission=p.BIND",
        "provider androidx.startup.InitializationProvider exported=unset authorities=a.startup",
        "initializer a.Init",
        "meta-data a.meta",
        "property a.prop",
    )

    @Test
    fun `every kind of entry becomes a line`() {
        assertEquals(entries, manifestEntries(manifest.byteInputStream()))
    }

    @Test
    fun `comments and blank lines are not entries`() {
        assertEquals(setOf("a b"), listedEntries("# head\n\na b # why\n"))
    }

    @Test
    fun `matching sets pass`() {
        assertEquals("Merged manifest: 14 entries, all listed.", compareManifest("list.txt", entries, entries))
    }

    @Test
    fun `an entry on one side only fails in both directions`() {
        assertFailsNaming("does not list", "service new") {
            compareManifest("list.txt", entries, entries + "service new")
        }
        assertFailsNaming("no longer declares", "service old") {
            compareManifest("list.txt", entries + "service old", entries)
        }
    }

    @Test
    fun `nothing to compare fails`() = assertFailsNaming("Parsed nothing") {
        compareManifest("list.txt", emptySet(), entries)
    }
}
