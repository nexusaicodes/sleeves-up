package com.checkin.app.sync

import com.checkin.app.sync.TestTime.Companion.MINUTE
import com.checkin.app.testing.FakeSyncServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The runner itself: which rounds run and when, what a failure here does, and a snapshot's parts. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncRunnerTest {
    private val time = TestTime()
    private val server = FakeSyncServer(time.now).apply { entitled = true }

    private fun TestScope.install(compressor: SnapshotCompressor = PlainCompressor) =
        SyncInstall(server, time, backgroundScope, compressor = compressor)

    /** Every pull waits until [release] completes. */
    private fun holdPulls(): CompletableDeferred<Unit> {
        val release = CompletableDeferred<Unit>()
        server.intercept = { request ->
            if (request.method == "GET" && "/log" in request.url) release.await()
            null
        }
        return release
    }

    private fun pulls() = server.requests.count { it.method == "GET" && "/log" in it.url }

    // Which rounds run ----------------------------------------------------------------------------------

    @Test
    fun `with sync off a round asks nothing and says so`() = runTest {
        val phone = install()

        assertEquals(RoundOutcome.Off, phone.runner.sync())

        assertTrue(server.requests.isEmpty())
        assertEquals(listOf<RoundOutcome>(RoundOutcome.Off), phone.effects.rounds)
        assertEquals(0, phone.runner.roundsEnded.value)
    }

    @Test
    fun `every round asked for while one runs is answered by one more`() = runTest {
        val phone = install().apply { setUpFirst() }
        val before = pulls()
        val release = holdPulls()

        phone.runner.requestRound()
        runCurrent()
        assertTrue(phone.runner.running.value)
        repeat(3) { phone.runner.requestRound() }
        release.complete(Unit)
        runCurrent()

        assertEquals(before + 2, pulls())
        assertFalse(phone.runner.running.value)
    }

    @Test
    fun `a round asked for before one that is called runs once`() = runTest {
        val phone = install().apply { setUpFirst() }
        val before = pulls()

        phone.runner.requestRound()
        phone.runner.sync()
        runCurrent()

        assertEquals(before + 1, pulls())
    }

    @Test
    fun `a round that stops leaves what was asked for to the next trigger`() = runTest {
        val phone = install().apply { setUpFirst() }
        server.intercept = { request ->
            phone.runner.requestRound()
            if (request.method == "GET") SyncReply.Unanswered(NoAnswer.OFFLINE) else null
        }
        val before = server.requests.size

        assertEquals(RoundOutcome.Stopped(SyncTrouble.NO_NETWORK), phone.runner.sync())
        runCurrent()

        assertEquals(before + 1, server.requests.size)
    }

    @Test
    fun `a caller that stops waiting ends its round and what was asked for still runs`() = runTest {
        val phone = install().apply { setUpFirst() }
        val ended = phone.runner.roundsEnded.value
        val release = holdPulls()

        val caller = launch { phone.runner.sync() }
        runCurrent()
        phone.runner.requestRound()
        caller.cancelAndJoin()
        assertEquals(ended + 1, phone.runner.roundsEnded.value)
        release.complete(Unit)
        runCurrent()

        assertEquals(ended + 2, phone.runner.roundsEnded.value)
        assertEquals(RoundOutcome.Synced, phone.effects.rounds.last())
        assertFalse(phone.runner.running.value)
        assertTrue(phone.effects.failures.isEmpty(), "a cancellation is no failure")
    }

    @Test
    fun `a round that ended is counted and heard whoever started it`() = runTest {
        val phone = install().apply { setUpFirst() }
        val heard = mutableListOf<Boolean>()
        backgroundScope.launch { phone.runner.running.collect { heard += it } }
        runCurrent()
        val ended = phone.runner.roundsEnded.value
        val release = holdPulls()

        phone.runner.requestRound()
        runCurrent()
        release.complete(Unit)
        runCurrent()

        assertEquals(listOf(false, true, false), heard)
        assertEquals(ended + 1, phone.runner.roundsEnded.value)
    }

    // What a failure here does ----------------------------------------------------------------------------

    @Test
    fun `a database that fails in a round ends it as failed and is recorded`() = runTest {
        val phone = install().apply { setUpFirst() }
        phone.checkIn()
        val broken = IllegalStateException("disk")
        server.intercept = {
            phone.record.failure = broken
            null
        }

        assertEquals(RoundOutcome.Failed, phone.runner.sync())

        assertEquals(listOf<Pair<String, Throwable>>("SyncRunner.round" to broken), phone.effects.failures)
        assertEquals(RoundOutcome.Failed, phone.effects.rounds.last())
        assertFalse(phone.runner.running.value)
        server.intercept = { null }
        phone.record.failure = null
        assertEquals(RoundOutcome.Synced, phone.runner.sync())
        assertTrue(phone.record.outbox.isEmpty())
    }

    @Test
    fun `a database that fails before a round is the same`() = runTest {
        val phone = install().apply { setUpFirst() }
        val before = server.requests.size
        phone.record.failure = IllegalStateException("disk")

        assertEquals(RoundOutcome.Failed, phone.runner.sync())

        assertEquals(listOf("SyncRunner.round"), phone.effects.failures.map { it.first })
        assertEquals(before, server.requests.size)
    }

    @Test
    fun `a database that fails during setup's calls fails them and is recorded`() = runTest {
        val phone = install()
        phone.signIn()
        phone.record.failure = IllegalStateException("disk")

        assertEquals(UploadResult.Failed(RoundOutcome.Failed), phone.runner.setupUpload())
        assertEquals(listOf("SyncRunner.setupUpload"), phone.effects.failures.map { it.first })
    }

    @Test
    fun `too many requests hold rounds for as long as the server says`() = runTest {
        val phone = install().apply { setUpFirst() }
        server.intercept = {
            SyncReply.Answered(
                429,
                mapOf("retry-after" to "120"),
                """{"code":"rate_limited"}""".encodeToByteArray(),
            )
        }
        val held = RoundOutcome.Stopped(SyncTrouble.RATE_LIMITED)
        assertEquals(held, phone.runner.sync())
        server.intercept = { null }
        val before = server.requests.size

        time.now += 2 * MINUTE - 1
        assertEquals(held, phone.runner.sync())
        assertEquals(before, server.requests.size)

        time.now += 1
        assertEquals(RoundOutcome.Synced, phone.runner.sync())
        assertNull(phone.store.lastSyncProblem)
    }

    @Test
    fun `an entry from a newer build pauses rounds until this one is newer`() = runTest {
        val phone = install().apply { setUpFirst() }
        val newer = """{"seq":9,"entry_id":"e","device_id":"d","record_schema_version":99,"change_set":"{}"}"""
        val page = """{"_embedded":{"${SyncRelations.ENTRIES}":[$newer]}}"""
        server.intercept = { SyncReply.Answered(200, emptyMap(), page.encodeToByteArray()) }

        val paused = RoundOutcome.Stopped(SyncTrouble.UPDATE_NEEDED)
        assertEquals(paused, phone.runner.sync())
        server.intercept = { null }
        assertEquals(paused, phone.runner.sync())

        phone.runner.resume(entitled = false)
        assertEquals(RoundOutcome.Synced, phone.runner.sync())
    }

    // Snapshots -------------------------------------------------------------------------------------------

    /** Pads what it packs with spaces, which JSON ignores, up to [size] bytes. */
    private class Padding(private val size: Int) : SnapshotCompressor {
        override suspend fun pack(bytes: ByteArray) = ByteArray(size) { ' '.code.toByte() }.also { bytes.copyInto(it) }

        override suspend fun unpack(bytes: ByteArray, limit: Int): ByteArray? = bytes
    }

    @Test
    fun `a snapshot goes up in parts of two mebibytes and comes back whole`() = runTest {
        val phone = install(Padding(5 * MIB))
        val session = phone.useOnce()

        phone.setUpFirst()

        val parts = assertNotNull(server.snapshot).parts
        assertEquals(listOf(2 * MIB, 2 * MIB, MIB), parts.entries.sortedBy { it.key }.map { it.value.size })
        val tablet = install()
        tablet.signIn()
        val download = assertIs<FetchResult.Ok>(tablet.runner.fetch()).download
        assertEquals(listOf(session), download.entries.single().changeSet.sessions.map { it.id })
        assertEquals(phone.store.deviceId, download.snapshotDeviceId)
        assertTrue(download.logAfterSnapshotEmpty)
    }

    @Test
    fun `a record past a snapshot's cap goes up as entries`() = runTest {
        val phone = install(Padding(16 * MIB + 1))
        phone.useOnce()
        phone.signIn()

        assertEquals(UploadResult.Done, phone.runner.setupUpload())

        assertNull(server.snapshot)
        assertTrue(server.log.isNotEmpty())
        assertEquals(server.log.last().seq, phone.record.position()?.anchor?.seq)
        assertEquals(RoundOutcome.Synced, phone.runner.sync())
        assertEquals(SyncTrouble.SNAPSHOT_TOO_LARGE, phone.store.lastSyncProblem)
    }

    @Test
    fun `parts the server lost are sent once more`() = runTest {
        val phone = install()
        phone.signIn()
        var lost = 0
        server.intercept = { request ->
            if (request.method == "POST" && request.url.endsWith("/snapshots") && lost++ == 0) {
                FakeSyncServer.problem(409, "upload_incomplete")
            } else {
                null
            }
        }

        assertEquals(UploadResult.Done, phone.runner.setupUpload())
        assertEquals(2, server.requests.count { it.method == "PUT" && "/snapshot-parts/" in it.url })
    }

    @Test
    fun `a snapshot that does not pack or unpack stops where it is met`() = runTest {
        val broken = object : SnapshotCompressor {
            override suspend fun pack(bytes: ByteArray): ByteArray? = null

            override suspend fun unpack(bytes: ByteArray, limit: Int): ByteArray? = null
        }
        install().setUpFirst()
        val tablet = install(broken)
        tablet.signIn()

        val unreadable = RoundOutcome.Stopped(SyncTrouble.UNDECODABLE_ENTRY)
        assertEquals(FetchResult.Failed(unreadable), tablet.runner.fetch())
        assertEquals(UploadResult.Failed(RoundOutcome.Failed), tablet.runner.setupUpload())
    }

    @Test
    fun `a page too large for the server is split`() = runTest {
        val phone = install().apply { setUpFirst() }
        repeat(2) { phone.useOnce() }
        server.intercept = { request ->
            val entries = request.body?.decodeToString().orEmpty().split("\"entry_id\"").size - 1
            if (request.method == "POST" && entries > 1) FakeSyncServer.problem(413, "too_large") else null
        }

        assertEquals(RoundOutcome.Synced, phone.runner.sync())

        assertEquals(4, server.log.size)
        assertTrue(phone.record.outbox.isEmpty())
    }

    @Test
    fun `setup's calls can be abandoned by a caller that cannot cancel them`() = runTest {
        val phone = install()
        phone.signIn()
        server.intercept = { awaitCancellation() }
        supervisorScope {
            val upload = async { phone.runner.setupUpload() }
            delay(1)

            phone.runner.abandonSetup()

            assertFailsWith<CancellationException> { upload.await() }
        }
        assertNull(phone.record.position())
        assertTrue(phone.effects.failures.isEmpty())
    }

    private companion object {
        const val MIB = 1024 * 1024
    }
}
