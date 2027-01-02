package com.checkin.buildlogic

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * No top-level `@Composable` function runs past [limit] lines, from its `fun` line to its closing
 * brace. detekt's `LongMethod` leaves composables alone, since a long one is layout rather than
 * branching; this is the bound past which it is several layouts, and each deserves a name.
 *
 * [exceptions] fails in the other direction too: an entry whose function has been shortened, renamed
 * or removed has to go.
 */
@DisableCachingByDefault(because = "Reads text files; its only output is a stamp")
abstract class VerifyComposableLength : VerificationTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: DirectoryProperty

    @get:Input
    abstract val limit: Property<Int>

    /** The functions allowed past the limit, each as `File.kt: Function`. */
    @get:Input
    abstract val exceptions: SetProperty<String>

    @TaskAction
    fun verify() {
        val composables = sources.get().asFile.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { composablesIn(it.name, it.readText()) }
            .toList()
        passed(compareComposableLengths(composables, limit.get(), exceptions.get()))
    }
}

internal data class ComposableLength(val name: String, val lines: Int)

internal fun compareComposableLengths(
    composables: List<ComposableLength>,
    limit: Int,
    exceptions: Set<String>,
): String {
    check(composables.isNotEmpty()) {
        "Found no top-level @Composable function; the check would pass by measuring nothing."
    }

    val long = composables.filter { it.lines > limit }
    val refused = long.filterNot { it.name in exceptions }
    check(refused.isEmpty()) {
        "These @Composable functions run past $limit lines:\n" +
            bullets(refused.sortedByDescending { it.lines }.map { "${it.name} (${it.lines} lines)" }) +
            "\n\nGive each part of the layout its own composable."
    }

    val unneeded = exceptions - long.map { it.name }.toSet()
    check(unneeded.isEmpty()) {
        "These exceptions to the $limit-line limit cover no function past it:\n" + bullets(unneeded.sorted()) +
            "\n\nDelete them from verifyComposableLength in android/build.gradle.kts."
    }
    return "Composable length: ${composables.size} functions, all within $limit lines " +
        "but ${long.size} listed exceptions."
}

private val composableFunction = Regex(
    """(?m)^@Composable\b(?:\s+@[\w.:]+(?:\((?:[^()]|\([^()]*\))*\))?|\s+(?:private|internal|public|inline))*\s+(fun)\s+(?:<[^>]*>\s*)?([\w.]+)""",
)

/** Every top-level `@Composable` function of a file and its length; ktlint keeps top level at column 0. */
internal fun composablesIn(fileName: String, source: String): List<ComposableLength> {
    val code = maskKotlin(source)
    return composableFunction.findAll(code).map { match ->
        val start = checkNotNull(match.groups[1]).range.first
        val lines = code.substring(start, endOfFunction(code, start)).count { it == '\n' } + 1
        ComposableLength("$fileName: ${match.groupValues[2].substringAfterLast('.')}", lines)
    }.toList()
}

/**
 * Where the function starting at [start] ends: at the brace that closes its body, or, for an
 * expression body, at the first line break outside every bracket that no indented line follows.
 */
private fun endOfFunction(code: String, start: Int): Int {
    var depth = 0
    var expression = false
    return (start until code.length).firstOrNull { i ->
        when (code[i]) {
            '(', '[', '{' -> depth++
            ')', ']', '}' -> depth--
            '=' -> expression = expression || depth == 0
        }
        depth == 0 && if (expression) code[i] == '\n' && code.getOrNull(i + 1) != ' ' else code[i] == '}'
    } ?: code.length
}
