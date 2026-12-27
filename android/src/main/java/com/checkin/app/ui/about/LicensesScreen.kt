package com.checkin.app.ui.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.tokens.highlight
import com.checkin.app.R
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.LocalAppMessages
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.SectionCard
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.screenContentPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The license list, as its own destination because it is longer than the whole of Settings.
 *
 * Licences flagged [LibraryLicense.bundled] have their text shipped rather than linked. Every link
 * here hands a URL to the browser via [ExternalLinks], which needs a browser and a connection — so
 * on an offline device a link alone would leave unreadable the licences the app is obliged to
 * reproduce in full: Apache-2.0 and MIT for the code, the OFL for the bundled typefaces.
 */
@Composable
fun LicensesScreen(innerPadding: PaddingValues) {
    val bundledLicenses = remember { LibraryLicense.entries.filter { it.bundled } }
    // Saved, since a rotation mid-licence would otherwise lose the reader's place.
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val paragraphs = rememberLicenseParagraphs(expanded)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = screenContentPadding(innerPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.L),
    ) {
        item {
            Text(
                text = stringResource(R.string.licenses_intro),
                style = SparkTheme.typography.caption,
                color = SparkTheme.colors.onBackgroundVariant,
            )
        }

        items(OPEN_SOURCE_LIBRARIES) { library -> LibraryCard(library) }

        // Driven by the `bundled` flag rather than a hardcoded Apache block, so a third bundled
        // licence becomes an enum entry and a raw file, not another copy of this section.
        bundledLicenses.forEach { license ->
            fullTextItems(
                license = license,
                open = license.name in expanded,
                paragraphs = paragraphs[license.name].orEmpty(),
                onToggle = { open ->
                    expanded = if (open) expanded + license.name else expanded - license.name
                },
            )
        }
    }
}

/**
 * The paragraphs of each licence in [expanded], by [LibraryLicense] name, absent until read. Read on
 * expand, not at screen entry, and off the main thread: the common visit opens none. Held for the
 * screen but never saved, since 11 KB per licence in the state bundle costs more than reading the
 * file again.
 */
@Composable
private fun rememberLicenseParagraphs(expanded: Set<String>): Map<String, List<String>> {
    val resources = LocalResources.current
    val paragraphs = remember { mutableStateMapOf<String, List<String>>() }
    LaunchedEffect(expanded) {
        expanded.forEach { name ->
            if (paragraphs[name] == null) {
                val license = LibraryLicense.valueOf(name)
                paragraphs[name] = withContext(Dispatchers.IO) {
                    resources
                        .openRawResource(license.rawTextRes())
                        .bufferedReader()
                        .use { it.readText() }
                        .split(PARAGRAPH_BREAK)
                        .map(::reflowParagraph)
                }
            }
        }
    }
    return paragraphs
}

/** One upstream project: its artifacts, its copyright line, its note and its licences' links. */
@Composable
private fun LibraryCard(library: OpenSourceLibrary) {
    // The context is for the intent launchers.
    val context = LocalContext.current
    val messages = LocalAppMessages.current
    val noBrowser = stringResource(R.string.about_no_browser)
    val noHandler = stringResource(R.string.about_no_handler)

    // Every card ends in its links' 48 targets, so its bottom padding gives up their overhang.
    SectionCard(title = library.name, endsWithTarget = true) {
        // Maven coordinates are code, so they take monospace, the app's one code face. They and
        // the copyright line are Latin text in either language, so each is isolated left to right
        // and keeps its order ("androidx.*", a closing full stop) on an Arabic page.
        Text(
            text = isolatedLtr(library.coordinates),
            style = SparkTheme.typography.caption,
            fontFamily = FontFamily.Monospace,
            color = SparkTheme.colors.onBackgroundVariant,
        )
        Text(
            text = isolatedLtr(library.copyright),
            style = SparkTheme.typography.caption,
            color = SparkTheme.colors.onBackgroundVariant,
        )
        library.note?.let {
            Spacer(modifier = Modifier.height(Spacing.S))
            Text(text = stringResource(it), style = SparkTheme.typography.caption)
        }
        // Kept wide: the two CameraX licences sit side by side, and adjacent tap targets
        // this small are easy to confuse for one another. A row that runs out of width wraps.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.L)) {
            library.licenses.forEach { license ->
                LicenseLink(
                    license = license,
                    onClick = {
                        if (!ExternalLinks.openUrl(context, license.url)) {
                            val copied = ExternalLinks.copyToClipboard(
                                context,
                                label = license.displayName,
                                text = license.url,
                            )
                            val message = if (copied) noBrowser else noHandler
                            messages.show(message)
                        }
                    },
                )
            }
        }
    }
}

