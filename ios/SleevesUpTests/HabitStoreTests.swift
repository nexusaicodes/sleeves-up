import Shared
import XCTest
@testable import SleevesUp

/// The habit writes on iOS, against an in-memory record: the seed habit selected and owed a name,
/// the selection locked to a running session, archive refusals and where an archive moves the
/// selection, a restore held to the name rule, and the shown habit's own sessions on Check-In.
@MainActor
final class HabitStoreTests: XCTestCase {

    private let utcJun15At0900: Int64 = 1_781_514_000_000

    private var stores: RecordStores!

    private func makeStores() throws -> (HabitStore, SessionStore) {
        let now = { [utcJun15At0900] in Clock.date(ms: utcJun15At0900) }
        stores = try RecordStores.inMemory(now: now)
        let habits = HabitStore(stores: stores, now: now)
        try habits.reload()
        let sessions = SessionStore(
            stores: stores, now: now, zone: { TimeZone(identifier: "UTC")! }, habitId: habits.active.first?.id
        )
        return (habits, sessions)
    }

    /// Names the seed habit Gym and adds Reading and Guitar.
    private func threeHabits(_ habits: HabitStore) throws {
        assertSaved(try habits.rename(try habits.id(nil), to: "Gym"))
        assertSaved(try habits.create(name: "Reading"))
        assertSaved(try habits.create(name: "Guitar"))
    }

    func testAFreshRecordShowsTheUnnamedSeedHabit() throws {
        let (habits, _) = try makeStores()
        XCTAssertEqual(habits.active.map(\.name), [nil])
        XCTAssertEqual(habits.selected?.id, try habits.id(nil))
        XCTAssertEqual(habits.needingName?.id, try habits.id(nil))

        assertSaved(try habits.rename(try habits.id(nil), to: "  Morning   run "))
        XCTAssertEqual(habits.selected?.name, "Morning run")
        XCTAssertNil(habits.needingName)
    }

    func testCreatingKeepsTheSelectionAndRefusesADuplicate() throws {
        let (habits, _) = try makeStores()
        try threeHabits(habits)
        XCTAssertEqual(habits.active.map(\.name), ["Gym", "Reading", "Guitar"])
        XCTAssertEqual(habits.selected?.name, "Gym")
        XCTAssertEqual(try habits.create(name: " gYM "), .rejected(.duplicate))
        XCTAssertEqual(try habits.create(name: "   "), .rejected(.blank))
        XCTAssertEqual(habits.active.count, 3)
    }

    func testRenamingKeepsItsOwnNameAndRefusesAnother() throws {
        let (habits, _) = try makeStores()
        try threeHabits(habits)
        assertSaved(try habits.rename(try habits.id("Reading"), to: "reading"))
        XCTAssertEqual(try habits.rename(try habits.id("reading"), to: "Gym"), .rejected(.duplicate))
        XCTAssertEqual(try habits.rename("missing", to: "Swim"), .missing)
    }

    func testTheSelectionIsLockedToTheRunningHabit() throws {
        let (habits, sessions) = try makeStores()
        try threeHabits(habits)
        XCTAssertTrue(try habits.select(try habits.id("Reading")))
        try sessions.show(habitId: try habits.id("Reading"))
        XCTAssertEqual(try sessions.checkIn(), .opened)
        try habits.reload()

        XCTAssertTrue(habits.isLocked)
        XCTAssertFalse(try habits.select(try habits.id("Gym")))
        XCTAssertEqual(habits.selected?.name, "Reading")

        try sessions.checkOut()
        try habits.reload()
        XCTAssertFalse(habits.isLocked)
        XCTAssertTrue(try habits.select(try habits.id("Gym")))
        XCTAssertEqual(habits.selected?.name, "Gym")
    }

