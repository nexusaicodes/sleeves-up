import Foundation
import Shared

/// What a gated check-in and check-out ask sync first, and tell it after, as Android's `SessionSync`.
@MainActor
protocol SessionSync {
    /// The id the new session opens under (`newId`), or nil to refuse the check-in: a session is open on
    /// another device.
    func beforeCheckIn(newId: String) async -> String?

    func afterCheckIn(opened: Bool)

    /// When the session may close, or that it may not.
    func beforeCheckOut(_ session: StoredSession, closedBy: ClosedBy) async -> CheckOutPermit

    func afterCheckOut(_ closed: StoredSession)
}

enum CheckOutPermit: Equatable {
    case now
    /// The server already has the close, at this instant.
    case at(Int64)
    case refused
}

/// Sync is off: every check-in and check-out goes ahead.
struct NoSync: SessionSync {
    func beforeCheckIn(newId: String) async -> String? { newId }
    func afterCheckIn(opened: Bool) {}
    func beforeCheckOut(_ session: StoredSession, closedBy: ClosedBy) async -> CheckOutPermit { .now }
    func afterCheckOut(_ closed: StoredSession) {}
}
