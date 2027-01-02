import Foundation
import XCTest

/// The Android app's string resources, for the tests that hold iOS's copy to them. Read from the
/// repository through this file's path, so they run on a simulator only.
enum AndroidResources {
    static var repository: URL {
        URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    }

    static func strings(_ folder: String = "values") throws -> [String: String] {
        let xml = try String(
            contentsOf: repository.appendingPathComponent("android/src/main/res/\(folder)/strings.xml"), encoding: .utf8
        )
        let pattern = try NSRegularExpression(
            pattern: #"<string name="([^"]+)"[^>]*>(.*?)</string>"#, options: [.dotMatchesLineSeparators]
        )
        var strings: [String: String] = [:]
        for match in pattern.matches(in: xml, range: NSRange(xml.startIndex..., in: xml)) {
            let name = String(xml[Range(match.range(at: 1), in: xml)!])
            var value = String(xml[Range(match.range(at: 2), in: xml)!]).trimmingCharacters(in: .whitespaces)
            if value.count >= 2, value.hasPrefix("\""), value.hasSuffix("\"") {
                value = String(value.dropFirst().dropLast())
            }
            strings[name] = value.replacingOccurrences(of: "\\'", with: "'")
                .replacingOccurrences(of: "\\\"", with: "\"")
        }
        return strings
    }

    /// Each quantity of one `<plurals>` entry in `strings.xml`, its `%d` left in place.
    static func plural(_ name: String, _ folder: String = "values") throws -> [String: String] {
        let xml = try String(
            contentsOf: repository.appendingPathComponent("android/src/main/res/\(folder)/strings.xml"), encoding: .utf8
        )
        let block = try XCTUnwrap(
            try matches(
                #"<plurals name="\#(name)">(.*?)</plurals>"#, in: xml, options: [.dotMatchesLineSeparators]
            ).first
        )[0]
        return Dictionary(
            uniqueKeysWithValues: try matches(#"<item quantity="(\w+)">(.*?)</item>"#, in: block).map { ($0[0], $0[1]) }
        )
    }

    static func matches(
        _ pattern: String, in text: String, options: NSRegularExpression.Options = []
    ) throws -> [[String]] {
        let regex = try NSRegularExpression(pattern: pattern, options: options)
        return regex.matches(in: text, range: NSRange(text.startIndex..., in: text)).map { match in
            (1..<match.numberOfRanges).map { String(text[Range(match.range(at: $0), in: text)!]) }
        }
    }
}