    func testArchiveRefusesTheRunningHabit() throws {
        let (habits, sessions) = try makeStores()
        assertSaved(try habits.create(name: "Reading"))
        _ = try sessions.checkIn()
        try habits.reload()
        XCTAssertEqual(try habits.archive(try habits.id(nil)), .running)
        XCTAssertEqual(habits.archived.count, 0)
    }

    /// With none active, the archived habit stays shown for its record, and a new habit takes over.
    func testTheLastHabitArchivesAndStaysShownUntilANewOne() throws {
        let (habits, _) = try makeStores()
        assertSaved(try habits.rename(try habits.id(nil), to: "Gym"))
        XCTAssertNil(habits.selected?.archivedAt)
        XCTAssertEqual(try habits.archive(try habits.id("Gym")), .archived)
        XCTAssertTrue(habits.active.isEmpty)
        XCTAssertNil(habits.needingName, "no naming step is owed")
        XCTAssertEqual(habits.selected?.name, "Gym")
        XCTAssertNotNil(habits.selected?.archivedAt)

        assertSaved(try habits.create(name: "Reading"))
        XCTAssertEqual(habits.selected?.name, "Reading")

        // Restoring the old habit later leaves the screen on the one made since.
        assertSaved(try habits.restore(try habits.id("Gym")))
        XCTAssertEqual(habits.selected?.name, "Reading")
    }

    func testRestoringTheOnlyHabitShowsItActive() throws {
        let (habits, _) = try makeStores()
        assertSaved(try habits.rename(try habits.id(nil), to: "Gym"))
        XCTAssertEqual(try habits.archive(try habits.id("Gym")), .archived)
        assertSaved(try habits.restore(try habits.id("Gym")))
        XCTAssertEqual(habits.selected?.name, "Gym")
        XCTAssertNil(habits.selected?.archivedAt)
    }

    /// Another device's archive of the habit running here, as sync applies it: the row alone changes.
    func testAHabitArchivedElsewhereWhileRunningStaysShownUntilCheckOut() throws {
        let stores = try RecordStores.inMemory(now: Date.init)
        let habits = HabitStore(stores: stores)
        try habits.reload()
        assertSaved(try habits.rename(try habits.id(nil), to: "Gym"))
        assertSaved(try habits.create(name: "Reading"))
        let gym = try habits.id("Gym")
        let sessions = SessionStore(stores: stores, habitId: gym)
        XCTAssertEqual(try sessions.checkIn(), .opened)
        try stores.database.write { db in
            let row = try XCTUnwrap(try Habits.byId(db, gym))
            try row.with(archived: true, updatedAt: Clock.nowMs(Date()) + 1).put(db)
        }
        try habits.reload()
        XCTAssertEqual(habits.selected?.id, gym)
        XCTAssertEqual(habits.running?.id, gym)

        try sessions.checkOut()
        try habits.reload()
        XCTAssertNil(habits.running)
        XCTAssertEqual(habits.selected?.name, "Reading")
    }

    func testArchivingTheSelectedHabitMovesTheSelectionToTheFirstLeft() throws {
        let (habits, _) = try makeStores()
        try threeHabits(habits)
        XCTAssertEqual(try habits.archive(try habits.id("Gym")), .archived)
        XCTAssertEqual(habits.selected?.name, "Reading")
        XCTAssertEqual(habits.archived.map(\.name), ["Gym"])

        XCTAssertEqual(try habits.archive(try habits.id("Guitar")), .archived)
        XCTAssertEqual(habits.selected?.name, "Reading")
        XCTAssertFalse(try habits.select(try habits.id("Guitar")), "an archived habit cannot be selected")
    }

    func testRestoreIsRefusedWhenItsNameWasTakenSince() throws {
        let (habits, _) = try makeStores()
        try threeHabits(habits)
        XCTAssertEqual(try habits.archive(try habits.id("Guitar")), .archived)
        assertSaved(try habits.create(name: "guitar"))
        XCTAssertEqual(try habits.restore(try habits.id("Guitar")), .rejected(.duplicate))

        assertSaved(try habits.rename(try habits.id("guitar"), to: "Bass"))
        assertSaved(try habits.restore(try habits.id("Guitar")))
        XCTAssertEqual(habits.active.map(\.name), ["Gym", "Reading", "Guitar", "Bass"])
    }

