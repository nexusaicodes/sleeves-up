import Foundation
import Shared

/// What a gated check-in or check-out asks sync before it writes, and tells it after, as Android's
/// `SessionSync`. `NoSync` answers as a device without sync would: any check-in, every check-out now.
@MainActor
protocol SessionSync {
    /// The new session's uuid, or nil to refuse the check-in: a session is open on another device.
    func beforeCheckIn() async -> String?

    /// The check-in's write is done; `opened` is false when it opened nothing.
    func afterCheckIn(uuid: String, opened: Bool)

    /// When `session` may close, or that it may not.
    func beforeCheckOut(_ session: SessionRow, closedBy: ClosedBy) async -> CheckOutPermit

    /// `closed` is closed here.
    func afterCheckOut(_ closed: SessionRow)
}

enum CheckOutPermit: Equatable {
    /// Close now.
    case now
    /// Close at this instant: the one the server recorded.
    case at(Int64)
    /// Do not close: only the device that checked in can, while the server is out of reach.
    case refused
}

/// Sync off: nothing asked, nothing refused.
struct NoSync: SessionSync {
    func beforeCheckIn() async -> String? { UUID().uuidString.lowercased() }
    func afterCheckIn(uuid: String, opened: Bool) {}
    func beforeCheckOut(_ session: SessionRow, closedBy: ClosedBy) async -> CheckOutPermit { .now }
    func afterCheckOut(_ closed: SessionRow) {}
}
