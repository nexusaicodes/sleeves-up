package com.checkin.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.OutputFile

/**
 * A check that compares two things and prints one line when they agree. The comparison itself is a
 * plain function in the same file, which throws with the message a reader can act on.
 *
 * Gradle only skips a task that declares both inputs and outputs, so the line is also written to
 * [stamp]: without it every `check` would pay for the comparison again.
 */
abstract class VerificationTask : DefaultTask() {
    @get:OutputFile
    abstract val stamp: RegularFileProperty

    init {
        group = "verification"
    }

    protected fun passed(summary: String) {
        logger.lifecycle(summary)
        stamp.get().asFile.apply { parentFile.mkdirs() }.writeText("$summary\n")
    }
}

internal fun bullets(items: Iterable<String>): String = items.joinToString("\n") { "  - $it" }
