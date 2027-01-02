package com.checkin.buildlogic

import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A library's manifest merges into the app's and can run code nobody calls: a startup initializer, a
 * provider or service another app binds to. None needs a permission or a networking class, so the
 * permission grep and the dex grep both pass it (emoji2's initializer, which asks Play services for
 * a font at every launch, is one). So everything the merged release manifest declares is
 * listed in merged-manifest-allowlist.txt, and anything new fails the build until someone decides
 * whether it stays (listed) or goes (`tools:node="remove"` in the app's manifest).
 */
@DisableCachingByDefault(because = "Compares two short lists; its only output is a stamp")
abstract class VerifyMergedManifest : VerificationTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val allowlist: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val list = allowlist.get().asFile
        val shipped = manifest.get().asFile.inputStream().use(::manifestEntries)
        passed(compareManifest(list.name, listedEntries(list.readText()), shipped))
    }
}

internal fun listedEntries(allowlist: String): Set<String> = allowlist.lines()
    .map { it.substringBefore('#').trim() }
    .filter { it.isNotEmpty() }
    .toSortedSet()

internal fun compareManifest(listName: String, listed: Set<String>, shipped: Set<String>): String {
    check(listed.isNotEmpty() && shipped.isNotEmpty()) {
        "Parsed nothing to compare (allowlist ${listed.size} lines, manifest ${shipped.size} entries). " +
            "A format changed, and this check would otherwise pass by finding nothing."
    }

    val unlisted = shipped - listed
    check(unlisted.isEmpty()) {
        "The merged release manifest declares entries $listName does not list:\n" + bullets(unlisted) +
            "\n\nbuild/outputs/logs/manifest-merger-release-report.txt names the library each came " +
            "from. Read what it does. If it reaches outside the app (another app, a provider, the " +
            "network) or runs unasked, remove it with tools:node=\"remove\" in AndroidManifest.xml; " +
            "otherwise list it, with a comment saying where it comes from."
    }

    // The reverse direction: an entry whose library left would otherwise stay listed, and the
    // list would go on vouching for something the APK no longer carries.
    val stale = listed - shipped
    check(stale.isEmpty()) {
        "$listName lists entries the merged release manifest no longer declares:\n" + bullets(stale) +
            "\n\nDelete them."
    }
    return "Merged manifest: ${shipped.size} entries, all listed."
}

/** Manifest elements that put a capability in the APK, each listed by its `android:name`. */
private val entryKinds = listOf("uses-permission", "uses-permission-sdk-23", "permission")

/**
 * Manifest elements that put code in the APK, each listed by its `android:name` plus what decides
 * whether another app can reach it: `exported`, the `permission` guarding it when one is set, and for
 * a provider its `authorities` and `grantUriPermissions`. Each intent filter is a `filter` line of its
 * own. A library bump that exports a listed component, drops its guard, widens a provider or adds a
 * filter (a deep link, a new broadcast) therefore changes a line.
 */
private val componentKinds = listOf("activity", "activity-alias", "service", "receiver", "provider")

private val dataAttributes = listOf(
    "scheme", "host", "port", "path", "pathPrefix", "pathSuffix", "pathPattern",
    "pathAdvancedPattern", "ssp", "sspPrefix", "sspSuffix", "sspPattern",
    "sspAdvancedPattern", "mimeType", "mimeGroup",
)

private const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"

/** Everything a merged manifest declares, one line each, in the allowlist's own notation. */
internal fun manifestEntries(manifest: InputStream): Set<String> {
    val root = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(manifest)
        .documentElement
    return buildList {
        entryKinds.forEach { kind -> root.descendants(kind).forEach { add("$kind ${it.androidName}") } }
        // Whether a feature is required decides which devices Play offers the app to.
        root.descendants("uses-feature").forEach {
            add("uses-feature ${it.androidName} required=${it.flag("required")}")
        }
        componentKinds.flatMap { root.descendants(it) }.forEach { component ->
            add(componentLine(component))
            component.descendants("intent-filter").forEach { add(filterLine(component, it)) }
        }
        // Startup initializers are meta-data under androidx.startup's provider, so the provider line
        // alone would admit every initializer any later library registers.
        root.descendants("meta-data").forEach { meta ->
            val startup = (meta.parentNode as Element).androidName == "androidx.startup.InitializationProvider"
            add("${if (startup) "initializer" else "meta-data"} ${meta.androidName}")
        }
        root.descendants("property").forEach { add("property ${it.androidName}") }
        // Package visibility: each <queries> child widens what the app can see of other apps.
        root.descendants("queries").flatMap { it.childNodes.elements() }.forEach { add(queryLine(it)) }
    }.toSortedSet()
}

private fun componentLine(component: Element): String {
    val guards = listOf("permission", "authorities", "grantUriPermissions")
        .mapNotNull { name -> component.android(name)?.let { "$name=$it" } }
    val head = "${component.tagName} ${component.androidName} exported=${component.flag("exported")}"
    return (listOf(head) + guards).joinToString(" ")
}

private fun filterLine(component: Element, filter: Element): String {
    fun values(tag: String, describe: (Element) -> String) = filter.descendants(tag).map(describe).sorted()
    val parts = listOf(
        "action" to values("action") { it.androidName },
        "category" to values("category") { it.androidName },
        "data" to values("data") { data ->
            dataAttributes.mapNotNull { name -> data.android(name)?.let { "$name:$it" } }.joinToString("+")
        },
    ).filter { it.second.isNotEmpty() }.map { (key, list) -> "$key=${list.joinToString(",")}" }
    return (listOf("filter ${component.androidName}") + parts).joinToString(" ")
}

private fun queryLine(child: Element): String {
    val target = when (child.tagName) {
        "provider" -> child.android("authorities").orEmpty()
        "intent" -> child.descendants("action").joinToString(",") { it.androidName }
        else -> child.androidName
    }
    return "queries ${child.tagName} $target"
}

private fun NodeList.elements(): List<Element> = (0 until length).mapNotNull { item(it) as? Element }

private fun Element.descendants(tag: String): List<Element> = getElementsByTagName(tag).elements()

private fun Element.android(name: String): String? = getAttributeNS(ANDROID_NAMESPACE, name).takeIf { it.isNotEmpty() }

private val Element.androidName: String get() = getAttributeNS(ANDROID_NAMESPACE, "name")

private fun Element.flag(name: String): String = android(name) ?: "unset"
