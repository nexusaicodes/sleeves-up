import Foundation
import GRDB
import os

/// Where a failure this process carries on from leaves its trace, as Android's `Diagnostics`: the
/// unified log, and what `install` was given. The app keeps a `FailureStore`, the widget extension a
/// `WidgetFailures`; the feedback email's "Recent problems" reads both. Nothing uploads them.
enum Diagnostics {

    /// What is safe to keep of an error: its type and code, never its message, which can carry a URL,
    /// an email or a habit's name.
    struct Failure: Sendable, Equatable {
        let atMs: Int64
        let place: String
        let type: String
        let code: String

        init(_ place: String, _ error: Error, at date: Date = Date()) {
            atMs = Int64(date.timeIntervalSince1970 * 1000)
            self.place = place
            let bridged = error as NSError
            // A Kotlin exception crosses inside an `NSError` that names every one of them alike.
            type = String(describing: Swift.type(of: bridged.userInfo["KotlinException"] ?? error))
            if let database = error as? DatabaseError {
                code = "SQLite:\(database.extendedResultCode.rawValue)"
            } else {
                // A private Swift type's domain spells out its context in brackets; the type says it already.
                code = bridged.domain.contains("(") ? "\(bridged.code)" : "\(bridged.domain):\(bridged.code)"
            }
        }
    }

    private struct State {
        var keep: (@Sendable (Failure) -> Void)?
        /// Failures met before `install`, for it to keep.
        var early: [Failure] = []
    }

    private static let state = OSAllocatedUnfairLock(initialState: State())
    private static let logger = Logger(subsystem: "com.nexusai.sleevesup", category: "failures")
    private static let earlyCapacity = 20

    /// Hands every failure, those already met first, to `keep`, which must return at once.
    static func install(_ keep: @escaping @Sendable (Failure) -> Void) {
        let early = state.withLock { state in
            state.keep = keep
            defer { state.early = [] }
            return state.early
        }
        early.forEach(keep)
    }

    /// Records `error`, met at `place` (`Type.member`). Returns at once. A cancellation is no failure.
    static func record(_ place: String, _ error: Error) {
        if error is CancellationError { return }
        let failure = Failure(place, error)
        logger.warning("""
            \(failure.place, privacy: .public) \(failure.type, privacy: .public) \
            \(failure.code, privacy: .public)
            """)
        let keep = state.withLock { state in
            if state.keep == nil, state.early.count < earlyCapacity { state.early.append(failure) }
            return state.keep
        }
        keep?(failure)
    }
}

/// `work`'s answer, or nil when it fails, with why recorded under `place`: `try?` that leaves a trace.
@discardableResult
func recorded<T>(_ place: String, _ work: () throws -> T) -> T? {
    do {
        return try work()
    } catch {
        Diagnostics.record(place, error)
        return nil
    }
}

/// As the one above, for work that waits, on the caller's actor.
@discardableResult
func recorded<T>(
    _ place: String, isolation: isolated (any Actor)? = #isolation, _ work: () async throws -> T
) async -> T? {
    do {
        return try await work()
    } catch {
        Diagnostics.record(place, error)
        return nil
    }
}
