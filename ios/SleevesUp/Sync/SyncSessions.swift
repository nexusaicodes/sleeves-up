import Foundation
import Shared
import UserNotifications

/// `SessionSync` while sync may be on: the shared `LeasedSessionSync`, in this app's own terms.
@MainActor
final class SyncSessions: SessionSync {
    private let leased: LeasedSessionSync

    init(leased: LeasedSessionSync) { self.leased = leased }

    /// A failure of sync's own is recorded and never holds the write back.
    func beforeCheckIn(newId id: String) async -> String? {
        do {
            return try await leased.beforeCheckIn(id: id)
        } catch {
            Diagnostics.record("SyncSessions.beforeCheckIn", error)
            return id
        }
    }

    func afterCheckIn(opened: Bool) { leased.afterCheckIn(opened: opened) }

    func beforeCheckOut(_ session: StoredSession, closedBy: ClosedBy) async -> CheckOutPermit {
        let close = await recorded("SyncSessions.beforeCheckOut") {
            try await leased.beforeCheckOut(session: session.shared, closedBy: closedBy)
        }
        return switch close {
        case let at as SessionClose.At: .at(at.atMs)
        case is SessionClose.Refused: .refused
        default: .now
        }
    }

    func afterCheckOut(_ closed: StoredSession) { leased.afterCheckOut() }
}

/// Says why sync refused a check-in or check-out, as a notification, as Android's `RefusalNotices`:
/// the write it answers is often a widget or Live Activity tap with no screen left to show it, and
/// the answer comes seconds after the gate passed. Each replaces the last under one identifier; a
/// write that goes through takes it away. The body is the server's message, when it sent one in the
/// app's language.
final class RefusalNotices: SyncRefusals {
    /// Frozen: a delivered refusal carries it across an update, and `clear` finds it by it.
    static let identifier = "sync-refusal"

    private let center: NotificationScheduling

    init(center: NotificationScheduling = UNUserNotificationCenter.current()) {
        self.center = center
    }

    func show(refusal: SyncRefusal, message: ServerMessage?) {
        let content = UNMutableNotificationContent()
        switch refusal {
        case .openElsewhere:
            content.title = String(app: "Not checked in")
            content.body = String(app: "You're checked in on another device. Check out there first.")
        default:
            content.title = String(app: "Still checked in")
            content.body = String(app: "Can't reach sync. Check out on the device you checked in on, or try again.")
        }
        if let said = message?.textIn(shown: AppLocale.languageCode) { content.body = said }
        content.sound = .default
        center.add(UNNotificationRequest(identifier: Self.identifier, content: content, trigger: nil))
    }

    func clear() {
        center.removePending([Self.identifier])
        center.removeDelivered([Self.identifier])
    }
}
