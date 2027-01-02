import Foundation
import XCTest

/// Every gap, padding, stroke and corner in the app and its widgets is a token (`Spacing`, `Size`,
/// `Corner`, or a named constant), never a number at the call site: Android's `SpacingLiteralsTest`.
///
/// Matched: a number inside `padding(…)`, and one given to `spacing:`, `lineWidth:` or `cornerRadius:`.
/// Zero is not a gap, and a number that scales a token (`2 * Spacing.xs`) is arithmetic. Frames are not
/// matched, since a size drawn in one place is named where it is drawn, and nor is a constant declared
/// with a number, which review holds.
///
/// Read from the repository through this file's path, so it runs on a simulator only.
final class SpacingLiteralsTests: XCTestCase {

    private static let number = #"(?<![\w.])(?!0(?![.\d]))\d+(?:\.\d+)?(?![\w.]|\s*\*)"#

    /// The sources' offending calls in `text`, each as its line number and the call.
    private func literals(in text: String) throws -> [String] {
        let labelled = try NSRegularExpression(pattern: #"\b(?:spacing|lineWidth|cornerRadius):\s*"# + Self.number)
        let padding = try NSRegularExpression(pattern: #"\.padding\("#)
        let number = try NSRegularExpression(pattern: Self.number)
        let source = text as NSString
        let whole = NSRange(location: 0, length: source.length)
        func line(_ location: Int) -> Int { source.substring(to: location).filter { $0 == "\n" }.count + 1 }

        var found = labelled.matches(in: text, range: whole).map {
            "\(line($0.range.location)) \(source.substring(with: $0.range))"
        }
        for call in padding.matches(in: text, range: whole) {
            let arguments = Self.arguments(in: source, from: call.range.upperBound)
            if number.firstMatch(
                in: arguments, range: NSRange(location: 0, length: (arguments as NSString).length)
            ) != nil {
                found.append("\(line(call.range.location)) padding(\(arguments))")
            }
        }
        return found
    }

    /// The arguments of the call whose first argument starts at `start`, up to its matching close.
    private static func arguments(in source: NSString, from start: Int) -> String {
        var depth = 1
        for index in start..<source.length {
            switch source.character(at: index) {
            case 0x28: depth += 1
            case 0x29:
                depth -= 1
                if depth == 0 { return source.substring(with: NSRange(location: start, length: index - start)) }
            default: break
            }
        }
        return source.substring(from: start)
    }

    func testNoSpacingLiteralInTheAppOrItsWidgets() throws {
        let ios = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        for folder in ["SleevesUp", "SleevesUpWidgets"] {
            let root = ios.appendingPathComponent(folder)
            let files = try XCTUnwrap(FileManager.default.enumerator(at: root, includingPropertiesForKeys: nil))
                .compactMap { $0 as? URL }.filter { $0.pathExtension == "swift" }
            XCTAssertFalse(files.isEmpty, "no sources under \(root.path)")
            for file in files {
                let found = try literals(in: String(contentsOf: file, encoding: .utf8))
                XCTAssertEqual(found, [], "\(folder)/\(file.lastPathComponent): use a token")
            }
        }
    }

    /// What the scan must catch and what it must leave alone.
    func testTheScanTellsALiteralFromAToken() throws {
        for caught in [
            ".padding(10)", ".padding(.vertical, 10)", ".padding(.top, wide ? 6 : 0)", "VStack(spacing: 8)",
            "StrokeStyle(lineWidth: 2.5)", "RoundedRectangle(cornerRadius: 16)",
        ] {
            XCTAssertEqual(try literals(in: caught).count, 1, caught)
        }
        for allowed in [
            ".padding()", ".padding(.horizontal, Spacing.l)", ".padding(.bottom, on ? Spacing.s : 0)",
            "VStack(spacing: 0)",
            ".padding(.top, 2 * Spacing.xs)", "strokeBorder(ink, lineWidth: Size.hairline)", ".frame(width: 32)",
        ] {
            XCTAssertEqual(try literals(in: allowed), [], allowed)
        }
    }
}
