import Observation
import Shared

/// What a tap on a notification asks the app to do, held until a screen acts on it. A tap can land
/// before the record is open (a cold launch), so it waits here rather than being acted on at once.
@MainActor
@Observable
final class NotificationTaps {

    enum Request: Equatable {
        /// The session reminder or its Check Out action: the presence gate, then a check-out.
        case checkOut
        /// The Live Activity's Check Out: the presence gate, then a check-out recorded as
        /// `ClosedBy.timerNotification`, the Live Activity being iOS's timer notification.
        case checkOutFromActivity
        /// The home-screen widget, or the Control Center control, which sends the same tap: routed from the
        /// rows at the tap by the shared `TapRouting.forWidget`, to the gate for the open session's check-out
        /// (recorded as `ClosedBy.widget`), the gate for the one habit, or the picker.
        case widget
        /// A habit's reminder: that habit shown, then the presence gate for a check-in to it, as the
        /// shared `TapRouting.forHabit` decides.
        case checkIn(habitId: String)
        /// iOS Settings' link to the app's notification settings: the switcher's sheet, whose
        /// three dots lead to where each habit's reminders are switched and timed (iOS rule 1).
        case reminderSettings
    }

    private(set) var pending: Request?
    private var receivedAtMs: Int64 = 0

    func receive(_ request: Request, nowMs: Int64 = Clock.nowMs(Date())) {
        pending = request
        receivedAtMs = nowMs
    }

    /// Drops a request nobody answered within the shared `REQUEST_EXPIRY_MS`, as Android does at
    /// each start: a tap abandoned in the morning must not raise a gate, and write onto the wrong
    /// day, when the app next comes to the front.
    func expireIfStale(nowMs: Int64) {
        if pending != nil, GateExpiry.shared.isStale(raisedAtMs: receivedAtMs, nowMs: nowMs) {
            pending = nil
        }
    }

    /// Hands the pending request to the screen acting on it, once.
    func take() -> Request? {
        defer { pending = nil }
        return pending
    }
}
