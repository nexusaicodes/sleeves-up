import UserNotifications
import XCTest
@testable import SleevesUp

/// How a response to a notification is routed: a habit ring's tap and Check In open the gate, its
/// Snooze snoozes and its Skip today skips, each only for a ring that says which it was; the
/// session reminder checks out and its Dismiss asks for nothing, as anything else does. And the two
/// categories those actions come from.
final class NotificationResponseRouteTests: XCTestCase {

    private func route(
        _ action: String, day: String? = "2026-06-15", id: String? = "a", step: Int? = 2
    ) -> NotificationResponseRoute? {
        NotificationResponseRoute.route(
            category: NotificationKinds.habitReminder, action: action, habitId: id, day: day, step: step
        )
    }

    func testATapOpensTheGate() {
        XCTAssertEqual(route(UNNotificationDefaultActionIdentifier), .habit(id: "a", day: "2026-06-15", step: 2, .open))
    }

    func testCheckInOpensTheGate() {
        XCTAssertEqual(route(NotificationKinds.checkInAction), .habit(id: "a", day: "2026-06-15", step: 2, .open))
    }

    func testSnoozeSnoozes() {
        XCTAssertEqual(route(NotificationKinds.snoozeAction), .habit(id: "a", day: "2026-06-15", step: 2, .snooze))
    }

    /// A Clear is a ring left alone: the category asks for no dismissal, and one that arrived would route nowhere.
    func testAClearAsksForNothing() {
        XCTAssertNil(route(UNNotificationDismissActionIdentifier))
    }

    func testSkipTodaySkips() {
        XCTAssertEqual(route(NotificationKinds.skipTodayAction), .habit(id: "a", day: "2026-06-15", step: 2, .skip))
    }

    func testTheSessionReminderChecksOut() {
        for action in [UNNotificationDefaultActionIdentifier, NotificationKinds.checkOutAction] {
            XCTAssertEqual(
                NotificationResponseRoute.route(
                    category: NotificationKinds.sessionReminder, action: action, habitId: nil, day: nil, step: nil
                ),
                .checkOut
            )
        }
        for action in [UNNotificationDismissActionIdentifier, NotificationKinds.dismissAction] {
            XCTAssertNil(NotificationResponseRoute.route(
                category: NotificationKinds.sessionReminder, action: action, habitId: nil, day: nil, step: nil
            ))
        }
    }

    func testTheSessionCategoryHasDismissThenCheckOut() throws {
        let category = try XCTUnwrap(
            NotificationKinds.categories().first { $0.identifier == NotificationKinds.sessionReminder }
        )
        XCTAssertEqual(
            category.actions.map(\.identifier), [NotificationKinds.dismissAction, NotificationKinds.checkOutAction]
        )
        XCTAssertEqual(category.actions.map(\.title), ["Dismiss", "Check Out"])
        XCTAssertEqual(category.actions[0].options, [], "Dismiss runs in the background, unlocked or not")
        XCTAssertEqual(category.actions[1].options, [.foreground], "Check Out opens the gate")
        // The frozen identifiers a delivered reminder carries across an update.
        XCTAssertEqual(
            [NotificationKinds.dismissAction, NotificationKinds.checkOutAction, NotificationKinds.sessionReminder],
            ["DISMISS", "CHECK_OUT", "SESSION_REMINDER"]
        )
    }

    func testARingThatDoesNotSayWhichItWasAsksForNothing() {
        for action in [
            UNNotificationDefaultActionIdentifier, NotificationKinds.snoozeAction, NotificationKinds.skipTodayAction,
        ] {
            XCTAssertNil(route(action, id: nil))
            XCTAssertNil(route(action, day: nil))
            XCTAssertNil(route(action, step: nil))
        }
    }

    func testAnUnknownActionOrCategoryAsksForNothing() {
        XCTAssertNil(route("SOMETHING_ELSE"))
        XCTAssertNil(NotificationResponseRoute.route(
            category: "OTHER", action: UNNotificationDefaultActionIdentifier, habitId: "a", day: "2026-06-15", step: 0
        ))
    }

    func testTheHabitCategoryHasThreeActionsAndNoCustomDismiss() throws {
        let category = try XCTUnwrap(
            NotificationKinds.categories().first { $0.identifier == NotificationKinds.habitReminder }
        )
        XCTAssertEqual(
            category.actions.map(\.identifier),
            [NotificationKinds.checkInAction, NotificationKinds.snoozeAction, NotificationKinds.skipTodayAction]
        )
        XCTAssertEqual(category.actions.map(\.title), ["Check In", "Snooze", "Skip today"])
        XCTAssertFalse(category.options.contains(.customDismissAction))
        XCTAssertEqual(category.actions[0].options, [.foreground], "Check In opens the gate")
        for action in category.actions.dropFirst() {
            XCTAssertEqual(action.options, [], "\(action.identifier) is answered in the background, unlocked or not")
        }
        // The frozen identifiers a delivered ring carries across an update.
        XCTAssertEqual(
            [
                NotificationKinds.checkInAction, NotificationKinds.snoozeAction, NotificationKinds.skipTodayAction,
                NotificationKinds.dateKeyKey, NotificationKinds.habitIdKey, NotificationKinds.stepKey,
                NotificationKinds.habitReminder,
            ],
            ["CHECK_IN", "SNOOZE", "SKIP_TODAY", "dateKey", "habitUuid", "step", "HABIT_REMINDER"]
        )
    }
}
