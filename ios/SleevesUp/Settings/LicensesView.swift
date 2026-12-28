import SwiftUI

/// One upstream project the app ships, grouped by project rather than by artifact.
struct OpenSourceLibrary: Identifiable {
    enum License: String {
        case apache2 = "Apache License 2.0"
        case mit = "MIT License"
        case ofl = "SIL Open Font License 1.1"

        /// The bundled text, which each licence obliges a shipped copy of.
        var resource: String {
            switch self {
            case .apache2: return "apache_2_0"
            case .mit: return "grdb_mit"
            case .ofl: return "ofl_1_1"
            }
        }
    }

    let name: String
    /// What of the app this covers, for the build's `verifyIosLicenseCoverage` to hold the list to what ships:
    /// a Maven module, a Swift package (`swift:`) or a font file (`font:`). A trailing `*` covers a prefix.
    let coordinates: String
    let copyright: String
    let license: License
    let note: String?
    var id: String { name }

    /// Everything linked into the app: GRDB through Swift Package Manager, the shared Kotlin code's
    /// runtime dependencies (`:shared`'s iOS klibraries), and the three typefaces, which Android ships
    /// too. Each font's copyright is the string in its own name table. Names, copyrights and licences stay
    /// English, as Android's do; only each note is in the app's language.
    static var all: [OpenSourceLibrary] {
        [
            OpenSourceLibrary(
                name: "GRDB.swift",
                coordinates: "swift:grdb.swift",
                copyright: "Copyright (C) 2015-2025 Gwendal Roué",
                license: .mit,
                note: String(app: "The SQLite database the record is kept in.")
            ),
            OpenSourceLibrary(
                name: "Kotlin Standard Library",
                coordinates: "org.jetbrains.kotlin:kotlin-stdlib",
                copyright: "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors",
                license: .apache2,
                note: String(app: "The runtime of the code shared with the Android app.")
            ),
            OpenSourceLibrary(
                name: "kotlinx-datetime",
                coordinates: "org.jetbrains.kotlinx:kotlinx-datetime*",
                copyright: "Copyright JetBrains s.r.o. and contributors",
                license: .apache2,
                note: String(app: "Dates and time zones in the shared code.")
            ),
            OpenSourceLibrary(
                name: "kotlinx.serialization",
                coordinates: "org.jetbrains.kotlinx:kotlinx-serialization-*",
                copyright: "Copyright JetBrains s.r.o. and contributors",
                license: .apache2,
                note: String(app: "Its core, which kotlinx-datetime depends on, and its JSON: the messages to the sync server and the record as sync sends it.")
            ),
            OpenSourceLibrary(
                name: "kotlinx.coroutines",
                coordinates: "org.jetbrains.kotlinx:kotlinx-coroutines-*",
                copyright: "Copyright JetBrains s.r.o. and contributors",
                license: .apache2,
                note: String(app: "What the shared sync code waits with.")
            ),
            OpenSourceLibrary(
                name: "kotlinx-atomicfu",
                coordinates: "org.jetbrains.kotlinx:atomicfu*",
                copyright: "Copyright JetBrains s.r.o. and contributors",
                license: .apache2,
                note: String(app: "Atomic values, which kotlinx.coroutines depends on.")
            ),
            OpenSourceLibrary(
                name: "Outfit",
                coordinates: "font:outfit_*",
                copyright: "Copyright © 2021 The Outfit Project Authors",
                license: .ofl,
                note: String(app: "Display, headline and title sizes.")
            ),
            OpenSourceLibrary(
                name: "Manrope",
                coordinates: "font:manrope_*",
                copyright: "Copyright © 2019 The Manrope Project Authors",
                license: .ofl,
                note: String(app: "Body and label sizes.")
            ),
            OpenSourceLibrary(
                name: "IBM Plex Sans Arabic",
                coordinates: "font:plex_arabic_*",
                copyright: "Copyright © 2019 IBM Corp.",
                license: .ofl,
                note: String(app: "All text when the app is in Arabic.")
            ),
            OpenSourceLibrary(
                name: "IBM Plex Sans Devanagari",
                coordinates: "font:plex_devanagari_*",
                copyright: "Copyright © 2019 IBM Corp.",
                license: .ofl,
                note: String(app: "All text when the app is in Hindi.")
            ),
        ]
    }
}

