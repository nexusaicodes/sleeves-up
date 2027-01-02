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
 * mechanical: a package, file or type is added, renamed or deleted and the prose keeps the old name.
 * That is checked rather than re-read. Only names are automated: what a type *does* is prose and stays
 * human, exactly as with the licence list, and lives in its KDoc.
 */
@DisableCachingByDefault(because = "Reads text files; its only output is a stamp")
abstract class VerifyDocMap : VerificationTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val map: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pages: ConfigurableFileCollection

    /** Names the prose may use that no source here declares: the platform's, a library's, a tool's. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val externalNames: RegularFileProperty

    /**
     * Source roots, each required to hold Kotlin. The app's main sources and
     * `:shared`'s common and iOS ones are one map: a type moved into `:shared` is still the app's code, so its
     * package is documented and its comments checked like any other.
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mainSources: ConfigurableFileCollection

    /** Build scripts and build-logic, whose comments are checked like the main sources'. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val buildSources: ConfigurableFileCollection

    /** Everything else the prose may name: both Kotlin test trees and iOS's Swift. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val otherSources: ConfigurableFileCollection

    /** What every reported path is relative to. */
    @get:Internal
    abstract val repository: DirectoryProperty

    @TaskAction
    fun verify() {
        // Checked per root, so a tree that silently stops holding sources fails rather than shrinking
        // the comparison.
        val main = mainSources.files.associateWith(::sourcesUnder)
        main.forEach { (root, files) ->
            check(files.isNotEmpty()) {
                "Found no sources under $root. This check would otherwise pass by finding nothing to compare against."
            }
        }
        val paths = main.flatMap { (root, files) ->
            files.map { repository.get().file(it.path).asFile.relativeTo(root).path }
        }
        passed(
            compareDocMap(
                docs = Docs(
                    map = map.get().asFile.readText(),
                    pages = pages.files.sorted().map { it.readText() },
                    externalNames = listedEntries(externalNames.get().asFile.readText()),
                ),
                packages = packagesOf(paths),
                commented = main.values.flatten() + buildSources.files.flatMap(::sourcesUnder),
                others = otherSources.files.flatMap(::sourcesUnder),
            ),
        )
    }

    private fun sourcesUnder(root: File): List<SourceFile> = root.walkTopDown()
        .filter { it.isFile && it.extension in setOf("kt", "kts", "swift") }
        .map { SourceFile(it.relativeTo(repository.get().asFile).path, it.readText()) }
        .toList()
}

/** A source file by its path from the repository root. */
internal data class SourceFile(val path: String, val text: String) {
    val name: String get() = path.substringAfterLast('/').substringBeforeLast('.')
}

/**
 * The packages holding [paths], each relative to its source root, as Key Source Paths writes them: from
 * `com.checkin.app` down, whose own files are its "root" line. One outside it keeps its whole path.
 */
internal fun packagesOf(paths: List<String>): Set<String> = paths
    .map { it.substringBeforeLast('/', "") }
    .filterNot { it == APP_PACKAGE }
    .map { it.removePrefix("$APP_PACKAGE/") }
    .toSortedSet()

private const val APP_PACKAGE = "com/checkin/app"

/** CLAUDE.md, the `docs/` pages, and the names from outside this repository they may use. */
internal data class Docs(val map: String, val pages: List<String>, val externalNames: Set<String>)

/** [commented] is the sources whose comments are checked as well; [others] only resolve names. */
internal fun compareDocMap(
    docs: Docs,
    packages: Set<String>,
    commented: List<SourceFile>,
    others: List<SourceFile>,
): String {
    comparePackages(mappedPackages(docs.map), packages)

    val spans = (listOf(docs.map) + docs.pages).flatMap(::codeSpans)
    val everyFile = commented + others
    val namedPaths = spans.filter { it.matches(Regex("""[\w/.+-]+\.(?:kt|swift)""")) }.toSet()
    val dangling = namedPaths
        .filterNot { path -> everyFile.any { it.path == path || it.path.endsWith("/$path") } }
        .sorted()
    check(dangling.isEmpty()) {
        "CLAUDE.md, docs/ or a skill names these files, and none of them exists:\n" + bullets(dangling) +
            "\n\nA rename updates both ends, or the map sends a reader somewhere empty."
    }

    val namedTypes = spans.mapNotNull(::typeNamedBy).toSortedSet()
    compareTypes(namedTypes, declared = everyFile.flatMap(::declaredNames).toSet(), docs.externalNames)

    val staleMembers = staleMembersIn(commented)
    check(staleMembers.isEmpty()) {
        "These comments name a member that no longer exists on a project type:\n" + bullets(staleMembers) +
            "\n\nA rename updates the prose beside it, or the comment sends a reader after a " +
            "symbol they cannot grep for."
    }

    return "Doc map: ${packages.size} packages all mapped in CLAUDE.md, ${namedPaths.size} file paths and " +
        "${namedTypes.size} type names all resolve (${docs.externalNames.size} external), no comment names a gone member."
}

