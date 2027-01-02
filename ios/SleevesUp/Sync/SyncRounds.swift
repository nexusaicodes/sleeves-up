import Foundation
import Observation
import Shared

/// The shared `SyncRunner`'s rounds as SwiftUI observes them.
@MainActor
@Observable
final class SyncRounds {
    /// A round is under way, whoever started it.
    private(set) var running = false
    /// Rounds ended since the app opened, whoever started them.
    private(set) var ended: Int64 = 0

    @ObservationIgnored private var watching: SyncCancel?

    init(of runner: SyncRunner) {
        watching = runner.watchRounds { [weak self] running, ended in
            // Told on the main thread (`watchRounds`).
            MainActor.assumeIsolated {
                self?.running = running.boolValue
                self?.ended = ended.int64Value
            }
        }
    }
}

extension SyncAccount {
    /// `call`, which the user can walk away from: cancelling this task interrupts it, and either way the
    /// caller goes no further once cancelled. Cancelling a Swift task does not reach Kotlin by itself.
    @MainActor
    func ask<T>(_ call: @MainActor (SyncAccount) async throws -> T) async throws -> T {
        let stop: @MainActor () -> Void = { self.interrupt() }
        try Task.checkCancellation()
        do {
            return try await withTaskCancellationHandler {
                try await call(self)
            } onCancel: { Task { @MainActor in stop() } }
        } catch {
            try Task.checkCancellation()
            throw error
        }
    }
}

extension SyncRunner {
    /// A round, after the one running if there is one. A failure of its own is an outcome, never thrown.
    @MainActor
    @discardableResult
    func round() async -> RoundOutcome {
        await recorded("SyncRunner.round") { try await sync() } ?? RoundOutcome.Failed.shared
    }
}

extension Diagnostics {
    /// Records a failure Kotlin caught, as the Swift error it was where it crossed from Swift.
    static func record(_ place: String, kotlin failure: KotlinThrowable) {
        do { try failure.rethrow() } catch { record(place, error) }
    }
}
