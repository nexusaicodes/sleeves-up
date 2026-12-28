import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// What is kept of a failure, and that the app's log and its widget's meet in the feedback email.
final class DiagnosticsTests: XCTestCase {

    private var folder: URL!

    override func setUpWithError() throws {
        folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        addTeardownBlock { [folder] in try? FileManager.default.removeItem(at: folder!) }
    }

    private enum Broken: Error { case habit(String) }

    private func store(widgetText: @escaping () -> String = { "" }) -> FailureStore {
        let file = folder.appendingPathComponent("failures.plist")
        return FailureStore(open: { try InstallFile(url: file, recordsFailures: false) }, widgetText: widgetText)
    }

    private func failure(_ place: String, _ error: Error = CocoaError(.fileNoSuchFile), at seconds: TimeInterval = 0)
        -> Diagnostics.Failure {
        Diagnostics.Failure(place, error, at: Date(timeIntervalSince1970: seconds))
    }

    func testAnErrorsMessageIsNeverKept() throws {
        let personal = "me@example.com https://example.com Morning run"
        let failures = [
            failure("A.read", NSError(domain: "NSCocoaErrorDomain", code: 640, userInfo: [
                NSLocalizedDescriptionKey: personal, NSURLErrorKey: URL(string: "https://example.com")!,
            ])),
            failure("B.read", DatabaseError(resultCode: .SQLITE_CONSTRAINT_UNIQUE, message: personal)),
            failure("C.read", Broken.habit("Morning run")),
        ]
        let store = store()
        failures.forEach(store.keep)
        let kept = store.recent().joined() + failures.map(WidgetFailures.line).joined()
        for part in ["example", "Morning", "https"] { XCTAssertFalse(kept.contains(part), part) }
        XCTAssertEqual(failures.map(\.code), ["NSCocoaErrorDomain:640", "SQLite:2067", "0"])
        XCTAssertEqual(failures.map(\.type), ["NSError", "DatabaseError", "Broken"])
    }

    func testAKotlinExceptionIsNamed() {
        let store = store()
        XCTAssertThrowsError(try UriTemplate.shared.expand(template: "{+a}{", values: [:])) { error in
            store.keep(failure("A.expand", error))
        }
        XCTAssertFalse(store.recent()[0].contains(" NSError "), store.recent()[0])
    }

    func testAFailureOutlivesTheProcessAndRepeatsAreCounted() {
        let last = store()
        last.keep(failure("A.read", at: 1))
        // Reading waits for the write queued before it.
        XCTAssertEqual(last.recent().count, 1)
        let next = store()
        next.keep(failure("A.read", at: 2))
        XCTAssertEqual(next.recent(), ["1970-01-01T00:00:02Z A.read NSError NSCocoaErrorDomain:4 x2"])
    }

    func testFailuresMetWhileTheFileIsLockedAreKeptOnceItOpens() {
        let last = store()
        last.keep(failure("A.read", at: 1))
        // Reading waits for the write queued before it.
        XCTAssertEqual(last.recent().count, 1)
        var locked = true
        let file = folder.appendingPathComponent("failures.plist")
        let store = FailureStore(
            open: {
                if locked { throw CocoaError(.fileReadNoPermission) }
                return try InstallFile(url: file, recordsFailures: false)
            },
            widgetText: { "" }
        )
        store.keep(failure("B.read", at: 2))
        XCTAssertEqual(store.recent().count, 1)
        locked = false
        XCTAssertEqual(store.recent().count, 2)
    }

    func testTheWidgetsLinesReadAsTheSharedLog() throws {
        let file = folder.appendingPathComponent(WidgetFailures.fileName)
        for second in 1...2 {
            try WidgetFailures.append(failure("CheckInWidget.read", at: TimeInterval(second)), to: file)
        }
        let store = store { WidgetFailures.text(of: file) }
        store.keep(failure("A.read", at: 5))
        XCTAssertEqual(store.recent(), [
            "1970-01-01T00:00:05Z A.read NSError NSCocoaErrorDomain:4",
            "1970-01-01T00:00:02Z CheckInWidget.read NSError NSCocoaErrorDomain:4 x2",
        ])
        XCTAssertEqual(try file.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
    }

    func testTheWidgetsFileKeepsItsNewestLines() throws {
        let file = folder.appendingPathComponent(WidgetFailures.fileName)
        for second in 0..<(WidgetFailures.capacity + 5) {
            try WidgetFailures.append(failure("P\(second)", at: TimeInterval(second)), to: file)
        }
        let lines = WidgetFailures.text(of: file).split(separator: "\n")
        XCTAssertEqual(lines.count, WidgetFailures.capacity)
        XCTAssertTrue(lines.last!.contains("\tP\(WidgetFailures.capacity + 4)\t"))
    }

    func testRecordedAnswersTheWorkOrNil() async {
        XCTAssertEqual(recorded("A.read") { 1 }, 1)
        XCTAssertNil(recorded("A.read") { () throws -> Int in throw CancellationError() })
        let waited: Int? = await recorded("A.read") { () async throws -> Int in throw CancellationError() }
        XCTAssertNil(waited)
    }
}
