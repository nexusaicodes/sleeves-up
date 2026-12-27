import Foundation

/// The widget extension's failures, in a file of its own beside the record, where the app reads them
/// for the feedback email (`FailureStore.recent`). Only the extension writes it, so neither process can
/// overwrite the other's. The extension links no shared code, so each failure is written by hand as a
/// line of the shared `FailureLog`'s form.
enum WidgetFailures {

    static let fileName = "widget-failures.log"

    /// How many lines are kept, newest last.
    static let capacity = 50

    private static let queue = DispatchQueue(label: "com.nexusai.sleevesup.widget-failures", qos: .utility)

    /// Adds `failure` in the background. One that cannot be written is dropped: recording it would only
    /// fail again.
    @Sendable static func keep(_ failure: Diagnostics.Failure) {
        queue.async {
            guard let folder = try? RecordLocation.folder() else { return }
            try? append(failure, to: folder.appendingPathComponent(fileName))
        }
    }

    static func append(_ failure: Diagnostics.Failure, to file: URL) throws {
        var file = file
        let kept = text(of: file).split(separator: "\n").suffix(capacity - 1).map { $0 + "\n" }.joined()
        try Data((kept + line(failure)).utf8).write(to: file, options: .atomic)
        // An atomic write replaces the file, and its exclusion with it.
        try file.excludeFromBackup()
    }

    /// `FailureLog.encode`'s line for one failure.
    static func line(_ failure: Diagnostics.Failure) -> String {
        "\(failure.atMs)\t1\t\(failure.place)\t\(failure.type)\t\(failure.code)\n"
    }

    /// The file's text, or none when there is none to read.
    static func text(of file: URL) -> String { (try? String(contentsOf: file, encoding: .utf8)) ?? "" }
}
