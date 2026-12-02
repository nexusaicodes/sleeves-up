import XCTest
@testable import SleevesUp

/// Each habit's reminder settings: on by default at 10:00 with a ten-minute snooze, kept per uuid,
/// held to the allowed range and choices, observable through a revision bumped on every write, so a
/// change replans, and no two active habits on one minute.
@MainActor
final class ReminderSettingsTests: XCTestCase {

    private var settings: ReminderSettings!

    override func setUp() async throws {
        let defaults = UserDefaults(suiteName: "ReminderSettingsTests")!
        defaults.removePersistentDomain(forName: "ReminderSettingsTests")
        settings = ReminderSettings(defaults: defaults)
    }

    func testAHabitStartsOnAtTenAndKeepsItsOwnSettings() {
        XCTAssertTrue(settings.isOn("a"))
        XCTAssertEqual(settings.minute("a"), 10 * 60)

        settings.setOn(false, for: "a")
        settings.setMinute(7 * 60 + 30, for: "a")
        XCTAssertFalse(settings.isOn("a"))
        XCTAssertEqual(settings.minute("a"), 7 * 60 + 30)
        XCTAssertTrue(settings.isOn("b"), "another habit's settings are untouched")
        XCTAssertEqual(settings.minute("b"), 10 * 60)
    }

    func testTheMinuteIsHeldToTheAllowedRange() {
        settings.setMinute(3 * 60, for: "a")
        XCTAssertEqual(settings.minute("a"), 5 * 60)
        XCTAssertEqual(ReminderText.range, (5 * 60)...(21 * 60))
    }

    func testEveryWriteBumpsTheRevision() {
        let start = settings.revision
        settings.setMinute(9 * 60, for: "a")
        settings.setOn(false, for: "a")
        settings.setSnoozeMinutes(20, for: "a")
        XCTAssertEqual(settings.revision, start + 3)
    }

    func testSnoozeDefaultsToTen() {
        XCTAssertEqual(settings.snoozeMinutes("a"), 10)
    }

    func testSnoozeIsKeptPerHabit() {
        settings.setSnoozeMinutes(45, for: "a")
        XCTAssertEqual(settings.snoozeMinutes("a"), 45)
        XCTAssertEqual(settings.snoozeMinutes("b"), 10)
    }

    func testAnInvalidSnoozeReadsAsTheDefault() {
        settings.setSnoozeMinutes(25, for: "a")
        XCTAssertEqual(settings.snoozeMinutes("a"), 10)
    }

    func testAClashIgnoresTheHabitItself() {
        settings.setMinute(8 * 60, for: "a")
        XCTAssertNil(settings.clash(minute: 8 * 60, among: ["a", "b"], excluding: "a"))
        XCTAssertEqual(settings.clash(minute: 8 * 60, among: ["a", "b"], excluding: "b"), "a")
        XCTAssertEqual(settings.clash(minute: 8 * 60, among: ["a", "b"], excluding: nil), "a")
    }

    func testARemindersOffHabitStillHoldsItsMinute() {
        settings.setMinute(8 * 60, for: "a")
        settings.setOn(false, for: "a")
        XCTAssertEqual(settings.clash(minute: 8 * 60, among: ["a", "b"], excluding: "b"), "a")
    }

    func testTheFreeMinuteIsTheNearestFreeStepWithoutWrapping() {
        // "a" holds 10:00 by default, so the next free step is a quarter hour later.
        XCTAssertEqual(settings.freeMinute(among: ["a"]), 10 * 60 + 15)
        XCTAssertEqual(settings.freeMinute(among: ["a"], excluding: "a"), 10 * 60)
        settings.setMinute(21 * 60, for: "b")
        XCTAssertEqual(settings.freeMinute(near: 21 * 60, among: ["b"]), 20 * 60 + 45, "never past 21:00 or round to 05:00")
    }

    func testResolveClashesKeepsTheOldest() {
        let start = settings.revision
        XCTAssertTrue(settings.resolveClashes(activeInCreationOrder: ["a", "b", "c"]))
        XCTAssertEqual(["a", "b", "c"].map(settings.minute), [10 * 60, 10 * 60 + 15, 9 * 60 + 45])
        XCTAssertEqual(settings.revision, start + 1)
        XCTAssertFalse(settings.resolveClashes(activeInCreationOrder: ["a", "b", "c"]), "nothing left to move")
    }

    func testARowStatesATimeOrThatRemindersAreOff() {
        XCTAssertTrue(ReminderText.summary(on: true, minute: 10 * 60).hasPrefix("Around "))
        XCTAssertEqual(ReminderText.summary(on: false, minute: 10 * 60), "Reminders off")
        XCTAssertEqual(ReminderText.minute(of: ReminderText.date(minute: 7 * 60 + 45)), 7 * 60 + 45)
    }
}
