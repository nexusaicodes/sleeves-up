package com.checkin.app.platform

import com.checkin.app.diagnostics.FailureLog
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DiagnosticsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "failures.log") }
    private val mirrored = mutableListOf<String>()
    private val writer = Executors.newSingleThreadExecutor()

    private fun recorder(file: () -> File = { this.file }) =
        FailureRecorder(file, nowMillis = { 1_766_310_000_000 }, mirror = { mirrored += it }, writer = writer)

    /** Waits for everything queued before it. */
    private fun settle() {
        writer.submit(Runnable {}).get(5, TimeUnit.SECONDS)
    }

    @Test
    fun `a recorded failure reaches the file and the mirror and the next process`() {
        recorder().record("A.read", IOException("disk"))
        settle()
        assertEquals(listOf("2025-12-21T09:40:00Z A.read java.io.IOException"), mirrored)
        val next = recorder()
        next.record("A.read", IOException("disk"))
        settle()
        assertEquals(2, next.recent().single().count)
        assertEquals(next.recent(), FailureLog.decode(file.readText()).recent())
    }

    @Test
    fun `an exception's message is never kept`() {
        val recorder = recorder()
        recorder.record("A.read", IllegalStateException("me@example.com https://example.com/x Morning run"))
        settle()
        val kept = file.readText() + mirrored + recorder.recent().joinToString { it.line }
        listOf("example", "Morning", "https").forEach { assertFalse(it, it in kept) }
    }

    @Test
    fun `an SQLite error's message gives up its code alone`() {
        val message = "UNIQUE constraint failed: habits.name (code 2067 SQLITE_CONSTRAINT_UNIQUE[2067])"
        assertEquals("SQLite:2067", FailureRecorder.sqliteCodeIn(message))
        assertNull(FailureRecorder.sqliteCodeIn("no such habit: Morning run"))
        assertNull(FailureRecorder.sqliteCodeIn(null))
    }

    @Test
    fun `recording returns while the disk is still busy`() {
        val busy = CountDownLatch(1)
        writer.execute { busy.await() }
        val recorder = recorder()
        recorder.record("A.read", IOException())
        assertTrue(recorder.recent().isEmpty())
        busy.countDown()
        settle()
        assertEquals("A.read", recorder.recent().single().place)
    }

    @Test
    fun `a log that cannot be written throws nothing and records nothing about itself`() {
        val recorder = recorder(file = { File(folder.root, "missing/failures.log") })
        recorder.record("A.read", IOException())
        settle()
        assertEquals(listOf("A.read"), recorder.recent().map { it.place })
        assertEquals("The failure log failed: java.io.FileNotFoundException", mirrored.last())
    }

    @Test
    fun `a crash is on disk before the process is let go`() {
        recorder().recordCrash(OutOfMemoryError("Morning run"))
        assertEquals("Crash", FailureLog.decode(file.readText()).recent().single().place)
    }

    @Test
    fun `a crash waits only so long for a stuck disk`() {
        val stuck = CountDownLatch(1)
        writer.execute { stuck.await() }
        recorder().recordCrash(IOException())
        assertFalse(file.exists())
        stuck.countDown()
    }

    @Test
    fun `guarded answers its fallback and runs its failure`() {
        assertEquals(1, guarded("A.read", fallback = 2) { 1 })
        assertEquals(2, guarded("A.read", fallback = 2) { throw IOException() })
        assertEquals("disk", guarded("A.read", onFailure = { it.message }) { throw IOException("disk") })
        guarded("A.read") { throw IOException() }
    }

    @Test
    fun `guarded rethrows a cancellation and an error`() {
        assertThrows(CancellationException::class.java) {
            guarded("A.read", fallback = 0) { throw CancellationException() }
        }
        assertThrows(StackOverflowError::class.java) { guarded("A.read", fallback = 0) { throw StackOverflowError() } }
    }
}
