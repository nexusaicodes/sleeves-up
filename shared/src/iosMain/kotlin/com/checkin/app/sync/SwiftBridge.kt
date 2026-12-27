package com.checkin.app.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

// What Swift needs to run sync and cannot reach itself (ios/README.md, "Swift sees the shared code").

/** Where sync runs on iOS: the main thread, which its ports' `@MainActor` classes are called on. */
fun mainSyncScope(): CoroutineScope = CoroutineScope(MainScope().coroutineContext + Dispatchers.Main.immediate)

/** Tells [onChange], on the main thread, how this runner's rounds stand, at once and at each change. */
fun SyncRunner.watchRounds(onChange: (running: Boolean, ended: Long) -> Unit): SyncCancel {
    val watching = mainSyncScope().launch {
        combine(running, roundsEnded) { running, ended -> running to ended }
            .collect { (running, ended) -> onChange(running, ended) }
    }
    return SyncCancel { watching.cancel() }
}

/** Throws this, so Swift catches the error itself: its own, where one crossed Kotlin, else an `NSError`. */
@Throws(Throwable::class)
fun Throwable.rethrow(): Unit = throw this