    func testCheckInWritesToTheShownHabitAndTodayListsOnlyItsSessions() throws {
        let (habits, sessions) = try makeStores()
        try threeHabits(habits)
        _ = try sessions.checkIn()
        try sessions.checkOut()

        try sessions.show(habitId: try habits.id("Reading"))
        XCTAssertEqual(sessions.todaySessions.count, 0)
        XCTAssertEqual(try sessions.checkIn(), .opened)
        XCTAssertEqual(sessions.openSession?.habitId, try habits.id("Reading"))
        XCTAssertEqual(sessions.todaySessions.map(\.habitId), [try habits.id("Reading")])

        try sessions.show(habitId: try habits.id("Gym"))
        XCTAssertEqual(try sessions.checkIn(), .otherHabitOpen)
        XCTAssertEqual(sessions.todaySessions.map(\.habitId), [try habits.id("Gym")])
    }

    func testNoTwoActiveHabitsShareAReminderMinute() throws {
        let (habits, _) = try makeStores()
        try threeHabits(habits)
        XCTAssertEqual(habits.active.map(\.reminderMinute), [600, 615, 585], "each new one the nearest free minute")

        let gym = try XCTUnwrap(habits.active.first)
        XCTAssertEqual(try habits.create(HabitDraft(name: "Swim", minute: 600)), .timeTaken(by: gym))
        XCTAssertEqual(
            try habits.edit(try habits.id("Guitar"), HabitDraft(name: "Guitar", minute: 600, snooze: 10)),
            .timeTaken(by: gym)
        )
        XCTAssertEqual(habits.active.count, 3)
    }

    func testARestoreMovesOffAMinuteTakenSince() throws {
        let (habits, _) = try makeStores()
        try threeHabits(habits)
        let guitar = try habits.id("Guitar")
        XCTAssertEqual(try habits.archive(guitar), .archived)
        assertSaved(try habits.create(HabitDraft(name: "Swim", minute: 585)))

        guard case let .saved(restored, moved) = try habits.restore(guitar) else { return XCTFail("not restored") }
        XCTAssertEqual(moved, restored.reminderMinute)
        XCTAssertNotEqual(restored.reminderMinute, 585)
        XCTAssertEqual(Set(habits.active.map(\.reminderMinute)).count, 4)
    }

    func testTheSelectionIsReadBackByANewStore() throws {
        let (habits, _) = try makeStores()
        assertSaved(try habits.create(name: "Reading"))
        XCTAssertTrue(try habits.select(try habits.id("Reading")))

        let second = HabitStore(stores: stores)
        try second.reload()
        XCTAssertEqual(second.selected?.name, "Reading")
    }

    /// `updated_at` decides whether today's reminders ring, so only a real change may move it.
    func testAnEditThatChangesNothingLeavesTheRowAsItWas() throws {
        let clock = TestClock(5000)
        let stores = try RecordStores.inMemory(now: clock.now)
        let habits = HabitStore(stores: stores, now: clock.now)
        try habits.reload()
        assertSaved(try habits.create(name: "Gym"))
        let gym = try XCTUnwrap(habits.active.first { $0.name == "Gym" })

        clock.nowMs = 9000
        assertSaved(try habits.edit(gym.id, gym.draft))
        XCTAssertEqual(habits.active.first { $0.name == "Gym" }?.shared.updatedAt, 5000)

        assertSaved(try habits.edit(gym.id, HabitDraft(name: "Gym", minute: gym.reminderMinute, snooze: 20)))
        XCTAssertEqual(habits.active.first { $0.name == "Gym" }?.shared.updatedAt, 9000)
    }
}