private fun comparePackages(mapped: Set<String>, packages: Set<String>) {
    val unmapped = packages - mapped
    check(unmapped.isEmpty()) {
        "These packages hold sources but CLAUDE.md's Key Source Paths does not list them:\n" + bullets(unmapped) +
            "\n\nAdd a line for each, `- **`package/`** — what it holds`. A package the map omits is one a " +
            "newcomer can only find by grepping for something they cannot name."
    }
    val gone = mapped - packages
    check(gone.isEmpty()) {
        "CLAUDE.md's Key Source Paths lists these packages, and none of them holds a source:\n" + bullets(gone) +
            "\n\nRename or delete the line."
    }
}

private fun compareTypes(named: Set<String>, declared: Set<String>, externalNames: Set<String>) {
    val unknown = named - declared - externalNames
    check(unknown.isEmpty()) {
        "CLAUDE.md, docs/ or a skill names these types, and no Kotlin or Swift source declares them:\n" +
            bullets(unknown) +
            "\n\nCorrect a name that was renamed or deleted. One that belongs to a platform, a library or a " +
            "tool goes in docs/external-names.txt."
    }
    val unneeded = externalNames.filter { it !in named || it in declared }
    check(unneeded.isEmpty()) {
        "docs/external-names.txt lists names no page uses, or that a source here declares:\n" + bullets(unneeded) +
            "\n\nDelete them."
    }
}

/** The packages Key Source Paths gives a line to, each opening with its path in bold code. */
private fun mappedPackages(map: String): Set<String> =
    Regex("""(?m)^- \*\*`([a-z/]+)/`\*\*""").findAll(map).map { it.groupValues[1] }.toSortedSet()

/** The inline code of a Markdown page, its fenced blocks left out. */
private fun codeSpans(page: String): List<String> =
    Regex("""`([^`\n]+)`""").findAll(Regex("""(?ms)^\s*```.*?^\s*```""").replace(page, "")).map {
        it.groupValues[1]
    }.toList()

/**
 * The type a code span opens with, on its own, after its package path or before a member, an argument
 * list or a wildcard: `Habit`, `util/TimeFormat`, `Step.PENDING`, `@Composable`. Null for anything else,
 * a constant in capitals and a file or folder name included.
 */
internal fun typeNamedBy(span: String): String? = Regex(
    """@?(?:[a-z]\w*/)*([A-Z]\w*[a-z]\w*)(?![\w/*-])(?!\.(?:db|md|plist|txt|xcconfig|xcprivacy|resolved|xml|kts?|swift)\b).*""",
)
    .matchEntire(span)?.groupValues?.get(1)

/**
 * Every capitalised name [file] declares, a composable function's included, and its own name. A
 * function's or property's receiver is not one: extending a platform type does not declare it.
 */
internal fun declaredNames(file: SourceFile): List<String> {
    // A test's string may hold a declaration of its own, as this check's tests do.
    val code = if (file.path.endsWith(".swift")) comments.replace(file.text, " ") else maskKotlin(file.text)
    return listOf(declaredTypes, declaredMembers)
        .flatMap { pattern -> pattern.findAll(code).map { it.groupValues[1] } } + file.name
}

private val declaredTypes =
    Regex("""\b(?:class|object|interface|typealias|struct|enum|protocol|actor)\s+([A-Z]\w*)""")

private val declaredMembers =
    Regex("""\b(?:fun|func|val|var|let)\s+(?:<[^>]*>\s*)?(?:\w+(?:<[^>]*>)?\.)*([A-Z]\w*)\s*[(:=]""")

private val comments = Regex("""/\*(?s:.*?)\*/|//[^\n]*""")

private fun wordsIn(text: String): Set<String> =
    Regex("""[A-Za-z_][A-Za-z0-9_]*""").findAll(text).map { it.value }.toSet()

/**
 * Comments naming a member that has been renamed or deleted off a project type. Both halves are
 * deliberately narrow, because a noisy gate here is worse than none. A member counts as there when the
 * file declaring its owner holds the word, or when code reaches it through the owner.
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
    val code = sources.map { maskKotlin(it.text) }
    // By owner: every word of the files declaring it, and every member some code reaches through it, which
    // is how an extension declared elsewhere counts.
    val members = mutableMapOf<String, MutableSet<String>>()
    code.forEach { file ->
        val words by lazy { wordsIn(file) }
        topLevelTypes.findAll(file).forEach { members.getOrPut(it.groupValues[1], ::mutableSetOf) += words }
    }
    code.forEach { file ->
        memberReferences.findAll(file).forEach { (_, owner, member) -> members[owner]?.add(member) }
    }
    return sources.asSequence()
        .flatMap { comments.findAll(it.text) }
        .flatMap { memberReferences.findAll(it.value) }
        .filter { (_, owner, member) -> members[owner]?.contains(member) == false }
        .map { it.value }
        .toSortedSet()
}

private operator fun MatchResult.component1() = value
private operator fun MatchResult.component2() = groupValues[1]
private operator fun MatchResult.component3() = groupValues[2]

private val topLevelTypes = Regex(
    """(?m)^(?:internal |private |public |abstract |sealed |data |open )*(?:class|object|interface)\s+([A-Z][A-Za-z0-9_]*)""",
)

private val memberReferences = Regex("""\b([A-Z][A-Za-z0-9_]*)\.([A-Za-z_][A-Za-z0-9_]*)\b""")