/**
 * [license]'s toggle and, while [open], its full text. Each paragraph is a lazy item of its own:
 * Apache-2.0 alone splits into 33, and composing them all on the frame the toggle flips is long
 * enough to see. [onToggle] takes whether the text should be open.
 */
private fun LazyListScope.fullTextItems(
    license: LibraryLicense,
    open: Boolean,
    paragraphs: List<String>,
    onToggle: (open: Boolean) -> Unit,
) {
    item(key = "toggle-${license.name}") {
        Button.Tertiary(
            onClick = { onToggle(!open) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (open) R.string.licenses_hide_full_text else R.string.licenses_show_full_text,
                    license.displayName,
                ),
            )
        }
    }
    if (open) {
        // The licence texts are English documents in either language, so they read left to right,
        // each paragraph the list's full width so a one-line paragraph sits at the left edge too.
        items(paragraphs) { paragraph ->
            Text(
                text = paragraph,
                style = SparkTheme.typography.caption.copy(textDirection = TextDirection.Ltr),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * The raw resource holding a licence's full text. Kept here rather than on [LibraryLicense] so the
 * enum stays plain Kotlin with no generated-resource references, and remains unit-testable as such.
 */
private fun LibraryLicense.rawTextRes(): Int = when (this) {
    LibraryLicense.APACHE_2_0 -> R.raw.apache_2_0
    LibraryLicense.OFL_1_1 -> R.raw.ofl_1_1
    LibraryLicense.MIT -> R.raw.mit
    // The rest link out; `bundled` is false for them and this is never reached.
    else -> error("$name has no bundled text")
}

/**
 * One licence link: its name in `body2` emphasis and `main`, then the trailing [AppIcons.OpenElsewhere]
 * that every link leaving the app carries (Settings' About rows draw the same), [Spacing.S] apart. A
 * bare clickable text is only as tall as its glyphs, so the floor brings the target to
 * [MIN_TOUCH_TARGET] with the link centred in it; the role makes TalkBack announce a button rather than
 * read it as prose, and the icon says it opens outside the app, as on the About rows.
 */
@Composable
private fun LicenseLink(license: LibraryLicense, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = MIN_TOUCH_TARGET),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = license.displayName,
            style = SparkTheme.typography.body2.highlight,
            color = SparkTheme.colors.main,
        )
        Spacer(modifier = Modifier.width(Spacing.S))
        Icon(
            sparkIcon = AppIcons.OpenElsewhere,
            contentDescription = stringResource(R.string.about_open_link),
            tint = SparkTheme.colors.onBackgroundVariant,
        )
    }
}

/** Paragraphs in the licence text are separated by a blank line. */
internal val PARAGRAPH_BREAK = Regex("\\n\\s*\\n")

/** A shipped line indented this far is centred text (Apache-2.0's title block), never a wrapped one. */
private const val CENTRED_INDENT = 12

/**
 * One paragraph of a licence's shipped text, its hard wraps undone so it flows to the screen's width in
 * the body face. Wrapped lines join with a space. A line keeps its own line when it is a ruler (no
 * letter at all), a centred title line (indented [CENTRED_INDENT] or more), or a heading: the
 * paragraph's first line, with no lower-case letter, under half as long as the paragraph's longest line
 * (OFL's `PREAMBLE` and `DISCLAIMER`). A warranty paragraph set wholly in capitals runs to the wrap
 * column, so it reflows like any other. Every word is kept: only the line breaks and the indentation
 * around them change.
 */
internal fun reflowParagraph(paragraph: String): String {
    val lines = paragraph.lines().filter(String::isNotBlank)
    val longest = lines.maxOfOrNull { it.trim().length } ?: 0
    val alone = lines.mapIndexed { index, raw ->
        val text = raw.trim()
        text.none(Char::isLetter) ||
            raw.length - raw.trimStart().length >= CENTRED_INDENT ||
            (index == 0 && text.none(Char::isLowerCase) && text.length * 2 < longest)
    }
    return buildString {
        lines.forEachIndexed { index, raw ->
            if (index > 0) append(if (alone[index - 1] || alone[index]) '\n' else ' ')
            append(raw.trim())
        }
    }
}

/**
 * [text] inside a left-to-right isolate (U+2066 … U+2069): its own characters keep left-to-right order
 * while the paragraph around it stays in the page's direction and alignment.
 */
internal fun isolatedLtr(text: String): String = "\u2066$text\u2069"
