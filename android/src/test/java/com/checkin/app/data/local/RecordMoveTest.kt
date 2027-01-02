package com.checkin.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class RecordMoveTest {
    @get:Rule val folder = TemporaryFolder()

    private val from get() = File(folder.root, "_app")
    private val to get() = File(folder.root, "record.sqlite")

    private fun File.side(suffix: String) = File(path + suffix)

    @Test
    fun `the database moves with its side files`() {
        from.writeText("db")
        from.side("-wal").writeText("wal")
        AppDatabase.moveRecord(from, to)
        assertEquals("db", to.readText())
        assertEquals("wal", to.side("-wal").readText())
        assertEquals(2, folder.root.list()?.size)
    }

    @Test
    fun `a side file that cannot move keeps the database for the next run`() {
        from.writeText("db")
        from.side("-wal").writeText("wal")
        // A directory holding something is in the way, so the rename fails.
        val blocker = File(to.side("-wal"), "blocker").apply { parentFile?.mkdirs() }.apply { writeText("") }
        assertThrows(IOException::class.java) { AppDatabase.moveRecord(from, to) }
        assertTrue(from.exists())
        assertFalse(to.exists())

        blocker.parentFile?.deleteRecursively()
        AppDatabase.moveRecord(from, to)
        assertEquals("db", to.readText())
        assertEquals("wal", to.side("-wal").readText())
    }

    @Test
    fun `a move cut short after the side files is finished`() {
        from.writeText("db")
        to.side("-wal").writeText("wal")
        AppDatabase.moveRecord(from, to)
        assertEquals("db", to.readText())
        assertEquals("wal", to.side("-wal").readText())
    }

    @Test
    fun `a record already there is left alone`() {
        from.writeText("old")
        to.writeText("record")
        AppDatabase.moveRecord(from, to)
        assertEquals("record", to.readText())
    }
}
