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

    func testAnyMinuteOfTheDayIsKept() {
        settings.setMinute(3 * 60, for: "a")
        XCTAssertEqual(settings.minute("a"), 3 * 60)
        settings.setMinute(23 * 60 + 59, for: "a")
        XCTAssertEqual(settings.minute("a"), 23 * 60 + 59)
        settings.setMinute(-5, for: "a")
        XCTAssertEqual(settings.minute("a"), 0, "a corrupt value is held to the day")
        settings.setMinute(1450, for: "a")
        XCTAssertEqual(settings.minute("a"), 23 * 60 + 59, "a corrupt value is held to the day")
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
        settings.setMinute(23 * 60 + 59, for: "b")
        XCTAssertEqual(settings.freeMinute(near: 23 * 60 + 59, among: ["b"]), 23 * 60 + 44, "never past midnight")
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
