package com.checkin.buildlogic

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

/**
 * CLAUDE.md, with the `docs/` pages it points to, is the tree's map, and the way it goes wrong is
 * mechanical: a file is added, renamed or moved and the prose keeps the old name, or a new file never
 * earns a line. That is checked rather than re-read. Only the file-name half is automated: what a
 * file *does* is prose and stays human, exactly as with the licence list.
 */
@DisableCachingByDefault(because = "Reads text files; its only output is a stamp")
abstract class VerifyDocMap : VerificationTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val map: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pages: ConfigurableFileCollection

    /**
     * Roots, each required to hold Kotlin. The app's main sources and `:shared`'s common ones are one
     * map: a type moved into `:shared` is still the app's code, so it is documented, path-checked and
     * member-checked like any other.
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mainSources: ConfigurableFileCollection

    /**
     * The map names test files too, so the dangling-path half searches both trees. Only main is
     * required to be *documented* — a fixture is found from the test that uses it.
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val testSources: ConfigurableFileCollection

    /** Build scripts and build-logic, whose comments are checked like the main sources'. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val buildSources: ConfigurableFileCollection

    /** What every reported path is relative to. */
    @get:Internal
    abstract val repository: DirectoryProperty

    @TaskAction
    fun verify() {
        // Checked per root, so a tree that silently stops holding sources fails rather than shrinking
        // the comparison.
        val main = mainSources.files.flatMap { root ->
            kotlinUnder(root).also {
                check(it.isNotEmpty()) {
                    "Found no .kt files under $root. This check would otherwise pass by finding nothing " +
                        "to compare against."
                }
            }
        }
        passed(
            compareDocMap(
                map = map.get().asFile.readText(),
                pages = pages.files.sorted().map { it.readText() },
                main = main,
                tests = testSources.files.flatMap(::kotlinUnder),
                build = buildSources.files.flatMap(::kotlinUnder),
            ),
        )
    }

    private fun kotlinUnder(root: File): List<SourceFile> = root.walkTopDown()
        .filter { it.isFile && it.extension in setOf("kt", "kts") }
        .map { SourceFile(it.relativeTo(repository.get().asFile).path, it.readText()) }
        .toList()
}

/** A source file by its path from the repository root. */
internal data class SourceFile(val path: String, val text: String) {
    val name: String get() = path.substringAfterLast('/').substringBeforeLast('.')
}

internal fun compareDocMap(
    map: String,
    pages: List<String>,
    main: List<SourceFile>,
    tests: List<SourceFile>,
    build: List<SourceFile>,
): String {
    // Bare-word match, so a name counts however the prose wraps it in backticks or punctuation.
    // CLAUDE.md alone: a file's line belongs in Key Source Paths, not in a docs/ page.
    val words = wordsIn(map)
    val undocumented = main.filterNot { it.name in words }.map { it.path }.sorted()
    check(undocumented.isEmpty()) {
        "These files exist but CLAUDE.md does not name them:\n" + bullets(undocumented) +
            "\n\nAdd each to the Key Source Paths list with a phrase saying what it holds. A file " +
            "the map omits is one a newcomer can only find by grepping for something they cannot name."
    }

    // The other direction: the map naming a .kt path that no longer resolves, which is what a
    // rename leaves behind. Only explicit paths are checked.
    val namedPaths = (listOf(map) + pages)
        .flatMap { page -> Regex("""`([A-Za-z0-9_/.]+\.kt)`""").findAll(page).map { it.groupValues[1] } }
        .toSet()
    val everyFile = main + tests + build
    val dangling = namedPaths.filterNot { path ->
        everyFile.any { it.path == path || it.path.endsWith("/$path") }
    }.sorted()
    check(dangling.isEmpty()) {
        "CLAUDE.md or docs/ names these files, and none of them exists:\n" + bullets(dangling) +
            "\n\nA rename updates both ends, or the map sends a reader somewhere empty."
    }

    val staleMembers = staleMembersIn(main + build)
    check(staleMembers.isEmpty()) {
        "These comments name a member that no longer exists on a project type:\n" + bullets(staleMembers) +
            "\n\nA rename updates the prose beside it, or the comment sends a reader after a " +
            "symbol they cannot grep for."
    }

    return "Doc map: ${main.size} main sources all named in CLAUDE.md, " +
        "${namedPaths.size} explicit paths all resolve, no comment names a gone member."
}

private val comments = Regex("""/\*(?s:.*?)\*/|//[^\n]*""")

private fun wordsIn(text: String): Set<String> =
    Regex("""[A-Za-z_][A-Za-z0-9_]*""").findAll(text).map { it.value }.toSet()

/**
 * Comments naming a member that has been renamed or deleted off a project type. Both halves are
 * deliberately narrow, because a noisy gate here is worse than none.
 *
 * Only *top-level* project types count as owners. That excludes platform names the prose
 * legitimately discusses without calling (Intent.ACTION_SEND, Face.getScore), and it excludes
 * nested types whose simple name collides with a platform one — `ServiceReconciler.Result` is
 * why, since NudgeWorker rightly writes `Result.failure()` for a method it never calls.
 *
 * What it does NOT catch: a reference whose *owner* is gone entirely. Catching that needs a
 * rule that can tell a deleted project type from a platform one, and every version tried
 * flagged real platform references — measured at 14 false positives to 1 true one. Left
 * uncaught on purpose rather than gated dishonestly.
 */
private fun staleMembersIn(sources: List<SourceFile>): Set<String> {
    val text = sources.joinToString("\n") { it.text }
    val code = comments.replace(text, " ")
    val codeWords = wordsIn(code)
    val owners = Regex(
        """(?m)^(?:internal |private |public |abstract |sealed |data |open )*(?:class|object|interface)\s+([A-Z][A-Za-z0-9_]*)""",
    ).findAll(code).map { it.groupValues[1] }.toSet()
    return comments.findAll(text)
        .flatMap { Regex("""\b([A-Z][A-Za-z0-9_]*)\.([A-Za-z_][A-Za-z0-9_]*)\b""").findAll(it.value) }
        .filter { it.groupValues[1] in owners && it.groupValues[2] !in codeWords }
        .map { it.value }
        .toSortedSet()
}