/// The Licences screen: each project with its copyright and licence, and the licence texts.
struct LicensesView: View {

    var body: some View {
        List {
            // The intro is plain caption text on paper above the cards, as Android's, not a tile.
            Section {
                ForEach(OpenSourceLibrary.all) { library in
                    VStack(alignment: .leading, spacing: Spacing.xs) {
                        Text(library.name).font(AppFont.titleMedium)
                        // Latin in every language: isolated left to right inside the page's direction,
                        // so an Arabic page keeps its order and punctuation.
                        Text(verbatim: "\u{2066}\(library.copyright)\u{2069}")
                            .font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                        Text(library.license.rawValue).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                        if let note = library.note {
                            Text(note).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                        }
                    }
                    .padding(.vertical, Spacing.xs)
                    .rowOnPaper()
                }
            } header: {
                Text("Sleeves Up is built on these projects. Grouped by upstream project rather than by artifact.")
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.inkMuted)
                    .textCase(nil)
            }
            Section {
                ForEach([OpenSourceLibrary.License.apache2, .mit, .ofl], id: \.self) { license in
                    NavigationLink(license == .mit ? "MIT License (GRDB.swift)" : license.rawValue) {
                        LicenseTextView(license: license)
                    }
                }
            } header: {
                SectionHeader("Licence Texts")
            }
            .rowOnPaper()
        }
        .listGutter()
        .screenBackground()
        .navigationTitle("Licences")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct LicenseTextView: View {
    let license: OpenSourceLibrary.License

    var body: some View {
        ScrollView {
            // Latin prose in every language, so set left to right whatever the page's direction.
            Text(verbatim: LicenseReflow.reflow(Self.text(license)))
                .font(AppFont.bodySmall)
                .frame(maxWidth: .infinity, alignment: .leading)
                .screenPadding()
                .environment(\.layoutDirection, .leftToRight)
        }
        .background(Palette.paper.ignoresSafeArea())
        .navigationTitle(license.rawValue)
        .navigationBarTitleDisplayMode(.inline)
    }

    static func text(_ license: OpenSourceLibrary.License) -> String {
        Bundle.main.url(forResource: license.resource, withExtension: "txt")
            .flatMap { url in recorded("LicensesView.text") { try String(contentsOf: url, encoding: .utf8) } } ?? ""
    }
}

/// A licence's shipped text with its hard wraps undone, so it flows to the screen's width in the body
/// face, as Android's `reflowParagraph`: paragraphs stay apart at their blank lines, and inside one,
/// wrapped lines join with a space. A line keeps its own line when it is a ruler (no letter at all),
/// a centred title line (indented `centredIndent` or more), or a heading: the paragraph's first line,
/// with no lower-case letter, under half as long as its longest line. Every word is kept.
enum LicenseReflow {

    /// A shipped line indented this far is centred text (Apache-2.0's title block), never a wrapped one.
    static let centredIndent = 12

    static func reflow(_ text: String) -> String {
        text.replacingOccurrences(of: "\r\n", with: "\n")
            .components(separatedBy: "\n")
            .split { $0.trimmingCharacters(in: .whitespaces).isEmpty }
            .map { paragraph(Array($0)) }
            .joined(separator: "\n\n")
    }

    static func paragraph(_ lines: [String]) -> String {
        let trimmed = lines.map { $0.trimmingCharacters(in: .whitespaces) }
        let longest = trimmed.map(\.count).max() ?? 0
        let alone = lines.indices.map { index -> Bool in
            let text = trimmed[index]
            let indent = lines[index].prefix { $0 == " " || $0 == "\t" }.count
            return !text.contains(where: \.isLetter)
                || indent >= centredIndent
                || (index == 0 && !text.contains(where: \.isLowercase) && text.count * 2 < longest)
        }
        var out = ""
        for index in lines.indices {
            if index > 0 { out += alone[index - 1] || alone[index] ? "\n" : " " }
            out += trimmed[index]
        }
        return out
    }
}
