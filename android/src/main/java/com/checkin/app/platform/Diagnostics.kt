package com.checkin.app.platform

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import com.checkin.app.diagnostics.Failure
import com.checkin.app.diagnostics.FailureLog
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Where a failure the app carries on from leaves its trace: a [FailureLog] in `noBackupFilesDir`, and
 * logcat. The feedback email's "Recent problems" reads it back; nothing uploads it and no screen shows it.
 *
 * One for the process, since a failure can come from anywhere, a receiver or the crash handler
 * included. Until [install] has run, which in a unit test is never, it keeps nothing.
 */
object Diagnostics {
    private const val TAG = "SleevesUp"
    private const val FILE = "failures.log"

    @Volatile
    private var recorder: FailureRecorder? = null

    /** Starts recording, crashes included. Called first at process start, so later steps are covered. */
    fun install(context: Context) {
        val appContext = context.applicationContext
        val installed = FailureRecorder(
            file = { File(appContext.noBackupFilesDir, FILE) },
            nowMillis = System::currentTimeMillis,
            mirror = { Log.w(TAG, it) },
        )
        recorder = installed
        val platform = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, crash ->
            installed.recordCrash(crash)
            platform?.uncaughtException(thread, crash)
        }
    }

    /** Records [failure], met at [place] (`Type.member`). Returns at once and never throws. */
    fun record(place: String, failure: Throwable) {
        recorder?.record(place, failure)
    }

    /** The failures to put in a feedback email, newest first. */
    fun recent(): List<Failure> = recorder?.recent().orEmpty()
}

/**
 * [Diagnostics]' recording: takes what is safe to keep from a throwable (its type and SQLite code,
 * never its message) and keeps it in [file] from one background thread, so a caller on the main
 * thread never waits on the disk. A failure of its own goes to [mirror] alone, never back into [record].
 */
class FailureRecorder(
    private val file: () -> File,
    private val nowMillis: () -> Long,
    private val mirror: (String) -> Unit,
    private val writer: ExecutorService = Executors.newSingleThreadExecutor {
        Thread(it, "diagnostics").apply { isDaemon = true }
    },
) {
    /** Written on [writer] alone. */
    @Volatile
    private var log = FailureLog.EMPTY

    init {
        quietly { writer.execute { quietly { log = FailureLog.decode(file().takeIf(File::exists)?.readText()) } } }
    }

    fun record(place: String, failure: Throwable) = quietly {
        val at = nowMillis()
        val type = failure.javaClass.name
        val code = sqliteCode(failure)
        writer.execute { quietly { keep(at, place, type, code) } }
    }

    /** Records [crash] and waits for it to reach the disk, within [CRASH_WAIT_MS]: the process is about to end. */
    fun recordCrash(crash: Throwable) = quietly {
        record("Crash", crash)
        writer.submit(Runnable {}).get(CRASH_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    /** What is recorded so far, without waiting on a write still queued. */
    fun recent(): List<Failure> = log.recent()

    private fun keep(at: Long, place: String, type: String, code: String?) {
        log = log.record(at, place, type, code)
        log.recent(1).forEach { mirror(it.line) }
        val target = file()
        // Replaced whole, so a process killed mid-write leaves the log it had.
        val next = File(target.path + ".new")
        next.writeText(log.encode())
        if (!next.renameTo(target)) mirror("The failure log could not be replaced")
    }

    // Everything, an Error included: this runs inside other code's failure and in the crash handler.
    @Suppress("TooGenericExceptionCaught")
    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (own: Throwable) {
            val _ = runCatching { mirror("The failure log failed: ${own.javaClass.name}") }
        }
    }

    companion object {
        private const val CRASH_WAIT_MS = 500L
        private val SQLITE_CODE = Regex("""\(code (\d+)""")

        private fun sqliteCode(failure: Throwable): String? =
            if (failure is SQLiteException) sqliteCodeIn(failure.message) else null

        /** The result code Android states only inside an SQLite error's message, its digits alone. */
        internal fun sqliteCodeIn(message: String?): String? =
            message?.let(SQLITE_CODE::find)?.groupValues?.get(1)?.let { "SQLite:$it" }
    }
}

/**
 * Runs [block], answering [fallback] when it fails and recording why under [place] (`Type.member`).
 * A cancellation is not a failure and is rethrown; an [Error] is not caught, so it reaches the crash
 * handler.
 */
inline fun <T> guarded(place: String, fallback: T, block: () -> T): T =
    guarded(place, onFailure = { fallback }, block = block)

/** As [guarded] with a fallback, for work whose failure leaves nothing to answer. */
inline fun guarded(place: String, block: () -> Unit) = guarded(place, onFailure = {}, block = block)

/** As [guarded] with a fallback, for a failure that has something to do: [onFailure] runs once it is recorded. */
@Suppress("TooGenericExceptionCaught") // The one broad catch the guarded sites share.
inline fun <T> guarded(place: String, onFailure: (Exception) -> T, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Diagnostics.record(place, e)
    onFailure(e)
}
