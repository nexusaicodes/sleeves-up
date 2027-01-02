import Shared
import XCTest
@testable import SleevesUp

/// Two installs and one account through the app's own stores and screen. The round's own cases are
/// `:shared`'s `SyncRoundTest`; these hold what this app brings to them.
@MainActor
final class SyncEndToEndTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let clock = TestClock(1_781_514_000_000)
    private let hour: Int64 = 3_600_000
    private var server: FakeSyncServer!
    private var phone: SyncDevice!
    private var tablet: SyncDevice!

    override func setUp() async throws {
        server = FakeSyncServer(nowMs: clock.nowMs)
        phone = try SyncDevice(server, clock: clock)
        tablet = try SyncDevice(server, clock: clock)
    }

    /// The unused seed habit takes the account's id, and this device's settings for it move along.
    func testASessionReachesTheOtherDeviceAndItsSettingsFollowTheMatchedHabit() async throws {
        let habitId = try phone.habits.id(nil)
        assertSaved(try phone.habits.rename(habitId, to: "Gym"))
        await phone.turnOn()
        let seedId = try tablet.habits.id(nil)
        XCTAssertNotEqual(seedId, habitId)
        tablet.stores.settings.selectedHabitId = seedId
        tablet.stores.settings.setRemindersOn(false, for: seedId)

        await tablet.turnOn()

        XCTAssertEqual(tablet.habits.active.map(\.id), [habitId])
        XCTAssertEqual(tablet.stores.settings.selectedHabitId, habitId)
        XCTAssertFalse(tablet.stores.settings.remindersOn(habitId))

        let before = tablet.applied
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)
        await phone.round()
        await tablet.round()
        XCTAssertEqual(tablet.sessions.openSession, phone.sessions.openSession)
        XCTAssertGreaterThan(tablet.applied, before, "the screens read the record again")

        clock.nowMs += hour
        _ = try phone.sessions.checkOut()
        await phone.round()
        XCTAssertEqual(try phone.outboxCount(), 0)
        await tablet.round()

        XCTAssertEqual(try tablet.all().count, 1)
        XCTAssertEqual(try tablet.all(), try phone.all(), "whole rows, the first device's stamps included")
    }

    func testAReminderAnsweredOnOneDeviceArrivesOnTheOther() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        let habitId = try phone.habits.id(nil)
        let reminders = HabitReminders(
            stores: phone.stores, plan: try .inMemory(), center: FakeNotificationCenter(),
            now: clock.now, zone: clock.zoneNow
        )
        try reminders.replan()
        clock.nowMs += hour + 60_000
        try reminders.respond(.skipped, habitId: habitId, ringDay: "2026-06-15", step: 0)
        await phone.round()
        let before = tablet.applied
        await tablet.round()

        let kinds = try tablet.events(of: habitId, on: "2026-06-15").map(\.kind)
        XCTAssertEqual(kinds, [.shown, .skipped])
        XCTAssertGreaterThan(tablet.applied, before, "the other device replans")
    }
}
