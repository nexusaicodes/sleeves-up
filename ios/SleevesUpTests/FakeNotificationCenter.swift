import UserNotifications
@testable import SleevesUp

/// The notification center as the app schedules through it, keeping only what is still pending as
/// the system does, and recording what was taken out of Notification Center.
final class FakeNotificationCenter: NotificationScheduling {

    private(set) var pending: [String: UNNotificationRequest] = [:]
    private(set) var removedDelivered: [String] = []

    func add(_ request: UNNotificationRequest) { pending[request.identifier] = request }

    func removePending(_ identifiers: [String]) { identifiers.forEach { pending[$0] = nil } }

    func removeDelivered(_ identifiers: [String]) { removedDelivered += identifiers }

    /// Pending requests in firing order, as seconds from when they were scheduled.
    var intervals: [TimeInterval] {
        pending.values.compactMap { Self.interval($0) }.sorted()
    }

    /// The pending request firing `seconds` after it was scheduled.
    func request(firingAfter seconds: TimeInterval) -> UNNotificationRequest? {
        pending.values.first { Self.interval($0) == seconds }
    }

    /// `habitUuid`'s pending habit reminders in firing order.
    func pending(forHabit habitUuid: String) -> [UNNotificationRequest] {
        pending.values
            .filter { $0.content.userInfo[NotificationKinds.habitUuidKey] as? String == habitUuid }
            .sorted { (Self.interval($0) ?? 0) < (Self.interval($1) ?? 0) }
    }

    /// The Notification Center thread `identifier`'s pending request is grouped under.
    func threadIdentifier(of identifier: String) -> String? {
        pending[identifier]?.content.threadIdentifier
    }

    private static func interval(_ request: UNNotificationRequest) -> TimeInterval? {
        (request.trigger as? UNTimeIntervalNotificationTrigger)?.timeInterval
    }
}
