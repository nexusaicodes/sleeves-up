import Foundation
import Shared

/// The app's failures, a shared `FailureLog` in the `failures` file, which is never backed up. Kept
/// from a queue of its own, so a caller on the main thread never waits on the disk.
final class FailureStore: @unchecked Sendable {

    static let name = "failures"

    /// The process's one, which `Diagnostics` records into from launch on.
    static let shared = FailureStore(
        // Its own failed write is not recorded, which would only fail again.
        open: { try .named(name, recordsFailures: false) },
        widgetText: {
            guard let folder = try? RecordLocation.folder() else { return "" }
            return WidgetFailures.text(of: folder.appendingPathComponent(WidgetFailures.fileName))
        }
    )

    private static let logKey = "log"

    private let queue = DispatchQueue(label: "com.nexusai.sleevesup.failures", qos: .utility)
    private let open: () throws -> InstallFile
    private let widgetText: () -> String
    /// Both touched on `queue` alone. The file is opened on first use, and asked for again while it
    /// cannot be read (before the first unlock after a restart), the failures meanwhile held here.
    private var file: InstallFile?
    private var log = FailureLog.companion.EMPTY

    init(open: @escaping () throws -> InstallFile, widgetText: @escaping () -> String) {
        self.open = open
        self.widgetText = widgetText
    }

    @Sendable func keep(_ failure: Diagnostics.Failure) {
        queue.async { [self] in
            openFile()
            log = log.record(atMs: failure.atMs, place: failure.place, type: failure.type, code: failure.code)
            file?.set(log.encode(), for: Self.logKey)
        }
    }

    /// The newest failures of the app and its widget, newest first, each as one line of the email.
    func recent() -> [String] {
        queue.sync {
            openFile()
            return log.merged(other: FailureLog.companion.decode(text: widgetText()))
                .recent(count: FailureLog.companion.RECENT).map(\.line)
        }
    }

    private func openFile() {
        guard file == nil, let opened = try? open() else { return }
        log = FailureLog.companion.decode(text: opened.string(Self.logKey)).merged(other: log)
        file = opened
    }
}
